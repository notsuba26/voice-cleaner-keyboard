package com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage

import com.kazumaproject.markdownhelperkeyboard.voicecleaner.Guard
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.MiniJsonParser

/**
 * サーバーの POST /api/convert/stream（SSE）が返す1件ずつの知らせ。
 * サーバー側の形は voice-cleaner の README「ストリーミング」節と stream.js が正。
 */
sealed class StreamEvent {
    /** 受付。input 方式なら [segments] に区切りの範囲（元の文の添字）が入る。 */
    data class Start(val mode: String, val sourceLength: Int, val segments: List<IntRange>?) : StreamEvent()

    /**
     * 仮の結果1つ。[src] があれば元の文のその範囲の置き換え（input 方式）、
     * [out] があれば整えた後の文のその位置に続く部分（ai 方式）。
     */
    data class Chunk(
        val seq: Int,
        val stage: String,
        val src: IntRange?,
        val out: IntRange?,
        val text: String,
    ) : StreamEvent()

    /** 確定。[text] が入力欄へ入れる文（AI段があればそれ、無ければ機械段）。 */
    data class Final(val text: String, val aiStage: String?) : StreamEvent()

    data class Error(val message: String) : StreamEvent()

    data class Done(val ms: Long?) : StreamEvent()
}

/**
 * SSE を1行ずつ読む小さな読み手。[line] に改行を除いた1行を渡すと、空行で1件そろったとき
 * (event 名, data) を返す。コメント行（":" 始まり）と id/retry は読み飛ばす。
 */
class SseLineReader {
    private var event: String = ""
    private val data = StringBuilder()
    private var hasData = false

    fun line(raw: String): Pair<String, String>? {
        val l = raw.removeSuffix("\r")
        if (l.isEmpty()) {
            if (!hasData) {
                event = ""
                return null
            }
            val out = (event.ifEmpty { "message" }) to data.toString()
            event = ""
            data.setLength(0)
            hasData = false
            return out
        }
        if (l.startsWith(":")) return null
        val colon = l.indexOf(':')
        val field = if (colon < 0) l else l.substring(0, colon)
        var value = if (colon < 0) "" else l.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "event" -> event = value
            "data" -> {
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }
        }
        return null
    }
}

object StreamEventJson {
    /** 1件を読み取る。知らない名前や壊れた中身は null（読み飛ばす）。 */
    fun parse(name: String, data: String): StreamEvent? {
        val obj = try {
            MiniJsonParser(data).parseValue() as? Map<*, *>
        } catch (_: Exception) {
            null
        } ?: return null
        return when (name) {
            "start" -> StreamEvent.Start(
                mode = obj["mode"] as? String ?: "input",
                sourceLength = (obj["sourceLength"] as? Number)?.toInt() ?: 0,
                segments = (obj["segments"] as? List<*>)?.mapNotNull { range(it) },
            )
            "chunk" -> {
                val text = obj["text"] as? String ?: return null
                StreamEvent.Chunk(
                    seq = (obj["seq"] as? Number)?.toInt() ?: 0,
                    stage = obj["stage"] as? String ?: "",
                    src = range(obj["src"]),
                    out = range(obj["out"]),
                    text = text,
                )
            }
            "final" -> {
                val picked = Guard.pickResult(
                    obj["aiPolished"] as? String,
                    (obj["text"] as? String) ?: (obj["cleaned"] as? String),
                ) ?: return StreamEvent.Error("empty result")
                StreamEvent.Final(picked, obj["aiStage"] as? String)
            }
            "error" -> StreamEvent.Error(obj["message"] as? String ?: "error")
            "done" -> StreamEvent.Done((obj["ms"] as? Number)?.toLong())
            else -> null
        }
    }

    /** {start,end} を start until end の範囲に。逆向き・負の値は捨てる。 */
    private fun range(v: Any?): IntRange? {
        val m = v as? Map<*, *> ?: return null
        val s = (m["start"] as? Number)?.toInt() ?: return null
        val e = (m["end"] as? Number)?.toInt() ?: return null
        if (s < 0 || e < s) return null
        return s until e
    }
}

/**
 * 小出しの仮の結果を、いま見せる文に組み立てる。
 * - input 方式：元の文を区切りごとに持ち、届いた区切りだけ置き換える（AI段が来たら機械段より優先）。
 * - ai 方式：整えた後の文を前から足していく。まだ届いていない後ろは元の文の残りを薄く見せない（何も出さない）。
 * 確定（final）はここを通さず、元の文との差分で演出する。
 */
class StreamAssembler(private val source: String) {
    private class Slot(val range: IntRange, var text: String, var stage: String?)

    private var slots: MutableList<Slot> = mutableListOf(Slot(0 until source.length, source.substring(0, source.length), null))
    private val appended = StringBuilder()
    private var appendMode = false

    fun onStart(event: StreamEvent.Start) {
        val segs = event.segments ?: return
        if (segs.isEmpty() || !covers(segs)) return
        slots = segs.map { Slot(it, source.substring(it.first, it.last + 1), null) }.toMutableList()
    }

    /** 仮の結果を1つ取り込む。見せる文が変わったら true。 */
    fun onChunk(chunk: StreamEvent.Chunk): Boolean {
        if (chunk.out != null) {
            appendMode = true
            if (chunk.out.first != appended.length) {
                // 抜けや重複があれば、届いた位置に合わせ直す（位置は整えた後の文の添字）
                if (chunk.out.first > appended.length) return false
                appended.setLength(chunk.out.first)
            }
            appended.append(chunk.text)
            return true
        }
        val src = chunk.src ?: return false
        val slot = slots.firstOrNull { it.range == src } ?: run {
            // 区切りの知らせが無かったとき（全体1つ）でも、全体の範囲なら受ける
            if (slots.size == 1 && src == (0 until source.length)) slots[0] else return false
        }
        if (slot.stage == "ai" && chunk.stage != "ai") return false
        slot.text = chunk.text
        slot.stage = chunk.stage
        return true
    }

    /** いま見せる文の並び。 */
    fun spans(): List<StageSpan> {
        if (appendMode) {
            return if (appended.isEmpty()) emptyList() else listOf(StageSpan(appended.toString(), StageSpan.Style.PROVISIONAL_AI))
        }
        val out = ArrayList<StageSpan>()
        for (s in slots) {
            if (s.text.isEmpty()) continue
            val style = when (s.stage) {
                null -> StageSpan.Style.PLAIN
                "ai" -> StageSpan.Style.PROVISIONAL_AI
                else -> StageSpan.Style.PROVISIONAL_MACHINE
            }
            val last = out.lastOrNull()
            if (last != null && last.style == style) {
                out[out.size - 1] = StageSpan(last.text + s.text, style)
            } else {
                out += StageSpan(s.text, style)
            }
        }
        return out
    }

    fun text(): String = StageRender.visibleText(spans())

    private fun covers(segs: List<IntRange>): Boolean {
        var p = 0
        for (r in segs) {
            if (r.first != p) return false
            p = r.last + 1
        }
        return p == source.length
    }
}

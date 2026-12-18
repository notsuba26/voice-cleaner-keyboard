package com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage

/** ステージに並べる文のひと続き。[editIndex] は対応する箇所（無ければ -1）。タップ先の判定に使う。 */
data class StageSpan(
    val text: String,
    val style: Style,
    val editIndex: Int = -1,
) {
    enum class Style {
        /** 変わらない部分。 */
        PLAIN,

        /** これから消える部分（線を引いて見せる）。 */
        STRIKE,

        /** いま出てきた部分（ふわっと出す）。 */
        NEW,

        /** 書き換え済みの部分（控えめに印を残す。タップで「この箇所だけ戻す」）。 */
        CHANGED,

        /** 確認画面で、消えた部分を薄い取り消し線で見せる（タップで「この箇所だけ戻す」）。 */
        GONE,

        /** 「この箇所だけ戻す」にした箇所の、整えた側の文（薄い取り消し線。タップで整えた側に戻す）。 */
        REVERTED_HINT,

        /** 「この箇所だけ戻す」にした箇所の、元の文。 */
        REVERTED_ORIGINAL,

        /** 小出しで届いた仮の結果（機械段）。 */
        PROVISIONAL_MACHINE,

        /** 小出しで届いた仮の結果（AI段）。 */
        PROVISIONAL_AI,
    }
}

/**
 * 箇所の並びから、ステージに出す文の並び（[StageSpan]）を作る。純粋関数だけ。
 */
object StageRender {
    enum class Phase {
        /** 消える部分に線を引いている。 */
        MARK,

        /** 新しい部分が出てきた。 */
        INSERT,
    }

    /** 整形前の文をそのまま出す（通信待ちの間）。 */
    fun source(text: String): List<StageSpan> =
        if (text.isEmpty()) emptyList() else listOf(StageSpan(text, StageSpan.Style.PLAIN))

    /**
     * 演出の途中の1こま。[applied] 個目までの箇所は書き換え済み、[current] 個目は [phase] の段階、
     * それより後ろは元のまま。
     */
    fun animating(before: String, edits: List<StageEdit>, applied: Int, current: Int, phase: Phase): List<StageSpan> {
        val out = ArrayList<StageSpan>()
        var pos = 0
        edits.forEachIndexed { i, e ->
            add(out, StageSpan(before.substring(pos, e.beforeStart), StageSpan.Style.PLAIN))
            when {
                i < applied -> add(out, StageSpan(e.inserted, StageSpan.Style.CHANGED, i))
                i == current && phase == Phase.MARK -> add(out, StageSpan(e.removed, StageSpan.Style.STRIKE, i))
                i == current -> add(out, StageSpan(e.inserted, StageSpan.Style.NEW, i))
                else -> add(out, StageSpan(e.removed, StageSpan.Style.PLAIN))
            }
            pos = e.beforeEnd
        }
        add(out, StageSpan(before.substring(pos), StageSpan.Style.PLAIN))
        return out
    }

    /**
     * 確認画面。全部の箇所を書き換え済みで見せ、消えた部分は薄い取り消し線で残す。
     * [reverted] の箇所は「この箇所だけ戻す」にした状態で見せる。
     */
    fun review(before: String, edits: List<StageEdit>, reverted: Set<Int>): List<StageSpan> {
        val out = ArrayList<StageSpan>()
        var pos = 0
        edits.forEachIndexed { i, e ->
            add(out, StageSpan(before.substring(pos, e.beforeStart), StageSpan.Style.PLAIN))
            if (i in reverted) {
                add(out, StageSpan(e.inserted, StageSpan.Style.REVERTED_HINT, i))
                add(out, StageSpan(e.removed, StageSpan.Style.REVERTED_ORIGINAL, i))
            } else {
                add(out, StageSpan(e.removed, StageSpan.Style.GONE, i))
                add(out, StageSpan(e.inserted, StageSpan.Style.CHANGED, i))
            }
            pos = e.beforeEnd
        }
        add(out, StageSpan(before.substring(pos), StageSpan.Style.PLAIN))
        return out
    }

    /** 書き込み後の画面。入れた文だけを、書き換えた箇所に印を付けて見せる。 */
    fun committed(before: String, edits: List<StageEdit>, reverted: Set<Int>): List<StageSpan> {
        val out = ArrayList<StageSpan>()
        var pos = 0
        edits.forEachIndexed { i, e ->
            add(out, StageSpan(before.substring(pos, e.beforeStart), StageSpan.Style.PLAIN))
            if (i in reverted) {
                add(out, StageSpan(e.removed, StageSpan.Style.PLAIN))
            } else {
                add(out, StageSpan(e.inserted, StageSpan.Style.CHANGED, i))
            }
            pos = e.beforeEnd
        }
        add(out, StageSpan(before.substring(pos), StageSpan.Style.PLAIN))
        return out
    }

    /** 文の並びを1つの文字列に戻す（見えている文。テストと読み上げ用）。 */
    fun visibleText(spans: List<StageSpan>): String = spans.joinToString("") { it.text }

    /** 空の部分は捨て、続く PLAIN はつなげる。 */
    private fun add(out: MutableList<StageSpan>, span: StageSpan) {
        if (span.text.isEmpty()) return
        val last = out.lastOrNull()
        if (last != null && last.style == StageSpan.Style.PLAIN && span.style == StageSpan.Style.PLAIN) {
            out[out.size - 1] = StageSpan(last.text + span.text, StageSpan.Style.PLAIN)
        } else {
            out += span
        }
    }
}

/**
 * 演出のテンポ。1か所 [perEditMs]（設計メモの 150〜200ms）、全体は [totalCapMs] に収める。
 * 箇所が多いときは1か所あたりを縮めるが、[minEditMs] より短くはしない（そのときは全体が少し延びる）。
 */
data class StageTiming(
    val perEditMs: Long = 180L,
    val totalCapMs: Long = 1_200L,
    val minEditMs: Long = 60L,
    /** 1か所のうち、線を引いて見せる段の割合。残りが新しい文を出す段。 */
    val markRatio: Double = 0.4,
)

object StageTimeline {
    data class Step(val editIndex: Int, val phase: StageRender.Phase, val holdMs: Long)

    /** 1か所あたりの時間。 */
    fun perEdit(editCount: Int, timing: StageTiming = StageTiming()): Long {
        if (editCount <= 0) return 0L
        val fit = timing.totalCapMs / editCount
        return minOf(timing.perEditMs, fit).coerceAtLeast(timing.minEditMs)
    }

    /** こまの並び。各こまを出してから [Step.holdMs] 待つ。最後のこまの後は確認画面へ。 */
    fun steps(editCount: Int, timing: StageTiming = StageTiming()): List<Step> {
        val d = perEdit(editCount, timing)
        val mark = (d * timing.markRatio).toLong().coerceAtLeast(1L)
        val insert = (d - mark).coerceAtLeast(1L)
        val out = ArrayList<Step>(editCount * 2)
        for (i in 0 until editCount) {
            out += Step(i, StageRender.Phase.MARK, mark)
            out += Step(i, StageRender.Phase.INSERT, insert)
        }
        return out
    }

    fun totalMs(editCount: Int, timing: StageTiming = StageTiming()): Long =
        steps(editCount, timing).sumOf { it.holdMs }
}

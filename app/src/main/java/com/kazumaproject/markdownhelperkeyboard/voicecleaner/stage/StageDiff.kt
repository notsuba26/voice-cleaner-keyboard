package com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage

import com.github.difflib.DiffUtils
import com.github.difflib.patch.DeltaType

/**
 * 整える前と後の文の「変わった箇所」1つ分。位置はすべて String の添字（UTF-16）。
 * [beforeStart]〜[beforeEnd] の [removed] が、[afterStart]〜[afterEnd] の [inserted] に変わった。
 */
data class StageEdit(
    val beforeStart: Int,
    val beforeEnd: Int,
    val afterStart: Int,
    val afterEnd: Int,
    val removed: String,
    val inserted: String,
) {
    enum class Kind { DELETE, INSERT, REPLACE }

    val kind: Kind
        get() = when {
            inserted.isEmpty() -> Kind.DELETE
            removed.isEmpty() -> Kind.INSERT
            else -> Kind.REPLACE
        }
}

/**
 * 整形ステージで「1か所ずつ順に書き換える」ための差分抽出。
 * java-diff-utils（Myers 法、Apache-2.0）で1文字（コードポイント）単位に比べ、
 * 近すぎる箇所はまとめて、見て分かる粒度の箇所の並びにする。
 * 共通の前後を削るだけの [com.kazumaproject.markdownhelperkeyboard.voicecleaner.LearnDiff] より細かく拾う。
 *
 * Android に依存しないので JVM 単体テストでそのまま確かめられる。
 */
object StageDiff {
    /** 間に挟まる変わらない部分がこの文字数以下なら、前後の箇所を1つにまとめる。 */
    const val DEFAULT_MERGE_GAP = 1

    /** 箇所がこの数を超えたら、間の短いところから順にまとめて、この数に収める（演出が長くならないように）。 */
    const val DEFAULT_MAX_EDITS = 12

    fun compute(
        before: String,
        after: String,
        mergeGap: Int = DEFAULT_MERGE_GAP,
        maxEdits: Int = DEFAULT_MAX_EDITS,
    ): List<StageEdit> {
        if (before == after) return emptyList()
        val a = codePointTokens(before)
        val b = codePointTokens(after)
        val aStarts = tokenStarts(a)
        val bStarts = tokenStarts(b)
        val patch = DiffUtils.diff(a, b)
        var edits = patch.deltas
            .filter { it.type != DeltaType.EQUAL }
            .sortedBy { it.source.position }
            .map { d ->
                val bs = aStarts[d.source.position]
                val be = aStarts[d.source.position + d.source.size()]
                val as_ = bStarts[d.target.position]
                val ae = bStarts[d.target.position + d.target.size()]
                StageEdit(bs, be, as_, ae, before.substring(bs, be), after.substring(as_, ae))
            }
        edits = mergeClose(before, after, edits, mergeGap)
        while (edits.size > maxEdits.coerceAtLeast(1)) {
            edits = mergeSmallestGap(before, after, edits)
        }
        return edits
    }

    /** 箇所の並びを [before] に当てはめると [after] になることを確かめる（テストと安全確認用）。 */
    fun apply(before: String, edits: List<StageEdit>, skip: Set<Int> = emptySet()): String {
        val sb = StringBuilder()
        var pos = 0
        edits.forEachIndexed { i, e ->
            sb.append(before, pos, e.beforeStart)
            sb.append(if (i in skip) e.removed else e.inserted)
            pos = e.beforeEnd
        }
        sb.append(before, pos, before.length)
        return sb.toString()
    }

    private fun codePointTokens(s: String): List<String> {
        val out = ArrayList<String>(s.length)
        var i = 0
        while (i < s.length) {
            val n = Character.charCount(s.codePointAt(i))
            out += s.substring(i, i + n)
            i += n
        }
        return out
    }

    /** トークン i の開始添字。末尾に全体の長さを1つ足してある。 */
    private fun tokenStarts(tokens: List<String>): IntArray {
        val starts = IntArray(tokens.size + 1)
        var p = 0
        tokens.forEachIndexed { i, t ->
            starts[i] = p
            p += t.length
        }
        starts[tokens.size] = p
        return starts
    }

    private fun join(before: String, after: String, x: StageEdit, y: StageEdit): StageEdit =
        StageEdit(
            beforeStart = x.beforeStart,
            beforeEnd = y.beforeEnd,
            afterStart = x.afterStart,
            afterEnd = y.afterEnd,
            removed = before.substring(x.beforeStart, y.beforeEnd),
            inserted = after.substring(x.afterStart, y.afterEnd),
        )

    private fun mergeClose(before: String, after: String, edits: List<StageEdit>, gap: Int): List<StageEdit> {
        if (edits.isEmpty()) return edits
        val out = ArrayList<StageEdit>()
        var cur = edits[0]
        for (k in 1 until edits.size) {
            val next = edits[k]
            if (next.beforeStart - cur.beforeEnd <= gap) {
                cur = join(before, after, cur, next)
            } else {
                out += cur
                cur = next
            }
        }
        out += cur
        return out
    }

    private fun mergeSmallestGap(before: String, after: String, edits: List<StageEdit>): List<StageEdit> {
        var best = 0
        var bestGap = Int.MAX_VALUE
        for (k in 0 until edits.size - 1) {
            val g = edits[k + 1].beforeStart - edits[k].beforeEnd
            if (g < bestGap) {
                bestGap = g
                best = k
            }
        }
        val out = edits.toMutableList()
        out[best] = join(before, after, edits[best], edits[best + 1])
        out.removeAt(best + 1)
        return out
    }
}

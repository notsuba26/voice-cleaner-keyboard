package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/**
 * 辞書登録する 1 ペア（置換元・置換先）。
 */
data class LearnPair(val from: String, val to: String)

/**
 * 変換後テキスト（after）とユーザー修正後テキスト（edited）から、
 * 辞書登録すべき (from, to) ペアを取り出す純粋ロジック。
 *
 * 共通接頭辞・共通接尾辞を削って差分だけを残す。
 * - 1〜40文字（from も to も）
 * - from != to
 * - 空文字・空白のみは除外
 *
 * after が空のとき、または after を編集していない（after == edited）ときは
 * 元文 before と edited の差分へフォールバックする。
 * Android 依存を持たないため JVM 単体テストでそのまま検証できる。
 */
object LearnDiff {
    const val MAX_CHARS = 40

    fun extract(after: String?, edited: String?, before: String? = null): LearnPair? {
        if (edited.isNullOrBlank()) return null
        val base = after?.takeIf { it.isNotBlank() }
        if (base != null) {
            val pair = diffPair(base, edited)
            if (pair != null) return pair
            // 変換後をそのまま使っている場合でも、元文との差分を辞書にできる
            if (!before.isNullOrBlank()) {
                return diffPair(before, edited)
            }
            return null
        }
        if (!before.isNullOrBlank()) {
            return diffPair(before, edited)
        }
        return null
    }

    private fun diffPair(a: String, b: String): LearnPair? {
        if (a == b) return null
        var start = 0
        while (start < a.length && start < b.length && a[start] == b[start]) start++
        var endA = a.length
        var endB = b.length
        while (endA > start && endB > start && a[endA - 1] == b[endB - 1]) {
            endA--
            endB--
        }
        // server.js 側と同じく、trim してから空・同値・40字上限を判定する
        val from = a.substring(start, endA).trim()
        val to = b.substring(start, endB).trim()
        if (from.isEmpty() || to.isEmpty()) return null
        if (from == to) return null
        if (from.length > MAX_CHARS || to.length > MAX_CHARS) return null
        return LearnPair(from, to)
    }
}

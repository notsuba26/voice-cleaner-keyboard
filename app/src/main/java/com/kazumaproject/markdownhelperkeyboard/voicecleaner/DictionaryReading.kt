package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/**
 * Voice Cleaner の辞書の `from`（音声認識の誤変換の表記）から、Sumire のユーザー辞書の読み（ひらがな）を作る。
 * 純粋な関数だけで、Android には依存しない。
 */
object DictionaryReading {

    /**
     * 読みを作る。作れなければ null（その語は取り込まずに飛ばす）。
     *
     * - ひらがな・カタカナ・長音だけ → ひらがなに変換
     * - 漢字が入っている（ほかは仮名・長音だけ）→ [estimate] で推定し、ひらがな・長音だけの結果のときだけ採用
     * - 英字・数字・記号・空白などが入る → 読みを決められないので null
     */
    suspend fun make(from: String, estimate: suspend (String) -> String?): String? {
        val surface = from.trim()
        if (surface.isEmpty()) return null
        var hasKanji = false
        for (ch in surface) {
            when {
                isKana(ch) -> Unit
                isKanji(ch) -> hasKanji = true
                else -> return null
            }
        }
        if (!hasKanji) return toHiragana(surface).takeIf { it.isNotEmpty() && isHiraganaOnly(it) }
        val estimated = estimate(surface)?.trim() ?: return null
        return estimated.takeIf { it.isNotEmpty() && isHiraganaOnly(it) }
    }

    fun toHiragana(text: String): String = buildString(text.length) {
        for (ch in text) {
            append(if (ch in KATAKANA_START..KATAKANA_END) (ch.code - KATAKANA_TO_HIRAGANA_OFFSET).toChar() else ch)
        }
    }

    /** ひらがな（と長音）だけか。 */
    fun isHiraganaOnly(text: String): Boolean =
        text.isNotEmpty() && text.all { it in HIRAGANA_START..HIRAGANA_END || it == CHOUON }

    private fun isKana(ch: Char): Boolean =
        ch in HIRAGANA_START..HIRAGANA_END ||
            ch in KATAKANA_START..KATAKANA_END ||
            ch == CHOUON

    private fun isKanji(ch: Char): Boolean =
        ch in '一'..'鿿' || ch in '㐀'..'䶿' || ch == '々' || ch == '〆'

    private const val CHOUON = 'ー'
    private const val HIRAGANA_START = 'ぁ'
    private const val HIRAGANA_END = 'ゖ'
    private const val KATAKANA_START = 'ァ'
    private const val KATAKANA_END = 'ヶ'
    private const val KATAKANA_TO_HIRAGANA_OFFSET = 0x60
}

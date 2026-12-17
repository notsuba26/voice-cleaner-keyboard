package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/**
 * 送信前ガードと結果採用の判定。Android 非依存の純粋ロジックとして切り出し、
 * JVM 単体テストで検証できるようにしてある。
 *
 * 原則:
 * - 空（null・空白のみ）の文は送らない
 * - 長すぎる文は送らない
 * - 変換結果が使えない（失敗・空）ときは原文を絶対に書き換えない
 */
object Guard {
    const val MAX_CHARS = 5000

    enum class Decision { SEND, EMPTY, TOO_LONG }

    fun check(text: String?): Decision {
        if (text == null || text.isBlank()) return Decision.EMPTY
        if (text.length > MAX_CHARS) return Decision.TOO_LONG
        return Decision.SEND
    }

    /**
     * サーバー応答から採用する文を選ぶ。
     * AI段（aiPolished）があればそれを、無ければ機械段（cleaned）を使う
     * （Web版の表示と同じ規則）。どちらも使えなければ null を返し、
     * 呼び出し側は原文をそのまま維持する。
     */
    fun pickResult(aiPolished: String?, cleaned: String?): String? {
        val polished = aiPolished?.takeIf { it.isNotBlank() }
        if (polished != null) return polished
        return cleaned?.takeIf { it.isNotBlank() }
    }

    // android.text.InputType と同じビット定義（JVM 単体テストのため定数で持つ）
    const val INPUT_TYPE_MASK_CLASS = 0x0000000f
    const val INPUT_TYPE_MASK_VARIATION = 0x00000ff0
    const val INPUT_TYPE_CLASS_TEXT = 0x00000001
    const val INPUT_TYPE_CLASS_NUMBER = 0x00000002
    const val TEXT_VARIATION_PASSWORD = 0x00000080
    const val TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090
    const val TEXT_VARIATION_WEB_PASSWORD = 0x000000e0
    const val NUMBER_VARIATION_PASSWORD = 0x00000010

    /**
     * パスワード欄かどうかを判定する。
     * TYPE_TEXT_VARIATION_URI 等と衝突しないよう、クラスとバリエーションの両方を見る。
     */
    fun isPasswordInputType(inputType: Int): Boolean {
        val inputClass = inputType and INPUT_TYPE_MASK_CLASS
        val variation = inputType and INPUT_TYPE_MASK_VARIATION
        return when (inputClass) {
            INPUT_TYPE_CLASS_TEXT -> variation == TEXT_VARIATION_PASSWORD ||
                variation == TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == TEXT_VARIATION_WEB_PASSWORD
            INPUT_TYPE_CLASS_NUMBER -> variation == NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}

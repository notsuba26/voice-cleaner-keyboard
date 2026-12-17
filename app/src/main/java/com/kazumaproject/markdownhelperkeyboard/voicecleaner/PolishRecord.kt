package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/**
 * 入力欄の世代。同じ入力欄（接続・アプリ・フィールド）かどうかを比べるための値。
 * 入力欄が切り替わると別の値になる。
 */
data class EditorKey(
    val connectionToken: Any?,
    val packageName: String?,
    val fieldId: Int,
)

/**
 * 直前に「整える」で書き換えた1回分の記録。
 * 「整える前」「整えた後」「入力欄の世代」を1つの値にまとめて持つ。
 * 「整える前に戻す」と「直して辞書へ」はこの値だけを見る。
 */
data class PolishRecord(
    val before: String,
    val after: String,
    val editor: EditorKey?,
)

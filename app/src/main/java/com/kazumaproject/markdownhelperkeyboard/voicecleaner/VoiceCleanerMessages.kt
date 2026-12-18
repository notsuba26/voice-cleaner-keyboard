package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/** ボタンを押した直後に帯（トースト）へ出す一言。 */
object VoiceCleanerMessages {
    const val POLISHED = "整えました"
    const val NO_CHANGE = "整える必要はありませんでした"
    const val UNDONE = "整える前に戻しました"

    const val PASSWORD_FIELD = "パスワード欄では使えません"
    const val DIRECT_COMMIT_FIELD = "この入力欄では使えません"
    const val FINISH_COMPOSING = "入力中の文字を確定してから押してください"
    const val EMPTY_TEXT = "整える文がありません"
    const val TOO_LONG = "文が長すぎて整えられません（${Guard.MAX_CHARS}字まで）"
    const val UNREADABLE = "入力欄の文を読めませんでした"
    const val EDITOR_CHANGED = "入力欄が変わったので、書き換えませんでした"

    const val NOTHING_TO_UNDO = "直前の操作が「整える」ではないので、戻せません"
    const val HISTORY_OFF = "取り消し履歴がオフのため、戻せません"
    const val UNDO_FAILED = "戻せませんでした（カーソルや文が変わっています）"
    const val NOTHING_TO_CORRECT = "先に「整える」を使ってください（直す文がありません）"

    // 整形ステージの上に出す一言
    const val STAGE_WAITING = "整えています…"
    const val STAGE_PROVISIONAL = "仮の結果です（確定を待っています）"
    const val STAGE_ANIMATING = "タップで飛ばせます"
    const val STAGE_REVIEW = "変わった箇所をタップすると、その箇所だけ元に戻せます"
    const val STAGE_COMMITTED = "入れました"
    const val STAGE_KEPT = "元の文のまま残しました"

    fun polishFailed(reason: String): String = "整えに失敗しました：${reason.take(60)}"
}

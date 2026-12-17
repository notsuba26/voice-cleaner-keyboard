package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/** 入力欄に送ってはいけない種類。 */
enum class SensitiveField(val message: String) {
    PASSWORD(VoiceCleanerMessages.PASSWORD_FIELD),
    DIRECT_COMMIT(VoiceCleanerMessages.DIRECT_COMMIT_FIELD),
}

/**
 * [VoiceCleanerController] が IME 本体（IMEService）に頼む操作。
 * IMEService の状態は private なので、この窓口越しにだけ触る。テストでは偽物に差し替える。
 * すべてメインスレッドから呼ぶ。
 */
interface VoiceCleanerHost {
    /** パスワード欄など、文を外へ送ってはいけない入力欄なら理由を返す。 */
    fun sensitiveField(): SensitiveField?

    /** 入力中（preedit / 変換中）の文字があるか。 */
    fun hasActivePreedit(): Boolean

    fun editorKey(): EditorKey?

    /**
     * 整える対象の文を返す。選択があれば選択文、なければ入力欄全体を選択してその文。
     * 読めなければ null。
     */
    suspend fun readSourceText(): String?

    /**
     * 「整える」の終わりに呼ぶ。[readSourceText] が全体選択をかけていた場合だけ、その選択を扱う。
     * [restore] が true なら、選択がまだ [source] のままのとき解いて元のカーソル位置へ戻す
     * （元の位置が分からなければ末尾）。false なら解除せず、全体選択をかけた記録だけ忘れる。
     * 元から選択があった場合は何もしない。
     */
    fun releaseSelection(restore: Boolean, source: String)

    /**
     * 選択中の [original] を [replacement] に置き換える。
     * 世代・元文一致・preedit 空を確かめてから書き、取り消し履歴に1手積む。
     * 書いたかどうかを [onFinished] で返す（書かなかったときは false）。
     */
    fun replaceSelection(original: String, replacement: String, onFinished: (applied: Boolean) -> Unit)

    /** 取り消し履歴の先頭が「置換」ならその (前, 後)。そうでなければ null。 */
    fun topReplacementInHistory(): Pair<String, String>?

    fun isEditHistoryEnabled(): Boolean

    /** 取り消し履歴の先頭を1手戻す。戻せたら true。 */
    fun undoTopHistoryEntry(): Boolean

    /** 通信待ちの間、候補帯の進行表示を出す／消す。 */
    fun setBusy(busy: Boolean)

    fun showMessage(message: String)

    fun openCorrection(before: String, after: String)
}

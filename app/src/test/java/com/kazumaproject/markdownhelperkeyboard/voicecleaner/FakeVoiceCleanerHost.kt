package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/**
 * テスト用の入力欄。入力欄の文を1つの文字列で持ち、取り消し履歴は
 * 「置換（前, 後）」か「それ以外の操作（null）」の並びで持つ（IMEService の履歴の先頭の見え方と同じ）。
 */
class FakeVoiceCleanerHost : VoiceCleanerHost {
    var sensitive: SensitiveField? = null
    var preedit = false
    var key: EditorKey? = EditorKey("conn-1", "com.example.app", 1)
    var historyEnabled = true

    /** 入力欄の全文。選択は常に全文。 */
    var text = ""

    /** 取り消し履歴。末尾が先頭（直近）。null は置換以外の操作。 */
    val history = ArrayDeque<Pair<String, String>?>()

    val messages = mutableListOf<String>()
    val busyLog = mutableListOf<Boolean>()
    var openedCorrection: Pair<String, String>? = null
    var readCount = 0
    var replaceCount = 0

    override fun sensitiveField(): SensitiveField? = sensitive

    override fun hasActivePreedit(): Boolean = preedit

    override fun editorKey(): EditorKey? = key

    override suspend fun readSourceText(): String? {
        readCount++
        return text
    }

    /** releaseSelection の呼ばれ方（restore, source）。 */
    val releases = mutableListOf<Pair<Boolean, String>>()

    override fun releaseSelection(restore: Boolean, source: String) {
        releases += restore to source
    }

    override fun replaceSelection(
        original: String,
        replacement: String,
        onFinished: (applied: Boolean) -> Unit,
    ) {
        replaceCount++
        if (text != original) {
            onFinished(false)
            return
        }
        text = replacement
        history.addLast(original to replacement)
        onFinished(true)
    }

    override fun topReplacementInHistory(): Pair<String, String>? = history.lastOrNull()

    override fun isEditHistoryEnabled(): Boolean = historyEnabled

    override fun undoTopHistoryEntry(): Boolean {
        val top = history.lastOrNull() ?: return false
        if (text != top.second) return false
        text = top.first
        history.removeLast()
        return true
    }

    override fun setBusy(busy: Boolean) {
        busyLog += busy
    }

    override fun showMessage(message: String) {
        messages += message
    }

    override fun openCorrection(before: String, after: String) {
        openedCorrection = before to after
    }

    /** ユーザーが別の操作（削除など）をした。履歴の先頭が置換ではなくなる。 */
    fun userDeletes(newText: String) {
        text = newText
        history.addLast(null)
    }
}

package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ツールバーの3ボタン（整える／整える前に戻す／直して辞書へ）の処理本体。
 * IMEService には呼び出しの口だけを置き、判断はここに集める。
 *
 * [scope] はメインスレッドで動くこと。通信だけ [ioDispatcher] で行う。
 */
class VoiceCleanerController(
    private val host: VoiceCleanerHost,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val convert: (String, ConvertClient.CancelToken) -> ConvertClient.Result =
        { text, token -> ConvertClient.convert(text, token) },
) {
    /** 直前の「整える」の記録。成功して書き込んだときだけ入り、戻したら消える。 */
    var lastPolish: PolishRecord? = null
        private set

    /** 「整える」の要求の世代。新しい要求が始まると古い結果は捨てる。 */
    private val generation = AtomicLong(0L)
    private var activeJob: Job? = null
    private var activeToken: ConvertClient.CancelToken? = null

    fun polish() {
        if (rejectSensitiveField()) return
        if (host.hasActivePreedit()) {
            host.showMessage(VoiceCleanerMessages.FINISH_COMPOSING)
            return
        }
        supersedeActive()
        val gen = generation.incrementAndGet()
        val token = ConvertClient.CancelToken()
        activeToken = token
        activeJob = scope.launch {
            val source = host.readSourceText()
            if (generation.get() != gen) return@launch
            if (source == null) {
                host.showMessage(VoiceCleanerMessages.UNREADABLE)
                return@launch
            }
            when (Guard.check(source)) {
                Guard.Decision.EMPTY -> {
                    host.releaseSelection(restore = true, source = source)
                    host.showMessage(VoiceCleanerMessages.EMPTY_TEXT)
                    return@launch
                }
                Guard.Decision.TOO_LONG -> {
                    host.releaseSelection(restore = true, source = source)
                    host.showMessage(VoiceCleanerMessages.TOO_LONG)
                    return@launch
                }
                Guard.Decision.SEND -> Unit
            }
            host.setBusy(true)
            val result = try {
                withContext(ioDispatcher) { convert(source, token) }
            } finally {
                host.setBusy(false)
            }
            if (generation.get() != gen) return@launch
            when (result) {
                ConvertClient.Result.Cancelled -> Unit
                is ConvertClient.Result.Fail -> {
                    host.releaseSelection(restore = true, source = source)
                    host.showMessage(VoiceCleanerMessages.polishFailed(result.reason))
                }
                is ConvertClient.Result.Ok -> applyResult(source, result.text)
            }
        }
    }

    private fun applyResult(source: String, polished: String) {
        // 待っている間に別の入力欄（パスワード欄など）へ移っていたら書かない
        if (rejectSensitiveField()) return
        if (polished == source) {
            host.releaseSelection(restore = true, source = source)
            host.showMessage(VoiceCleanerMessages.NO_CHANGE)
            return
        }
        host.replaceSelection(source, polished) { applied ->
            host.releaseSelection(restore = !applied, source = source)
            if (applied) {
                lastPolish = PolishRecord(before = source, after = polished, editor = host.editorKey())
                host.showMessage(VoiceCleanerMessages.POLISHED)
            } else {
                host.showMessage(VoiceCleanerMessages.EDITOR_CHANGED)
            }
        }
    }

    /**
     * 整形ステージ（[com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage.StageController]）が
     * 入力欄へ書き込んだ1回分を、ツールバーの「整える前に戻す」「直して辞書へ」からも扱えるように受け取る。
     */
    fun adoptPolish(record: PolishRecord) {
        lastPolish = record
    }

    fun undoPolish() {
        if (rejectSensitiveField()) return
        val decision = decideUndo(
            record = lastPolish,
            currentEditor = host.editorKey(),
            topReplacement = host.topReplacementInHistory(),
            historyEnabled = host.isEditHistoryEnabled(),
        )
        val message = when (decision) {
            UndoDecision.NOT_LAST -> VoiceCleanerMessages.NOTHING_TO_UNDO
            UndoDecision.HISTORY_OFF -> VoiceCleanerMessages.HISTORY_OFF
            UndoDecision.PROCEED ->
                if (host.undoTopHistoryEntry()) {
                    lastPolish = null
                    VoiceCleanerMessages.UNDONE
                } else {
                    VoiceCleanerMessages.UNDO_FAILED
                }
        }
        host.showMessage(message)
    }

    fun correct() {
        if (rejectSensitiveField()) return
        val record = lastPolish
        if (record == null) {
            host.showMessage(VoiceCleanerMessages.NOTHING_TO_CORRECT)
            return
        }
        host.openCorrection(record.before, record.after)
    }

    /**
     * 入力欄が変わった・IME が閉じたときなど、進行中の要求を捨てる。
     * 全体選択を自分でかけていた場合も、解除はせず印だけ忘れる（別の入力欄かもしれないため）。
     */
    fun cancelActive() {
        supersedeActive()
        host.releaseSelection(restore = false, source = "")
    }

    /** 新しい要求が始まるとき、前の要求の結果だけ捨てる（全体選択の復元情報は引き継ぐ）。 */
    private fun supersedeActive() {
        generation.incrementAndGet()
        activeToken?.cancel()
        activeToken = null
        activeJob?.cancel()
        activeJob = null
    }

    private fun rejectSensitiveField(): Boolean {
        val sensitive = host.sensitiveField() ?: return false
        cancelActive()
        host.showMessage(sensitive.message)
        return true
    }

    enum class UndoDecision { PROCEED, NOT_LAST, HISTORY_OFF }

    companion object {
        /**
         * 「整える前に戻す」を実行してよいか。
         * 取り消し履歴の先頭が、直前の「整える」が積んだ置換（前・後が一致）で、
         * 同じ入力欄のときだけ PROCEED。履歴を1手戻すだけなので、戻るのは直前の整え1回分。
         */
        fun decideUndo(
            record: PolishRecord?,
            currentEditor: EditorKey?,
            topReplacement: Pair<String, String>?,
            historyEnabled: Boolean,
        ): UndoDecision {
            if (record == null) return UndoDecision.NOT_LAST
            if (!historyEnabled) return UndoDecision.HISTORY_OFF
            if (record.editor != currentEditor) return UndoDecision.NOT_LAST
            if (topReplacement != record.before to record.after) return UndoDecision.NOT_LAST
            return UndoDecision.PROCEED
        }
    }
}

package com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage

import com.kazumaproject.markdownhelperkeyboard.voicecleaner.ConvertClient
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.Guard
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.PolishRecord
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.VoiceCleanerController
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.VoiceCleanerHost
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.VoiceCleanerMessages
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ステージの段階。 */
enum class StagePhase {
    /** 通信待ち。元の文を出し、「中止」だけ置く。 */
    WAITING,

    /** 小出しの仮の結果が届いている。 */
    STREAMING,

    /** 確定が届き、1か所ずつ書き換えて見せている（タップで飛ばす）。 */
    ANIMATING,

    /** 書き換え後の確認。「これで入れる」「やめる」、箇所のタップで「この箇所だけ戻す」。 */
    REVIEW,

    /** 入力欄へ入れた後。「整える前に戻す」「直して辞書へ」「キーボードへ戻る」。 */
    COMMITTED,
}

/** キーボードの中だけで数える回数（文の中身は持たない・送らない）。 */
data class StageCounts(val polished: Long, val rejected: Long, val handFixed: Long)

enum class StageCounter {
    /** 入力欄へ入れた回数。 */
    POLISHED,

    /** 結果を見て「やめる」、または入れた後に「整える前に戻す」を押した回数。 */
    REJECTED,

    /** 箇所を手で戻した、または「直して辞書へ」を開いた回数。 */
    HAND_FIXED,
}

interface StageCounterStore {
    fun increment(counter: StageCounter)
    fun counts(): StageCounts
}

interface StageSettings {
    /** 演出の ON/OFF。OFF は即反映モード（確定が届いたらすぐ入力欄へ入れ、入れた後の画面を出す）。 */
    var animationOn: Boolean

    /** 入れた後の画面から、何もしなければキーボードへ戻るまでの時間。0 ならすぐ戻る。負なら自動では戻らない。 */
    val autoReturnMs: Long

    /** サーバーの小出しの方式（"input" か "ai"）。 */
    val streamMode: String
}

/** ステージに出す1画面分。 */
data class StageScreen(
    val phase: StagePhase,
    val spans: List<StageSpan>,
    val animationOn: Boolean,
    val note: String?,
    val counts: StageCounts,
)

/** ステージ画面そのもの（IMEService 側の View）。メインスレッドから呼ぶ。 */
interface StageUi {
    fun show(screen: StageScreen)
    fun hide()
}

/**
 * 整形ステージの進行役。「整える」を押した間だけキーボード領域をステージに切り替え、
 * サーバーの小出し（仮表示）→ 確定 → 差分を1か所ずつ書き換える演出 → 確認 → 入力欄へ1回だけ確定、を回す。
 *
 * - 入力欄へ書くのは [commit] の1回だけ（1文字ずつの書き換えはしない）。
 * - パスワード欄などでは読まない・送らない・書かない（送る前と書く前の2回確かめる）。
 * - 入れた1回分は [base] に渡し、ツールバーの「整える前に戻す」「直して辞書へ」でも扱えるようにする。
 *
 * [scope] はメインスレッドで動くこと。通信だけ [ioDispatcher] で行う。
 */
class StageController(
    private val host: VoiceCleanerHost,
    private val ui: StageUi,
    private val settings: StageSettings,
    private val counters: StageCounterStore,
    private val base: VoiceCleanerController,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val stream: (String, String, ConvertClient.CancelToken, (StreamEvent) -> Unit) -> ConvertClient.StreamOutcome =
        { text, mode, token, onEvent -> ConvertClient.convertStream(text, mode, token, onEvent) },
    private val convert: (String, ConvertClient.CancelToken) -> ConvertClient.Result =
        { text, token -> ConvertClient.convert(text, token) },
    private val timing: StageTiming = StageTiming(),
) {
    var phase: StagePhase? = null
        private set

    val isOpen: Boolean get() = phase != null

    private val generation = AtomicLong(0L)
    private var job: Job? = null
    private var animJob: Job? = null
    private var autoReturnJob: Job? = null
    private var token: ConvertClient.CancelToken? = null

    private var source: String = ""
    private var finalText: String = ""
    private var edits: List<StageEdit> = emptyList()
    private val reverted = linkedSetOf<Int>()
    private var committing = false

    /** 「整える」。 */
    fun start() {
        if (rejectSensitiveField()) return
        if (host.hasActivePreedit()) {
            host.showMessage(VoiceCleanerMessages.FINISH_COMPOSING)
            return
        }
        supersede()
        if (isOpen) close()
        val gen = generation.incrementAndGet()
        val tok = ConvertClient.CancelToken()
        token = tok
        job = scope.launch {
            val text = host.readSourceText()
            if (generation.get() != gen) return@launch
            if (text == null) {
                host.showMessage(VoiceCleanerMessages.UNREADABLE)
                return@launch
            }
            when (Guard.check(text)) {
                Guard.Decision.EMPTY -> {
                    host.releaseSelection(restore = true, source = text)
                    host.showMessage(VoiceCleanerMessages.EMPTY_TEXT)
                    return@launch
                }
                Guard.Decision.TOO_LONG -> {
                    host.releaseSelection(restore = true, source = text)
                    host.showMessage(VoiceCleanerMessages.TOO_LONG)
                    return@launch
                }
                Guard.Decision.SEND -> Unit
            }
            // 読んでいる間に別の入力欄へ移っていたら送らない
            if (rejectSensitiveField()) return@launch
            source = text
            finalText = ""
            edits = emptyList()
            reverted.clear()
            committing = false
            phase = StagePhase.WAITING
            render(StageRender.source(text), VoiceCleanerMessages.STAGE_WAITING)

            val assembler = StreamAssembler(text)
            val events = Channel<StreamEvent>(Channel.UNLIMITED)
            val net = async(ioDispatcher) {
                try {
                    stream(text, settings.streamMode, tok) { events.trySend(it) }
                } finally {
                    events.close()
                }
            }
            var final: String? = null
            var error: String? = null
            for (ev in events) {
                if (generation.get() != gen) return@launch
                when (ev) {
                    is StreamEvent.Start -> assembler.onStart(ev)
                    is StreamEvent.Chunk -> if (final == null && assembler.onChunk(ev)) {
                        phase = StagePhase.STREAMING
                        render(assembler.spans(), VoiceCleanerMessages.STAGE_PROVISIONAL)
                    }
                    is StreamEvent.Final -> final = ev.text
                    is StreamEvent.Error -> error = ev.message
                    is StreamEvent.Done -> Unit
                }
            }
            val outcome = net.await()
            if (generation.get() != gen) return@launch
            if (final == null) {
                when (outcome) {
                    ConvertClient.StreamOutcome.Cancelled -> return@launch
                    is ConvertClient.StreamOutcome.Unsupported -> {
                        // 小出しの口の無いサーバー：一括で受けて、同じ演出にする
                        when (val r = withContext(ioDispatcher) { convert(text, tok) }) {
                            ConvertClient.Result.Cancelled -> return@launch
                            is ConvertClient.Result.Fail -> error = r.reason
                            is ConvertClient.Result.Ok -> final = r.text
                        }
                        if (generation.get() != gen) return@launch
                    }
                    is ConvertClient.StreamOutcome.Fail -> error = error ?: outcome.reason
                    ConvertClient.StreamOutcome.Finished -> error = error ?: "empty result"
                }
            }
            val result = final
            if (result == null) {
                fail(error ?: "unknown")
                return@launch
            }
            onFinal(result)
        }
    }

    private fun onFinal(result: String) {
        // 待っている間に別の入力欄（パスワード欄など）へ移っていたら書かない
        if (rejectSensitiveField()) return
        finalText = result
        edits = StageDiff.compute(source, result)
        if (result == source || edits.isEmpty()) {
            host.releaseSelection(restore = true, source = source)
            close()
            host.showMessage(VoiceCleanerMessages.NO_CHANGE)
            return
        }
        if (!settings.animationOn) {
            commit()
            return
        }
        phase = StagePhase.ANIMATING
        val gen = generation.get()
        animJob = scope.launch {
            for (step in StageTimeline.steps(edits.size, timing)) {
                if (generation.get() != gen || phase != StagePhase.ANIMATING) return@launch
                render(
                    StageRender.animating(source, edits, applied = step.editIndex, current = step.editIndex, phase = step.phase),
                    VoiceCleanerMessages.STAGE_ANIMATING,
                )
                delay(step.holdMs)
            }
            if (generation.get() == gen && phase == StagePhase.ANIMATING) showReview()
        }
    }

    private fun showReview() {
        phase = StagePhase.REVIEW
        render(StageRender.review(source, edits, reverted), VoiceCleanerMessages.STAGE_REVIEW)
    }

    /** 演出中のタップ：飛ばして確認画面へ。入れた後の画面のタップ：自動で戻るのを止める。 */
    fun onStageTapped() {
        when (phase) {
            StagePhase.ANIMATING -> skip()
            StagePhase.COMMITTED -> {
                autoReturnJob?.cancel()
                autoReturnJob = null
            }
            else -> Unit
        }
    }

    fun skip() {
        if (phase != StagePhase.ANIMATING) return
        animJob?.cancel()
        animJob = null
        showReview()
    }

    /** 確認画面で箇所をタップ：その箇所だけ元に戻す／整えた側へ戻す。演出中なら飛ばす。 */
    fun onEditTapped(index: Int) {
        when (phase) {
            StagePhase.ANIMATING -> skip()
            StagePhase.REVIEW -> {
                if (index !in edits.indices) return
                if (!reverted.remove(index)) reverted += index
                showReview()
            }
            StagePhase.COMMITTED -> onStageTapped()
            else -> Unit
        }
    }

    /** 「これで入れる」。入力欄へ1回だけ書く。 */
    fun commit() {
        if (committing) return
        if (phase != StagePhase.REVIEW && phase != StagePhase.ANIMATING && settings.animationOn) return
        if (rejectSensitiveField()) return
        animJob?.cancel()
        animJob = null
        committing = true
        val before = source
        val after = StageDiff.apply(before, edits, reverted)
        val handFixed = reverted.isNotEmpty()
        if (after == before) {
            host.releaseSelection(restore = true, source = before)
            counters.increment(StageCounter.HAND_FIXED)
            close()
            host.showMessage(VoiceCleanerMessages.STAGE_KEPT)
            return
        }
        val gen = generation.get()
        host.replaceSelection(before, after) { applied ->
            host.releaseSelection(restore = !applied, source = before)
            if (generation.get() != gen) return@replaceSelection
            if (!applied) {
                close()
                host.showMessage(VoiceCleanerMessages.EDITOR_CHANGED)
                return@replaceSelection
            }
            base.adoptPolish(PolishRecord(before = before, after = after, editor = host.editorKey()))
            counters.increment(StageCounter.POLISHED)
            if (handFixed) counters.increment(StageCounter.HAND_FIXED)
            phase = StagePhase.COMMITTED
            render(StageRender.committed(before, edits, reverted), VoiceCleanerMessages.STAGE_COMMITTED)
            scheduleAutoReturn(gen)
        }
    }

    private fun scheduleAutoReturn(gen: Long) {
        val ms = settings.autoReturnMs
        if (ms < 0) return
        if (ms == 0L) {
            close()
            return
        }
        autoReturnJob = scope.launch {
            delay(ms)
            if (generation.get() == gen && phase == StagePhase.COMMITTED) close()
        }
    }

    /** 「中止」（通信待ち・仮表示の間）と「やめる」（演出・確認の間）。入力欄は何も変えない。 */
    fun cancel() {
        val p = phase ?: return
        if (p == StagePhase.COMMITTED) {
            close()
            return
        }
        if (p == StagePhase.ANIMATING || p == StagePhase.REVIEW) counters.increment(StageCounter.REJECTED)
        val src = source
        supersede()
        host.releaseSelection(restore = true, source = src)
        close()
    }

    /** 入れた後の「整える前に戻す」。 */
    fun undoAfterCommit() {
        if (phase != StagePhase.COMMITTED) return
        counters.increment(StageCounter.REJECTED)
        close()
        base.undoPolish()
    }

    /** 入れた後の「直して辞書へ」。 */
    fun correctAfterCommit() {
        if (phase != StagePhase.COMMITTED) return
        counters.increment(StageCounter.HAND_FIXED)
        close()
        base.correct()
    }

    /** 「キーボードへ戻る」。 */
    fun backToKeyboard() {
        if (phase == StagePhase.COMMITTED) {
            close()
        } else {
            cancel()
        }
    }

    fun setAnimation(on: Boolean) {
        settings.animationOn = on
        when (phase) {
            null -> Unit
            StagePhase.ANIMATING -> if (!on) skip()
            else -> refresh()
        }
    }

    /** 入力欄が変わった・IME が閉じたとき。進行中の要求を捨て、ステージを閉じる。 */
    fun cancelActive() {
        supersede()
        if (isOpen) close()
        host.releaseSelection(restore = false, source = "")
    }

    private var lastSpans: List<StageSpan> = emptyList()
    private var lastNote: String? = null

    private fun render(spans: List<StageSpan>, note: String?) {
        lastSpans = spans
        lastNote = note
        val p = phase ?: return
        ui.show(StageScreen(p, spans, settings.animationOn, note, counters.counts()))
    }

    private fun refresh() = render(lastSpans, lastNote)

    private fun fail(reason: String) {
        host.releaseSelection(restore = true, source = source)
        close()
        host.showMessage(VoiceCleanerMessages.polishFailed(reason))
    }

    private fun close() {
        animJob?.cancel()
        animJob = null
        autoReturnJob?.cancel()
        autoReturnJob = null
        if (phase != null) {
            phase = null
            ui.hide()
        }
    }

    private fun supersede() {
        generation.incrementAndGet()
        token?.cancel()
        token = null
        job?.cancel()
        job = null
        animJob?.cancel()
        animJob = null
    }

    private fun rejectSensitiveField(): Boolean {
        val sensitive = host.sensitiveField() ?: return false
        cancelActive()
        host.showMessage(sensitive.message)
        return true
    }
}

package com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage

import com.kazumaproject.markdownhelperkeyboard.voicecleaner.ConvertClient
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.FakeVoiceCleanerHost
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.SensitiveField
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.VoiceCleanerController
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.VoiceCleanerMessages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StageControllerTest {

    private val source = "えーと今日は晴れですね明日は雨"
    private val polished = "今日は晴れですね。明日は雨。"

    private class FakeUi : StageUi {
        val screens = mutableListOf<StageScreen>()
        var visible = false
        override fun show(screen: StageScreen) {
            screens += screen
            visible = true
        }

        override fun hide() {
            visible = false
        }

        val phases get() = screens.map { it.phase }.distinct()
        val last get() = screens.last()
    }

    private class FakeSettings(
        override var animationOn: Boolean = true,
        override val autoReturnMs: Long = 4_000L,
        override val streamMode: String = "input",
    ) : StageSettings

    private class FakeCounters : StageCounterStore {
        val map = mutableMapOf<StageCounter, Long>()
        override fun increment(counter: StageCounter) {
            map[counter] = (map[counter] ?: 0L) + 1L
        }

        override fun counts() = StageCounts(map[StageCounter.POLISHED] ?: 0, map[StageCounter.REJECTED] ?: 0, map[StageCounter.HAND_FIXED] ?: 0)
    }

    private class Rig(
        val host: FakeVoiceCleanerHost,
        val ui: FakeUi,
        val settings: FakeSettings,
        val counters: FakeCounters,
        val base: VoiceCleanerController,
        val stage: StageController,
        val sent: MutableList<Pair<String, String>>,
        val batchSent: MutableList<String>,
        val tokens: MutableList<ConvertClient.CancelToken>,
    )

    private fun TestScope.rig(
        animationOn: Boolean = true,
        autoReturnMs: Long = 4_000L,
        gate: CompletableDeferred<Unit>? = null,
        batch: ConvertClient.Result = ConvertClient.Result.Ok(polished),
        streamEvents: (String) -> List<StreamEvent> = { text ->
            listOf(
                StreamEvent.Start("input", text.length, listOf(0 until text.length)),
                StreamEvent.Chunk(0, "machine", 0 until text.length, null, "今日は晴れですね明日は雨"),
                StreamEvent.Final(polished, "gemini"),
                StreamEvent.Done(10),
            )
        },
        outcome: ConvertClient.StreamOutcome = ConvertClient.StreamOutcome.Finished,
    ): Rig {
        val host = FakeVoiceCleanerHost().apply { text = source }
        val ui = FakeUi()
        val settings = FakeSettings(animationOn, autoReturnMs)
        val counters = FakeCounters()
        val io = UnconfinedTestDispatcher(testScheduler)
        // 通信を止めておく試験だけ、通信を本物の別スレッドで動かす
        val streamIo = if (gate != null) Dispatchers.IO else io
        val batchSent = mutableListOf<String>()
        val base = VoiceCleanerController(host, this, io, convert = { t, _ -> batchSent += t; batch })
        val sent = mutableListOf<Pair<String, String>>()
        val tokens = java.util.Collections.synchronizedList(mutableListOf<ConvertClient.CancelToken>())
        val stage = StageController(
            host = host, ui = ui, settings = settings, counters = counters, base = base,
            scope = this, ioDispatcher = streamIo,
            stream = { text, mode, token, onEvent ->
                sent += text to mode
                tokens += token
                if (gate != null) runBlocking { gate.await() }
                if (token.isCancelled) {
                    ConvertClient.StreamOutcome.Cancelled
                } else {
                    streamEvents(text).forEach(onEvent)
                    outcome
                }
            },
            convert = { t, _ -> batchSent += t; batch },
        )
        return Rig(host, ui, settings, counters, base, stage, sent, batchSent, tokens)
    }

    @Test
    fun `待ち・仮表示・1か所ずつの演出・確認の順に出し、これで入れるで1回だけ書く`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        assertEquals(listOf(StagePhase.WAITING, StagePhase.STREAMING, StagePhase.ANIMATING), r.ui.phases)
        assertEquals(source, StageRender.visibleText(r.ui.screens.first().spans))
        assertEquals("今日は晴れですね明日は雨", StageRender.visibleText(r.ui.screens[1].spans))
        assertEquals(0, r.host.replaceCount)

        advanceTimeBy(StageTimeline.totalMs(3) + 1)
        assertEquals(StagePhase.REVIEW, r.stage.phase)
        // 演出の各こまが出た（3か所×2段）
        assertEquals(6, r.ui.screens.count { it.phase == StagePhase.ANIMATING })
        assertEquals(0, r.host.replaceCount)

        r.stage.commit()
        r.stage.commit() // 2回押しても書くのは1回
        assertEquals(1, r.host.replaceCount)
        assertEquals(polished, r.host.text)
        assertEquals(StagePhase.COMMITTED, r.stage.phase)
        assertEquals(1L, r.counters.map[StageCounter.POLISHED])
        assertEquals(listOf(source to "input"), r.sent)
        assertTrue(r.batchSent.isEmpty())

        // 入れた後の画面は、何もしなければ戻る
        advanceTimeBy(4_001)
        assertNull(r.stage.phase)
        assertFalse(r.ui.visible)
    }

    @Test
    fun `演出中のタップで飛ばして確認画面へ`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        assertEquals(StagePhase.ANIMATING, r.stage.phase)
        r.stage.onStageTapped()
        assertEquals(StagePhase.REVIEW, r.stage.phase)
        assertEquals("えーと$polished", StageRender.visibleText(r.ui.last.spans))
        advanceUntilIdle()
        assertEquals(StagePhase.REVIEW, r.stage.phase)
    }

    @Test
    fun `演出オフは即反映で、確定が届いたらすぐ1回書いて入れた後の画面を出す`() = runTest {
        val r = rig(animationOn = false)
        r.stage.start()
        runCurrent()
        assertEquals(1, r.host.replaceCount)
        assertEquals(polished, r.host.text)
        assertEquals(StagePhase.COMMITTED, r.stage.phase)
        assertTrue(r.ui.screens.none { it.phase == StagePhase.ANIMATING || it.phase == StagePhase.REVIEW })
    }

    @Test
    fun `箇所のタップでその箇所だけ戻して入れられ、手で直した回数に数える`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        r.stage.skip()
        r.stage.onEditTapped(0) // 「えーと」の削除を取りやめ
        r.stage.commit()
        assertEquals("えーと今日は晴れですね。明日は雨。", r.host.text)
        assertEquals(1L, r.counters.map[StageCounter.HAND_FIXED])
        // 入れた1回分はツールバーの「直して辞書へ」からも扱える
        r.base.correct()
        assertEquals(source to "えーと今日は晴れですね。明日は雨。", r.host.openedCorrection)
    }

    @Test
    fun `全部の箇所を戻したら何も書かずに元のまま残す`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        r.stage.skip()
        repeat(3) { r.stage.onEditTapped(it) }
        r.stage.commit()
        assertEquals(0, r.host.replaceCount)
        assertEquals(source, r.host.text)
        assertEquals(VoiceCleanerMessages.STAGE_KEPT, r.host.messages.last())
        assertNull(r.stage.phase)
    }

    @Test
    fun `通信待ちの中止は何も書かず、選択を元に戻し、通信を切る`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val r = rig(gate = gate)
        r.stage.start()
        runCurrent()
        // 通信（別スレッド）が始まるのを本物の時間で待つ
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (r.tokens.isEmpty()) delay(5) } }
        assertEquals(StagePhase.WAITING, r.stage.phase)
        r.stage.cancel()
        assertTrue(r.tokens.single().isCancelled)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(0, r.host.replaceCount)
        assertEquals(source, r.host.text)
        assertEquals(true to source, r.host.releases.last())
        assertNull(r.stage.phase)
        assertTrue(r.counters.map.isEmpty())
    }

    @Test
    fun `結果を見てやめるは書かずに、やめた回数に数える`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        r.stage.skip()
        r.stage.cancel()
        assertEquals(0, r.host.replaceCount)
        assertEquals(1L, r.counters.map[StageCounter.REJECTED])
        assertFalse(r.ui.visible)
    }

    @Test
    fun `小出しの口が無い古いサーバーなら一括で受けて同じ演出にする`() = runTest {
        val r = rig(streamEvents = { emptyList() }, outcome = ConvertClient.StreamOutcome.Unsupported("HTTP 404"))
        r.stage.start()
        runCurrent()
        assertEquals(listOf(source), r.batchSent)
        assertEquals(StagePhase.ANIMATING, r.stage.phase)
    }

    @Test
    fun `失敗したら書かずに閉じて帯に出す`() = runTest {
        val r = rig(streamEvents = { emptyList() }, outcome = ConvertClient.StreamOutcome.Fail("SocketTimeoutException: "))
        r.stage.start()
        runCurrent()
        assertEquals(0, r.host.replaceCount)
        assertNull(r.stage.phase)
        assertTrue(r.host.messages.last().startsWith("整えに失敗しました"))
        assertTrue("失敗時に一括へ送り直さない", r.batchSent.isEmpty())
    }

    @Test
    fun `パスワード欄では読まない・送らない・ステージも出さない`() = runTest {
        val r = rig()
        r.host.sensitive = SensitiveField.PASSWORD
        r.stage.start()
        advanceUntilIdle()
        assertEquals(0, r.host.readCount)
        assertTrue(r.sent.isEmpty())
        assertTrue(r.ui.screens.isEmpty())
        assertEquals(listOf(VoiceCleanerMessages.PASSWORD_FIELD), r.host.messages)
    }

    @Test
    fun `待っている間にパスワード欄へ移ったら書かない`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        r.stage.skip()
        r.host.sensitive = SensitiveField.PASSWORD
        r.stage.commit()
        assertEquals(0, r.host.replaceCount)
        assertEquals(source, r.host.text)
        assertNull(r.stage.phase)
    }

    @Test
    fun `入力欄の文が変わっていたら書かずに知らせる`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        r.stage.skip()
        r.host.text = "別の文"
        r.stage.commit()
        assertEquals("別の文", r.host.text)
        assertEquals(VoiceCleanerMessages.EDITOR_CHANGED, r.host.messages.last())
        assertNull(r.stage.phase)
    }

    @Test
    fun `入れた後の整える前に戻すで元の文に戻り、戻した回数に数える`() = runTest {
        val r = rig(autoReturnMs = -1)
        r.stage.start()
        runCurrent()
        r.stage.skip()
        r.stage.commit()
        advanceTimeBy(60_000)
        assertEquals(StagePhase.COMMITTED, r.stage.phase) // 自動では戻らない設定
        r.stage.undoAfterCommit()
        assertEquals(source, r.host.text)
        assertEquals(VoiceCleanerMessages.UNDONE, r.host.messages.last())
        assertEquals(1L, r.counters.map[StageCounter.REJECTED])
        assertNull(r.stage.phase)
    }

    @Test
    fun `入れた後の画面をタップしたら自動で戻らない`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        r.stage.skip()
        r.stage.commit()
        r.stage.onStageTapped()
        advanceTimeBy(10_000)
        assertEquals(StagePhase.COMMITTED, r.stage.phase)
        r.stage.backToKeyboard()
        assertNull(r.stage.phase)
    }

    @Test
    fun `入れた後の直して辞書へは入れた前後で窓を開く`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        r.stage.skip()
        r.stage.commit()
        r.stage.correctAfterCommit()
        assertEquals(source to polished, r.host.openedCorrection)
        assertEquals(1L, r.counters.map[StageCounter.HAND_FIXED])
    }

    @Test
    fun `整える必要が無ければステージを閉じて知らせる`() = runTest {
        val r = rig(streamEvents = { listOf(StreamEvent.Final(it, null)) })
        r.stage.start()
        runCurrent()
        assertNull(r.stage.phase)
        assertEquals(VoiceCleanerMessages.NO_CHANGE, r.host.messages.last())
        assertEquals(0, r.host.replaceCount)
    }

    @Test
    fun `演出中に入力欄が変わったら閉じて何も書かない`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        r.stage.cancelActive()
        advanceUntilIdle()
        assertNull(r.stage.phase)
        assertEquals(0, r.host.replaceCount)
        assertFalse(r.ui.visible)
    }

    @Test
    fun `演出中に演出をオフにしたら確認画面へ飛ぶ（勝手に書かない）`() = runTest {
        val r = rig()
        r.stage.start()
        runCurrent()
        r.stage.setAnimation(false)
        assertEquals(StagePhase.REVIEW, r.stage.phase)
        assertFalse(r.settings.animationOn)
        assertEquals(0, r.host.replaceCount)
    }

    @Test
    fun `入力中の文字があれば読まずに知らせる`() = runTest {
        val r = rig()
        r.host.preedit = true
        r.stage.start()
        advanceUntilIdle()
        assertEquals(0, r.host.readCount)
        assertEquals(listOf(VoiceCleanerMessages.FINISH_COMPOSING), r.host.messages)
    }
}

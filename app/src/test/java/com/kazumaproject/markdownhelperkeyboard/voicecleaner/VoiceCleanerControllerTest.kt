package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 「整える」「整える前に戻す」「直して辞書へ」の流れ。
 * 「戻す」は IMEService の取り消し履歴（置換1手）をそのまま使うので、履歴の積み方を偽物で再現して確かめる。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCleanerControllerTest {

    private fun TestScope.controller(
        host: FakeVoiceCleanerHost,
        convert: (String, ConvertClient.CancelToken) -> ConvertClient.Result,
    ) = VoiceCleanerController(host, this, UnconfinedTestDispatcher(testScheduler), convert)

    private val before = "えーとあのーこれはてすとです"
    private val after = "これはテストです"

    private fun ok(text: String): (String, ConvertClient.CancelToken) -> ConvertClient.Result =
        { _, _ -> ConvertClient.Result.Ok(text) }

    @Test
    fun `整えると書き換わり、履歴に置換が1手だけ積まれ、帯に一言出る`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))
        c.polish()
        advanceUntilIdle()
        assertEquals(after, host.text)
        assertEquals(listOf<Pair<String, String>?>(before to after), host.history.toList())
        assertEquals(listOf("整えました"), host.messages)
        assertEquals(PolishRecord(before, after, host.key), c.lastPolish)
        assertEquals("通信待ちの表示は出して消す", listOf(true, false), host.busyLog)
    }

    @Test
    fun `整える前に戻すは直前の整えを1手で戻す`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))
        c.polish()
        advanceUntilIdle()
        host.messages.clear()

        c.undoPolish()
        assertEquals(before, host.text)
        assertEquals("履歴は積んだ1手が外れて空", emptyList<Pair<String, String>?>(), host.history.toList())
        assertEquals(listOf("整える前に戻しました"), host.messages)
        assertNull(c.lastPolish)
    }

    @Test
    fun `戻したあとにもう一度押しても何も起きない`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))
        c.polish()
        advanceUntilIdle()
        c.undoPolish()
        host.messages.clear()

        c.undoPolish()
        assertEquals(before, host.text)
        assertEquals(listOf("直前の操作が「整える」ではないので、戻せません"), host.messages)
    }

    @Test
    fun `整えたあとに別の操作をしたら、戻すは何もしないで一言出す`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))
        c.polish()
        advanceUntilIdle()
        host.userDeletes("これはテストで")
        host.messages.clear()

        c.undoPolish()
        assertEquals("これはテストで", host.text)
        assertEquals(2, host.history.size)
        assertEquals(listOf("直前の操作が「整える」ではないので、戻せません"), host.messages)
    }

    @Test
    fun `整える前に押した戻すは何もしないで一言出す`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))
        c.undoPolish()
        assertEquals(before, host.text)
        assertEquals(listOf("直前の操作が「整える」ではないので、戻せません"), host.messages)
    }

    @Test
    fun `別の入力欄に移ったら戻さない`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))
        c.polish()
        advanceUntilIdle()
        host.key = EditorKey("conn-2", "com.example.other", 7)
        host.messages.clear()

        c.undoPolish()
        assertEquals(after, host.text)
        assertEquals(listOf("直前の操作が「整える」ではないので、戻せません"), host.messages)
    }

    @Test
    fun `取り消し履歴がオフなら戻せない理由を出す`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))
        c.polish()
        advanceUntilIdle()
        host.historyEnabled = false
        host.messages.clear()

        c.undoPolish()
        assertEquals(after, host.text)
        assertEquals(listOf("取り消し履歴がオフのため、戻せません"), host.messages)
    }

    @Test
    fun `カーソルや文が変わっていて履歴を戻せなかったら、そう伝える`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))
        c.polish()
        advanceUntilIdle()
        host.text = after + "追記" // 履歴の先頭は置換のまま、文だけ変わった
        host.messages.clear()

        c.undoPolish()
        assertEquals(after + "追記", host.text)
        assertEquals(listOf("戻せませんでした（カーソルや文が変わっています）"), host.messages)
    }

    @Test
    fun `失敗したら原文を変えず、理由つきで一言出す`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host) { _, _ -> ConvertClient.Result.Fail("HTTP 500") }
        c.polish()
        advanceUntilIdle()
        assertEquals(before, host.text)
        assertEquals(0, host.history.size)
        assertEquals(listOf("整えに失敗しました：HTTP 500"), host.messages)
        assertNull(c.lastPolish)
        assertEquals(listOf(true, false), host.busyLog)
    }

    @Test
    fun `結果が原文と同じなら書かない`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = after }
        val c = controller(host, ok(after))
        c.polish()
        advanceUntilIdle()
        assertEquals(0, host.replaceCount)
        assertEquals(listOf("整える必要はありませんでした"), host.messages)
        assertNull(c.lastPolish)
    }

    @Test
    fun `待っている間に入力欄が変わったら書かない`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        // 通信中にユーザーが入力欄を書き換えた
        val c = controller(host) { _, _ ->
            host.text = "ぜんぜん違う文"
            ConvertClient.Result.Ok(after)
        }
        c.polish()
        advanceUntilIdle()
        assertEquals("ぜんぜん違う文", host.text)
        assertEquals(0, host.history.size)
        assertEquals(listOf("入力欄が変わったので、書き換えませんでした"), host.messages)
        assertNull(c.lastPolish)
    }

    @Test
    fun `待っている間に取り消された要求の結果は捨てる`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        lateinit var c: VoiceCleanerController
        c = controller(host) { _, _ ->
            c.cancelActive() // 入力欄の切り替え・次の要求などで世代が進んだ
            ConvertClient.Result.Ok(after)
        }
        c.polish()
        advanceUntilIdle()
        assertEquals(before, host.text)
        assertEquals(0, host.replaceCount)
        assertEquals(emptyList<String>(), host.messages)
    }

    @Test
    fun `空の欄と長すぎる文は送らない`() = runTest {
        val sent = mutableListOf<String>()
        val host = FakeVoiceCleanerHost().apply { text = "  " }
        val c = controller(host) { t, _ -> sent += t; ConvertClient.Result.Ok("x") }
        c.polish()
        advanceUntilIdle()
        host.text = "あ".repeat(Guard.MAX_CHARS + 1)
        c.polish()
        advanceUntilIdle()
        assertEquals(emptyList<String>(), sent)
        assertEquals(
            listOf("整える文がありません", "文が長すぎて整えられません（5000字まで）"),
            host.messages
        )
    }

    @Test
    fun `入力中の文字があるときは確定を促す`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before; preedit = true }
        val c = controller(host, ok(after))
        c.polish()
        advanceUntilIdle()
        assertEquals(0, host.readCount)
        assertEquals(listOf("入力中の文字を確定してから押してください"), host.messages)
    }

    @Test
    fun `直して辞書へは直前の前後の文を窓に渡し、整えが無ければ窓を開かず一言出す`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))

        c.correct()
        assertNull(host.openedCorrection)
        assertEquals(listOf("先に「整える」を使ってください（直す文がありません）"), host.messages)

        c.polish()
        advanceUntilIdle()
        c.correct()
        assertEquals(before to after, host.openedCorrection)
    }

    @Test
    fun `失敗・変化なし・書けなかった・空・長すぎは全体選択を解いて戻す`() = runTest {
        val long = "あ".repeat(Guard.MAX_CHARS + 1)
        val cases = listOf<Pair<String, (String, ConvertClient.CancelToken) -> ConvertClient.Result>>(
            before to { _, _ -> ConvertClient.Result.Fail("HTTP 500") },
            after to ok(after),
            before to { _, _ -> ConvertClient.Result.Ok(after) },
            "  " to ok(after),
            long to ok(after),
        )
        for ((index, case) in cases.withIndex()) {
            val host = FakeVoiceCleanerHost().apply { text = case.first }
            val c = controller(host) { t, token ->
                if (index == 2) host.text = "別の文" // 通信中に書き換えられた
                case.second(t, token)
            }
            c.polish()
            advanceUntilIdle()
            assertEquals("case $index", listOf(true to case.first), host.releases)
        }
    }

    @Test
    fun `書き込めたときは選択を解かず、記録だけ忘れる`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))
        c.polish()
        advanceUntilIdle()
        assertEquals(listOf(false to before), host.releases)
    }

    @Test
    fun `入力欄の切り替えで取り消したときは選択を解かない`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = before }
        val c = controller(host, ok(after))
        c.cancelActive()
        assertEquals(listOf(false to ""), host.releases)
    }
}

package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * パスワード欄では、3つのボタンとも文を読まず・送らず・書かないこと。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCleanerPasswordGateTest {

    private class Rig(
        val host: FakeVoiceCleanerHost,
        val controller: VoiceCleanerController,
        val sent: MutableList<String>,
    )

    private fun kotlinx.coroutines.test.TestScope.rig(): Rig {
        val host = FakeVoiceCleanerHost().apply { text = "えーと、これはパスワードです" }
        val sent = mutableListOf<String>()
        val controller = VoiceCleanerController(
            host = host,
            scope = this,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            convert = { text, _ ->
                sent += text
                ConvertClient.Result.Ok("これはパスワードです")
            },
        )
        return Rig(host, controller, sent)
    }

    private fun assertNothingTouched(rig: Rig, expectedMessage: String) {
        assertTrue("通信に文を渡してはいけない: ${rig.sent}", rig.sent.isEmpty())
        assertEquals("入力欄を読んではいけない", 0, rig.host.readCount)
        assertEquals("入力欄に書いてはいけない", 0, rig.host.replaceCount)
        assertEquals("えーと、これはパスワードです", rig.host.text)
        assertNull("窓を開いてはいけない", rig.host.openedCorrection)
        assertEquals(listOf(expectedMessage), rig.host.messages)
    }

    @Test
    fun `パスワード欄では整えるが何も送らず帯に出す`() = runTest {
        val rig = rig()
        rig.host.sensitive = SensitiveField.PASSWORD
        rig.controller.polish()
        advanceUntilIdle()
        assertNothingTouched(rig, "パスワード欄では使えません")
    }

    @Test
    fun `パスワード欄では整える前に戻すも弾く`() = runTest {
        val rig = rig()
        rig.host.sensitive = SensitiveField.PASSWORD
        rig.controller.undoPolish()
        advanceUntilIdle()
        assertNothingTouched(rig, "パスワード欄では使えません")
    }

    @Test
    fun `パスワード欄では直して辞書へも弾く`() = runTest {
        val rig = rig()
        rig.host.sensitive = SensitiveField.PASSWORD
        rig.controller.correct()
        advanceUntilIdle()
        assertNothingTouched(rig, "パスワード欄では使えません")
    }

    @Test
    fun `直接入力の欄でも整えるは送らない`() = runTest {
        val rig = rig()
        rig.host.sensitive = SensitiveField.DIRECT_COMMIT
        rig.controller.polish()
        advanceUntilIdle()
        assertNothingTouched(rig, "この入力欄では使えません")
    }

    @Test
    fun `普通の欄では送る（弾きすぎていない）`() = runTest {
        val rig = rig()
        rig.controller.polish()
        advanceUntilIdle()
        assertEquals(listOf("えーと、これはパスワードです"), rig.sent)
        assertEquals("これはパスワードです", rig.host.text)
    }

    @Test
    fun `待っている間にパスワード欄へ移ったら結果を書かない`() = runTest {
        val host = FakeVoiceCleanerHost().apply { text = "こんにちは、えーと" }
        val controller = VoiceCleanerController(
            host = host,
            scope = this,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            convert = { _, _ ->
                // 通信中にユーザーが別アプリのパスワード欄へ移った
                host.sensitive = SensitiveField.PASSWORD
                ConvertClient.Result.Ok("こんにちは")
            },
        )
        controller.polish()
        advanceUntilIdle()
        assertEquals("こんにちは、えーと", host.text)
        assertEquals(0, host.replaceCount)
        assertEquals(listOf("パスワード欄では使えません"), host.messages)
    }

    @Test
    fun `IMEService の判定が Sumire の既存のパスワード判定を使っている`() {
        val source = resolve("src/main/java/com/kazumaproject/markdownhelperkeyboard/ime_service/IMEService.kt").readText()
        val start = source.indexOf("private val voiceCleanerHost = object : VoiceCleanerHost")
        assertTrue("voiceCleanerHost が見つからない", start >= 0)
        val end = source.indexOf("override fun hasActivePreedit", start)
        val body = source.substring(start, end)
        assertTrue(body.contains("currentInputType.isPassword()"))
        assertTrue(body.contains("VoiceCleanerGuard.isPasswordInputType("))
        assertTrue(body.contains("ResolvedInputBehavior.DIRECT_COMMIT"))
    }

    private fun resolve(pathFromApp: String): File =
        listOf(File(pathFromApp), File("app/$pathFromApp")).firstOrNull { it.exists() }
            ?: error("見つからない: $pathFromApp（作業フォルダ ${File(".").absolutePath}）")
}

package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import com.kazumaproject.markdownhelperkeyboard.short_cut.ShortcutType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCleanerShortcutMigrationTest {

    private class FakeFlag(var done: Boolean = false) : OnceFlag {
        override fun isDone() = done
        override fun markDone() {
            done = true
        }
    }

    private class FakeToolbar(var items: List<ShortcutType>) {
        var saves = 0
        suspend fun load() = items
        suspend fun save(next: List<ShortcutType>) {
            saves++
            items = next
        }
    }

    private val existing = listOf(ShortcutType.SETTINGS, ShortcutType.EMOJI, ShortcutType.COPY)
    private val buttons = listOf(ShortcutType.VC_POLISH, ShortcutType.VC_UNDO_POLISH, ShortcutType.VC_CORRECT)

    private fun run(flag: OnceFlag, toolbar: FakeToolbar) = runBlocking {
        VoiceCleanerShortcutMigration.runOnce(flag, toolbar::load, toolbar::save)
    }

    @Test
    fun `初回は既存の並びの末尾に3つ足して印を立てる`() {
        val flag = FakeFlag()
        val toolbar = FakeToolbar(existing)
        run(flag, toolbar)
        assertEquals(existing + buttons, toolbar.items)
        assertTrue(flag.done)
    }

    @Test
    fun `2回目以降は足さない（ユーザーが消したら復活させない）`() {
        val flag = FakeFlag()
        val toolbar = FakeToolbar(existing)
        run(flag, toolbar)
        // ユーザーが「整える前に戻す」を外した
        toolbar.items = toolbar.items - ShortcutType.VC_UNDO_POLISH
        val afterUserEdit = toolbar.items
        val savesBefore = toolbar.saves

        run(flag, toolbar)
        run(flag, toolbar)
        assertEquals(afterUserEdit, toolbar.items)
        assertEquals(savesBefore, toolbar.saves)
    }

    @Test
    fun `すでに入っているボタンは重ねず、足りないものだけ足す`() {
        val flag = FakeFlag()
        val toolbar = FakeToolbar(listOf(ShortcutType.VC_CORRECT, ShortcutType.SETTINGS))
        run(flag, toolbar)
        assertEquals(
            listOf(ShortcutType.VC_CORRECT, ShortcutType.SETTINGS, ShortcutType.VC_POLISH, ShortcutType.VC_UNDO_POLISH),
            toolbar.items
        )
    }

    @Test
    fun `並びが空（初期化前）なら何もせず、印も立てない`() {
        val flag = FakeFlag()
        val toolbar = FakeToolbar(emptyList())
        run(flag, toolbar)
        assertEquals(emptyList<ShortcutType>(), toolbar.items)
        assertFalse(flag.done)
    }

    @Test
    fun `保存に失敗したら印を立てず、次の起動でやり直す`() {
        val flag = FakeFlag()
        val toolbar = FakeToolbar(existing)
        val failed = runCatching {
            runBlocking {
                VoiceCleanerShortcutMigration.runOnce(flag, toolbar::load) { throw IllegalStateException("db") }
            }
        }
        assertTrue(failed.isFailure)
        assertFalse(flag.done)
        run(flag, toolbar)
        assertEquals(existing + buttons, toolbar.items)
        assertTrue(flag.done)
    }

    @Test
    fun `ボタンの id と表示名は決めた通り`() {
        assertEquals(
            listOf("vc_polish" to "整える", "vc_undo_polish" to "整える前に戻す", "vc_correct" to "直して辞書へ"),
            buttons.map { it.id to it.description }
        )
        assertEquals(buttons, VoiceCleanerShortcutMigration.BUTTONS)
        // ShortcutType の最後の3つ
        assertEquals(buttons, ShortcutType.entries.takeLast(3))
        // 3つのアイコンは別々
        assertEquals(3, buttons.map { it.iconResId }.distinct().size)
    }
}

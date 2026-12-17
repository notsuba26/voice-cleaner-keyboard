package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardTest {

    @Test
    fun `null は送らない`() {
        assertEquals(Guard.Decision.EMPTY, Guard.check(null))
    }

    @Test
    fun `空文字は送らない`() {
        assertEquals(Guard.Decision.EMPTY, Guard.check(""))
    }

    @Test
    fun `空白だけの文は送らない`() {
        assertEquals(Guard.Decision.EMPTY, Guard.check("  \n\t "))
    }

    @Test
    fun `通常の文は送る`() {
        assertEquals(Guard.Decision.SEND, Guard.check("あのー、えっと、テストです"))
    }

    @Test
    fun `上限ちょうどは送る`() {
        assertEquals(Guard.Decision.SEND, Guard.check("あ".repeat(Guard.MAX_CHARS)))
    }

    @Test
    fun `上限を超えたら送らない`() {
        assertEquals(Guard.Decision.TOO_LONG, Guard.check("あ".repeat(Guard.MAX_CHARS + 1)))
    }

    @Test
    fun `結果は AI段を優先する`() {
        assertEquals("整った文。", Guard.pickResult("整った文。", "機械段の文。"))
    }

    @Test
    fun `AI段が無ければ機械段を使う`() {
        assertEquals("機械段の文。", Guard.pickResult(null, "機械段の文。"))
        assertEquals("機械段の文。", Guard.pickResult("", "機械段の文。"))
        assertEquals("機械段の文。", Guard.pickResult("  ", "機械段の文。"))
    }

    @Test
    fun `結果が両方とも使えなければ null（原文維持）`() {
        assertNull(Guard.pickResult(null, null))
        assertNull(Guard.pickResult("", ""))
        assertNull(Guard.pickResult(null, "   "))
    }

    @Test
    fun `パスワード欄を判定する`() {
        val textPassword = Guard.INPUT_TYPE_CLASS_TEXT or Guard.TEXT_VARIATION_PASSWORD
        val textVisiblePassword = Guard.INPUT_TYPE_CLASS_TEXT or Guard.TEXT_VARIATION_VISIBLE_PASSWORD
        val webPassword = Guard.INPUT_TYPE_CLASS_TEXT or Guard.TEXT_VARIATION_WEB_PASSWORD
        val numberPassword = Guard.INPUT_TYPE_CLASS_NUMBER or Guard.NUMBER_VARIATION_PASSWORD

        assertTrue(Guard.isPasswordInputType(textPassword))
        assertTrue(Guard.isPasswordInputType(textVisiblePassword))
        assertTrue(Guard.isPasswordInputType(webPassword))
        assertTrue(Guard.isPasswordInputType(numberPassword))
        // フラグ付き（オートコンプリート無効など）でも判定できる
        assertTrue(Guard.isPasswordInputType(textPassword or 0x00080000))
    }

    @Test
    fun `通常の入力欄はパスワード欄と誤判定しない`() {
        assertFalse(Guard.isPasswordInputType(0))
        assertFalse(Guard.isPasswordInputType(Guard.INPUT_TYPE_CLASS_TEXT))
        // TYPE_TEXT_VARIATION_URI (0x10) は NUMBER_VARIATION_PASSWORD (0x10) と同じ値だがクラスが違う
        assertFalse(Guard.isPasswordInputType(Guard.INPUT_TYPE_CLASS_TEXT or 0x00000010))
        assertFalse(Guard.isPasswordInputType(Guard.INPUT_TYPE_CLASS_NUMBER))
    }
}

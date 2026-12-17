package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DictionaryReadingTest {

    private var estimateCalls = 0

    private fun make(from: String, estimated: String? = null): String? = runBlocking {
        DictionaryReading.make(from) {
            estimateCalls++
            estimated
        }
    }

    @Test
    fun `カタカナはひらがなにする（推定は使わない）`() {
        assertEquals("うぃすぱーらーじゅ", make("ウィスパーラージュ"))
        assertEquals("ゔぁいおりん", make("ヴァイオリン"))
        assertEquals(0, estimateCalls)
    }

    @Test
    fun `ひらがなと長音はそのまま`() {
        assertEquals("らーめん", make("らーめん"))
        assertEquals(0, estimateCalls)
    }

    @Test
    fun `前後の空白は無視する`() {
        assertEquals("てすと", make("  テスト\n"))
    }

    @Test
    fun `漢字入りは推定がひらがなだけのときだけ採用する`() {
        assertEquals("かいぎょう", make("開業", estimated = "かいぎょう"))
        assertEquals("おねがい", make("お願い", estimated = "おねがい"))
        assertEquals("らーめんや", make("ラーメン屋", estimated = "らーめんや"))
        assertEquals(3, estimateCalls)
    }

    @Test
    fun `漢字入りで推定が使えない・仮名以外が混じるなら飛ばす`() {
        assertNull(make("開業", estimated = null))
        assertNull(make("開業", estimated = ""))
        assertNull(make("開業", estimated = "カイギョウ")) // カタカナのまま
        assertNull(make("開業", estimated = "開ぎょう")) // 漢字が残った
        assertNull(make("開業", estimated = "kaigyou"))
    }

    @Test
    fun `英字・数字・記号・空白が入ると読みを決められないので飛ばす（推定も呼ばない）`() {
        assertNull(make("Noofy"))
        assertNull(make("AI談", estimated = "えーあいだん"))
        assertNull(make("第3回", estimated = "だいさんかい"))
        assertNull(make("ウィスパー ラージュ"))
        assertNull(make("テスト！"))
        assertNull(make("   "))
        assertNull(make(""))
        assertEquals(0, estimateCalls)
    }

    @Test
    fun `カタカナの小書きや濁点付きも変換できる`() {
        assertEquals("ぁぃぅぇぉっゃゅょ", DictionaryReading.toHiragana("ァィゥェォッャュョ"))
        assertEquals("がぎぐげご", DictionaryReading.toHiragana("ガギグゲゴ"))
    }
}

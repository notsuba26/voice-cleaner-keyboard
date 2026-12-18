package com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class StageDiffTest {

    @Test
    fun `同じ文なら箇所は無い`() {
        assertTrue(StageDiff.compute("今日は晴れです。", "今日は晴れです。").isEmpty())
    }

    @Test
    fun `言いよどみの削除と句読点の追加を別々の箇所として拾う`() {
        val before = "えーと今日は晴れですね明日は雨"
        val after = "今日は晴れですね。明日は雨。"
        val edits = StageDiff.compute(before, after)
        assertEquals(3, edits.size)
        assertEquals(StageEdit.Kind.DELETE, edits[0].kind)
        assertEquals("えーと", edits[0].removed)
        assertEquals(StageEdit.Kind.INSERT, edits[1].kind)
        assertEquals("。", edits[1].inserted)
        assertEquals("。", edits[2].inserted)
        assertEquals(after, StageDiff.apply(before, edits))
    }

    @Test
    fun `置き換えは1か所にまとまり、位置は元と後の両方で正しい`() {
        val before = "会議はあしたの十時から"
        val after = "会議は明日の10時から"
        val edits = StageDiff.compute(before, after)
        assertEquals(after, StageDiff.apply(before, edits))
        for (e in edits) {
            assertEquals(e.removed, before.substring(e.beforeStart, e.beforeEnd))
            assertEquals(e.inserted, after.substring(e.afterStart, e.afterEnd))
        }
        // 「の」1文字を挟むだけなので1か所にまとまる。間を詰めなければ2か所
        assertEquals(listOf("あしたの十" to "明日の10"), edits.map { it.removed to it.inserted })
        val fine = StageDiff.compute(before, after, mergeGap = 0)
        assertEquals(listOf("あした" to "明日", "十" to "10"), fine.map { it.removed to it.inserted })
    }

    @Test
    fun `間が1文字だけなら前後の箇所をまとめる`() {
        // 「あ」→「ア」と「う」→「ウ」の間は「い」1文字
        val edits = StageDiff.compute("あいう", "アいウ")
        assertEquals(1, edits.size)
        assertEquals("あいう" to "アいウ", edits[0].removed to edits[0].inserted)
    }

    @Test
    fun `絵文字のようなサロゲートペアを途中で切らない`() {
        val before = "楽しい😀です"
        val after = "楽しい😂です！"
        val edits = StageDiff.compute(before, after)
        assertEquals(after, StageDiff.apply(before, edits))
        for (e in edits) {
            assertTrue(!Character.isLowSurrogate(before.getOrElse(e.beforeStart) { 'a' }))
            assertTrue(!Character.isLowSurrogate(after.getOrElse(e.afterStart) { 'a' }))
        }
        assertEquals("😀", edits[0].removed)
        assertEquals("😂", edits[0].inserted)
    }

    @Test
    fun `箇所が多すぎるときは間の短いところからまとめて上限に収める`() {
        val before = (1..30).joinToString("") { "あ${it % 10}" }
        val after = (1..30).joinToString("") { "ア${it % 10}" }
        val edits = StageDiff.compute(before, after, mergeGap = 0, maxEdits = 5)
        assertEquals(5, edits.size)
        assertEquals(after, StageDiff.apply(before, edits))
    }

    @Test
    fun `一部の箇所だけ元に戻して当てはめられる`() {
        val before = "えーと今日は晴れですね明日は雨"
        val edits = StageDiff.compute(before, "今日は晴れですね。明日は雨。")
        assertEquals("えーと今日は晴れですね。明日は雨。", StageDiff.apply(before, edits, skip = setOf(0)))
        assertEquals(before, StageDiff.apply(before, edits, skip = edits.indices.toSet()))
    }

    @Test
    fun `ばらばらの文でも当てはめると必ず整えた後の文になる`() {
        val alphabet = "あいうえおかきくけこ、。えーとABC😀\n "
        val rnd = Random(104)
        repeat(300) {
            val a = randomText(rnd, alphabet)
            val b = randomText(rnd, alphabet)
            val edits = StageDiff.compute(a, b)
            assertEquals("a=$a b=$b", b, StageDiff.apply(a, edits))
            assertTrue(edits.size <= StageDiff.DEFAULT_MAX_EDITS)
            edits.zipWithNext().forEach { (x, y) -> assertTrue(x.beforeEnd <= y.beforeStart) }
        }
    }

    private fun randomText(rnd: Random, alphabet: String): String {
        val cps = alphabet.codePoints().toArray()
        val sb = StringBuilder()
        repeat(rnd.nextInt(0, 40)) { sb.appendCodePoint(cps[rnd.nextInt(cps.size)]) }
        return sb.toString()
    }
}

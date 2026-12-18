package com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage

import com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage.StageSpan.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StageRenderTest {
    private val before = "えーと今日は晴れですね明日は雨"
    private val after = "今日は晴れですね。明日は雨。"
    private val edits = StageDiff.compute(before, after)

    @Test
    fun `演出は1か所ずつ線を引いてから新しい文を出す`() {
        val mark0 = StageRender.animating(before, edits, applied = 0, current = 0, phase = StageRender.Phase.MARK)
        assertEquals(before, StageRender.visibleText(mark0))
        assertEquals(listOf("えーと"), mark0.filter { it.style == Style.STRIKE }.map { it.text })

        val insert0 = StageRender.animating(before, edits, applied = 0, current = 0, phase = StageRender.Phase.INSERT)
        assertEquals("今日は晴れですね明日は雨", StageRender.visibleText(insert0))

        val insert1 = StageRender.animating(before, edits, applied = 1, current = 1, phase = StageRender.Phase.INSERT)
        assertEquals("今日は晴れですね。明日は雨", StageRender.visibleText(insert1))
        assertEquals(listOf("。"), insert1.filter { it.style == Style.NEW }.map { it.text })

        val last = StageRender.animating(before, edits, applied = 2, current = 2, phase = StageRender.Phase.INSERT)
        assertEquals(after, StageRender.visibleText(last))
    }

    @Test
    fun `確認画面は消えた部分を薄く残し、箇所ごとにタップ先を持つ`() {
        val review = StageRender.review(before, edits, reverted = emptySet())
        assertEquals("えーと" + after, StageRender.visibleText(review))
        assertEquals(Style.GONE, review.first().style)
        assertEquals(setOf(0, 1, 2), review.filter { it.editIndex >= 0 }.map { it.editIndex }.toSet())
        assertTrue(review.filter { it.style == Style.PLAIN }.all { it.editIndex == -1 })
    }

    @Test
    fun `この箇所だけ戻すと元の文が下線付きで出る`() {
        val review = StageRender.review(before, edits, reverted = setOf(1))
        assertTrue(review.any { it.style == Style.REVERTED_HINT && it.text == "。" && it.editIndex == 1 })
        val committed = StageRender.committed(before, edits, reverted = setOf(1))
        assertEquals("今日は晴れですね明日は雨。", StageRender.visibleText(committed))
        assertEquals(StageDiff.apply(before, edits, setOf(1)), StageRender.visibleText(committed))
    }

    @Test
    fun `テンポは1か所180msで、多いときは全体1200msに縮め、60msより短くしない`() {
        assertEquals(180L, StageTimeline.perEdit(3))
        assertEquals(540L, StageTimeline.totalMs(3))
        assertEquals(120L, StageTimeline.perEdit(10))
        assertEquals(1200L, StageTimeline.totalMs(10))
        assertEquals(60L, StageTimeline.perEdit(40))
        assertEquals(6, StageTimeline.steps(3).size)
        assertEquals(StageRender.Phase.MARK, StageTimeline.steps(3)[0].phase)
        assertTrue(StageTimeline.totalMs(StageDiff.DEFAULT_MAX_EDITS) <= 1_200L)
        assertTrue(StageTimeline.steps(0).isEmpty())
    }
}

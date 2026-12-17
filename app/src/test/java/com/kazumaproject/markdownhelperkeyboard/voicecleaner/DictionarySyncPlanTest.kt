package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import org.junit.Assert.assertEquals
import org.junit.Test

class DictionarySyncPlanTest {

    private fun k(word: String, reading: String) = WordKey(word, reading)
    private val a = k("開業", "かいぎょう")
    private val b = k("ウィスパーフロー", "うぃすぱーふろー")
    private val c = k("畜生道", "ちくしょうどう")

    @Test
    fun `Voice Cleaner にあって Sumire に無い組は足し、記録に入れる`() {
        val plan = DictionarySyncPlan.plan(desired = setOf(a, b), existing = setOf(a), recorded = emptySet())
        assertEquals(setOf(b), plan.toAdd)
        assertEquals(emptySet<WordKey>(), plan.toRemove)
        // a は元から Sumire にあった（記録に無い）ので記録しない
        assertEquals(setOf(b), plan.newRecord)
    }

    @Test
    fun `のつばが自分で入れた同じ組は触らない（足さない・消さない・記録しない）`() {
        // 1回目: a は自分で入れていたもの
        val first = DictionarySyncPlan.plan(setOf(a), setOf(a), emptySet())
        assertEquals(emptySet<WordKey>(), first.toAdd)
        assertEquals(emptySet<WordKey>(), first.newRecord)
        // Voice Cleaner から a が無くなっても、記録に無いので消さない
        val second = DictionarySyncPlan.plan(emptySet(), setOf(a), first.newRecord)
        assertEquals(emptySet<WordKey>(), second.toRemove)
    }

    @Test
    fun `前回取り込んだ記録にあって今回の Voice Cleaner に無い組は消す（記録にあるものだけ）`() {
        val plan = DictionarySyncPlan.plan(
            desired = setOf(b),
            existing = setOf(a, b, c),
            recorded = setOf(a, b),
        )
        assertEquals(setOf(a), plan.toRemove) // c は記録に無い＝自分で入れたもの
        assertEquals(emptySet<WordKey>(), plan.toAdd)
        assertEquals(setOf(b), plan.newRecord)
    }

    @Test
    fun `記録にあるが Sumire から消されていた組は、Voice Cleaner にまだあれば足し直す`() {
        val plan = DictionarySyncPlan.plan(desired = setOf(a), existing = emptySet(), recorded = setOf(a))
        assertEquals(setOf(a), plan.toAdd)
        assertEquals(setOf(a), plan.newRecord)
    }

    @Test
    fun `記録にあるが Sumire から消されていて Voice Cleaner にも無い組は、記録から外すだけ`() {
        val plan = DictionarySyncPlan.plan(desired = emptySet(), existing = emptySet(), recorded = setOf(a))
        assertEquals(emptySet<WordKey>(), plan.toAdd)
        assertEquals(emptySet<WordKey>(), plan.toRemove)
        assertEquals(emptySet<WordKey>(), plan.newRecord)
    }

    @Test
    fun `同じ結果になる取り込みを2回しても2回目は何も変わらない`() {
        val first = DictionarySyncPlan.plan(setOf(a, b), emptySet(), emptySet())
        val second = DictionarySyncPlan.plan(setOf(a, b), setOf(a, b), first.newRecord)
        assertEquals(emptySet<WordKey>(), second.toAdd)
        assertEquals(emptySet<WordKey>(), second.toRemove)
        assertEquals(first.newRecord, second.newRecord)
    }

    @Test
    fun `学習の追加だけの差分は消さず、すでにある組は記録しない`() {
        val plan = DictionarySyncPlan.planAddOnly(wanted = setOf(a, b), existing = setOf(a), recorded = setOf(c))
        assertEquals(setOf(b), plan.toAdd)
        assertEquals(emptySet<WordKey>(), plan.toRemove)
        assertEquals(setOf(b, c), plan.newRecord)
    }
}

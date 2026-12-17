package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class DictionarySyncTest {

    private class FakePort(initial: List<WordKey> = emptyList()) : UserWordPort {
        private var nextId = 1
        val rows = initial.map { nextId++ to it }.toMutableList()
        override suspend fun all(): Map<WordKey, List<Int>> =
            rows.groupBy({ it.second }, { it.first })

        override suspend fun insert(keys: Collection<WordKey>) {
            keys.forEach { rows += nextId++ to it }
        }

        override suspend fun deleteIds(ids: Collection<Int>) {
            rows.removeAll { it.first in ids }
        }

        fun keys() = rows.map { it.second }.toSet()
    }

    private class FakeStore(var pairs: Set<WordKey> = emptySet()) : ImportedPairsStore {
        override fun load() = pairs
        override fun save(pairs: Set<WordKey>) {
            this.pairs = pairs
        }
    }

    private val estimate: suspend (String) -> String? = { surface ->
        mapOf("開業" to "かいぎょう", "表" to "ひょう").get(surface)
    }

    private fun entries(vararg pairs: Pair<String, String>) = pairs.map { DictionaryEntry(it.first, it.second) }

    @Test
    fun `取り込みは足し、読みを決められない語を数えて飛ばす`() = runBlocking {
        val port = FakePort()
        val store = FakeStore()
        val result = DictionarySync(port, store, estimate).importAll(
            entries(
                "ウィスパーラージュ" to "Whisper Large", // カタカナ → 読みが作れる
                "開業" to "回収", // 漢字 → 推定
                "Noofy" to "ヌーフィー", // 英字 → 飛ばす
                "謎語" to "なぞ", // 推定できない → 飛ばす
            )
        )
        assertEquals(ImportResult(added = 2, removed = 0, skipped = 2), result)
        assertEquals(
            setOf(WordKey("Whisper Large", "うぃすぱーらーじゅ"), WordKey("回収", "かいぎょう")),
            port.keys()
        )
        assertEquals(port.keys(), store.pairs)
    }

    @Test
    fun `自分で入れた同じ組は触らず、記録にあって消えた組だけ消す`() = runBlocking {
        val mine = WordKey("回収", "かいぎょう") // のつばが自分で入れた（記録に無い）
        val imported = WordKey("旧語", "きゅうご") // 前回取り込んだ
        val other = WordKey("無関係", "むかんけい") // 自分で入れた別の語
        val port = FakePort(listOf(mine, imported, other))
        val store = FakeStore(setOf(imported))

        val result = DictionarySync(port, store, estimate).importAll(entries("開業" to "回収"))

        assertEquals(ImportResult(added = 0, removed = 1, skipped = 0), result)
        assertEquals(setOf(mine, other), port.keys())
        assertEquals(emptySet<WordKey>(), store.pairs) // mine は記録しない
    }

    @Test
    fun `2回続けて取り込んでも結果は同じ`() = runBlocking {
        val port = FakePort()
        val store = FakeStore()
        val sync = DictionarySync(port, store, estimate)
        val list = entries("開業" to "回収")
        sync.importAll(list)
        val second = sync.importAll(list)
        assertEquals(ImportResult(0, 0, 0), second)
        assertEquals(1, port.rows.size)
    }

    @Test
    fun `学習の成功後に足す：読みが作れる組だけ入れ、記録に足す`() = runBlocking {
        val port = FakePort()
        val store = FakeStore(setOf(WordKey("既存の記録", "きそん")))
        val sync = DictionarySync(port, store, estimate)

        val ok = sync.addLearned(listOf(LearnPair("ウィスパー", "Whisper")))
        assertEquals(ImportResult(1, 0, 0), ok)
        assertEquals(setOf(WordKey("Whisper", "うぃすぱー")), port.keys())
        assertEquals(setOf(WordKey("既存の記録", "きそん"), WordKey("Whisper", "うぃすぱー")), store.pairs)

        val skipped = sync.addLearned(listOf(LearnPair("Noofy", "ヌーフィー")))
        assertEquals(ImportResult(0, 0, 1), skipped)
        assertEquals(1, port.rows.size)
    }

    @Test
    fun `画面に出す一言`() = runBlocking {
        val sync = DictionarySync(FakePort(), FakeStore(), estimate)
        val ok = DictionaryImportRunner.run(sync) {
            ConvertClient.DictionaryOutcome.Ok(entries("ウィスパー" to "Whisper", "Noofy" to "x"))
        }
        assertEquals("取り込み 1件・消した 0件・飛ばした 1件（読みを決められなかった語）", ok)

        val failed = DictionaryImportRunner.run(sync) { ConvertClient.DictionaryOutcome.Fail("HTTP 500") }
        assertEquals("取り込めませんでした：HTTP 500", failed)
    }
}

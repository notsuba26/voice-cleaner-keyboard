package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import android.content.Context
import com.kazumaproject.markdownhelperkeyboard.repository.UserDictionaryRepository
import com.kazumaproject.markdownhelperkeyboard.user_dictionary.database.UserWord
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock

/** 取り込んだ組の記録の置き場。 */
interface ImportedPairsStore {
    fun load(): Set<WordKey>
    fun save(pairs: Set<WordKey>)
}

/**
 * 「Voice Cleaner から来た」組の記録を SharedPreferences に JSON で持つ。
 * 端末ごとの記録で、設定のバックアップ対象にはしない。
 */
class PrefsImportedPairsStore(context: Context) : ImportedPairsStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): Set<WordKey> = ImportedPairsJson.decode(prefs.getString(KEY, null))

    override fun save(pairs: Set<WordKey>) {
        prefs.edit().putString(KEY, ImportedPairsJson.encode(pairs)).apply()
    }

    private companion object {
        const val PREFS_NAME = "voice_cleaner"
        const val KEY = "imported_pairs_v1"
    }
}

/** 記録の JSON 化。`[{"w":"単語","r":"よみ"}, ...]`。壊れていたら空の記録として扱う。 */
object ImportedPairsJson {
    fun encode(pairs: Set<WordKey>): String = pairs
        .sortedWith(compareBy({ it.word }, { it.reading }))
        .joinToString(separator = ",", prefix = "[", postfix = "]") {
            "{\"w\":\"${LearnJson.escapeJson(it.word)}\",\"r\":\"${LearnJson.escapeJson(it.reading)}\"}"
        }

    fun decode(raw: String?): Set<WordKey> {
        if (raw.isNullOrBlank()) return emptySet()
        val parsed = try {
            MiniJsonParser(raw).parseValue()
        } catch (_: Exception) {
            return emptySet()
        }
        return (parsed as? List<*>).orEmpty().mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val word = map["w"] as? String ?: return@mapNotNull null
            val reading = map["r"] as? String ?: return@mapNotNull null
            if (word.isEmpty() || reading.isEmpty()) null else WordKey(word, reading)
        }.toSet()
    }
}

/** ユーザー辞書への出し入れ（テストでは偽物に差し替える）。 */
interface UserWordPort {
    suspend fun all(): Map<WordKey, List<Int>>
    suspend fun insert(keys: Collection<WordKey>)
    suspend fun deleteIds(ids: Collection<Int>)
}

/** UserDictionaryRepository 経由。追加・削除のたびに変換用スナップショットが無効になる。 */
class RepositoryUserWordPort(private val repository: UserDictionaryRepository) : UserWordPort {
    override suspend fun all(): Map<WordKey, List<Int>> =
        repository.allWordsSuspend().groupBy({ WordKey(it.word, it.reading) }, { it.id })

    override suspend fun insert(keys: Collection<WordKey>) {
        if (keys.isEmpty()) return
        repository.insertAll(
            keys.map { UserWord(word = it.word, reading = it.reading, posIndex = NOUN_POS_INDEX, posScore = POS_SCORE) }
        )
    }

    override suspend fun deleteIds(ids: Collection<Int>) {
        ids.forEach { repository.delete(it) }
    }

    companion object {
        /** 品詞「名詞」（PosMapper・parts_of_speech の先頭）。 */
        const val NOUN_POS_INDEX = 0

        /** 手入力で足すときと同じスコア。 */
        const val POS_SCORE = 4000
    }
}

data class ImportResult(val added: Int, val removed: Int, val skipped: Int)

/**
 * Voice Cleaner の辞書 → Sumire のユーザー辞書の片方向取り込み。
 * 読みは [estimate]（漢字入りの語だけ使う）で作り、作れない語は飛ばす。
 */
class DictionarySync(
    private val port: UserWordPort,
    private val store: ImportedPairsStore,
    private val estimate: suspend (String) -> String?,
) {
    /** 設定画面の「取り込む」。足す・（記録にあるものだけ）消す。 */
    suspend fun importAll(entries: List<DictionaryEntry>): ImportResult = withSyncLock {
        val (desired, skipped) = buildDesired(entries)
        val existing = port.all()
        val plan = DictionarySyncPlan.plan(desired, existing.keys, store.load())
        port.insert(plan.toAdd)
        port.deleteIds(plan.toRemove.flatMap { existing[it].orEmpty() })
        store.save(plan.newRecord)
        ImportResult(added = plan.toAdd.size, removed = plan.toRemove.size, skipped = skipped)
    }

    /** 「直して辞書へ」で /api/learn に成功した組を Sumire にも足す。読みを決められない組は足さない。 */
    suspend fun addLearned(pairs: List<LearnPair>): ImportResult = withSyncLock {
        val (wanted, skipped) = buildDesired(pairs.map { DictionaryEntry(it.from, it.to) })
        val plan = DictionarySyncPlan.planAddOnly(wanted, port.all().keys, store.load())
        port.insert(plan.toAdd)
        store.save(plan.newRecord)
        ImportResult(added = plan.toAdd.size, removed = 0, skipped = skipped)
    }

    /** 辞書への書き込みと記録の保存は、画面を閉じても途中で止めない（ずれを防ぐ）。 */
    private suspend fun <T> withSyncLock(block: suspend () -> T): T =
        withContext(NonCancellable) { lock.withLock { block() } }

    private suspend fun buildDesired(entries: List<DictionaryEntry>): Pair<Set<WordKey>, Int> {
        val desired = LinkedHashSet<WordKey>()
        var skipped = 0
        for (entry in entries) {
            val reading = DictionaryReading.make(entry.from, estimate)
            if (reading == null) {
                skipped++
            } else {
                desired += WordKey(entry.to, reading)
            }
        }
        return desired to skipped
    }

    private companion object {
        /** 設定画面と「直して辞書へ」が同時に動いても、記録と辞書がずれないようにする。 */
        val lock = Mutex()
    }
}

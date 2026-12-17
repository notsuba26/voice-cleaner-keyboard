package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import android.content.Context
import com.kazumaproject.markdownhelperkeyboard.converter.engine.KanaKanjiEngine
import com.kazumaproject.markdownhelperkeyboard.repository.UserDictionaryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 設定画面の「Voice Cleaner の辞書を取り込む」の流れ（取得 → 取り込み → 画面に出す一言）。 */
object DictionaryImportRunner {

    suspend fun run(
        sync: DictionarySync,
        fetch: () -> ConvertClient.DictionaryOutcome = { ConvertClient.fetchDictionary() },
    ): String = when (val outcome = withContext(Dispatchers.IO) { fetch() }) {
        is ConvertClient.DictionaryOutcome.Fail -> failureMessage(outcome.reason)
        is ConvertClient.DictionaryOutcome.Ok -> try {
            summary(sync.importAll(outcome.entries))
        } catch (e: Exception) {
            failureMessage(e.javaClass.simpleName + ": " + (e.message ?: ""))
        }
    }

    fun summary(result: ImportResult): String =
        "取り込み ${result.added}件・消した ${result.removed}件・" +
            "飛ばした ${result.skipped}件（読みを決められなかった語）"

    fun failureMessage(reason: String): String = "取り込めませんでした：${reason.take(80)}"
}

/**
 * Sumire のユーザー辞書への取り込み口を作る。漢字入りの語の読みは変換エンジンで推定する。
 * [engineProvider] は漢字入りの語が出たときに初めて呼ばれる（エンジンの用意は重いため）。
 */
fun createDictionarySync(
    context: Context,
    repository: UserDictionaryRepository,
    engineProvider: () -> KanaKanjiEngine,
): DictionarySync = DictionarySync(
    port = RepositoryUserWordPort(repository),
    store = PrefsImportedPairsStore(context),
    estimate = { surface ->
        withContext(Dispatchers.Default) {
            runCatching { engineProvider().estimateReadingFromSurface(surface)?.reading }.getOrNull()
        }
    },
)

package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/** Sumire のユーザー辞書の 1 語（word, reading）。 */
data class WordKey(val word: String, val reading: String)

/** 取り込みでやること。 */
data class SyncPlan(
    /** Sumire に足す組。 */
    val toAdd: Set<WordKey>,
    /** Sumire から消す組（前回取り込んだ記録にあるものだけ）。 */
    val toRemove: Set<WordKey>,
    /** 取り込み後の「Voice Cleaner から来た」記録。 */
    val newRecord: Set<WordKey>,
)

/** 取り込みの差分計算。純粋関数。 */
object DictionarySyncPlan {
    /**
     * @param desired 今回の Voice Cleaner の辞書から作った組
     * @param existing いま Sumire のユーザー辞書にある組
     * @param recorded 前回までに Voice Cleaner から取り込んだ記録
     *
     * - desired にあって existing に無い → 足す（記録にも入れる）
     * - desired にあって existing にもある → 記録にあるものは記録を維持。記録に無いもの（のつばが自分で入れた同じ組）は触らず、記録にも入れない
     * - recorded にあって desired に無い → existing にあれば消す。記録からも外す
     * - recorded にあって existing に無い（ユーザーが消した）→ desired にあれば足し直し、無ければ記録から外す
     */
    fun plan(desired: Set<WordKey>, existing: Set<WordKey>, recorded: Set<WordKey>): SyncPlan {
        val toAdd = desired - existing
        val toRemove = (recorded - desired).intersect(existing)
        val kept = recorded.intersect(desired).intersect(existing)
        return SyncPlan(
            toAdd = toAdd,
            toRemove = toRemove,
            newRecord = kept + toAdd,
        )
    }

    /** 学習（/api/learn）の成功後に足すだけの差分。消さない。 */
    fun planAddOnly(wanted: Set<WordKey>, existing: Set<WordKey>, recorded: Set<WordKey>): SyncPlan {
        val toAdd = wanted - existing
        return SyncPlan(
            toAdd = toAdd,
            toRemove = emptySet(),
            newRecord = recorded + toAdd,
        )
    }
}

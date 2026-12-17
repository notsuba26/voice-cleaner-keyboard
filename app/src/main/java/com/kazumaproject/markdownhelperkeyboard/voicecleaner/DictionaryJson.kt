package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/** Voice Cleaner の辞書の 1 件（`from` を `to` に直す）。tier は区別しないので持たない。 */
data class DictionaryEntry(val from: String, val to: String)

/** GET /api/dictionary の応答の読み取り。 */
object DictionaryJson {
    /**
     * `{ "entries": [ { "from": "...", "to": "..." }, ... ] }` から entries を取り出す。
     * 壊れた JSON・entries が無い応答は null。from / to が文字列でない・空白だけの要素は捨てる。
     */
    fun parseEntries(raw: String?): List<DictionaryEntry>? {
        if (raw.isNullOrBlank()) return null
        val parsed = try {
            MiniJsonParser(raw).parseValue()
        } catch (_: Exception) {
            return null
        }
        val entries = (parsed as? Map<*, *>)?.get("entries") as? List<*> ?: return null
        return entries.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val from = (map["from"] as? String)?.trim().orEmpty()
            val to = (map["to"] as? String)?.trim().orEmpty()
            if (from.isEmpty() || to.isEmpty()) null else DictionaryEntry(from, to)
        }
    }
}

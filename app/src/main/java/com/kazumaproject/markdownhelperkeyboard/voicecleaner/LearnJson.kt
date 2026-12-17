package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/**
 * POST /api/learn のリクエスト JSON 組み立てとレスポンス JSON パース（純粋 Kotlin）。
 * サーバー側の仕様:
 * - リクエスト: { "pairs": [ { "from": "...", "to": "...", "tier": "auto"|"candidate" } ] }
 * - レスポンス: { "ok": true, "added": 1, "skipped": 0, "count": 12 }
 * Android 依存を持たないため JVM 単体テストでそのまま検証できる。
 */
data class LearnResponse(
    val ok: Boolean,
    val added: Int,
    val skipped: Int,
    val count: Int
)

object LearnJson {
    const val TIER_AUTO = "auto"
    const val TIER_CANDIDATE = "candidate"

    /**
     * 辞書ペア一覧を /api/learn リクエスト JSON へ組み立てる。
     * tier は全ペア共通（UI のチェックボックス1つに対応）。
     */
    fun buildRequest(pairs: List<LearnPair>, tier: String = TIER_CANDIDATE): String {
        val safeTier = if (tier == TIER_AUTO) TIER_AUTO else TIER_CANDIDATE
        val sb = StringBuilder()
        sb.append("{\"pairs\":[")
        pairs.forEachIndexed { index, p ->
            if (index > 0) sb.append(',')
            sb.append("{\"from\":\"").append(escapeJson(p.from)).append("\",")
            sb.append("\"to\":\"").append(escapeJson(p.to)).append("\",")
            sb.append("\"tier\":\"").append(safeTier).append("\"}")
        }
        sb.append("]}")
        return sb.toString()
    }

    /**
     * /api/learn のレスポンス JSON を復元する。
     * 破損した JSON や不正な要素は例外を投げず null を返す。
     */
    fun parseResponse(raw: String?): LearnResponse? {
        if (raw.isNullOrBlank()) return null
        return try {
            val parsed = MiniJsonParser(raw).parseValue()
            if (parsed !is Map<*, *>) return null
            val ok = parsed["ok"] as? Boolean ?: return null
            val added = (parsed["added"] as? Number)?.toInt() ?: 0
            val skipped = (parsed["skipped"] as? Number)?.toInt() ?: 0
            val count = (parsed["count"] as? Number)?.toInt() ?: 0
            LearnResponse(ok = ok, added = added, skipped = skipped, count = count)
        } catch (_: Exception) {
            null
        }
    }

    internal fun escapeJson(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        return sb.toString()
    }
}

/** /api/learn の応答を読むだけの最小 JSON パーサー（JVM 単体テストで org.json に頼らないため）。 */
internal class MiniJsonParser(private val src: String) {
    private var pos = 0

    fun parseValue(): Any? {
        skipWhitespace()
        if (pos >= src.length) throw IllegalArgumentException("Unexpected EOF")
        return when (val ch = src[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't', 'f' -> parseBoolean()
            'n' -> parseNull()
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Unexpected char: $ch")
        }
    }

    private fun parseObject(): Map<String, Any?> {
        expect('{')
        val map = LinkedHashMap<String, Any?>()
        skipWhitespace()
        if (peek('}')) {
            pos++
            return map
        }
        while (true) {
            skipWhitespace()
            val key = parseString()
            skipWhitespace()
            expect(':')
            val value = parseValue()
            map[key] = value
            skipWhitespace()
            when {
                peek(',') -> pos++
                peek('}') -> {
                    pos++
                    return map
                }
                else -> throw IllegalArgumentException("Expected , or }")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        expect('[')
        val list = ArrayList<Any?>()
        skipWhitespace()
        if (peek(']')) {
            pos++
            return list
        }
        while (true) {
            list.add(parseValue())
            skipWhitespace()
            when {
                peek(',') -> pos++
                peek(']') -> {
                    pos++
                    return list
                }
                else -> throw IllegalArgumentException("Expected , or ]")
            }
        }
    }

    private fun parseString(): String {
        expect('"')
        val sb = StringBuilder()
        while (pos < src.length) {
            val ch = src[pos++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= src.length) throw IllegalArgumentException("Unterminated escape")
                    when (val esc = src[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000c')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > src.length) throw IllegalArgumentException("Bad unicode escape")
                            val hex = src.substring(pos, pos + 4)
                            sb.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Unknown escape: $esc")
                    }
                }
                else -> sb.append(ch)
            }
        }
        throw IllegalArgumentException("Unterminated string")
    }

    private fun parseNumber(): Number {
        val start = pos
        if (peek('-')) pos++
        while (pos < src.length && src[pos] in '0'..'9') pos++
        var isFloat = false
        if (peek('.')) {
            isFloat = true
            pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
        }
        if (peek('e') || peek('E')) {
            isFloat = true
            pos++
            if (peek('+') || peek('-')) pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
        }
        val token = src.substring(start, pos)
        return if (isFloat) token.toDouble() else token.toLong()
    }

    private fun parseBoolean(): Boolean {
        return if (src.startsWith("true", pos)) {
            pos += 4
            true
        } else if (src.startsWith("false", pos)) {
            pos += 5
            false
        } else {
            throw IllegalArgumentException("Bad boolean")
        }
    }

    private fun parseNull(): Any? {
        if (src.startsWith("null", pos)) {
            pos += 4
            return null
        }
        throw IllegalArgumentException("Bad null")
    }

    private fun skipWhitespace() {
        while (pos < src.length && src[pos] in charArrayOf(' ', '\t', '\n', '\r')) {
            pos++
        }
    }

    private fun peek(c: Char): Boolean = pos < src.length && src[pos] == c

    private fun expect(c: Char) {
        if (pos >= src.length || src[pos] != c) {
            throw IllegalArgumentException("Expected $c")
        }
        pos++
    }
}

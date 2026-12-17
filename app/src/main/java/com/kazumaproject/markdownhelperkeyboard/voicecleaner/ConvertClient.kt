package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 畜生道の音声クリーナーサーバー（宛先は [VoiceCleanerEndpoint]）への接続。
 * 芯（機械段＋辞書＋AI段）はサーバー側にあり、このアプリは入口だけを持つ。
 * 失敗・中止した場合は Fail / Cancelled を返し、呼び出し側は原文を維持する（置き換えない）。
 */
object ConvertClient {
    sealed class Result {
        data class Ok(val text: String) : Result()
        data class Fail(val reason: String) : Result()
        object Cancelled : Result()
    }

    sealed class LearnOutcome {
        data class Ok(val response: LearnResponse) : LearnOutcome()
        data class Fail(val reason: String) : LearnOutcome()
    }

    sealed class DictionaryOutcome {
        data class Ok(val entries: List<DictionaryEntry>) : DictionaryOutcome()
        data class Fail(val reason: String) : DictionaryOutcome()
    }

    class CancelToken {
        @Volatile
        var isCancelled: Boolean = false
            private set

        @Volatile
        private var connection: HttpURLConnection? = null

        internal fun attach(conn: HttpURLConnection) {
            connection = conn
            if (isCancelled) {
                disconnectQuietly(conn)
            }
        }

        fun cancel() {
            isCancelled = true
            val conn = connection ?: return
            // UI スレッドから呼ばれても NetworkOnMainThreadException を避けるため別スレッドで切断する
            Thread {
                disconnectQuietly(conn)
            }.start()
        }

        private fun disconnectQuietly(conn: HttpURLConnection) {
            try {
                conn.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    fun convert(text: String, cancelToken: CancelToken? = null): Result {
        if (cancelToken?.isCancelled == true) return Result.Cancelled
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(VoiceCleanerEndpoint.CONVERT_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5_000
                readTimeout = 30_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            cancelToken?.attach(connection)
            if (cancelToken?.isCancelled == true) {
                return Result.Cancelled
            }
            val payload = JSONObject().put("text", text).toString()
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (cancelToken?.isCancelled == true) {
                return Result.Cancelled
            }
            val code = connection.responseCode
            if (cancelToken?.isCancelled == true) {
                return Result.Cancelled
            }
            if (code !in 200..299) {
                Result.Fail("HTTP $code")
            } else {
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (cancelToken?.isCancelled == true) {
                    return Result.Cancelled
                }
                val json = JSONObject(body)
                val picked = Guard.pickResult(
                    json.optString("aiPolished", "").ifBlank { null },
                    json.optString("cleaned", "").ifBlank { null }
                )
                if (picked == null) Result.Fail("empty result") else Result.Ok(picked)
            }
        } catch (e: Exception) {
            if (cancelToken?.isCancelled == true) {
                Result.Cancelled
            } else {
                Result.Fail(e.javaClass.simpleName + ": " + (e.message ?: ""))
            }
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * GET /api/dictionary で Voice Cleaner の辞書を読む（読み取りだけ。サーバーは何も変わらない）。
     * タイムアウト・エラー処理は convert と同じ方針。
     */
    fun fetchDictionary(): DictionaryOutcome {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(VoiceCleanerEndpoint.DICTIONARY_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 30_000
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                DictionaryOutcome.Fail("HTTP $code")
            } else {
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val entries = DictionaryJson.parseEntries(body)
                if (entries == null) DictionaryOutcome.Fail("bad response") else DictionaryOutcome.Ok(entries)
            }
        } catch (e: Exception) {
            DictionaryOutcome.Fail(e.javaClass.simpleName + ": " + (e.message ?: ""))
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * POST /api/learn へ編集差分ペアを送る。
     * タイムアウト・エラー処理は convert と同じ方針（例外は返り値に収める）。
     */
    fun learn(
        pairs: List<LearnPair>,
        tier: String = LearnJson.TIER_CANDIDATE
    ): LearnOutcome {
        if (pairs.isEmpty()) return LearnOutcome.Fail("pairs required")
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(VoiceCleanerEndpoint.LEARN_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5_000
                readTimeout = 30_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            val payload = LearnJson.buildRequest(pairs, tier)
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                LearnOutcome.Fail("HTTP $code")
            } else {
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val response = LearnJson.parseResponse(body)
                if (response == null || !response.ok) {
                    LearnOutcome.Fail("bad response")
                } else {
                    LearnOutcome.Ok(response)
                }
            }
        } catch (e: Exception) {
            LearnOutcome.Fail(e.javaClass.simpleName + ": " + (e.message ?: ""))
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }
}

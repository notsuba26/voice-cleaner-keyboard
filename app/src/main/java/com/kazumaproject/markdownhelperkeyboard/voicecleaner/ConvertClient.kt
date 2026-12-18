package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage.SseLineReader
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage.StreamEvent
import com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage.StreamEventJson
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

    /** 小出し（[convertStream]）の終わり方。 */
    sealed class StreamOutcome {
        /** 確定（final）まで受け取った。 */
        object Finished : StreamOutcome()

        /** サーバーに小出しの口が無い（古いサーバー）。呼び出し側は一括の [convert] に切り替える。 */
        data class Unsupported(val reason: String) : StreamOutcome()

        data class Fail(val reason: String) : StreamOutcome()
        object Cancelled : StreamOutcome()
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
     * POST /api/convert/stream で整える（整形ステージ用）。区切りごとの仮の結果と確定を、
     * 届いた順に [onEvent] へ渡す（通信のスレッドから呼ぶ）。送るのは [convert] と同じく文と方式だけ。
     * 宛先は [VoiceCleanerEndpoint] の同じサーバー。失敗・中止時は返り値で知らせ、呼び出し側は原文を維持する。
     */
    fun convertStream(
        text: String,
        mode: String = "input",
        cancelToken: CancelToken? = null,
        onEvent: (StreamEvent) -> Unit,
    ): StreamOutcome {
        if (cancelToken?.isCancelled == true) return StreamOutcome.Cancelled
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(VoiceCleanerEndpoint.CONVERT_STREAM_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5_000
                // 区切りの合間はサーバーが黙るので、一括より長めに待つ（AI段の最長に合わせる）
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "text/event-stream")
            }
            cancelToken?.attach(connection)
            if (cancelToken?.isCancelled == true) return StreamOutcome.Cancelled
            val payload = JSONObject().put("text", text).put("mode", if (mode == "ai") "ai" else "input").toString()
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (cancelToken?.isCancelled == true) return StreamOutcome.Cancelled
            val code = connection.responseCode
            if (cancelToken?.isCancelled == true) return StreamOutcome.Cancelled
            if (code == 404 || code == 405) return StreamOutcome.Unsupported("HTTP $code")
            if (code !in 200..299) return StreamOutcome.Fail("HTTP $code")
            val type = connection.contentType.orEmpty()
            if (!type.startsWith("text/event-stream")) return StreamOutcome.Unsupported("content-type")
            val reader = SseLineReader()
            var finished = false
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { input ->
                while (true) {
                    if (cancelToken?.isCancelled == true) return StreamOutcome.Cancelled
                    val line = input.readLine() ?: break
                    val (name, data) = reader.line(line) ?: continue
                    val event = StreamEventJson.parse(name, data) ?: continue
                    if (event is StreamEvent.Final) finished = true
                    onEvent(event)
                    if (event is StreamEvent.Error) return StreamOutcome.Fail(event.message)
                    if (event is StreamEvent.Done) break
                }
            }
            if (cancelToken?.isCancelled == true) {
                StreamOutcome.Cancelled
            } else if (finished) {
                StreamOutcome.Finished
            } else {
                StreamOutcome.Fail("stream ended")
            }
        } catch (e: Exception) {
            if (cancelToken?.isCancelled == true) {
                StreamOutcome.Cancelled
            } else {
                StreamOutcome.Fail(e.javaClass.simpleName + ": " + (e.message ?: ""))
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

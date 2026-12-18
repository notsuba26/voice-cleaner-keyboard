package com.kazumaproject.markdownhelperkeyboard.voicecleaner

/**
 * このアプリが通信してよい唯一の宛先（畜生道の Voice Cleaner サーバー）。
 *
 * - 宛先の文字列はここの [BASE_URL] 1か所だけに書く。ほかのコードはここから組み立てる。
 * - res/xml/network_security_config.xml が平文 http を許すのも、このホストだけ。
 *   宛先を変えるときは両方を揃えること（VoiceCleanerNetworkContractTest が食い違いを検知する）。
 */
object VoiceCleanerEndpoint {
    const val BASE_URL = "http://100.86.35.27:3791"
    const val CONVERT_URL = "$BASE_URL/api/convert"

    /** 整形ステージ用。区切りごとに小出しで返す（SSE）。同じサーバーの別の口で、宛先は増えない。 */
    const val CONVERT_STREAM_URL = "$BASE_URL/api/convert/stream"
    const val LEARN_URL = "$BASE_URL/api/learn"
    const val DICTIONARY_URL = "$BASE_URL/api/dictionary"
}

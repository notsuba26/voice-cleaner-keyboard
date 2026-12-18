package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 通信先が定数1か所であること、manifest と network_security_config がそれに揃っていること。
 */
class VoiceCleanerNetworkContractTest {

    private fun resolve(pathFromApp: String): File =
        listOf(File(pathFromApp), File("app/$pathFromApp")).firstOrNull { it.exists() }
            ?: error("見つからない: $pathFromApp（作業フォルダ ${File(".").absolutePath}）")

    private val host = "100.86.35.27"

    @Test
    fun `通信先の定数は畜生道の1つだけで、URLはそこから組み立てる`() {
        assertEquals("http://$host:3791", VoiceCleanerEndpoint.BASE_URL)
        assertEquals("${VoiceCleanerEndpoint.BASE_URL}/api/convert", VoiceCleanerEndpoint.CONVERT_URL)
        assertEquals("${VoiceCleanerEndpoint.BASE_URL}/api/convert/stream", VoiceCleanerEndpoint.CONVERT_STREAM_URL)
        assertEquals("${VoiceCleanerEndpoint.BASE_URL}/api/learn", VoiceCleanerEndpoint.LEARN_URL)
        assertEquals("${VoiceCleanerEndpoint.BASE_URL}/api/dictionary", VoiceCleanerEndpoint.DICTIONARY_URL)
    }

    @Test
    fun `辞書の取得は GET だけで、書き込みの口は convert（一括・小出し）と learn の POST のみ`() {
        val source = resolve("src/main/java/com/kazumaproject/markdownhelperkeyboard/voicecleaner/ConvertClient.kt").readText()
        val methods = Regex("""requestMethod = "(\w+)"""").findAll(source).map { it.groupValues[1] }.toList()
        assertEquals(listOf("POST", "POST", "GET", "POST"), methods)
        val urls = Regex("""URL\(VoiceCleanerEndpoint\.(\w+)\)""").findAll(source).map { it.groupValues[1] }.toList()
        assertEquals(listOf("CONVERT_URL", "CONVERT_STREAM_URL", "DICTIONARY_URL", "LEARN_URL"), urls)
    }

    @Test
    fun `voicecleaner パッケージで http の宛先を書いてよいのは Endpoint ファイルだけ`() {
        val dir = resolve("src/main/java/com/kazumaproject/markdownhelperkeyboard/voicecleaner")
        val urlLiteral = Regex("""https?://""")
        val offenders = dir.listFiles { f -> f.extension == "kt" }!!
            .filter { it.name != "VoiceCleanerEndpoint.kt" }
            .filter { urlLiteral.containsMatchIn(it.readText()) }
            .map { it.name }
        assertTrue("宛先を直書きしているファイル: $offenders", offenders.isEmpty())

        val endpointSource = File(dir, "VoiceCleanerEndpoint.kt").readText()
        val literals = Regex("""const val \w+ = "https?://[^"]*"""").findAll(endpointSource).toList()
        assertEquals("http:// の定数は BASE_URL の1つだけ", 1, literals.size)
        assertTrue(literals.single().value.contains("BASE_URL"))
    }

    @Test
    fun `アプリ全体で通信コードを持つのは ConvertClient だけ`() {
        val root = resolve("src/main/java")
        val networkApis = Regex("""HttpURLConnection|HttpsURLConnection|openConnection\(|OkHttp|java\.net\.URL\b""")
        val offenders = root.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { networkApis.containsMatchIn(it.readText()) }
            .map { it.name }
            .toList()
        assertEquals(listOf("ConvertClient.kt"), offenders)
    }

    @Test
    fun `network_security_config は平文をこのホストだけに許す`() {
        val xml = resolve("src/main/res/xml/network_security_config.xml").readText()
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        assertTrue(xml.contains("""<base-config cleartextTrafficPermitted="false" />"""))
        val domains = Regex("""<domain[^>]*>([^<]+)</domain>""").findAll(xml).map { it.groupValues[1].trim() }.toList()
        assertEquals(listOf(host), domains)
        assertEquals(1, Regex("<domain-config").findAll(xml).count())
        assertTrue(xml.contains("""includeSubdomains="false""""))
        assertEquals(host, java.net.URI(VoiceCleanerEndpoint.BASE_URL).host)
    }

    @Test
    fun `manifest は INTERNET を持ち、全体の平文許可は持たない`() {
        val manifest = resolve("src/main/AndroidManifest.xml").readText()
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        assertTrue(manifest.contains("android.permission.INTERNET"))
        assertFalse(manifest.contains("usesCleartextTraffic"))
        assertTrue(manifest.contains("""android:networkSecurityConfig="@xml/network_security_config""""))
    }
}

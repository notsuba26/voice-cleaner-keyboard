package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DictionaryJsonTest {

    @Test
    fun `entries を from と to で読む（tier と note は無視）`() {
        val raw = """
            {"version":1,"note":"x","entries":[
              {"from":"ウィスパーラージュ","to":"Whisper Large","tier":"auto","note":""},
              {"from":"開業","to":"回収","tier":"candidate"}
            ],"unknownPatterns":[{"pattern":"abc","note":""}]}
        """.trimIndent()
        assertEquals(
            listOf(
                DictionaryEntry("ウィスパーラージュ", "Whisper Large"),
                DictionaryEntry("開業", "回収"),
            ),
            DictionaryJson.parseEntries(raw)
        )
    }

    @Test
    fun `エスケープと Unicode を読める`() {
        val raw = "{\"entries\":[{\"from\":\"a\\\"b\",\"to\":\"\\u3042\\n\"}]}"
        assertEquals(listOf(DictionaryEntry("a\"b", "あ")), DictionaryJson.parseEntries(raw))
    }

    @Test
    fun `空白だけ・文字列でない・オブジェクトでない要素は捨てる`() {
        val raw = """{"entries":[{"from":" ","to":"x"},{"from":"a","to":""},{"from":1,"to":"x"},"str",null,{"from":" 良 ","to":" よ "}]}"""
        assertEquals(listOf(DictionaryEntry("良", "よ")), DictionaryJson.parseEntries(raw))
    }

    @Test
    fun `entries が空なら空のリスト`() {
        assertEquals(emptyList<DictionaryEntry>(), DictionaryJson.parseEntries("""{"entries":[]}"""))
    }

    @Test
    fun `壊れた応答は null`() {
        assertNull(DictionaryJson.parseEntries(null))
        assertNull(DictionaryJson.parseEntries(""))
        assertNull(DictionaryJson.parseEntries("not json"))
        assertNull(DictionaryJson.parseEntries("[1,2]"))
        assertNull(DictionaryJson.parseEntries("""{"version":1}"""))
        assertNull(DictionaryJson.parseEntries("""{"entries":"x"}"""))
        assertNull(DictionaryJson.parseEntries("""{"entries":[{"from":"a""")) // 途中で切れた
    }

    @Test
    fun `取り込み記録の JSON は往復できる`() {
        val pairs = setOf(WordKey("引用\"符\\", "いんよう"), WordKey("改行\nあり", "かいぎょう"), WordKey("開業", "かいぎょう"))
        assertEquals(pairs, ImportedPairsJson.decode(ImportedPairsJson.encode(pairs)))
        assertEquals("[]", ImportedPairsJson.encode(emptySet()))
    }

    @Test
    fun `取り込み記録が壊れていたら空として扱う`() {
        assertEquals(emptySet<WordKey>(), ImportedPairsJson.decode(null))
        assertEquals(emptySet<WordKey>(), ImportedPairsJson.decode("garbage"))
        assertEquals(emptySet<WordKey>(), ImportedPairsJson.decode("""{"w":"a"}"""))
        assertEquals(
            setOf(WordKey("a", "b")),
            ImportedPairsJson.decode("""[{"w":"a","r":"b"},{"w":"","r":"x"},{"w":1},"s"]""")
        )
    }
}

package com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StageStreamTest {

    private fun readAll(lines: List<String>): List<StreamEvent> {
        val reader = SseLineReader()
        return lines.mapNotNull { reader.line(it) }.mapNotNull { (name, data) -> StreamEventJson.parse(name, data) }
    }

    private fun resource(name: String): List<String> =
        javaClass.getResourceAsStream("/voicecleaner/stage/$name")!!.bufferedReader(Charsets.UTF_8).readLines()

    @Test
    fun `SSE は空行で1件にまとまり、コメント行と CRLF を扱える`() {
        val reader = SseLineReader()
        assertNull(reader.line(": keep-alive"))
        assertNull(reader.line("event: chunk\r"))
        assertNull(reader.line("data: {\"a\":1,"))
        assertNull(reader.line("data:\"b\":2}"))
        assertEquals("chunk" to "{\"a\":1,\n\"b\":2}", reader.line(""))
        assertNull(reader.line(""))
        assertNull(reader.line("data: x"))
        assertEquals("message" to "x", reader.line(""))
    }

    @Test
    fun `サーバーの input 方式の実際の出力を読み取れる`() {
        // test/resources の server-input.sse は voice-cleaner サーバー（stream.js、偽AI）から実際に取った出力
        val events = readAll(resource("server-input.sse"))
        val start = events[0] as StreamEvent.Start
        assertEquals("input", start.mode)
        assertEquals(listOf(0 until 12, 12 until 22, 22 until 32), start.segments)
        val chunks = events.filterIsInstance<StreamEvent.Chunk>()
        assertEquals(3, chunks.size)
        assertEquals("machine", chunks[0].stage)
        assertEquals(0 until 12, chunks[0].src)
        val final = events.filterIsInstance<StreamEvent.Final>().single()
        assertEquals("◆今日は晴れですね。明日は雨みたいです。傘を持っていきます。", final.text)
        assertTrue(events.last() is StreamEvent.Done)
    }

    @Test
    fun `input 方式の仮表示は区切りごとに置き換わり、AI段が来たら機械段より優先する`() {
        val source = "えーと今日は晴れですね。明日は雨みたいです。傘を持っていきます。"
        val asm = StreamAssembler(source)
        val events = readAll(resource("server-input.sse"))
        asm.onStart(events[0] as StreamEvent.Start)
        assertEquals(source, asm.text())
        val chunks = events.filterIsInstance<StreamEvent.Chunk>()
        assertTrue(asm.onChunk(chunks[0]))
        assertEquals("今日は晴れですね。明日は雨みたいです。傘を持っていきます。", asm.text())
        assertEquals(StageSpan.Style.PROVISIONAL_MACHINE, asm.spans()[0].style)
        assertEquals(StageSpan.Style.PLAIN, asm.spans()[1].style)

        val ai = StreamEvent.Chunk(seq = 4, stage = "ai", src = 12 until 22, out = null, text = "明日は雨のようです。")
        assertTrue(asm.onChunk(ai))
        assertEquals("今日は晴れですね。明日は雨のようです。傘を持っていきます。", asm.text())
        // 遅れて来た機械段で AI段を上書きしない
        assertTrue(!asm.onChunk(chunks[1]))
        assertEquals(listOf(StageSpan.Style.PROVISIONAL_MACHINE, StageSpan.Style.PROVISIONAL_AI, StageSpan.Style.PLAIN), asm.spans().map { it.style })
    }

    @Test
    fun `ai 方式の仮表示は整えた後の文を前から足していく`() {
        val source = "えーと今日は晴れですね。明日は雨みたいです。"
        val asm = StreamAssembler(source)
        val events = readAll(resource("server-ai.sse"))
        for (e in events) {
            when (e) {
                is StreamEvent.Start -> asm.onStart(e)
                is StreamEvent.Chunk -> asm.onChunk(e)
                else -> Unit
            }
        }
        assertEquals("◆今日は晴れですね。明日は雨みたいです。", asm.text())
        assertEquals(StageSpan.Style.PROVISIONAL_AI, asm.spans().single().style)
        val final = events.filterIsInstance<StreamEvent.Final>().single()
        assertEquals(asm.text(), final.text)
    }

    @Test
    fun `壊れた中身や知らない名前は読み飛ばし、範囲の外れた仮の結果は使わない`() {
        assertNull(StreamEventJson.parse("chunk", "{not json"))
        assertNull(StreamEventJson.parse("ping", "{}"))
        assertNull(StreamEventJson.parse("chunk", "{\"seq\":1}"))
        val asm = StreamAssembler("あいうえお")
        assertTrue(!asm.onChunk(StreamEvent.Chunk(0, "machine", src = 1 until 3, out = null, text = "X")))
        assertEquals("あいうえお", asm.text())
        // 区切りの範囲が元の文を覆わない start は無視して、全体1つのまま
        asm.onStart(StreamEvent.Start("input", 5, listOf(0 until 2)))
        assertTrue(asm.onChunk(StreamEvent.Chunk(0, "machine", src = 0 until 5, out = null, text = "アイウエオ")))
        assertEquals("アイウエオ", asm.text())
    }

    @Test
    fun `final は AI段が空なら機械段を使い、どちらも空なら error にする`() {
        assertEquals("整えた", (StreamEventJson.parse("final", "{\"text\":\"整えた\",\"aiPolished\":\"\"}") as StreamEvent.Final).text)
        assertEquals("機械", (StreamEventJson.parse("final", "{\"cleaned\":\"機械\"}") as StreamEvent.Final).text)
        assertTrue(StreamEventJson.parse("final", "{\"text\":\"  \"}") is StreamEvent.Error)
        assertEquals("辞書を読み込めませんでした", (StreamEventJson.parse("error", "{\"message\":\"辞書を読み込めませんでした\"}") as StreamEvent.Error).message)
    }
}

package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * /api/learn のリクエスト JSON 組み立てとレスポンス JSON パースの単体テスト。
 */
class LearnJsonTest {

    @Test
    fun リクエスト_通常ペアをtier付きで組み立てる() {
        val json = LearnJson.buildRequest(listOf(LearnPair("良い", "よい")), "auto")
        assertEquals("{\"pairs\":[{\"from\":\"良い\",\"to\":\"よい\",\"tier\":\"auto\"}]}", json)
    }

    @Test
    fun リクエスト_複数ペアはカンマ区切りで並ぶ() {
        val json = LearnJson.buildRequest(
            listOf(LearnPair("a", "b"), LearnPair("c", "d")),
            "candidate"
        )
        assertEquals(
            "{\"pairs\":[" +
                "{\"from\":\"a\",\"to\":\"b\",\"tier\":\"candidate\"}," +
                "{\"from\":\"c\",\"to\":\"d\",\"tier\":\"candidate\"}" +
                "]}",
            json
        )
    }

    @Test
    fun リクエスト_tierはautoかcandidate以外ならcandidateへ寄せる() {
        val json = LearnJson.buildRequest(listOf(LearnPair("a", "b")), "weird")
        assertEquals(
            "{\"pairs\":[{\"from\":\"a\",\"to\":\"b\",\"tier\":\"candidate\"}]}",
            json
        )
    }

    @Test
    fun リクエスト_引用符と改行はエスケープされる() {
        val json = LearnJson.buildRequest(listOf(LearnPair("a\"b\\c", "d\ne")), "auto")
        assertEquals(
            "{\"pairs\":[{\"from\":\"a\\\"b\\\\c\",\"to\":\"d\\ne\",\"tier\":\"auto\"}]}",
            json
        )
    }

    @Test
    fun レスポンス_通常形を復元する() {
        val response = LearnJson.parseResponse("{\"ok\":true,\"added\":2,\"skipped\":1,\"count\":10}")
        assertEquals(LearnResponse(ok = true, added = 2, skipped = 1, count = 10), response)
    }

    @Test
    fun レスポンス_数値の前後に空白があっても復元する() {
        val response = LearnJson.parseResponse("{ \"ok\": true, \"added\": 1, \"skipped\": 0, \"count\": 5 }")
        assertEquals(LearnResponse(ok = true, added = 1, skipped = 0, count = 5), response)
    }

    @Test
    fun レスポンス_欠けている項目は0として復元する() {
        val response = LearnJson.parseResponse("{\"ok\":true}")
        assertEquals(LearnResponse(ok = true, added = 0, skipped = 0, count = 0), response)
    }

    @Test
    fun レスポンス_破損や不整合はnull() {
        assertNull(LearnJson.parseResponse(null))
        assertNull(LearnJson.parseResponse(""))
        assertNull(LearnJson.parseResponse("not json"))
        assertNull(LearnJson.parseResponse("[1,2]"))
        assertNull(LearnJson.parseResponse("{\"added\":1}"))
        assertNull(LearnJson.parseResponse("{\"ok\":\"yes\"}"))
    }
}

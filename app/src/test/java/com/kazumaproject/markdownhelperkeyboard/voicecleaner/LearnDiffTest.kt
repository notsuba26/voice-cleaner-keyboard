package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * LearnDiff（編集差分から辞書ペアを抽出する純粋ロジック）の単体テスト。
 */
class LearnDiffTest {

    @Test
    fun 正常系_日本語の一部を直すとその部分だけが出る() {
        // 接尾辞『い天気です』も共通のため、差分は『良』→『よ』に縮む
        val pair = LearnDiff.extract("今日は良い天気です", "今日はよい天気です")
        assertEquals(LearnPair("良", "よ"), pair)
    }

    @Test
    fun 正常系_末尾が一致しない例文なら複数文字のまま取れる() {
        val pair = LearnDiff.extract("今日は晴天です", "今日は曇天です")
        assertEquals(LearnPair("晴", "曇"), pair)
    }

    @Test
    fun 正常系_接頭辞と接尾辞が混ざっていても中身だけ取れる() {
        val pair = LearnDiff.extract("これはテストです", "これは本番です")
        assertEquals(LearnPair("テスト", "本番"), pair)
    }

    @Test
    fun 変更なし_編集しなければnull() {
        assertNull(LearnDiff.extract("そのまま", "そのまま"))
    }

    @Test
    fun 変更なし_編集なしでも元文との差分があればフォールバックする() {
        val pair = LearnDiff.extract(after = "犬", edited = "犬", before = "いぬ")
        assertEquals(LearnPair("いぬ", "犬"), pair)
    }

    @Test
    fun 空文字_編集後が空や空白のみならnull() {
        assertNull(LearnDiff.extract("元の文", ""))
        assertNull(LearnDiff.extract("元の文", null))
        assertNull(LearnDiff.extract("元の文", "   "))
    }

    @Test
    fun 空文字_変換後が空でも元文との編集差分から取れる() {
        val pair = LearnDiff.extract(after = "", edited = "修正後", before = "修正前")
        assertEquals(LearnPair("前", "後"), pair)
    }

    @Test
    fun 上限_丁度40文字なら登録できる() {
        val from = "あ".repeat(40)
        val to = "い".repeat(40)
        val pair = LearnDiff.extract(from, to)
        assertEquals(LearnPair(from, to), pair)
    }

    @Test
    fun 上限_41文字以上はnull() {
        val from = "あ".repeat(41)
        val to = "い".repeat(10)
        assertNull(LearnDiff.extract(from, to))
    }

    @Test
    fun 境界_中間への挿入はfromが空になるためnull() {
        // "おはようございます" → "おはようでございます" は挿入扱いになり from が空になる
        assertNull(LearnDiff.extract("おはようございます", "おはようでございます"))
        // "猫" → "黒猫" も同様
        assertNull(LearnDiff.extract("猫", "黒猫"))
    }

    @Test
    fun 境界_前後が完全一致するケースはnull() {
        // 共通接頭辞・接尾辞で全部消えるケース
        assertNull(LearnDiff.extract("abc", "abc"))
    }

    @Test
    fun 前後一致_先頭だけ直す() {
        val pair = LearnDiff.extract("昨日は寒かった", "きのうは寒かった")
        assertEquals(LearnPair("昨日", "きのう"), pair)
    }

    @Test
    fun 前後一致_前後どちらも違う長い修正でも全体が1ペアになる() {
        val pair = LearnDiff.extract("天気", "今日の天気予報")
        assertEquals(LearnPair("天気", "今日の天気予報"), pair)
    }

    @Test
    fun 空白のみ_差分が空白だけならnull() {
        // "a b" → "a  b" の差分は空白のみ
        assertNull(LearnDiff.extract("a b", "a  b"))
    }

    @Test
    fun trim_差分の端に付いた空白はserver側と同じく落とす() {
        // 差分は " 良" → "よ" だが、trim して "良" として登録する
        val pair = LearnDiff.extract("あ 良い", "あよい")
        assertEquals(LearnPair("良", "よ"), pair)
    }
}

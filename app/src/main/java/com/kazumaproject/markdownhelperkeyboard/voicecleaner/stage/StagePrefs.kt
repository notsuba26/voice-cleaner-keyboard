package com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage

import android.content.Context
import android.content.SharedPreferences

/**
 * 整形ステージの設定と回数を端末の中（SharedPreferences）だけに持つ。
 * 回数は数だけで、文の中身は保存しない・送らない。
 */
class StagePrefs(context: Context) : StageSettings, StageCounterStore {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override var animationOn: Boolean
        get() = prefs.getBoolean(KEY_ANIMATION, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ANIMATION, value).apply()
        }

    override val autoReturnMs: Long
        get() = prefs.getLong(KEY_AUTO_RETURN_MS, DEFAULT_AUTO_RETURN_MS)

    override val streamMode: String
        get() = if (prefs.getString(KEY_STREAM_MODE, "input") == "ai") "ai" else "input"

    override fun increment(counter: StageCounter) {
        val key = keyOf(counter)
        prefs.edit().putLong(key, prefs.getLong(key, 0L) + 1L).apply()
    }

    override fun counts(): StageCounts = StageCounts(
        polished = prefs.getLong(keyOf(StageCounter.POLISHED), 0L),
        rejected = prefs.getLong(keyOf(StageCounter.REJECTED), 0L),
        handFixed = prefs.getLong(keyOf(StageCounter.HAND_FIXED), 0L),
    )

    private fun keyOf(counter: StageCounter): String = when (counter) {
        StageCounter.POLISHED -> KEY_COUNT_POLISHED
        StageCounter.REJECTED -> KEY_COUNT_REJECTED
        StageCounter.HAND_FIXED -> KEY_COUNT_HAND_FIXED
    }

    companion object {
        const val FILE = "voice_cleaner_stage"
        const val KEY_ANIMATION = "animation_on"
        const val KEY_AUTO_RETURN_MS = "auto_return_ms"
        const val KEY_STREAM_MODE = "stream_mode"
        const val KEY_COUNT_POLISHED = "count_polished"
        const val KEY_COUNT_REJECTED = "count_rejected"
        const val KEY_COUNT_HAND_FIXED = "count_hand_fixed"

        /** 入れた後の画面を出しておく時間（未決：のつばの判断で変える）。 */
        const val DEFAULT_AUTO_RETURN_MS = 4_000L
    }
}

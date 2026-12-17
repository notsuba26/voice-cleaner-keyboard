package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import android.content.Context
import com.kazumaproject.markdownhelperkeyboard.short_cut.ShortcutType

/** 「一度だけ」を覚えておく印。 */
interface OnceFlag {
    fun isDone(): Boolean
    fun markDone()
}

/** SharedPreferences に印を持つ。設定のバックアップ対象にはしない（端末ごとに1回）。 */
class PrefsOnceFlag(context: Context, private val key: String) : OnceFlag {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun isDone(): Boolean = prefs.getBoolean(key, false)

    override fun markDone() {
        prefs.edit().putBoolean(key, true).apply()
    }

    companion object {
        private const val PREFS_NAME = "voice_cleaner"
    }
}

/**
 * 既存ユーザーのツールバーにも Voice Cleaner の3ボタンを出すための、初回だけの追加。
 * ツールバーの並びは DB に保存済みで、新しいボタンは自動では出ないため。
 * 一度でも実行したら印を立て、以後は何もしない（ユーザーが消したボタンは復活させない）。
 */
object VoiceCleanerShortcutMigration {
    const val FLAG_KEY = "toolbar_buttons_added_v1"

    val BUTTONS: List<ShortcutType> = listOf(
        ShortcutType.VC_POLISH,
        ShortcutType.VC_UNDO_POLISH,
        ShortcutType.VC_CORRECT,
    )

    /** 現在の並びの末尾に、まだ無いボタンを足した並び。 */
    fun withButtons(current: List<ShortcutType>): List<ShortcutType> =
        current + BUTTONS.filter { it !in current }

    /**
     * 印が立っていなければ並びを読み、ボタンを足して保存し、印を立てる。
     * 並びの保存に失敗（例外）したときは印を立てない。次の起動でやり直す。
     */
    suspend fun runOnce(
        flag: OnceFlag,
        load: suspend () -> List<ShortcutType>,
        save: suspend (List<ShortcutType>) -> Unit,
    ) {
        if (flag.isDone()) return
        val current = load()
        // 並びが空なら初期化前。ここで保存すると既定の並びが入らなくなるので、何もしない
        if (current.isEmpty()) return
        val next = withButtons(current)
        if (next != current) save(next)
        flag.markDone()
    }
}

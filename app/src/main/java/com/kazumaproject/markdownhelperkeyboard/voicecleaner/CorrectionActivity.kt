package com.kazumaproject.markdownhelperkeyboard.voicecleaner

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.kazumaproject.markdownhelperkeyboard.converter.engine.KanaKanjiEngine
import com.kazumaproject.markdownhelperkeyboard.repository.UserDictionaryRepository
import com.google.android.material.button.MaterialButton
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * 「直して辞書へ」の窓。直前の「整える」の前後の文を見せ、整えた後の文を直してもらい、
 * 直した部分（[LearnDiff] が拾った 1 組）をチェックして Voice Cleaner の辞書へ送る。
 *
 * 呼び出しは [EXTRA_BEFORE]・[EXTRA_AFTER] だけ。直前の整えが無いときは、
 * 呼ぶ側（[VoiceCleanerController.correct]）が窓を開かず一言出すので、空の窓は出ない。
 */
@AndroidEntryPoint
class CorrectionActivity : AppCompatActivity() {

    // 登録に成功した組を Sumire のユーザー辞書にも入れるため
    @Inject
    lateinit var userDictionaryRepository: UserDictionaryRepository

    @Inject
    lateinit var kanaKanjiEngineProvider: dagger.Lazy<KanaKanjiEngine>

    companion object {
        const val EXTRA_BEFORE = "before"
        const val EXTRA_AFTER = "after"
    }

    private lateinit var editedView: EditText
    private lateinit var useCheckBox: CheckBox
    private lateinit var fromView: EditText
    private lateinit var toView: EditText
    private lateinit var autoCheckBox: CheckBox
    private lateinit var statusView: TextView
    private lateinit var registerButton: MaterialButton
    private lateinit var closeButton: MaterialButton

    private var beforeText: String = ""
    private var afterText: String = ""

    /** ユーザーが from/to を直接書き換えたら、文の編集による自動更新を止める。 */
    private var pairTouched = false
    private var updatingPairFields = false
    private var sending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        beforeText = intent.getStringExtra(EXTRA_BEFORE).orEmpty()
        afterText = intent.getStringExtra(EXTRA_AFTER).orEmpty()
        if (beforeText.isBlank() && afterText.isBlank()) {
            toast(VoiceCleanerMessages.NOTHING_TO_CORRECT)
            finish()
            return
        }

        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val gap = (8 * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val scroll = ScrollView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            clipToPadding = false
            addView(root)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        root.addView(label("直して辞書へ", sizeSp = 20f, topGap = 0))
        root.addView(
            label(
                "「整える」の結果を直してください。直した部分が、辞書に登録する組になります。",
                sizeSp = 13f, topGap = gap, secondary = true
            )
        )

        root.addView(label("整える前の文", sizeSp = 12f, topGap = gap * 2, secondary = true))
        root.addView(
            TextView(this).apply {
                text = beforeText.take(300)
                setTextIsSelectable(true)
            }
        )

        root.addView(label("整えた後の文（ここを直せます）", sizeSp = 12f, topGap = gap * 2, secondary = true))
        editedView = EditText(this).apply {
            setText(afterText)
            minLines = 2
        }
        root.addView(editedView)

        root.addView(label("辞書に登録する組", sizeSp = 12f, topGap = gap * 2, secondary = true))
        useCheckBox = CheckBox(this).apply {
            text = "この組を辞書に登録する"
            isChecked = true
        }
        root.addView(useCheckBox)

        val pairRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fromView = EditText(this).apply {
            hint = "直す前（整えた後の文の一部）"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val arrow = TextView(this).apply {
            text = "→"
            setPadding(gap, 0, gap, 0)
        }
        toView = EditText(this).apply {
            hint = "直した後"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        pairRow.addView(fromView)
        pairRow.addView(arrow)
        pairRow.addView(toView)
        root.addView(pairRow)

        statusView = label("", sizeSp = 12f, topGap = 0, secondary = true)
        root.addView(statusView)

        autoCheckBox = CheckBox(this).apply {
            text = "次から自動で置き換える（外すと「候補」として登録）"
            isChecked = true
        }
        root.addView(autoCheckBox)

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, gap * 2, 0, 0)
        }
        registerButton = MaterialButton(this).apply {
            text = "辞書に登録"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { register() }
        }
        closeButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "閉じる"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = gap
            }
            setOnClickListener { finish() }
        }
        buttonRow.addView(registerButton)
        buttonRow.addView(closeButton)
        root.addView(buttonRow)

        setContentView(scroll)

        val pairWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!updatingPairFields) pairTouched = true
                refreshStatus()
            }
        }
        fromView.addTextChangedListener(pairWatcher)
        toView.addTextChangedListener(pairWatcher)
        editedView.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!pairTouched) refreshPairFields()
            }
        })
        refreshPairFields()
    }

    /** 直した文から、辞書に登録する組を計算して from/to へ入れる。 */
    private fun refreshPairFields() {
        val pair = LearnDiff.extract(afterText, editedView.text.toString(), beforeText)
        updatingPairFields = true
        fromView.setText(pair?.from.orEmpty())
        toView.setText(pair?.to.orEmpty())
        updatingPairFields = false
        refreshStatus()
    }

    private fun currentPair(): LearnPair? {
        val from = fromView.text.toString().trim()
        val to = toView.text.toString().trim()
        if (from.isEmpty() || to.isEmpty() || from == to) return null
        if (from.length > LearnDiff.MAX_CHARS || to.length > LearnDiff.MAX_CHARS) return null
        return LearnPair(from, to)
    }

    private fun refreshStatus() {
        statusView.text = if (currentPair() == null) {
            "登録できる組がありません。整えた後の文を直すと、自動で入ります（各${LearnDiff.MAX_CHARS}字まで）。"
        } else {
            ""
        }
    }

    private fun register() {
        if (sending) return
        if (!useCheckBox.isChecked) {
            toast("登録する組にチェックが入っていません")
            return
        }
        val pair = currentPair()
        if (pair == null) {
            toast("登録できる組がありません。整えた後の文を直してください")
            return
        }
        val tier = if (autoCheckBox.isChecked) LearnJson.TIER_AUTO else LearnJson.TIER_CANDIDATE

        sending = true
        registerButton.isEnabled = false
        closeButton.isEnabled = false
        Thread {
            val outcome = ConvertClient.learn(listOf(pair), tier)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                sending = false
                registerButton.isEnabled = true
                closeButton.isEnabled = true
                when (outcome) {
                    is ConvertClient.LearnOutcome.Ok -> addToSumireAndFinish(pair, outcome.response.added)
                    is ConvertClient.LearnOutcome.Fail ->
                        toast("登録できませんでした：${outcome.reason.take(60)}")
                }
            }
        }.start()
    }

    /**
     * サーバーへの登録は成功済み。同じ組を Sumire のユーザー辞書にも入れる
     * （読みを決められない組は入れない。サーバー登録は成功のまま）。
     */
    private fun addToSumireAndFinish(pair: LearnPair, serverAdded: Int) {
        lifecycleScope.launch {
            val sync = createDictionarySync(applicationContext, userDictionaryRepository) {
                kanaKanjiEngineProvider.get()
            }
            val sumire = try {
                val result = sync.addLearned(listOf(pair))
                when {
                    result.added > 0 -> "Sumire の辞書にも入れました"
                    result.skipped > 0 -> "読みを決められないので Sumire の辞書には入れていません"
                    else -> "Sumire の辞書には、すでにあります"
                }
            } catch (e: Exception) {
                "Sumire の辞書には入れられませんでした"
            }
            toast("辞書に登録しました（追加${serverAdded}件）。$sumire")
            finish()
        }
    }

    private fun label(text: String, sizeSp: Float, topGap: Int, secondary: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setPadding(0, topGap, 0, 0)
            if (secondary) {
                val attr = TypedValue()
                if (theme.resolveAttribute(android.R.attr.textColorSecondary, attr, true)) {
                    val color = if (attr.resourceId != 0) getColor(attr.resourceId) else attr.data
                    setTextColor(color)
                }
            }
        }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}

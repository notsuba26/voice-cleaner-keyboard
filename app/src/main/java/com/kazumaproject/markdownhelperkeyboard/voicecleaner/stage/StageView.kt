package com.kazumaproject.markdownhelperkeyboard.voicecleaner.stage

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.CharacterStyle
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.UnderlineSpan
import android.text.style.UpdateAppearance
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * 整形ステージの画面。キーボード領域（keyboardContainer）の上に重ね、「整える」の間だけ出す。
 * 見た目だけを持ち、判断はすべて [StageController] が行う。
 * 他アプリの入力欄には何も描かない（IME から描けるのはキーボード領域だけ）。
 *
 * Material のテーマに頼らない部品（TextView・Switch・ProgressBar）だけで組む。
 */
@SuppressLint("ViewConstructor", "UseSwitchCompatOrMaterialCode")
class StageView(context: Context) : FrameLayout(context) {

    /** ボタンとタップの行き先。IMEService が [StageController] につなぐ。 */
    interface Listener {
        fun onStageTapped()
        fun onEditTapped(index: Int)
        fun onCommit()
        fun onCancel()
        fun onUndo()
        fun onCorrect()
        fun onBackToKeyboard()
        fun onAnimationToggled(on: Boolean)
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    private val bg = if (night) 0xFF1E1F22.toInt() else 0xFFF4F5F7.toInt()
    private val fg = if (night) 0xFFE8E8EA.toInt() else 0xFF202124.toInt()
    private val sub = if (night) 0xFF9AA0A6.toInt() else 0xFF5F6368.toInt()
    private val accent = if (night) 0xFF8AB4F8.toInt() else 0xFF1A73E8.toInt()
    private val strike = if (night) 0xFFF28B82.toInt() else 0xFFD93025.toInt()
    private val newBg = if (night) 0x338AB4F8 else 0x331A73E8
    private val changedBg = if (night) 0x1F8AB4F8 else 0x141A73E8

    private val noteView = TextView(context).apply {
        setTextColor(sub)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
    }
    private val countsView = TextView(context).apply {
        setTextColor(sub)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
    }
    private val animationSwitch = Switch(context).apply {
        text = "演出"
        setTextColor(sub)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
    }
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = true
    }
    private val textView = TextView(context).apply {
        setTextColor(fg)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        setLineSpacing(0f, 1.25f)
        movementMethod = LinkMovementMethod.getInstance()
        highlightColor = Color.TRANSPARENT
    }
    private val scroll = ScrollView(context).apply {
        isFillViewport = true
        addView(textView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    private val buttons = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }

    private var fadeAnimator: ValueAnimator? = null
    private var suppressSwitch = false

    init {
        setBackgroundColor(bg)
        isClickable = true // 下のキーボードへタップを通さない
        val pad = dp(12)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(8), pad, dp(8))
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(noteView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(animationSwitch)
        }
        column.addView(header)
        column.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        column.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        column.addView(countsView)
        column.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(column, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val tap = OnClickListener { listener?.onStageTapped() }
        setOnClickListener(tap)
        textView.setOnClickListener(tap)
        animationSwitch.setOnCheckedChangeListener { _: CompoundButton, on: Boolean ->
            if (!suppressSwitch) listener?.onAnimationToggled(on)
        }
        visibility = View.GONE
    }

    fun show(screen: StageScreen) {
        visibility = View.VISIBLE
        noteView.text = screen.note.orEmpty()
        suppressSwitch = true
        animationSwitch.isChecked = screen.animationOn
        suppressSwitch = false
        progress.visibility = if (screen.phase == StagePhase.WAITING || screen.phase == StagePhase.STREAMING) View.VISIBLE else View.INVISIBLE
        countsView.text = "整えた ${screen.counts.polished}　やめた・戻した ${screen.counts.rejected}　手で直した ${screen.counts.handFixed}"
        textView.text = buildText(screen)
        textView.contentDescription = StageRender.visibleText(screen.spans)
        setButtons(screen.phase)
    }

    fun hide() {
        fadeAnimator?.cancel()
        fadeAnimator = null
        visibility = View.GONE
    }

    private fun buildText(screen: StageScreen): CharSequence {
        fadeAnimator?.cancel()
        val sb = SpannableStringBuilder()
        val fades = mutableListOf<FadeInSpan>()
        for (span in screen.spans) {
            val start = sb.length
            sb.append(span.text)
            val end = sb.length
            if (start == end) continue
            when (span.style) {
                StageSpan.Style.PLAIN -> Unit
                StageSpan.Style.STRIKE -> {
                    sb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(strike), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                StageSpan.Style.NEW -> {
                    val fade = FadeInSpan(accent)
                    fades += fade
                    sb.setSpan(fade, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(BackgroundColorSpan(newBg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                StageSpan.Style.CHANGED -> {
                    sb.setSpan(BackgroundColorSpan(changedBg), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                StageSpan.Style.GONE, StageSpan.Style.REVERTED_HINT -> {
                    sb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(sub), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(RelativeSizeSpan(0.85f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                StageSpan.Style.REVERTED_ORIGINAL -> {
                    sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                StageSpan.Style.PROVISIONAL_MACHINE -> {
                    sb.setSpan(ForegroundColorSpan(sub), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                StageSpan.Style.PROVISIONAL_AI -> {
                    sb.setSpan(ForegroundColorSpan(accent), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            if (span.editIndex >= 0 && (screen.phase == StagePhase.REVIEW || screen.phase == StagePhase.ANIMATING)) {
                val index = span.editIndex
                sb.setSpan(object : ClickableSpan() {
                    override fun onClick(widget: View) {
                        listener?.onEditTapped(index)
                    }

                    override fun updateDrawState(ds: TextPaint) = Unit // 見た目は上の印のまま
                }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        if (fades.isNotEmpty()) {
            fadeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 120L
                addUpdateListener { a ->
                    val v = a.animatedValue as Float
                    fades.forEach { it.alpha = v }
                    textView.invalidate()
                }
                start()
            }
        }
        return sb
    }

    private fun setButtons(phase: StagePhase) {
        buttons.removeAllViews()
        when (phase) {
            StagePhase.WAITING, StagePhase.STREAMING -> addButton("中止", primary = false) { listener?.onCancel() }
            StagePhase.ANIMATING -> {
                addButton("やめる", primary = false) { listener?.onCancel() }
                addButton("飛ばす", primary = false) { listener?.onStageTapped() }
            }
            StagePhase.REVIEW -> {
                addButton("やめる", primary = false) { listener?.onCancel() }
                addButton("これで入れる", primary = true) { listener?.onCommit() }
            }
            StagePhase.COMMITTED -> {
                addButton("整える前に戻す", primary = false) { listener?.onUndo() }
                addButton("直して辞書へ", primary = false) { listener?.onCorrect() }
                addButton("キーボードへ戻る", primary = true) { listener?.onBackToKeyboard() }
            }
        }
    }

    private fun addButton(label: String, primary: Boolean, onClick: () -> Unit) {
        val outValue = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
        val b = TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(if (primary) accent else fg)
            if (primary) setTypeface(typeface, Typeface.BOLD)
            minHeight = dp(44)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            if (outValue.resourceId != 0) setBackgroundResource(outValue.resourceId)
            isClickable = true
            setOnClickListener { onClick() }
        }
        buttons.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    /** 新しく出てきた文字をふわっと出すための色（透明度を動かす）。 */
    private class FadeInSpan(private val color: Int) : CharacterStyle(), UpdateAppearance {
        var alpha: Float = 0f
        override fun updateDrawState(tp: TextPaint) {
            val a = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
            tp.color = (color and 0x00FFFFFF) or (a shl 24)
        }
    }
}

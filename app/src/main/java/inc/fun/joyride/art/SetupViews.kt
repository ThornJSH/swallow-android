// Adapted for Skydroid from nOS setup. Copyright 2026 Fun Limited Liability Company.
// Changed for SWallow in December 2026: new first page, pictures, API key page, texts and line breaks.
// SPDX-License-Identifier: Apache-2.0
package inc.`fun`.joyride.art

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.text.LineBreakConfig
import android.graphics.text.LineBreaker
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.InputType
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.*
import inc.`fun`.joyride.AccessGuide
import inc.`fun`.joyride.R
import kotlin.math.roundToInt

internal fun Context.dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
private val ink = 0xffe6e6e6.toInt()
private val muted = 0xffa1a1a6.toInt()

// MainActivity already accounts for the system bars and display cutout.
private fun View.setPagePadding(top: Int = 0) {
    val side = context.dp(30)
    setPadding(side, top, side, context.dp(24))
}

private fun Context.label(words: CharSequence, size: Int = 15, color: Int = muted, weight: Int = 500) =
    TextView(this).apply {
        text = words
        textSize = size.toFloat()
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTextColor(color)
        setLineSpacing(dp(2).toFloat(), 1f)
        typeface = Typeface.create(Typeface.DEFAULT, weight, false)
        breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
        // Break Korean between words, not inside them.
        lineBreakWordStyle = LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE
    }

private fun Context.title(words: CharSequence) = label(words, 24, ink).apply {
    letterSpacing = -.008f
    isAccessibilityHeading = true
    minimumHeight = lineHeight
}

private fun Context.pill(words: String, primary: Boolean = true, tap: () -> Unit) =
    object : Button(this) {
        override fun setPressed(pressed: Boolean) {
            super.setPressed(pressed)
            val scale = if (pressed) .97f else 1f
            animate().scaleX(scale).scaleY(scale).alpha(if (pressed) .85f else 1f)
                .setInterpolator(if (pressed) null else OvershootInterpolator())
                .setDuration(if (pressed) 80 else 200).start()
        }
    }.apply {
        text = words
        isAllCaps = false
        textSize = 17f
        letterSpacing = 0f
        includeFontPadding = false
        gravity = Gravity.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        minimumHeight = dp(60)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        filterTouchesWhenObscured = true
        stateListAnimator = null
        setTextColor(if (primary) Color.BLACK else ink)
        background = GradientDrawable().apply {
            cornerRadius = dp(100).toFloat()
            setColor(if (primary) Color.WHITE else 0xff262626.toInt())
        }
        setOnClickListener { tap() }
    }

/** The first page: the swallow, a greeting and one button. */
internal class WelcomeView(context: Context, next: () -> Unit) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        setPagePadding(top = context.dp(24))
        val art = SwallowView(context, SwallowView.Scene.WELCOME)
        val greeting = context.title(context.getString(R.string.greeting))
        val glowing = context.getString(R.string.intro_glow)
        val description = context.label(SpannableStringBuilder()
            .append(context.getString(R.string.intro_plain)).append(' ')
            .append(glowing, ForegroundColorSpan(SwallowView.SKY), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE), 20, ink)
        val brand = context.label(context.getString(R.string.brand), 14).apply { letterSpacing = .12f }
        val page = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            addView(art, LayoutParams(context.dp(208), context.dp(208)))
            addView(brand, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(20) })
            addView(greeting, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(20) })
            addView(description, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(16) })
        }
        addView(page, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
        addView(context.pill(context.getString(R.string.next), tap = next), LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(24)
        })
        if (ValueAnimator.areAnimatorsEnabled()) {
            // It flies in once, from the lower right, the way it faces.
            art.translationX = context.dp(120).toFloat()
            art.translationY = context.dp(90).toFloat()
            art.alpha = 0f
            art.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(700)
                .setInterpolator(DecelerateInterpolator(1.8f)).start()
        }
    }
}

/** The API key and access steps share nOS's title, interactive stage and footer. */
internal class SetupView(
    context: Context, access: Boolean, back: () -> Unit, private val primary: () -> Unit, skip: () -> Unit
) : LinearLayout(context) {
    private val heading = context.title("")
    private val detail = context.label("").apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private val action = context.pill("", tap = primary)
    private val later = context.pill(context.getString(R.string.skip), false, skip)
    private val center: FrameLayout
    /** Hidden while typing, kept out of saved state, autofill and keyboard learning. */
    private val field = EditText(context).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        isSaveEnabled = false
        isSingleLine = true
        textSize = 17f
        minimumHeight = context.dp(56)
        setTextColor(ink)
        setHintTextColor(muted)
        setPadding(context.dp(20), context.dp(12), context.dp(20), context.dp(12))
        background = GradientDrawable().apply {
            cornerRadius = context.dp(18).toFloat()
            setColor(0xff1c1c1e.toInt())
            setStroke(context.dp(1), 0xff3a3a3c.toInt())
        }
        setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_DONE) { primary(); true } else false }
    }
    val keyText get() = field.text.toString()
    fun clearKey() = field.text.clear()

    init {
        orientation = VERTICAL
        setPagePadding(top = context.dp(4))
        addView(ImageButton(context).apply {
            setImageResource(R.drawable.back)
            contentDescription = context.getString(R.string.back)
            background = null
            setOnClickListener { back() }
        }, LayoutParams(context.dp(48), context.dp(48)).apply { marginStart = -context.dp(18) })
        addView(heading, MATCH_PARENT, WRAP_CONTENT)
        center = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                if (getChildAt(0) is RestrictedGuideView || getChildAt(0) is GalaxyGuideView) return
                val side = minOf(context.dp(if (access) 344 else 200), measuredWidth, measuredHeight)
                val exact = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)
                getChildAt(0).measure(exact, exact)
            }
        }
        center.addView(SwallowView(context, if (access) SwallowView.Scene.ACCESS else SwallowView.Scene.KEY), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        addView(center, LayoutParams(MATCH_PARENT, context.dp(if (access) 180 else 120), 1f))
        addView(detail, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = context.dp(20) })
        if (!access) addView(field, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = context.dp(14) })
        addView(action, MATCH_PARENT, WRAP_CONTENT)
        addView(later, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(12) })
    }

    fun showAccessHelp(retrying: Boolean, appInfo: () -> Unit, guide: () -> Unit,
                       profile: AccessGuide = AccessGuide.ANDROID) {
        detail.setTextColor(ink)
        detail.textSize = 17f
        val galaxy = profile != AccessGuide.ANDROID
        val artwork = center.getChildAt(0)
        val controls = context.getString(R.string.controls_name)
        if (retrying || galaxy) {
            later.background = null
            later.setTextColor(muted)
            later.textSize = 15f
        }
        if (retrying) {
            if (artwork is RestrictedGuideView || artwork is GalaxyGuideView) {
                center.removeAllViews()
                center.addView(SwallowView(context, SwallowView.Scene.ACCESS),
                    FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
            }
            val retry = if (galaxy) context.getString(R.string.galaxy_retry, controls)
                else TextUtils.expandTemplate(context.getText(R.string.retry_help), controls)
            show(context.getString(R.string.retry_title), retry,
                context.getString(R.string.open_accessibility), canSkip = true)
            action.setOnClickListener { primary() }
            later.setText(R.string.still_blocked)
            later.setOnClickListener { guide() }
        } else if (galaxy) {
            if (artwork !is GalaxyGuideView) {
                center.removeAllViews()
                center.addView(GalaxyGuideView(context, profile), MATCH_PARENT, MATCH_PARENT)
            }
            show(context.getString(R.string.access_help_title), context.getString(R.string.galaxy_help, controls),
                context.getString(R.string.open_app_info), canSkip = true)
            action.setOnClickListener { appInfo() }
            later.setText(R.string.open_accessibility)
            later.setOnClickListener { primary() }
        } else {
            if (artwork !is RestrictedGuideView) {
                center.removeAllViews()
                center.addView(RestrictedGuideView(context), MATCH_PARENT, MATCH_PARENT)
            }
            show(context.getString(R.string.access_help_title), context.getText(R.string.access_help),
                context.getString(R.string.open_app_info))
            action.setOnClickListener { appInfo() }
        }
    }

    fun showKey(title: String, body: CharSequence, hint: String, button: String, help: String, busy: Boolean) {
        field.hint = hint
        field.isEnabled = !busy
        later.text = help
        show(title, body, button, canSkip = !busy, busy = busy)
    }

    fun show(title: String, body: CharSequence, button: String, canSkip: Boolean = false, busy: Boolean = false) {
        heading.text = title
        detail.text = body
        action.text = button
        action.isEnabled = !busy
        action.alpha = if (busy) .6f else 1f
        later.visibility = if (canSkip) VISIBLE else GONE
    }
}

/** Reuse the picture of the key page. */
private class KeyProblemView(context: Context, change: () -> Unit) :
    LinearLayout(context) {
    private val title = context.title(context.getString(R.string.key_problem_title))
    private val detail = context.label("").apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private val action = context.pill(context.getString(R.string.change_key), tap = change)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(context.dp(30), 0, context.dp(30), 0)
        val side = context.dp(204)
        addView(SwallowView(context, SwallowView.Scene.KEY), side, side)
        addView(title, MATCH_PARENT, WRAP_CONTENT)
        addView(detail, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(10) })
        addView(action, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = context.dp(24)
            action.setPadding(context.dp(28), context.dp(12), context.dp(28), context.dp(12))
        })
    }

    fun show(reason: String) { detail.text = reason }
}

internal class HomeView(context: Context, start: () -> Unit, options: (View) -> Unit, privacy: () -> Unit, teach: (Boolean) -> Unit,
    write: () -> Unit = {}) : FrameLayout(context) {
    private val art = SwallowView(context, SwallowView.Scene.HOME)
    private val control = FrameLayout(context)
    private var access: KeyProblemView? = null
    /** Who presses: the swallow, or the user who wants to learn it. */
    private val modes = LinearLayout(context).apply {
        background = shape(0xff1c1c22.toInt(), 24)
        setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
    }
    private val sides = listOf(R.string.mode_help to false, R.string.mode_teach to true).map { (words, value) ->
        context.label(context.getString(words), 16, ink, 600).apply {
            minimumHeight = context.dp(48)
            setPadding(context.dp(16), 0, context.dp(16), 0)
            filterTouchesWhenObscured = true
            setOnClickListener { teach(value) }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.RadioButton"
                    info.isCheckable = true
                    info.isChecked = host.isSelected
                }
            }
            modes.addView(this, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
    }
    private fun shape(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color)
        cornerRadius = context.dp(radius).toFloat()
    }
    private val footer = LinearLayout(context)
    /** For whoever can't speak here, or not at all. It needs no microphone. */
    private val writing = context.label(context.getString(R.string.start_writing), size = 17, color = SwallowView.SKY, weight = 600).apply {
        minimumHeight = context.dp(52)
        setPadding(context.dp(20), 0, context.dp(20), 0)
        filterTouchesWhenObscured = true
        setOnClickListener { write() }
    }
    private val status = context.label("").apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private val menu = ImageButton(context).apply {
        setImageResource(R.drawable.more)
        setBackgroundResource(R.drawable.more_background)
        contentDescription = context.getString(R.string.more_options)
        filterTouchesWhenObscured = true
        setOnClickListener { options(it) }
    }
    private val button = object : Button(context) {
        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            if (isLongClickable) info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                AccessibilityNodeInfo.ACTION_LONG_CLICK, context.getString(R.string.more_options)))
        }

        override fun setPressed(pressed: Boolean) {
            super.setPressed(pressed)
            val scale = if (pressed) .94f else 1f
            (parent as? View)?.animate()?.scaleX(scale)?.scaleY(scale)
                ?.setInterpolator(if (pressed) null else OvershootInterpolator())
                ?.setDuration(if (pressed) 80 else 240)?.start()
        }
    }.apply {
        background = null
        isAllCaps = false
        letterSpacing = -.02f
        includeFontPadding = false
        stateListAnimator = null
        setTextColor(SwallowView.NAVY)
        textSize = 23f
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        setPadding(0, 0, 0, context.dp(32))
        filterTouchesWhenObscured = true
        setOnClickListener { start() }
        setOnLongClickListener { options(menu); true }
    }

    init {
        val size = context.dp(204)
        addView(menu, LayoutParams(context.dp(48), context.dp(48), Gravity.TOP or Gravity.END).apply {
            topMargin = context.dp(8)
            marginEnd = context.dp(14)
        })
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        // On the same line as the button across from it.
        addView(context.label(context.getString(R.string.version, version), size = 14).apply { gravity = Gravity.CENTER_VERTICAL },
            LayoutParams(WRAP_CONTENT, context.dp(48), Gravity.TOP or Gravity.START).apply {
                topMargin = context.dp(8)
                marginStart = context.dp(24)
            })
        control.addView(art, MATCH_PARENT, MATCH_PARENT)
        control.addView(button, MATCH_PARENT, MATCH_PARENT)
        addView(control, LayoutParams(size, size, Gravity.CENTER))
        addView(modes, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        status.setPadding(context.dp(20), 0, context.dp(20), 0)
        addView(status, MATCH_PARENT, WRAP_CONTENT)
        footer.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPagePadding()
            addView(writing, WRAP_CONTENT, WRAP_CONTENT)
            addView(context.label(context.getString(R.string.privacy_title), color = ink, weight = 600).apply {
                minimumHeight = context.dp(48)
                setOnClickListener { privacy() }
            }, WRAP_CONTENT, WRAP_CONTENT)
            addView(context.label(context.getText(R.string.home_credit), size = 14).apply {
                // Match the bottom baseline of the standard setup captions.
                setLastBaselineToBottomHeight(status.paint.fontMetricsInt.descent)
                setLinkTextColor(ink)
                movementMethod = LinkMovementMethod.getInstance()
            })
        }
        addView(footer, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
    }

    // Keep the button centered unless the footer or a multi-line error would overlap it.
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, heightSpec)
        val required = (access?.measuredHeight ?: control.measuredHeight) +
            (if (access == null) status.measuredHeight else 0) + footer.measuredHeight + context.dp(96) +
            (if (access == null) modes.measuredHeight + context.dp(16) else 0)
        if (measuredHeight < required) super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(required, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        access?.let {
            // Center the visible artwork and controls between the menu and footer.
            val top = (menu.bottom + footer.top - it.height) / 2
            it.offsetTopAndBottom(top - it.top)
            return
        }
        val room = footer.top - status.measuredHeight - context.dp(32)
        control.offsetTopAndBottom(minOf(0, room - control.bottom))
        modes.offsetTopAndBottom(maxOf(menu.bottom, control.top - context.dp(28) - modes.height) - modes.top)
        status.offsetTopAndBottom(control.bottom + context.dp(16) - status.top)
    }

    fun showKeyProblem(reason: String, change: () -> Unit) {
        control.visibility = GONE
        modes.visibility = GONE
        status.visibility = GONE
        writing.visibility = GONE
        menu.visibility = VISIBLE
        val panel = access ?: KeyProblemView(context, change).also {
            access = it
            addView(it, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
        }
        panel.show(reason)
    }

    fun show(live: Boolean, pending: Boolean, message: String, teaching: Boolean, addWidget: (() -> Unit)? = null) {
        access?.let {
            removeView(it)
            access = null
            control.visibility = VISIBLE
            modes.visibility = VISIBLE
        }
        for ((i, side) in sides.withIndex()) {
            val on = teaching == (i == 1)
            side.isSelected = on
            side.background = if (on) shape(SwallowView.SKY, 20) else null
            side.setTextColor(if (on) SwallowView.NAVY else muted)
        }
        art.setLive(live)
        button.setText(if (live) R.string.stop else R.string.start)
        button.contentDescription = context.getString(if (live) R.string.stop_session else R.string.start_voice)
        button.isEnabled = live || !pending
        button.isLongClickable = !live && !pending
        menu.visibility = if (pending) INVISIBLE else VISIBLE
        // It keeps its place, so that nothing jumps.
        writing.visibility = if (live || pending) INVISIBLE else VISIBLE
        if (addWidget != null && !live && !pending && message.isEmpty()) {
            status.setText(R.string.add_widget)
            status.setTextColor(SwallowView.SKY)
            status.minimumHeight = context.dp(48)
            status.setOnClickListener { addWidget() }
            status.isFocusable = true
            status.visibility = VISIBLE
        } else {
            status.setOnClickListener(null)
            status.isClickable = false
            status.isFocusable = false
            status.minimumHeight = 0
            status.setTextColor(muted)
            status.text = message
            status.visibility = if (message.isEmpty()) GONE else VISIBLE
        }
    }
}

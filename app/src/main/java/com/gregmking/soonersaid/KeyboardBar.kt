package com.gregmking.soonersaid

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * An opening quote mark in the strip under the keyboard, at the bottom left, where Android puts its "hide keyboard"
 * arrow. While listening it widens into a bar over that strip, which ends in the closing quote mark that finishes. Phones with three navigation buttons have no such strip, so there it
 * sits just above the keyboard.
 */
@SuppressLint("ClickableViewAccessibility")
class KeyboardBar(private val service: AccessibilityService, private val settings: Settings) {
    var onMain: () -> Unit = {}
    var onCancel: () -> Unit = {}

    private enum class End(val icon: Int, val description: Int) {
        Finish(R.drawable.ic_quote_close, R.string.stop),
        Working(R.drawable.ic_working, R.string.finishing),
        Done(R.drawable.ic_check, R.string.dismiss),
        Retry(R.drawable.ic_retry, R.string.retry),
    }

    private val windows = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private fun Int.dp() = (this * density).toInt()

    private val main = ImageButton(service).apply {
        setImageResource(R.drawable.ic_quote_open)
        contentDescription = service.getString(R.string.dictate)
    }
    private val mark = ImageView(service).apply {
        setImageResource(R.drawable.ic_quote_open)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val label = TextView(service).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.START // the newest words stay in view
        textSize = 15f
        typeface = service.resources.getFont(R.font.schibsted_grotesk)
        setPadding(8.dp(), 0, 4.dp(), 0)
    }
    private val cancel = ImageButton(service).apply {
        setImageResource(R.drawable.ic_close)
        contentDescription = service.getString(R.string.cancel)
        setOnClickListener { onCancel() }
    }
    private val end = ImageButton(service).apply {
        setOnClickListener { if (stage == End.Done) onCancel() else onMain() }
    }
    internal val root = LinearLayout(service).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(main, LinearLayout.LayoutParams(BUTTON_WIDTH.dp(), HEIGHT.dp()))
        addView(mark, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = 16.dp() })
        addView(label, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(cancel, LinearLayout.LayoutParams(HEIGHT.dp(), HEIGHT.dp()))
        addView(end, LinearLayout.LayoutParams(60.dp(), HEIGHT.dp()).apply { marginEnd = RIM.dp() })
    }
    private val params = LayoutParams(
        BUTTON_WIDTH.dp(), HEIGHT.dp(), LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "Sooner Said"
    }

    private var attached = false
    /** What the end of the bar offers, or null while there is only the button. */
    private var stage: End? = null
    private var problem = false
    private val expanded get() = stage != null
    private var keyboard = Rect()

    init {
        main.setOnTouchListener(DragOrTap())
        main.setOnClickListener { onMain() } // also how TalkBack presses it
    }

    fun show(keyboardBounds: Rect) {
        keyboard = Rect(keyboardBounds)
        colors()
        place()
        if (!attached) {
            windows.addView(root, params)
            attached = true
        }
    }

    fun hide() {
        if (attached) windows.removeView(root)
        attached = false
    }

    fun idle() = set(null, "")
    fun starting() = set(End.Finish, "")
    fun failed(message: String) = set(End.Retry, message, problem = true)
    fun note(message: String) = set(End.Done, message)
    fun working(message: String? = null) = set(End.Working, message ?: label.text)

    fun text(value: String) {
        label.text = value
    }

    fun level(value: Float) {
        // Speech sits around 0.02 to 0.2.
        val scale = 1f + (value * 3f).coerceAtMost(0.3f)
        mark.pivotX = mark.width / 2f
        mark.pivotY = mark.height.toFloat()
        mark.animate().scaleX(scale).scaleY(scale).setDuration(100).start()
    }

    fun haptic() {
        root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }

    private fun set(stage: End?, message: CharSequence, problem: Boolean = false) {
        this.stage = stage
        this.problem = problem
        mark.animate().cancel()
        mark.scaleX = 1f
        mark.scaleY = 1f
        main.visibility = if (stage == null) View.VISIBLE else View.GONE
        for (part in listOf(mark, label, end)) part.visibility = if (stage == null) View.GONE else View.VISIBLE
        cancel.visibility = if (stage == End.Finish || stage == End.Retry) View.VISIBLE else View.GONE
        if (stage != null) {
            end.setImageResource(stage.icon)
            end.contentDescription = service.getString(stage.description)
            end.isEnabled = stage != End.Working
        }
        label.text = message
        colors()
        place()
    }

    private fun colors() {
        val dark = ButtonLook.isDark(service, settings)
        val look = if (problem) ButtonLook.ofProblem(service, settings.buttonStyle, dark) else ButtonLook.of(service, settings.buttonStyle, dark)
        fun pill(color: Int) = GradientDrawable().apply {
            cornerRadius = BAR_HEIGHT.dp() / 2f
            setColor(color)
        }
        main.background = pill(look.button)
        main.imageTintList = ColorStateList.valueOf(look.onButton)
        mark.imageTintList = ColorStateList.valueOf(look.mark)
        label.setTextColor(look.onBar)
        cancel.background = null
        cancel.imageTintList = ColorStateList.valueOf(look.onBar)
        end.background = pill(look.end)
        end.imageTintList = ColorStateList.valueOf(look.onEnd)
        root.background = if (expanded) pill(look.bar) else null
    }

    private fun place() {
        if (keyboard.isEmpty) return
        val threeButtons = windows.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.tappableElement()).bottom > 0
        val (x, y) = settings.buttonOffset
        params.x = keyboard.left + MARGIN.dp() + if (expanded) 0 else x.dp()
        params.y = y.dp() + if (threeButtons) keyboard.top - (HEIGHT + 4).dp() else keyboard.bottom - (HEIGHT + LIFT).dp()
        if (expanded) params.y -= RIM.dp()
        params.height = if (expanded) BAR_HEIGHT.dp() else HEIGHT.dp()
        params.width = if (expanded) keyboard.width() - 2 * MARGIN.dp() else BUTTON_WIDTH.dp()
        if (attached) windows.updateViewLayout(root, params)
    }

    /** A tap dictates. Holding picks the button up, to fit it to a phone or keyboard whose arrow sits elsewhere. */
    private inner class DragOrTap : View.OnTouchListener {
        private var dragging = false
        private var downX = 0f
        private var downY = 0f
        private var start = 0 to 0
        private val pickUp = Runnable {
            dragging = true
            main.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = false
                    downX = event.rawX
                    downY = event.rawY
                    start = settings.buttonOffset
                    if (!expanded) view.postDelayed(pickUp, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    settings.buttonOffset = Pair(
                        start.first + ((event.rawX - downX) / density).toInt(),
                        start.second + ((event.rawY - downY) / density).toInt(),
                    )
                    place()
                }
                MotionEvent.ACTION_UP -> {
                    view.removeCallbacks(pickUp)
                    if (!dragging && view.isEnabled) view.performClick()
                }
                MotionEvent.ACTION_CANCEL -> view.removeCallbacks(pickUp)
            }
            return true
        }
    }

    private companion object {
        const val BUTTON_WIDTH = 56
        const val HEIGHT = 44
        const val RIM = 2 // of the bar, around the button at its end
        const val BAR_HEIGHT = HEIGHT + 2 * RIM
        const val MARGIN = 18 // clear of rounded screen corners
        const val LIFT = 6 // the strip is 48 dp tall on some phones, 60 on others
    }
}

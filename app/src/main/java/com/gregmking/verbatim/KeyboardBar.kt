package com.gregmking.verbatim

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.res.Configuration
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
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The button in the strip under the keyboard, at the bottom left, where Android puts its "hide keyboard" arrow. While
 * listening it widens into a bar over that strip. Phones with three navigation buttons have no such strip, so there it
 * sits just above the keyboard.
 */
@SuppressLint("ClickableViewAccessibility")
class KeyboardBar(private val service: AccessibilityService, private val settings: Settings) {
    var onMain: () -> Unit = {}
    var onCancel: () -> Unit = {}

    private val windows = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private fun Int.dp() = (this * density).toInt()

    private val main = ImageButton(service)
    private val label = TextView(service).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.START // the newest words stay in view
        textSize = 14f
        setPadding(12.dp(), 0, 8.dp(), 0)
    }
    private val cancel = ImageButton(service).apply {
        setImageResource(R.drawable.ic_close)
        contentDescription = service.getString(R.string.cancel)
        setOnClickListener { onCancel() }
    }
    private val root = LinearLayout(service).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(main, LinearLayout.LayoutParams(BUTTON_WIDTH.dp(), HEIGHT.dp()))
        addView(label, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(cancel, LinearLayout.LayoutParams(HEIGHT.dp(), HEIGHT.dp()))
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
        title = "Verbatim"
    }

    private var attached = false
    private var expanded = false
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

    fun idle() = set(expand = false, R.drawable.ic_mic, R.string.dictate, "")
    fun starting() = set(expand = true, R.drawable.ic_check, R.string.stop, "")
    fun failed(message: String) = set(expand = true, R.drawable.ic_retry, R.string.retry, message)

    /** For a message with nothing to retry. */
    fun note(message: String) = set(expand = true, R.drawable.ic_mic, R.string.dictate, message)

    fun text(value: String) {
        label.text = value
    }

    fun working() {
        main.isEnabled = false
        main.alpha = 0.5f
    }

    fun level(value: Float) {
        // Speech sits around 0.02 to 0.2.
        val scale = 1f + (value * 3f).coerceAtMost(0.25f)
        main.animate().scaleX(scale).scaleY(scale).setDuration(100).start()
    }

    fun haptic() {
        root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }

    private fun set(expand: Boolean, icon: Int, description: Int, message: String) {
        expanded = expand
        main.animate().cancel()
        main.scaleX = 1f
        main.scaleY = 1f
        main.isEnabled = true
        main.alpha = 1f
        main.setImageResource(icon)
        main.contentDescription = service.getString(description)
        label.text = message
        label.visibility = if (expand) View.VISIBLE else View.GONE
        cancel.visibility = label.visibility
        colors()
        place()
    }

    private fun colors() {
        val night = settings.darkButton ?: (service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES)
        fun color(light: Int, dark: Int) = service.getColor(if (night) dark else light)
        val button = color(android.R.color.system_accent1_100, android.R.color.system_accent1_700)
        val onButton = color(android.R.color.system_accent1_900, android.R.color.system_accent1_100)
        val bar = color(android.R.color.system_neutral1_50, android.R.color.system_neutral1_800)
        val onBar = color(android.R.color.system_neutral1_900, android.R.color.system_neutral1_100)
        fun pill(color: Int) = GradientDrawable().apply {
            cornerRadius = HEIGHT.dp() / 2f
            setColor(color)
        }
        main.background = pill(button)
        main.imageTintList = ColorStateList.valueOf(onButton)
        cancel.background = null
        cancel.imageTintList = ColorStateList.valueOf(onBar)
        label.setTextColor(onBar)
        root.background = if (expanded) pill(bar) else null
        root.elevation = 0f
    }

    private fun place() {
        if (keyboard.isEmpty) return
        val threeButtons = windows.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.tappableElement()).bottom > 0
        val (x, y) = settings.buttonOffset
        params.x = keyboard.left + MARGIN.dp() + if (expanded) 0 else x.dp()
        params.y = y.dp() + if (threeButtons) keyboard.top - (HEIGHT + 4).dp() else keyboard.bottom - (HEIGHT + LIFT).dp()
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
        const val BUTTON_WIDTH = 52
        const val HEIGHT = 40
        const val MARGIN = 20 // clear of rounded screen corners
        const val LIFT = 8 // the strip is 48 dp tall on some phones, 60 on others
    }
}

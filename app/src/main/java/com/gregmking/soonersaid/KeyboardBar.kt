package com.gregmking.soonersaid

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Region
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton

/** The button in the row below the keys. It starts and finishes, and keeps its size and place. All else is up to the [Pill]. */
class KeyboardBar(private val service: AccessibilityService, private val settings: Settings, private val context: Context = service) {
    var onMain: () -> Unit = {}

    enum class Mode(internal val description: Int) {
        Ready(R.string.dictate),
        Starting(R.string.starting),
        Listening(R.string.stop),
        Working(R.string.finishing),
        Failed(R.string.retry),
    }

    private val density = context.resources.displayMetrics.density
    private fun Int.dp() = (this * density).toInt()

    /** When it was last tapped to dictate, and when a finger last came down on it, until it is known what for. */
    private var startedAt = 0L
    private var touchedAt: Long? = null

    internal val button = object : ImageButton(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> touchedAt = event.downTime
                MotionEvent.ACTION_CANCEL -> touchedAt = null
            }
            return super.dispatchTouchEvent(event)
        }
    }.apply {
        background = round()
        foreground = RippleDrawable(ColorStateList.valueOf(PRESSED), null, round())
        setOnClickListener { if (!tooSoon()) onMain() } // also how TalkBack presses it
    }
    internal val strip = Strip(context).apply { addView(button, ViewGroup.LayoutParams(WIDTH.dp(), HEIGHT.dp())) }
    private var surface: KeyboardSurface? = null
    private var width = 0
    private var hit: Rect? = null
    var visible = false
        private set

    var mode = Mode.Ready
        set(value) {
            if (value == Mode.Starting && field != value) startedAt = SystemClock.uptimeMillis()
            field = value
            draw()
        }

    init {
        // Every new window has to be told anew.
        strip.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = touch()
            override fun onViewDetachedFromWindow(view: View) = Unit
        })
        draw()
    }

    fun show(windowId: Int, area: Rect) {
        arrange(area.width(), area.height())
        draw()
        val layer = surface ?: KeyboardSurface(service, context, strip).also { surface = it }
        layer.show(windowId, area)
        hit = null
        visible = true
        touch()
    }

    fun hide() {
        if (!visible) return
        visible = false
        strip.cancelPendingInputEvents()
        touchedAt = null
        surface?.hide()
    }

    fun release() {
        visible = false
        surface?.release()
        surface = null
    }

    fun haptic(kind: Int) {
        strip.performHapticFeedback(kind)
    }

    /** In a row this wide and high, so that it stays clear of the keys, and beside the arrow that hides the keyboard. */
    internal fun arrange(width: Int, row: Int) {
        this.width = width
        val high = (row - 2 * RIM.dp()).coerceIn(LEAST.dp(), HEIGHT.dp())
        if (button.layoutParams.height != high) button.layoutParams = button.layoutParams.apply { height = high }
        val raw = anchor(width / density, settings.buttonPosition)
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        button.translationX = ((if (rtl) width / density - raw - WIDTH else raw) * density).toInt().coerceAtLeast(RIM.dp()).toFloat()
    }

    private fun draw() {
        val look = ButtonLook.of(context, settings.buttonStyle, ButtonLook.isDark(context, settings))
        val recording = mode == Mode.Starting || mode == Mode.Listening
        button.setImageDrawable(when {
            mode == Mode.Working -> Dots(context)
            recording -> context.getDrawable(R.drawable.ic_quote_close)
            else -> context.getDrawable(R.drawable.ic_quote_open)
        })
        button.background.setTint(if (recording) look.end else look.button)
        button.imageTintList = ColorStateList.valueOf(if (recording) look.onEnd else look.onButton)
        button.contentDescription = context.getString(mode.description)
        button.isEnabled = mode != Mode.Starting && mode != Mode.Working
    }

    /** The second tap of a double one isn't meant to finish. It counts when the finger came down, as it may be slow to leave. */
    private fun tooSoon(): Boolean {
        val at = touchedAt ?: SystemClock.uptimeMillis()
        touchedAt = null
        return mode == Mode.Listening && at - startedAt < 400
    }

    private fun touch() {
        if (!visible) return
        val root = strip.rootSurfaceControl ?: return
        val left = button.translationX.toInt()
        val now = Rect(left, 0, left + WIDTH.dp(), button.layoutParams.height + 2 * RIM.dp())
        if (now == hit) return
        root.setTouchableRegion(Region(now))
        hit = now
    }

    private fun round() = GradientDrawable().apply {
        cornerRadius = HEIGHT.dp() / 2f
        setColor(Color.WHITE)
    }

    private companion object {
        const val WIDTH = 56
        const val HEIGHT = 44
        const val RIM = 2 // left free above and below it
        const val LEAST = 28 // to be tapped at all
        const val PRESSED = 0x40808080
    }
}

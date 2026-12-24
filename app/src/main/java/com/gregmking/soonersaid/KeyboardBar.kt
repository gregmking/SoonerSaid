package com.gregmking.soonersaid

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min

/**
 * An opening quote mark in the strip under the keyboard, at the bottom left, where Android puts its "hide keyboard"
 * arrow. While listening it widens into a bar, where a pen writes between that mark and the closing one, which finishes.
 * What is being said isn't shown: it comes when it's done. Messages take the whole strip. Phones with three navigation
 * buttons have no such strip, so there it sits just above the keyboard.
 *
 * Android tells of a keyboard that opens or closes only once it has stopped moving. So that the button doesn't come and
 * go late, what is seen of it is a [KeyboardPicture] in the keyboard's own window, where Android offers that.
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
    private val pen = PenLine(service).apply { contentDescription = service.getString(R.string.mic_notification) }
    private val label = TextView(service).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        // Smaller rather than cut off, when there is much to say.
        setAutoSizeTextTypeUniformWithConfiguration(11, 15, 1, TypedValue.COMPLEX_UNIT_SP)
        gravity = Gravity.CENTER_VERTICAL
        typeface = service.resources.getFont(R.font.schibsted_grotesk)
        setPadding(8.dp(), 0, 4.dp(), 0)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val cancel = ImageButton(service).apply {
        setImageResource(R.drawable.ic_close)
        contentDescription = service.getString(R.string.cancel)
        setOnClickListener { onCancel() }
    }
    private val end = ImageButton(service).apply {
        setOnClickListener { if (stage == End.Done) onCancel() else onMain() }
    }
    /** What can still be done about what just happened. There is never more than two. */
    private val actions = List(2) {
        TextView(service).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            textSize = 15f
            typeface = Typeface.create(service.resources.getFont(R.font.schibsted_grotesk), Typeface.BOLD)
            setPadding(12.dp(), 0, 12.dp(), 0)
        }
    }
    internal val root = LinearLayout(service).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(main, LinearLayout.LayoutParams(BUTTON_WIDTH.dp(), HEIGHT.dp()))
        addView(cancel, LinearLayout.LayoutParams(HEIGHT.dp(), HEIGHT.dp()))
        addView(mark, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(pen, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(label, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(end, LinearLayout.LayoutParams(60.dp(), HEIGHT.dp()).apply { marginEnd = RIM.dp() })
        for (action in actions) addView(action, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, HEIGHT.dp()))
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val button = min(view.width, BUTTON_WIDTH.dp())
                outline.setRoundRect(0, 0, button + ((view.width - button) * opened).toInt(), view.height, BAR_HEIGHT.dp() / 2f)
            }
        }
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
    val visible get() = attached
    /** What the end of the bar offers, or null while there is only the button, or the button with [offering]. */
    private var stage: End? = null
    /** There is something to say, instead of the pen writing. */
    private var message = false
    private var problem = false
    private var offering = false
    /** How far the bar has grown out of the button, from 0 to 1. */
    private var opened = 1f
    private val expanded get() = stage != null || offering
    private var keyboard = Rect()

    private var picture: KeyboardPicture? = null
    private val sighting = Sighting()
    private val nook = Nook()
    /** The window that was last given the picture, since the keyboard opened. */
    private var holder: Int? = null
    private var allowed = true

    init {
        main.setOnTouchListener(DragOrTap())
        main.setOnClickListener { onMain() } // also how TalkBack presses it
    }

    fun show(keyboardBounds: Rect) {
        keyboard = Rect(keyboardBounds)
        fade()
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
        sighting.closed()
        holder = null
        fade()
    }

    /** The keyboard's window is about to slide in. Where the keyboard is in it was found out the last time. */
    fun opening(windowId: Int) {
        sighting.reopened()
        holder = null
        if (nook.keyboard != null) attach(windowId, retry = false)
        fade()
    }

    /** Puts the picture of the button in the keyboard's window, which was at [frame] a moment ago. */
    fun found(windowId: Int, frame: Rect) {
        val still = nook.look(keyboard, frame, screen(), guess = !hasThreeButtons())
        if (nook.keyboard != null) attach(windowId, retry = still && !sighting.reliable)
        fade()
    }

    /** Android keeps a note of every time this is done, so it isn't done more often than needed. */
    private fun attach(windowId: Int, retry: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val picture = picture ?: KeyboardPicture(service, BUTTON_WIDTH.dp(), HEIGHT.dp()) {
            sighting.changed(it, covered = attached)
            fade()
        }.apply {
            view.setImageResource(R.drawable.ic_quote_open)
            show(allowed)
            picture = this
        }
        colors()
        placePicture()
        if (holder == windowId && !retry) return
        holder = windowId
        picture.attach(windowId)
    }

    /** Not over a password. */
    fun allow(allowed: Boolean) {
        if (allowed == this.allowed) return
        this.allowed = allowed
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) picture?.show(allowed)
    }

    fun release() {
        hide()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) picture?.release()
        picture = null
    }

    /**
     * The button isn't drawn where its picture is, or it would stay behind when the keyboard closes. Nor while the
     * keyboard slides, which it can't keep up with. It still takes the taps.
     */
    private fun fade() {
        val leftToPicture = sighting.reliable || picture != null && Nook.isSliding(keyboard, screen())
        main.alpha = if (leftToPicture && !expanded) 0f else 1f
    }

    private fun screen() = windows.currentWindowMetrics.bounds

    fun idle() = set(null)

    /** Not recording yet. */
    fun starting() {
        pen.clear()
        set(End.Finish)
        if (!attached || !ValueAnimator.areAnimatorsEnabled()) return
        ValueAnimator.ofFloat(0f, 1f).setDuration(220).apply {
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener {
                opened = it.animatedValue as Float
                root.invalidateOutline()
            }
        }.start()
    }

    fun listening() = pen.write()
    fun failed(message: String) = set(End.Retry, message, problem = true)
    fun note(message: String) = set(End.Done, message)

    /** Says something while listening goes on. Without a message, the pen is back. */
    fun remark(message: String?) = set(End.Finish, message)

    /** The button as it is, for a next dictation, and beside it what can be done about the last. */
    fun offer(message: String?, vararg choices: Pair<String, () -> Unit>) = set(null, message, choices = choices.toList())
    fun working(message: String? = null) {
        pen.settle()
        set(End.Working, message)
    }

    /** How loud the last tenth of a second was. */
    fun level(value: Float) = pen.level(value)

    fun haptic() {
        root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }

    private fun set(stage: End?, message: String? = null, problem: Boolean = false, choices: List<Pair<String, () -> Unit>> = emptyList()) {
        this.stage = stage
        this.message = message != null
        this.problem = problem
        offering = choices.isNotEmpty()
        // The screen would go off in the middle of a long dictation, and take the keyboard with it.
        params.flags = if (stage == End.Finish) params.flags or LayoutParams.FLAG_KEEP_SCREEN_ON else params.flags and LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        actions.forEachIndexed { i, view ->
            val choice = choices.getOrNull(i)
            view.visibility = if (choice == null) View.GONE else View.VISIBLE
            view.text = choice?.first
            view.setOnClickListener { choice?.second?.invoke() }
        }
        fun View.showIf(shown: Boolean) {
            visibility = if (shown) View.VISIBLE else View.GONE
        }
        main.showIf(stage == null)
        mark.showIf(stage != null)
        end.showIf(stage != null)
        pen.showIf(stage != null && message == null)
        label.showIf(message != null)
        cancel.showIf(stage != null && stage != End.Done)
        mark.layoutParams = LinearLayout.LayoutParams(mark.layoutParams).apply { marginStart = if (stage == End.Done) 16.dp() else 0 }
        main.layoutParams = LinearLayout.LayoutParams(main.layoutParams).apply { marginStart = if (offering) RIM.dp() else 0 }
        if (stage != null) {
            end.setImageResource(stage.icon)
            end.contentDescription = service.getString(stage.description)
            end.isEnabled = stage != End.Working
        }
        label.text = message.orEmpty()
        fade()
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) picture?.view?.apply {
            val plain = ButtonLook.of(service, settings.buttonStyle, dark)
            background = pill(plain.button)
            imageTintList = ColorStateList.valueOf(plain.onButton)
        }
        mark.imageTintList = ColorStateList.valueOf(look.mark)
        label.setTextColor(look.onBar)
        for (action in actions) action.setTextColor(look.onBar)
        pen.lineColor = look.onBar
        pen.penColor = look.mark
        cancel.background = null
        cancel.imageTintList = ColorStateList.valueOf(look.onBar)
        end.background = pill(look.end)
        end.imageTintList = ColorStateList.valueOf(look.onEnd)
        root.background = if (expanded) pill(look.bar) else null
    }

    private fun place() {
        if (keyboard.isEmpty) return
        val (x, y) = settings.buttonOffset
        val most = keyboard.width() - 2 * MARGIN.dp()
        params.width = if (!expanded) BUTTON_WIDTH.dp() else if (message) most else min(most, WRITING_WIDTH.dp())
        // The bar opens where the button is, as far as there is room.
        params.x = keyboard.left + MARGIN.dp() + if (expanded) x.dp().coerceIn(0, most - params.width) else x.dp()
        params.y = y.dp() + top(keyboard)
        if (expanded) params.y -= RIM.dp()
        params.height = if (expanded) BAR_HEIGHT.dp() else HEIGHT.dp()
        if (attached) windows.updateViewLayout(root, params)
        placePicture()
    }

    private fun placePicture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val within = nook.keyboard ?: return
        val (x, y) = settings.buttonOffset
        picture?.move(within.left + MARGIN.dp() + x.dp(), y.dp() + top(within))
    }

    private fun top(keyboard: Rect) = if (hasThreeButtons()) keyboard.top - (HEIGHT + 4).dp() else keyboard.bottom - (HEIGHT + LIFT).dp()

    private fun hasThreeButtons() =
        windows.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.tappableElement()).bottom > 0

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
        const val WRITING_WIDTH = 256
        const val HEIGHT = 44
        const val RIM = 2 // of the bar, around the button at its end
        const val BAR_HEIGHT = HEIGHT + 2 * RIM
        const val MARGIN = 18 // clear of rounded screen corners
        const val LIFT = 6 // the strip is 48 dp tall on some phones, 60 on others
    }
}

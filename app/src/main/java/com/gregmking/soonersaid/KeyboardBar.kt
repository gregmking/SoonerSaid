package com.gregmking.soonersaid

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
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
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * An opening quote mark in the strip under the keyboard, at the bottom left, where Android puts its "hide keyboard"
 * arrow. While listening it widens into a bar, where a pen writes between that mark and the closing one, which finishes.
 * What is being said isn't shown: it comes when it's done. Phones with three navigation buttons have no such strip, so
 * there it sits just above the keyboard.
 *
 * The bar has one width for everything short, and grows only for a message that needs more. It grows out of the button,
 * towards the side where there is room.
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
        setOnClickListener { onMain() }
    }
    /** What can still be done about what just happened. There is never more than two. */
    private val actions = List(2) {
        TextView(service).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            textSize = TEXT_SIZE
            typeface = Typeface.create(service.resources.getFont(R.font.schibsted_grotesk), Typeface.BOLD)
            setPadding(12.dp(), 0, 12.dp(), 0)
        }
    }
    internal val strip = Strip(service).apply {
        val high = BAR_HEIGHT.dp()
        addView(main, ViewGroup.LayoutParams(BUTTON_WIDTH.dp(), HEIGHT.dp()))
        addView(cancel, ViewGroup.LayoutParams(HEIGHT.dp(), HEIGHT.dp()))
        addView(mark, ViewGroup.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(pen, ViewGroup.LayoutParams(0, high))
        addView(label, ViewGroup.LayoutParams(0, high))
        addView(end, ViewGroup.LayoutParams(END_WIDTH.dp(), HEIGHT.dp()))
        for (action in actions) addView(action, ViewGroup.LayoutParams(0, high))
        // A note has nothing to press, so all of it puts it away.
        setOnClickListener { onCancel() }
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (host.isClickable) info.addAction(AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, service.getString(R.string.dismiss)))
            }
        }
    }
    private val params = LayoutParams(
        0, BAR_HEIGHT.dp(), LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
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
    /** What the end of the bar offers, or null when it has no such end. */
    private var stage: End? = null
    /** There is only a message, which leaves by itself. */
    private var noting = false
    /** There is something to say, instead of the pen writing. */
    private var message = false
    private var problem = false
    private var offering = false
    /** How far the bar has grown out of the button, from 0 to 1. */
    private var opened = 1f
    private val expanded get() = stage != null || noting || offering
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
        // Every new window has to be told anew.
        strip.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = touch()
            override fun onViewDetachedFromWindow(view: View) = Unit
        })
    }

    fun show(keyboardBounds: Rect) {
        keyboard = Rect(keyboardBounds)
        fade()
        colors()
        place()
        if (!attached) {
            windows.addView(strip, params)
            attached = true
        }
    }

    fun hide() {
        if (attached) windows.removeView(strip)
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
                strip.grow(opened)
            }
        }.start()
    }

    fun listening() = pen.write()
    fun failed(message: String) = set(End.Retry, message, problem = true)
    fun note(message: String) = set(null, message, noting = true)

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
        strip.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }

    private fun set(
        stage: End?, message: String? = null, problem: Boolean = false, noting: Boolean = false,
        choices: List<Pair<String, () -> Unit>> = emptyList(),
    ) {
        this.stage = stage
        this.noting = noting
        this.message = message != null
        this.problem = problem
        offering = choices.isNotEmpty()
        // The screen would go off in the middle of a long dictation, and take the keyboard with it.
        params.flags = if (stage == End.Finish) params.flags or LayoutParams.FLAG_KEEP_SCREEN_ON else params.flags and LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        actions.forEachIndexed { i, view ->
            val choice = choices.getOrNull(i)
            view.visibility = if (choice == null) View.GONE else View.VISIBLE
            view.text = choice?.first
            view.textSize = TEXT_SIZE // The size of text may have been changed in Android's settings.
            view.setOnClickListener { choice?.second?.invoke() }
        }
        fun View.showIf(shown: Boolean) {
            visibility = if (shown) View.VISIBLE else View.GONE
        }
        main.showIf(stage == null && !noting)
        // A problem has much to say, and a color of its own.
        mark.showIf(noting || stage != null && !problem)
        end.showIf(stage != null)
        pen.showIf(stage != null && message == null)
        label.showIf(message != null)
        cancel.showIf(stage != null)
        strip.isClickable = noting
        if (stage != null) {
            end.setImageResource(stage.icon)
            end.contentDescription = service.getString(stage.description)
            end.isEnabled = stage != End.Working
        }
        label.text = message.orEmpty()
        label.fitText()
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
        strip.color = if (expanded) look.bar else Color.TRANSPARENT
    }

    private fun place() {
        if (keyboard.isEmpty) return
        arrange()
        params.width = keyboard.width()
        params.x = keyboard.left
        params.y = settings.buttonOffset.second.dp() + top(keyboard) - RIM.dp()
        if (attached) windows.updateViewLayout(strip, params)
        touch()
        placePicture()
    }

    /** Elsewhere on the strip, the keyboard gets the taps. */
    private fun touch() {
        strip.rootSurfaceControl?.setTouchableRegion(Region(Rect().also(strip.full::roundOut)))
    }

    private fun placePicture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val within = nook.keyboard ?: return
        picture?.move(within.left + buttonLeft(within.width()), settings.buttonOffset.second.dp() + top(within))
    }

    /** Where the button was dragged to may lie outside a keyboard that is narrower, such as after turning the phone. */
    private fun buttonLeft(width: Int) =
        (MARGIN + settings.buttonOffset.first).dp().coerceIn(RIM.dp(), maxOf(RIM.dp(), width - (BUTTON_WIDTH + RIM).dp()))

    /** For the tests, which have no windows. */
    internal fun arrange(keyboard: Rect) {
        this.keyboard = keyboard
        arrange()
    }

    /** Sizes the bar to what is on it, and puts everything in its place. */
    private fun arrange() {
        val rim = RIM.dp()
        val button = buttonLeft(keyboard.width())
        val rest = RectF(button.toFloat(), rim.toFloat(), (button + BUTTON_WIDTH.dp()).toFloat(), (rim + HEIGHT.dp()).toFloat())
        if (!expanded) {
            main.translationX = rest.left
            return strip.show(rest, rest, 1f)
        }
        val shown = actions.filter { it.visibility == View.VISIBLE }
        val words = if (message) label.textWidth() else 0
        val before = when {
            stage != null -> if (problem) BESIDE_CANCEL.dp() else HEIGHT.dp() + mark.drawable.intrinsicWidth
            noting -> NOTE_START.dp() + mark.drawable.intrinsicWidth
            else -> rim + BUTTON_WIDTH.dp()
        }
        val after = if (stage != null) END_WIDTH.dp() + rim else if (noting) 3 * rim else rim
        val edge = MARGIN.dp() - rim
        val most = minOf(LONGEST.dp(), keyboard.width() - 2 * edge)
        val width = minOf(most, maxOf(NORMAL.dp(), before + words + shown.sumOf { it.textWidth() } + after))
        // The button stays where it is, and the bar grows from there, as far as there is room.
        val leftward = rest.centerX() > keyboard.width() / 2
        val left = (if (leftward) button + BUTTON_WIDTH.dp() + rim - width else button - rim)
            .coerceAtLeast(minOf(edge, button - rim))
            .coerceAtMost(maxOf(keyboard.width() - edge, button + BUTTON_WIDTH.dp() + rim) - width)

        fun View.at(x: Int) {
            translationX = (left + x).toFloat()
        }
        fun View.at(x: Int, until: Int) {
            at(x)
            layoutParams.width = maxOf(0, until - x)
            requestLayout()
        }
        cancel.at(0)
        mark.at(if (noting) NOTE_START.dp() else HEIGHT.dp())
        pen.at(before, width - after)
        end.at(width - after)
        // Beside a button on the right, everything is on the other side of it.
        val mirrored = leftward && offering
        main.at(if (mirrored) width - rim - BUTTON_WIDTH.dp() else rim)
        var from = if (mirrored) after else before
        var room = width - before - after
        for (action in shown) {
            val wide = minOf(action.textWidth(), room)
            room -= wide
            action.layoutParams.width = wide
        }
        label.at(from, from + room)
        from += if (message || mirrored) room else 0
        for (action in shown) {
            action.at(from, from + action.layoutParams.width)
            from += action.layoutParams.width
        }
        strip.show(rest, RectF(left.toFloat(), 0f, (left + width).toFloat(), BAR_HEIGHT.dp().toFloat()), opened)
    }

    /** Smaller rather than cut off, on a small screen or with large text. */
    private fun TextView.fitText() = setAutoSizeTextTypeUniformWithConfiguration(11, TEXT_SIZE.toInt(), 1, TypedValue.COMPLEX_UNIT_SP)

    /** The room for all of it at its full size. */
    private fun TextView.textWidth(): Int {
        val paint = Paint(paint).apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TEXT_SIZE, resources.displayMetrics) }
        return ceil(paint.measureText(text.toString())).toInt() + paddingLeft + paddingRight + 1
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
                    start = ((buttonLeft(keyboard.width()) / density).roundToInt() - MARGIN) to settings.buttonOffset.second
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
        const val END_WIDTH = 60
        const val NORMAL = 240 // of the bar: just enough for "Undo" and "Exact words"
        const val LONGEST = 336
        const val HEIGHT = 44
        const val RIM = 2 // of the bar, around the button at its end
        const val BAR_HEIGHT = HEIGHT + 2 * RIM
        const val MARGIN = 18 // clear of rounded screen corners
        const val BESIDE_CANCEL = 38 // where words start that follow the cross, whose button has room to spare
        const val NOTE_START = 16
        const val TEXT_SIZE = 15f
        const val LIFT = 6 // the strip is 48 dp tall on some phones, 60 on others
    }
}

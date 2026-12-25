package com.gregmking.soonersaid

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams
import android.view.animation.AnimationUtils
import android.widget.ImageButton
import android.widget.ImageView
import androidx.core.graphics.ColorUtils

/** Animated controls in the IME's coordinate space. Only the visible pill accepts input. */
class KeyboardBar(private val service: AccessibilityService, private val settings: Settings, private val context: android.content.Context = service) {
    var onMain: () -> Unit = {}
    var onCancel: () -> Unit = {}

    /** What can still be done about the last dictation. */
    enum class Choice(val icon: Int, val description: Int) {
        Undo(R.drawable.ic_undo, R.string.undo),
        Copy(R.drawable.ic_copy, R.string.copy),
    }

    private enum class End(val icon: Int?, val description: Int) {
        Finish(R.drawable.ic_quote_close, R.string.stop),
        Working(null, R.string.finishing),
        Insert(R.drawable.ic_next, R.string.insert_here),
        Retry(R.drawable.ic_retry, R.string.retry),
    }

    private val density = context.resources.displayMetrics.density
    private fun Int.dp() = (this * density).toInt()

    /** The height of the button, and of the bar around it. */
    private var high = HEIGHT.dp()
    private val barHigh get() = high + 2 * RIM.dp()

    private val main = ImageButton(context).apply {
        setImageResource(R.drawable.ic_quote_open)
        contentDescription = service.getString(R.string.dictate)
        background = pill()
        foreground = pressed()
    }
    private val mark = ImageView(context).apply {
        setImageResource(R.drawable.ic_quote_open)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val pen = PenLine(context).apply { contentDescription = service.getString(R.string.mic_notification) }
    private inner class CommandButton : ImageButton(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> touchedAt = event.downTime
                MotionEvent.ACTION_CANCEL -> touchedAt = null
            }
            return super.dispatchTouchEvent(event)
        }
    }

    private val cancel = CommandButton().apply {
        setImageResource(R.drawable.ic_close)
        contentDescription = service.getString(R.string.cancel)
        background = null
        foreground = pressed()
        setOnClickListener { if (!tooSoon()) press(onCancel) }
    }
    private val end = CommandButton().apply {
        background = pill()
        foreground = pressed()
        setOnClickListener { if (!tooSoon()) press(onMain) }
    }

    /** What can still be done about what just happened. */
    private val action = ImageButton(context).apply {
        background = null
        foreground = pressed()
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private val button = Part(main, pressable = true)
    /** The opening quote mark wherever it goes. Once the button is at rest, that has one of its own. */
    private val quote = Part(mark, spoken = false)
    private val writing = Part(pen)
    private val cross = Part(cancel, pressable = true)
    private val finish = Part(end, pressable = true)
    private val offer = Part(action, pressable = true)
    private val parts = listOf(button, cross, quote, writing, finish, offer)
    private val left = Spring()
    private val right = Spring()
    /** What the bar leaves free above and below: the button is a little lower. */
    private val inset = Spring()
    private val blend = Spring(near = 0.01f)
    private val springs = listOf(left, right, inset, blend)
    /** Behind a button that is see-through, the bar has to go once it is nearly as small as the button. */
    private val cover = Fade()

    internal val strip = Strip(context).apply {
        addView(main, ViewGroup.LayoutParams(BUTTON_WIDTH.dp(), high))
        addView(cancel, ViewGroup.LayoutParams(HEIGHT.dp(), high))
        addView(mark, ViewGroup.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(pen, ViewGroup.LayoutParams(0, barHigh))
        addView(end, ViewGroup.LayoutParams(END_WIDTH.dp(), high))
        addView(action, ViewGroup.LayoutParams(ACTION_WIDTH.dp(), high))
    }
    private var surface: KeyboardSurface? = null
    var visible = false
        private set
    /** What the end of the bar offers, or null when it has no such end. */
    private var stage: End? = null
    private val problem get() = stage == End.Retry
    private var offering = false
    /** What was offered last. */
    private var choice: Choice? = null
    /** Where the bar will be once it stops moving. */
    internal val whole = RectF()
    private var moving = false
    /** When the button was last tapped to dictate. */
    private var startedAt = 0L
    /** When a finger last came down on the cross or the end of the bar, until it is known what for. */
    private var touchedAt: Long? = null
    private val still get() = springs.none { it.moving } && parts.none { it.moving } && !cover.moving
    private var steppedAt = 0L
    private val frame = Runnable {
        val now = AnimationUtils.currentAnimationTimeMillis()
        val passed = now - steppedAt
        steppedAt = now
        step(passed)
    }
    /** The bar is only drawn by a test, without a window. */
    private var drawnOnly = false
    private val canMove get() = (visible || drawnOnly) && ValueAnimator.areAnimatorsEnabled()
    /** The colors now, and those they change from and to. */
    private var look: ButtonLook? = null
    private var lookBefore: ButtonLook? = null
    private var lookAfter: ButtonLook? = null
    private val expanded get() = stage != null || offering
    private var keyboard = Rect()

    init {
        main.setOnClickListener { onMain() } // also how TalkBack presses it
        // Every new window has to be told anew.
        strip.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = touch()
            override fun onViewDetachedFromWindow(view: View) = Unit
        })
    }

    fun show(windowId: Int, area: Rect) {
        val resized = area.width() != keyboard.width()
        keyboard = Rect(area)
        fit(area.height())
        colors(gently = false)
        if (resized || !visible || !expanded && whole.left != buttonLeft(area.width()).toFloat()) arrange(gently = false)
        val layer = surface ?: KeyboardSurface(service, context, strip).also { surface = it }
        layer.show(windowId, area)
        lastHit = null
        visible = true
        touch()
    }

    fun hide() {
        if (!visible) return
        visible = false
        strip.cancelPendingInputEvents()
        touchedAt = null
        surface?.hide()
        settle()
    }

    fun release() {
        visible = false
        strip.removeCallbacks(frame)
        surface?.release()
        surface = null
    }

    /** Makes the button and the bar fit a [row] this high, so that they stay clear of the keys. */
    internal fun fit(row: Int) {
        val high = (row - 2 * RIM.dp()).coerceIn(LEAST.dp(), HEIGHT.dp())
        if (high == this.high) return
        this.high = high
        for (view in listOf(main, cancel, end, action, pen)) {
            view.layoutParams = view.layoutParams.apply { height = if (view == pen) barHigh else high }
        }
        arrange(gently = false)
    }

    fun idle() = set(null)

    /** Not recording yet. */
    fun starting() {
        pen.clear()
        startedAt = SystemClock.uptimeMillis()
        set(End.Finish)
        end.isEnabled = false
        end.contentDescription = context.getString(R.string.starting)
        pen.contentDescription = null
    }

    fun listening() {
        end.isEnabled = true
        end.contentDescription = context.getString(R.string.stop)
        pen.contentDescription = context.getString(R.string.mic_notification)
        pen.write()
    }
    fun working() {
        pen.contentDescription = null
        pen.settle()
        set(End.Working)
    }

    /** Something went wrong. All there is to do about it here is to try again. */
    fun failed() = set(End.Retry)

    /** The button as it is, for a next dictation, and beside it what can be done about the last. */
    fun recover(copy: () -> Unit) = set(End.Insert, Choice.Copy, copy)

    fun offer(choice: Choice, then: () -> Unit) = set(null, choice, then)

    /** How loud the last tenth of a second was. */
    fun level(value: Float) = pen.level(value)

    fun haptic(kind: Int = HapticFeedbackConstants.CONFIRM) {
        strip.performHapticFeedback(kind)
    }

    private fun set(stage: End?, choice: Choice? = null, then: () -> Unit = {}) {
        val stageBefore = this.stage
        this.stage = stage
        offering = choice != null && stage == null
        cancel.contentDescription = context.getString(if (stage == End.Insert) R.string.discard else R.string.cancel)
        strip.keepScreenOn = stage == End.Finish
        button.shown = stage == null
        // A problem has a color of its own, and no more than it needs.
        quote.shown = !problem && stage != End.Insert
        finish.shown = stage != null
        writing.shown = stage != null && !problem && stage != End.Insert
        cross.shown = stage != null
        offer.shown = choice != null
        if (choice != null) {
            // It was tapped a moment ago, for something else.
            if (!offer.seen) action.jumpDrawablesToCurrentState()
            if (choice != this.choice) action.change(context.getDrawable(choice.icon), offer)
            this.choice = choice
            action.contentDescription = service.getString(choice.description)
            action.setOnClickListener { press(then) }
        } else {
            action.setOnClickListener(null)
            action.isClickable = false
        }
        if (stage != null && stage != stageBefore) {
            end.change(stage.icon?.let(service::getDrawable) ?: Dots(context), finish)
            // Said aloud only when it is news: any sooner, and the microphone would hear it.
            end.accessibilityLiveRegion = if (problem) View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
            end.contentDescription = service.getString(stage.description)
            end.isEnabled = stage != End.Working
        }

        colors(gently = true)
        arrange(gently = true)
    }

    /** To another icon, which fades in if [part] can be seen already. */
    private fun ImageButton.change(icon: Drawable?, part: Part<*>) {
        val before = drawable?.let { if (it is Swap) it.after else it }
        setImageDrawable(if (before == null || icon == null || !part.seen || !canMove) icon else Swap(before, icon))
    }

    /** What it takes to get from here to there, a frame at a time. */
    internal fun step(milliseconds: Long) {
        if (!moving) return
        // When the phone was too busy to draw, it goes on from there rather than skip ahead.
        val seconds = milliseconds.coerceIn(0, 20) / 1000f
        val pace = if (expanded) 27f else 36f // It closes a little faster.
        for (spring in springs) spring.step(seconds, pace)
        for (part in parts) part.step(seconds, pace)
        if (right.value - left.value < (BUTTON_WIDTH + 16).dp()) cover.step(seconds)
        if (still) return settle()
        draw()
        strip.postOnAnimation(frame)
    }

    private fun move() {
        main.imageAlpha = 0
        // It takes over from the button's own, also when it is about to leave.
        if (quote.seen) mark.visibility = View.VISIBLE
        draw()
        if (moving) return
        moving = true
        steppedAt = AnimationUtils.currentAnimationTimeMillis()
        strip.postOnAnimation(frame)
    }

    /** Everything is where it should be. */
    private fun settle() {
        moving = false
        strip.removeCallbacks(frame)
        for (spring in springs) spring.jump()
        for (part in parts) part.jump()
        cover.jump()
        draw()
        main.imageAlpha = 255
        if (button.shown) mark.visibility = View.GONE
        if (!expanded) strip.color = Color.TRANSPARENT
    }

    private fun draw() {
        strip.bar.set(left.value, inset.value, right.value, barHigh - inset.value)
        touch()
        // These two go along with the ends of the bar.
        cancel.translationX = left.value
        end.translationX = right.value - (END_WIDTH + RIM).dp()
        val before = lookBefore ?: return
        val after = lookAfter ?: return
        paint(if (blend.moving) before.mix(after, blend.value) else after)
        strip.invalidate()
    }

    private fun colors(gently: Boolean) {
        val dark = ButtonLook.isDark(context, settings)
        val plain = if (problem) ButtonLook.ofProblem(context, settings.buttonStyle, dark) else ButtonLook.of(context, settings.buttonStyle, dark)
        val clear = Color.alpha(plain.button) == 0
        cover.shown = expanded || !clear
        if (cover.shown) cover.jump()
        // The bar comes from the button and goes back to it, and so does the quote mark.
        val after = plain.copy(bar = if (expanded || clear) plain.bar else plain.button, mark = if (stage != null) plain.mark else plain.onButton)
        if (after == lookAfter) return
        lookBefore = look ?: after
        lookAfter = after
        blend.jump(0f)
        blend.target = 1f
        if (!gently && !moving) settle()
    }

    private fun paint(look: ButtonLook) {
        strip.color = ColorUtils.setAlphaComponent(look.bar, (Color.alpha(look.bar) * cover.value).toInt())
        if (look == this.look) return
        this.look = look
        fun ImageView.tint(color: Int) {
            imageTintList = ColorStateList.valueOf(color)
        }
        main.background.setTint(look.button)
        main.tint(look.onButton)
        mark.tint(look.mark)
        action.tint(look.onBar)
        pen.lineColor = look.onBar
        pen.penColor = look.mark
        cancel.tint(look.onBar)
        end.background.setTint(look.end)
        end.tint(look.onEnd)
    }

    /** Shows that a button feels the finger. */
    private fun pressed() = RippleDrawable(ColorStateList.valueOf(PRESSED), null, pill())

    private fun press(then: () -> Unit) {
        strip.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        then()
    }

    /**
     * One of these two comes up right under the finger that opened the bar. A second tap of it was meant for the button. What
     * counts is when the finger came down, as it may be slow to leave.
     */
    private fun tooSoon(): Boolean {
        val at = touchedAt ?: SystemClock.uptimeMillis()
        touchedAt = null
        return stage == End.Finish && at - startedAt < 400
    }

    private fun pill() = GradientDrawable().apply {
        cornerRadius = HEIGHT.dp() / 2f
        setColor(Color.WHITE)
    }

    private var lastHit: Rect? = null
    private fun touch() {
        if (!visible) return
        val hit = Rect().also(strip.bar::roundOut)
        hit.top = 0
        hit.bottom = barHigh
        val root = strip.rootSurfaceControl ?: return
        if (hit == lastHit) return
        root.setTouchableRegion(Region(hit))
        lastHit = hit
    }

    /** Beside the arrow that hides the keyboard, wherever there is room for that. */
    private fun buttonLeft(width: Int): Int {
        val raw = anchor(width / density, settings.buttonPosition)
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        return ((if (rtl) width / density - raw - BUTTON_WIDTH else raw) * density).toInt().coerceAtLeast(RIM.dp())
    }

    /** For the tests, which have no windows. */
    internal fun arrange(keyboard: Rect) {
        this.keyboard = keyboard
        drawnOnly = true
        arrange(gently = false)
    }

    /** Sizes the bar for what is on it, and puts everything in its place. */
    private fun arrange(gently: Boolean) {
        val rim = RIM.dp()
        val button = buttonLeft(keyboard.width())
        val inButton = (BUTTON_WIDTH.dp() - mark.drawable.intrinsicWidth) / 2
        if (!expanded) {
            this.button.at(button)
            quote.at(button + inButton)
            return go(button, button + BUTTON_WIDTH.dp(), rim, gently)
        }
        val before = if (offering) rim + BUTTON_WIDTH.dp() else HEIGHT.dp() + mark.drawable.intrinsicWidth
        val after = if (offering) rim else END_WIDTH.dp() + rim
        val edge = MARGIN.dp() - rim
        val width = minOf(keyboard.width() - 2 * edge, if (offering || problem) SHORT.dp() else WRITING.dp())
        // The button stays where it is, and the bar grows from there, as far as there is room.
        val left = minOf(button - rim, keyboard.width() - edge - width)

        // All of it keeps its order while the left end moves, or one would slide over another.
        val away = this.left.value - left
        if (writing.shown) writing.at(left + before, left + width - after, away)
        if (this.button.shown) this.button.at(left + rim)
        if (quote.shown) quote.at(left + if (this.button.shown) rim + inButton else HEIGHT.dp(), away)
        if (stage == End.Insert) offer.at(left + (width - ACTION_WIDTH.dp()) / 2, away)
        if (offering) offer.at(left + before - CLOSER.dp(), away)
        go(left, left + width, 0, gently)
    }

    private fun go(from: Int, to: Int, inset: Int, gently: Boolean) {
        for (part in listOf(quote, writing, offer)) part.follow(from - left.target)
        left.target = from.toFloat()
        right.target = to.toFloat()
        this.inset.target = inset.toFloat()
        whole.set(left.target, this.inset.target, right.target, barHigh - this.inset.target)
        if (gently && canMove && !still) move() else settle()
    }

    private companion object {
        const val BUTTON_WIDTH = 56
        const val END_WIDTH = 60
        const val ACTION_WIDTH = 48
        const val CLOSER = 3 // an action to the button, so that both are as far from the ends of the bar
        const val WRITING = 200 // of the bar, while listening and finishing
        const val SHORT = 108 // of the bar, with two things on it: the button and an action, or the cross and the end
        const val HEIGHT = 44
        const val RIM = 2 // of the bar, around the button at its end
        const val LEAST = 28 // to be tapped at all
        const val MARGIN = 18 // clear of rounded screen corners
        const val PRESSED = 0x40808080
    }
}

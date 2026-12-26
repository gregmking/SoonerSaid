package com.gregmking.soonersaid

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation

/**
 * What is happening, and beside it one round button with the one thing to do about it. It stays in one place, whether a
 * keyboard is open or not, and is gone when there is nothing to tell.
 */
class Pill(
    private val service: AccessibilityService, private val settings: Settings, private val context: Context = service,
    /** Not on a locked phone, or with the screen off. */
    private val allowed: () -> Boolean = { true },
) {
    var onFinish: () -> Unit = {}
    var onCancel: () -> Unit = {}

    /** The round button. */
    private enum class Side(val icon: Int, val description: Int) {
        Cancel(R.drawable.ic_close, R.string.cancel),
        Undo(R.drawable.ic_undo, R.string.undo),
        Retry(R.drawable.ic_retry, R.string.retry),
        Dismiss(R.drawable.ic_close, R.string.discard),
    }

    /** All there is to one state. */
    private class Face(
        /** What it shows, or null for handwriting. */
        val message: Message?,
        val description: Int,
        val side: Side? = null,
        val onSide: () -> Unit = {},
        /** Null when tapping the pill itself does nothing. */
        val onTap: (() -> Unit)? = null,
        val problem: Boolean = false,
    )

    private data class Message(val icon: Int?, val text: Int?) {
        /** Free at both ends, in dp. An icon has some room of its own. */
        val rim get() = if (icon == null) 22 else 17
    }

    private val density = context.resources.displayMetrics.density
    private fun Int.dp() = (this * density).toInt()

    /** The pill itself, as far as it can be pressed and read out. */
    private val plate = Command().apply { background = null }
    private val pen = PenLine(context)
    private val messages = List(2) {
        TextView(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            typeface = Typeface.create(context.resources.getFont(R.font.schibsted_grotesk), 700, false)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }
    private val button = Command()

    /** Taps count for what was there when the finger came down. */
    @SuppressLint("AppCompatCustomView")
    private inner class Command : ImageButton(context) {
        private var meant: Face? = null

        init {
            background = round()
            foreground = RippleDrawable(ColorStateList.valueOf(PRESSED), null, round())
            setOnClickListener {
                val meant = meant
                this.meant = null
                val now = face ?: return@setOnClickListener
                if (meant != null && meant !== now) return@setOnClickListener
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (this === button) now.onSide() else now.onTap?.invoke()
            }
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> meant = face
                MotionEvent.ACTION_CANCEL -> meant = null
            }
            return super.dispatchTouchEvent(event)
        }
    }

    private val writing = Part<View>(pen, spoken = false)
    private val said = messages.map { Part<View>(it, spoken = false) }
    private val round = Part<View>(button, pressable = true)
    private val parts = said + writing + round
    /** The right end of the pill. The left one stays where it is. */
    private val right = Spring()
    private val blend = Spring(near = 0.01f)
    private val springs = listOf(right, blend)
    private val cover = Fade(exitSeconds = 0.14f)

    internal val view = Drawn().apply {
        addView(pen, ViewGroup.LayoutParams((LEAST - 2 * PEN_RIM).dp(), HEIGHT.dp()))
        for (message in messages) addView(message, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, HEIGHT.dp()))
        addView(plate, ViewGroup.LayoutParams(LEAST.dp(), HEIGHT.dp()))
        addView(button, ViewGroup.LayoutParams(ROUND.dp(), ROUND.dp()))
    }
    private val window = PillWindow(context, view)

    private var face: Face? = null
    /** What the round button is for, if there is one. */
    internal val sideShown get() = face?.side?.name
    /** The message that is shown, or was last. */
    private var front = 0
    private val shown = arrayOfNulls<Message>(2)
    /** Where the pill will be once it stops moving. */
    internal val whole = RectF()
    private var moving = false
    private var steppedAt = 0L
    private val frame = Runnable {
        val now = AnimationUtils.currentAnimationTimeMillis()
        val passed = now - steppedAt
        steppedAt = now
        step(passed)
    }
    /** For the tests, which have no windows. */
    internal var drawnOnly = 0
    private val canMove get() = (window.open || drawnOnly > 0) && ValueAnimator.areAnimatorsEnabled()
    private val still get() = springs.none { it.moving } && parts.none { it.moving } && !cover.moving
    /** The colors now, and those they change from and to. */
    private var look: ButtonLook? = null
    private var lookBefore: ButtonLook? = null
    private var lookAfter: ButtonLook? = null

    fun idle() = set(null)

    /** Not recording yet. */
    fun starting() {
        pen.clear()
        set(Face(null, R.string.starting))
    }

    /** While a button is [held], letting go of it is how to finish. */
    fun listening(held: Boolean = false) {
        pen.write()
        set(Face(null, R.string.stop, Side.Cancel.takeUnless { held }, { onCancel() }, { onFinish() }))
    }

    fun working() {
        pen.settle()
        set(Face(null, R.string.finishing, Side.Cancel, { onCancel() }))
    }

    fun canceled(undo: () -> Unit, dismiss: () -> Unit) = set(Face(Message(R.drawable.ic_close, null), R.string.canceled, Side.Undo, undo, dismiss))

    fun offerCopy(copy: () -> Unit, dismiss: () -> Unit) = set(Face(Message(R.drawable.ic_copy, R.string.copy_short), R.string.copy, Side.Dismiss, dismiss, copy))

    /** It couldn't be sent. */
    fun failed(retry: () -> Unit, dismiss: () -> Unit) =
        set(Face(Message(null, R.string.not_sent), R.string.not_sent, Side.Retry, retry, dismiss, problem = true))

    /** There is nothing to be done about it here. The main screen says more. */
    fun problem(text: Int, dismiss: () -> Unit) = set(Face(Message(null, text), text, onTap = dismiss, problem = true))

    /** How loud the last tenth of a second was. */
    fun level(value: Float) = pen.level(value)

    /** Whether there was a pill to feel it from. */
    fun haptic(kind: Int): Boolean = window.open && view.performHapticFeedback(kind)

    /** The screen was turned, locked or got other colors. */
    fun refresh() {
        if (face != null && !allowed()) return idle()
        colors(gently = false)
        arrange()
        settle()
        if (window.open) open()
    }

    fun release() {
        view.removeCallbacks(frame)
        moving = false
        face = null
        window.close()
    }

    private fun set(next: Face?) {
        val face = next?.takeIf { allowed() }
        this.face = face
        view.keepScreenOn = face != null && face.message == null && face.description != R.string.finishing
        cover.shown = face != null
        if (face == null) {
            // It leaves as it is. Only it can't be pressed any more.
            for (command in listOf(plate, button)) {
                command.isClickable = false
                command.cancelPendingInputEvents()
                command.isPressed = false
            }
            plate.contentDescription = null
            plate.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
            if (canMove && cover.moving) move() else settle()
            return
        }
        val fresh = cover.value == 0f
        writing.shown = face.message == null
        show(face.message)
        round.shown = face.side != null
        if (face.side != null) {
            val icon = context.getDrawable(face.side.icon)
            if (face.side.icon != button.tag) button.change(icon)
            button.tag = face.side.icon
            button.contentDescription = context.getString(face.side.description)
        }
        plate.isClickable = face.onTap != null
        // Said aloud only when it is news: any sooner, and the microphone would hear it.
        plate.accessibilityLiveRegion = if (face.message != null) View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
        plate.contentDescription = context.getString(face.description)
        colors(gently = !fresh)
        arrange()
        if (fresh) {
            // Nothing to come from: it appears as it will be.
            right.jump()
            for (part in parts) part.jump()
        }
        open()
        if (canMove && !still) move() else settle()
    }

    /** The other of the two takes over, unless it is the same message. */
    private fun show(message: Message?) {
        if (message == null || !said[front].shown || shown[front] != message) {
            said[front].shown = false
            if (message != null) {
                front = 1 - front
                shown[front] = message
                write(messages[front], message)
            }
        }
        if (message != null) said[front].shown = true
    }

    private fun write(view: TextView, message: Message) = view.run {
        text = message.text?.let(context::getString).orEmpty()
        setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT)
        val icon = message.icon?.let(context::getDrawable)?.mutate()
        val size = (if (message.text == null) 26 else 22).dp()
        icon?.setBounds(0, 0, size, size)
        setCompoundDrawables(icon, null, null, null)
        compoundDrawablePadding = if (icon != null && message.text != null) 8.dp() else 0
        val room = room() - 2 * message.rim.dp()
        fun wide() = apply { measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED) }.measuredWidth
        // On a small phone with large text, better a little smaller than cut off.
        val wide = wide()
        if (wide > room) {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * room / wide)
            wide()
        }
        requestLayout()
    }

    /** For the pill alone. */
    private fun room() = (if (drawnOnly > 0) drawnOnly else window.room()) - LEFT.dp() - (GAP + ROUND + EDGE).dp()

    /** To another icon, which fades in if the button can be seen already. */
    private fun ImageButton.change(icon: Drawable?) {
        val before = drawable?.let { if (it is Swap) it.after else it }
        setImageDrawable(if (before == null || icon == null || !round.seen || !canMove) icon else Swap(before, icon))
    }

    /** Sizes the pill for what is on it, and puts everything in its place. */
    private fun arrange() {
        val face = face ?: return
        val text = messages[front].measuredWidth
        val width = when {
            face.message == null -> LEAST.dp()
            face.message.text == null -> ROUND.dp()
            else -> maxOf(LEAST.dp(), text + 2 * face.message.rim.dp())
        }
        right.target = (LEFT.dp() + width).toFloat()
        val away = right.value - right.target
        writing.at((LEFT + PEN_RIM).dp())
        if (face.message != null) said[front].at(LEFT.dp() + (width - text) / 2)
        if (face.side != null) round.at((right.target + GAP.dp()).toInt(), away) else round.follow(-away)
        plate.translationX = LEFT.dp().toFloat()
        val height = minOf(HEIGHT.dp(), width)
        plate.layoutParams = plate.layoutParams.apply {
            this.width = width
            this.height = height
        }
        whole.set(LEFT.dp().toFloat(), 0f, right.target, height.toFloat())
    }

    private fun open() {
        if (drawnOnly == 0) window.show(WIDEST.dp(), (HEIGHT + 2 * SHADOW).dp())
        touch()
    }

    /** What it takes to get from here to there, a frame at a time. */
    internal fun step(milliseconds: Long) {
        if (!moving) return
        // When the phone was too busy to draw, it goes on from there rather than skip ahead.
        val seconds = milliseconds.coerceIn(0, 20) / 1000f
        for (spring in springs) spring.step(seconds, PACE)
        for (part in parts) part.step(seconds, PACE)
        cover.step(seconds)
        if (still) return settle()
        draw()
        view.postOnAnimation(frame)
    }

    private fun move() {
        draw()
        if (moving) return
        moving = true
        steppedAt = AnimationUtils.currentAnimationTimeMillis()
        view.postOnAnimation(frame)
    }

    /** Everything is where it should be. */
    private fun settle() {
        moving = false
        view.removeCallbacks(frame)
        for (spring in springs) spring.jump()
        for (part in parts) part.jump()
        cover.jump()
        draw()
        if (face == null) window.close()
    }

    private fun draw() {
        // Keep the ends round as the recording pill shrinks into the cancel icon.
        val left = LEFT.dp().toFloat()
        view.pill.set(left, 0f, right.value, minOf(HEIGHT.dp().toFloat(), right.value - left))
        view.alpha = cover.value
        touch()
        val before = lookBefore ?: return
        val after = lookAfter ?: return
        paint(if (blend.moving) before.mix(after, blend.value) else after)
        view.invalidate()
    }

    private fun touch() {
        val face = face
        val area = Rect()
        if (face != null) {
            val height = whole.height().toInt()
            val top = ((HEIGHT + 2 * SHADOW).dp() - height) / 2
            area.set(LEFT.dp(), top, right.value.toInt(), top + height)
            if (face.side != null) area.right = (button.translationX + ROUND.dp()).toInt()
        }
        window.touchable(area)
    }

    private fun colors(gently: Boolean) {
        val dark = ButtonLook.isDark(context, settings)
        val style = settings.buttonStyle
        val after = if (face?.problem == true) ButtonLook.ofProblem(context, style, dark) else ButtonLook.of(context, style, dark)
        if (after == lookAfter && gently) return
        lookBefore = look?.takeIf { gently } ?: after
        lookAfter = after
        blend.jump(if (gently) 0f else 1f)
        blend.target = 1f
    }

    private fun paint(look: ButtonLook) {
        if (look == this.look) return
        this.look = look
        view.color = look.bar
        pen.lineColor = look.onBar
        pen.penColor = look.mark
        for (message in messages) {
            message.setTextColor(look.onBar)
            message.compoundDrawableTintList = ColorStateList.valueOf(look.mark)
        }
        button.background.setTint(look.end)
        button.imageTintList = ColorStateList.valueOf(look.onEnd)
    }

    private fun round() = GradientDrawable().apply {
        cornerRadius = HEIGHT.dp() / 2f
        setColor(Color.WHITE)
    }

    /** Draws the pill and the shadows. What is on the pill never shows beside it. */
    internal inner class Drawn : Strip(context) {
        /** Its top is that of the pill, not of the view. */
        val pill = RectF()
        var color = Color.TRANSPARENT
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shape = Path()
        private val now = RectF()
        private val shadows = listOf(Triple(3, 1, 0.18f), Triple(18, 6, 0.2f)).map { (blur, down, alpha) ->
            Triple(BlurMaskFilter(blur * density / 2, BlurMaskFilter.Blur.NORMAL), down * density, alpha)
        }

        init {
            clipChildren = false
        }

        private fun Canvas.capsule(area: RectF, color: Int, strength: Float) {
            val radius = area.height() / 2
            // One close by for the edge, and a soft one below, so that it can be seen on its own color.
            for ((blur, down, alpha) in shadows) {
                paint.maskFilter = blur
                paint.color = ColorUtils.setAlphaComponent(SHADE, (255 * alpha * strength).toInt())
                withTranslation(y = down) { drawRoundRect(area, radius, radius, paint) }
            }
            paint.maskFilter = null
            paint.color = ColorUtils.setAlphaComponent(color, (Color.alpha(color) * strength).toInt())
            drawRoundRect(area, radius, radius, paint)
        }

        override fun dispatchDraw(canvas: Canvas) {
            val top = (height - pill.height()) / 2
            if (button.visibility == VISIBLE && button.alpha > 0) {
                now.set(0f, 0f, button.width.toFloat(), button.height.toFloat())
                now.offset(button.translationX, button.top.toFloat())
                canvas.capsule(now, look?.end ?: color, button.alpha)
            }
            now.set(pill)
            now.offset(0f, top)
            canvas.capsule(now, color, 1f)
            shape.rewind()
            shape.addRoundRect(now, now.height() / 2, now.height() / 2, Path.Direction.CW)
            canvas.withClip(shape) { for (i in 0 until childCount) getChildAt(i).let { if (it !== button && it.visibility == VISIBLE) drawChild(canvas, it, drawingTime) } }
            if (button.visibility == VISIBLE) drawChild(canvas, button, drawingTime)
        }
    }

    internal companion object {
        const val LEFT = 10 // from the edge of the screen
        const val HEIGHT = 52
        const val LEAST = 112 // wide, and while writing
        const val ROUND = 48 // the button
        const val GAP = 6
        const val SHADOW = 26 // above and below, for the shadow
        private const val EDGE = 10
        private const val PEN_RIM = 4
        private const val WIDEST = 400
        private const val TEXT = 16f
        private const val PACE = 27f
        private const val PRESSED = 0x40808080
        private const val SHADE = 0xFF14161F.toInt()
    }
}

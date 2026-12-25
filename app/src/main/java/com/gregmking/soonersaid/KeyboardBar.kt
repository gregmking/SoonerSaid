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
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.SystemClock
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
import android.view.animation.AnimationUtils
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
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
 * It never jumps: [set] says what it should become, and [step] takes it there from wherever it is.
 *
 * Android tells of a keyboard that opens or closes only once it has stopped moving. So that the button doesn't come and
 * go late, what is seen of it is a [KeyboardPicture] in the keyboard's own window, where Android offers that.
 */
@SuppressLint("ClickableViewAccessibility")
class KeyboardBar(private val service: AccessibilityService, private val settings: Settings) {
    var onMain: () -> Unit = {}
    var onCancel: () -> Unit = {}

    private enum class End(val icon: Int?, val description: Int) {
        Finish(R.drawable.ic_quote_close, R.string.stop),
        Working(null, R.string.finishing),
        Retry(R.drawable.ic_retry, R.string.retry),
    }

    private val windows = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private fun Int.dp() = (this * density).toInt()

    private val main = ImageButton(service).apply {
        setImageResource(R.drawable.ic_quote_open)
        contentDescription = service.getString(R.string.dictate)
        background = pill()
        foreground = pressed()
    }
    private val mark = ImageView(service).apply {
        setImageResource(R.drawable.ic_quote_open)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val pen = PenLine(service).apply { contentDescription = service.getString(R.string.mic_notification) }
    private val cancel = ImageButton(service).apply {
        setImageResource(R.drawable.ic_close)
        contentDescription = service.getString(R.string.cancel)
        background = null
        foreground = pressed()
        setOnClickListener { if (!tooSoon()) press(onCancel) }
    }
    private val end = ImageButton(service).apply {
        background = pill()
        foreground = pressed()
        setOnClickListener { if (!tooSoon()) press(onMain) }
    }

    /** What is said on the bar, and what can still be done about what just happened: never more than two things. */
    private inner class Words {
        val label = TextView(service).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            typeface = service.resources.getFont(R.font.schibsted_grotesk)
            setPadding(8.dp(), 0, 4.dp(), 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val actions = List(2) {
            TextView(service).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                textSize = TEXT_SIZE
                typeface = Typeface.create(service.resources.getFont(R.font.schibsted_grotesk), Typeface.BOLD)
                setPadding(12.dp(), 0, 12.dp(), 0)
                foreground = pressed()
            }
        }
        val saying = Part(label)
        val offers = actions.map { Part(it, pressable = true) }
        val parts = offers + saying
        val any get() = parts.any { it.shown }

        fun fill(message: String?, choices: List<Pair<String, () -> Unit>>) {
            // Whatever it still had is gone by now, or as good as.
            for (part in parts) if (!part.shown) part.jump()
            label.text = message.orEmpty()
            label.fitText()
            saying.shown = message != null
            offers.forEachIndexed { i, offer ->
                val choice = choices.getOrNull(i)
                actions[i].text = choice?.first
                actions[i].textSize = TEXT_SIZE // The size of text may have been changed in Android's settings.
                actions[i].setOnClickListener { choice?.second?.invoke() }
                offer.shown = choice != null
            }
        }

        fun leave() {
            for (part in parts) part.shown = false
            // They hold on to what they are about, such as a whole recording.
            for (offer in offers) {
                offer.view.setOnClickListener(null)
                offer.view.isClickable = false
            }
        }
    }

    /** The words that are there now, and those from before, which may still be leaving. */
    private var words = Words()
    private var oldWords = Words()
    private val button = Part(main, pressable = true)
    /** The opening quote mark wherever it goes. Once the button is at rest, that has one of its own. */
    private val quote = Part(mark, spoken = false)
    private val writing = Part(pen)
    private val cross = Part(cancel, pressable = true)
    private val finish = Part(end, pressable = true)
    private val parts = listOf(button, cross, quote, writing, finish) + words.parts + oldWords.parts
    private val left = Spring()
    private val right = Spring()
    /** What the bar leaves free above and below: the button is a little lower. */
    private val inset = Spring()
    private val blend = Spring(near = 0.01f)
    private val springs = listOf(left, right, inset, blend)
    /** Behind a button that is see-through, the bar has to go once it is nearly as small as the button. */
    private val cover = Fade()

    internal val strip = Strip(service).apply {
        val high = BAR_HEIGHT.dp()
        addView(main, ViewGroup.LayoutParams(BUTTON_WIDTH.dp(), HEIGHT.dp()))
        addView(cancel, ViewGroup.LayoutParams(HEIGHT.dp(), HEIGHT.dp()))
        addView(mark, ViewGroup.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(pen, ViewGroup.LayoutParams(0, high))
        addView(end, ViewGroup.LayoutParams(END_WIDTH.dp(), HEIGHT.dp()))
        for (part in words.parts + oldWords.parts) addView(part.view, ViewGroup.LayoutParams(0, high))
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
    /** The keyboard is there. The bar can outlast it, to finish what it has to say. */
    private var open = false
    val visible get() = attached && open
    /** What the end of the bar offers, or null when it has no such end. */
    private var stage: End? = null
    /** There is only a message, which leaves by itself. */
    private var noting = false
    private var problem = false
    private var offering = false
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
    private val canMove get() = (attached || drawnOnly) && ValueAnimator.areAnimatorsEnabled()
    /** The colors now, and those they change from and to. */
    private var look: ButtonLook? = null
    private var lookBefore: ButtonLook? = null
    private var lookAfter: ButtonLook? = null
    private val expanded get() = stage != null || noting || offering
    private var keyboard = Rect()

    private var picture: KeyboardPicture? = null
    private val sighting = Sighting()
    private val nook = Nook()
    /** Nothing has moved for a while. */
    private var settled = false
    /** The keyboard when it was last seen at rest, for each way up of the screen. */
    private val atRest = HashMap<Rect, Rect>()
    /** Where the keyboard has come to rest since it opened. */
    private var rested: Rect? = null
    /** Its window takes all taps, as Gboard's does for some seconds after its floating keyboard was dragged. */
    private var claimed = false
    /** A floating keyboard is on its way to another place. The picture doesn't go with it, so it is gone until then. */
    internal var dragged = false
        private set
    /** The screen the bar was last put on. */
    private var placedOn: Rect? = null
    /** The window that was last given the picture, since the keyboard opened. */
    private var holder: Int? = null
    private var allowed = true

    init {
        main.setOnTouchListener(DragOrTap())
        main.setOnClickListener { onMain() } // also how TalkBack presses it
        for (view in listOf(cancel, end)) view.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) touchedAt = event.downTime
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) touchedAt = null
            false
        }
        // Every new window has to be told anew.
        strip.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = touch()
            override fun onViewDetachedFromWindow(view: View) = Unit
        })
    }

    /** The keyboard is there, though maybe on its way. It is [settled] when it hasn't moved for a while. */
    fun show(keyboardBounds: Rect, settled: Boolean) {
        open = true
        val moved = keyboard != keyboardBounds
        this.settled = settled || this.settled && !moved
        // Before Android 15, there is no telling a keyboard at rest from one that is held halfway.
        val rests = settled && !tellsRest && !Nook.isSliding(keyboardBounds, screen())
        if (rests) atRest[Rect(screen())] = Rect(keyboardBounds)
        if (!dragged && (claimed || isElsewhere(keyboardBounds))) {
            dragged = rested != null
            placePicture()
        }
        // What is going on stays where it can be seen and stopped, wherever the keyboard goes with its app.
        if ((expanded || moving) && moved && !rests) {
            if (attached && placedOn == screen()) return
            follow(usual() ?: keyboardBounds)
        } else {
            follow(keyboardBounds)
        }
        appear()
        fade()
    }

    /** The keyboard is at rest, in its usual place. */
    internal fun rest(keyboardBounds: Rect) {
        atRest[Rect(screen())] = Rect(keyboardBounds)
        if (open) rested = Rect(keyboardBounds)
        dragged = false
        if (open && keyboard != keyboardBounds) follow(keyboardBounds)
    }

    /** A keyboard that is dragged goes to the side. One that shrinks with its app isn't as large, and one that closes goes down. */
    private fun isElsewhere(now: Rect): Boolean {
        val before = rested ?: return false
        return now.left != before.left && now.width() < screen().width() && now.isAsLargeAs(before)
    }

    private fun Rect.isAsLargeAs(other: Rect) = width() == other.width() && height() == other.height()

    /**
     * Where the keyboard is, among all that its window takes [taps] for. When that is everything, a keyboard that floats
     * is still thought to be where it was seen last.
     */
    fun keyboardIn(taps: Region): Rect {
        val found = com.gregmking.soonersaid.keyboardIn(taps)
        val screen = screen()
        val known = atRest[screen]
        claimed = known != null && known.width() < found.width() && found.height() > screen.height() * 0.85f
        if (known == null || !claimed) return found
        return Rect(if (open && placedOn == screen && keyboard.isAsLargeAs(known)) keyboard else known)
    }

    /** The screen has been turned. Where the keyboard is now is told later, when it has stopped moving. */
    fun turned() {
        if (placedOn != screen()) {
            settled = false
            stay()
        }
        if (attached && (expanded || moving) && placedOn != screen()) usual()?.let(::follow)
        placePicture()
        fade()
    }

    /** Whatever the keyboard did before, it isn't being dragged. */
    private fun stay() {
        rested = null
        dragged = false
    }

    /** Where the keyboard is when it is at rest: where it was the last time, or else at the bottom. */
    private fun usual(): Rect? {
        val screen = screen()
        return atRest[screen]?.let(::Rect)
            ?: if (hasThreeButtons()) null else Rect(screen.left, screen.centerY(), screen.right, screen.bottom)
    }

    private fun follow(keyboardBounds: Rect) {
        val resized = keyboard.width() != keyboardBounds.width()
        keyboard = Rect(keyboardBounds)
        colors(gently = false)
        if (resized) arrange(gently = false)
        place()
    }

    fun hide() {
        // Known already. What there is to say since then stays, but not over a password.
        if (!open && allowed) return
        open = false
        settled = false
        stay()
        sighting.closed()
        holder = null
        leave()
        fade()
    }

    private fun appear() {
        if (attached) {
            // It may have been on its way out.
            strip.animate().cancel()
            strip.alpha = 1f
            return
        }
        strip.alpha = 1f
        windows.addView(strip, params)
        attached = true
    }

    /** The button goes with the keyboard. A bar that is still there fades away. */
    private fun leave() {
        if (!attached) return
        if (!canMove || !expanded && !moving) return remove()
        strip.animate().alpha(0f).setDuration(120).withEndAction(::remove)
    }

    private fun remove() {
        strip.animate().cancel()
        if (attached) windows.removeView(strip)
        attached = false
        settle()
    }

    /** The keyboard's window is about to slide in. Where the keyboard is in it was found out the last time. */
    fun opening(windowId: Int) {
        sighting.reopened()
        holder = null
        stay()
        nook.opening()
        if (nook.keyboard(screen()) != null) attach(windowId, retry = false)
        fade()
    }

    /** Puts the picture of the button in the keyboard's window, which measures [size] and was at [frame] a moment ago. */
    fun found(windowId: Int, keyboard: Rect?, frame: Rect, size: Rect, settled: Boolean) {
        val screen = screen()
        // On its side, a keyboard may well float.
        val guess = !hasThreeButtons() && screen.height() > screen.width()
        val still = nook.look(keyboard.takeUnless { claimed }, frame, size, screen, settled, guess)
        if (still && keyboard != null) rest(keyboard)
        if (nook.keyboard(screen()) != null) attach(windowId, retry = still && !sighting.reliable)
        fade()
    }

    /** Android keeps a note of every time this is done, so it isn't done more often than needed. */
    private fun attach(windowId: Int, retry: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val picture = picture ?: KeyboardPicture(service, BUTTON_WIDTH.dp(), HEIGHT.dp()) {
            sighting.changed(it, covered = visible)
            fade()
        }.apply {
            view.setImageResource(R.drawable.ic_quote_open)
            picture = this
        }
        paintPicture()
        placePicture()
        if (holder == windowId && !retry) return
        holder = windowId
        picture.attach(windowId)
    }

    /** Not over a password. */
    fun allow(allowed: Boolean) {
        if (allowed == this.allowed) return
        this.allowed = allowed
        placePicture()
    }

    fun release() {
        hide()
        remove()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) picture?.release()
        picture = null
    }

    /**
     * The button isn't drawn where its picture is, or it would stay behind when the keyboard closes. Nor while the
     * keyboard moves, or may still move, which it can't keep up with. It still takes the taps, and shows itself while it
     * is pressed.
     */
    private fun fade() {
        val leftToPicture = sighting.reliable || picture != null && !settled
        if (!moving && !expanded) main.alpha = if (leftToPicture && !main.isPressed) 0f else 1f
    }

    private val tellsRest = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    private fun screen() = windows.currentWindowMetrics.bounds

    fun idle() = set(null)

    /** Not recording yet. */
    fun starting() {
        pen.clear()
        startedAt = SystemClock.uptimeMillis()
        set(End.Finish)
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
        val stageBefore = this.stage
        this.stage = stage
        this.noting = noting
        this.problem = problem
        offering = choices.isNotEmpty()
        // The screen would go off in the middle of a long dictation, and take the keyboard with it.
        params.flags = if (stage == End.Finish) params.flags or LayoutParams.FLAG_KEEP_SCREEN_ON else params.flags and LayoutParams.FLAG_KEEP_SCREEN_ON.inv()

        if (words.any) words = oldWords.also { oldWords = words }
        oldWords.leave()
        words.fill(message, choices)
        button.shown = stage == null && !noting
        // A problem has much to say, and a color of its own.
        quote.shown = !problem
        finish.shown = stage != null
        writing.shown = stage != null && message == null
        cross.shown = stage != null
        strip.isClickable = noting
        if (stage != null && stage != stageBefore) {
            setIcon(stage)
            end.contentDescription = service.getString(stage.description)
            end.isEnabled = stage != End.Working
        }

        // Tapped just as the keyboard left: the bar belongs where that was before it moved.
        if (expanded) {
            val known = atRest[screen()] ?: if (placedOn != null && placedOn != screen()) usual() else null
            if (known != null) keyboard = Rect(known) else if (Nook.isSliding(keyboard, screen())) keyboard.offset(0, screen().bottom - keyboard.bottom)
        }
        colors(gently = true)
        arrange(gently = true)
        if (open || expanded) {
            // There may be something to say just after the keyboard closed.
            if (expanded && allowed && !keyboard.isEmpty) appear()
            place()
        } else {
            leave()
        }
        fade()
    }

    private fun setIcon(stage: End) {
        val icon = stage.icon?.let(service::getDrawable) ?: Dots(service)
        val before = end.drawable?.let { if (it is Swap) it.after else it }
        if (before == null || !finish.seen || !canMove) return end.setImageDrawable(icon)
        end.setImageDrawable(Swap(before, icon))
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
        fade()
    }

    private fun draw() {
        strip.bar.set(left.value, inset.value, right.value, BAR_HEIGHT.dp() - inset.value)
        // These two go along with the ends of the bar.
        cancel.translationX = left.value
        end.translationX = right.value - (END_WIDTH + RIM).dp()
        val before = lookBefore ?: return
        val after = lookAfter ?: return
        paint(if (blend.moving) before.mix(after, blend.value) else after)
        strip.invalidate()
    }

    private fun plainLook() = ButtonLook.of(service, settings.buttonStyle, ButtonLook.isDark(service, settings))

    private fun colors(gently: Boolean) {
        val dark = ButtonLook.isDark(service, settings)
        val plain = if (problem) ButtonLook.ofProblem(service, settings.buttonStyle, dark) else ButtonLook.of(service, settings.buttonStyle, dark)
        val clear = Color.alpha(plain.button) == 0
        cover.shown = expanded || !clear
        // It hides the picture of the button from the start, or there would be two quote marks.
        if (cover.shown) cover.jump()
        // The bar comes from the button and goes back to it, and so does the quote mark.
        val after = plain.copy(bar = if (expanded || clear) plain.bar else plain.button, mark = if (stage != null || noting) plain.mark else plain.onButton)
        if (after == lookAfter) return
        lookBefore = look ?: after
        lookAfter = after
        blend.jump(0f)
        blend.target = 1f
        if (!gently && !moving) settle()
        paintPicture()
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
        for (each in listOf(words, oldWords)) {
            each.label.setTextColor(look.onBar)
            for (action in each.actions) action.setTextColor(look.onBar)
        }
        pen.lineColor = look.onBar
        pen.penColor = look.mark
        cancel.tint(look.onBar)
        end.background.setTint(look.end)
        end.tint(look.onEnd)
    }

    private fun paintPicture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val look = plainLook()
        picture?.view?.apply {
            background = pill().apply { setTint(look.button) }
            imageTintList = ColorStateList.valueOf(look.onButton)
        }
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

    private fun place() {
        if (keyboard.isEmpty) return
        placedOn = Rect(screen())
        params.width = keyboard.width()
        params.x = keyboard.left
        params.y = settings.buttonOffset.second.dp() + top(keyboard) - RIM.dp()
        if (attached) windows.updateViewLayout(strip, params)
        touch()
        placePicture()
    }

    /** Elsewhere on the strip, the keyboard gets the taps. */
    private fun touch() {
        strip.rootSurfaceControl?.setTouchableRegion(Region(Rect().also(whole::roundOut)))
    }

    private fun placePicture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val within = nook.keyboard(screen())
        // First to its place, or it could be seen in the old one for a moment.
        if (within != null) picture?.move(within.left + buttonLeft(within.width()), settings.buttonOffset.second.dp() + top(within))
        // Where it was with the phone the other way up is no use here.
        picture?.show(allowed && within != null && !dragged)
    }

    /** Where the button was dragged to may lie outside a keyboard that is narrower, such as after turning the phone. */
    private fun buttonLeft(width: Int) =
        (MARGIN + settings.buttonOffset.first).dp().coerceIn(RIM.dp(), maxOf(RIM.dp(), width - (BUTTON_WIDTH + RIM).dp()))

    /** For the tests, which have no windows. */
    internal fun arrange(keyboard: Rect) {
        this.keyboard = keyboard
        drawnOnly = true
        arrange(gently = false)
    }

    /** Sizes the bar to what is on it, and puts everything in its place. */
    private fun arrange(gently: Boolean) {
        val rim = RIM.dp()
        val button = buttonLeft(keyboard.width())
        val inButton = (BUTTON_WIDTH.dp() - mark.drawable.intrinsicWidth) / 2
        if (!expanded) {
            this.button.at(button)
            quote.at(button + inButton)
            return go(button, button + BUTTON_WIDTH.dp(), rim, gently)
        }
        val message = words.saying.shown
        val shown = words.offers.filter { it.shown }
        val spoken = if (message) words.label.textWidth() else 0
        val before = when {
            stage != null -> if (problem) BESIDE_CANCEL.dp() else HEIGHT.dp() + mark.drawable.intrinsicWidth
            noting -> NOTE_START.dp() + mark.drawable.intrinsicWidth
            else -> rim + BUTTON_WIDTH.dp()
        }
        val after = if (stage != null) END_WIDTH.dp() + rim else if (noting) 3 * rim else rim
        val edge = MARGIN.dp() - rim
        val most = minOf(LONGEST.dp(), keyboard.width() - 2 * edge)
        val width = minOf(most, maxOf(NORMAL.dp(), before + spoken + shown.sumOf { it.view.textWidth() } + after))
        // The button stays where it is, and the bar grows from there, as far as there is room.
        val leftward = button + BUTTON_WIDTH.dp() / 2 > keyboard.width() / 2
        val left = (if (leftward) button + BUTTON_WIDTH.dp() + rim - width else button - rim)
            .coerceAtLeast(minOf(edge, button - rim))
            .coerceAtMost(maxOf(keyboard.width() - edge, button + BUTTON_WIDTH.dp() + rim) - width)

        if (writing.shown) writing.at(left + before, left + width - after)
        // Beside a button on the right, everything is on the other side of it.
        val mirrored = leftward && offering
        val beside = left + if (mirrored) width - rim - BUTTON_WIDTH.dp() else rim
        if (this.button.shown) this.button.at(beside)
        quote.at(if (this.button.shown) beside + inButton else left + if (noting) NOTE_START.dp() else HEIGHT.dp())
        var room = width - before - after
        val widths = shown.map { minOf(it.view.textWidth(), room).also { wide -> room -= wide } }
        var from = left + if (mirrored) after else before
        if (message) words.saying.at(from, from + room)
        from += if (message || mirrored) room else 0
        shown.forEachIndexed { i, action ->
            action.at(from, from + widths[i])
            from += widths[i]
        }
        go(left, left + width, 0, gently)
    }

    private fun go(from: Int, to: Int, inset: Int, gently: Boolean) {
        left.target = from.toFloat()
        right.target = to.toFloat()
        this.inset.target = inset.toFloat()
        whole.set(left.target, this.inset.target, right.target, BAR_HEIGHT.dp() - this.inset.target)
        if (gently && canMove && !still) move() else settle()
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
            if (event.actionMasked == MotionEvent.ACTION_DOWN && !button.shown) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = false
                    downX = event.rawX
                    downY = event.rawY
                    start = ((buttonLeft(keyboard.width()) / density).roundToInt() - MARGIN) to settings.buttonOffset.second
                    view.drawableHotspotChanged(event.x, event.y)
                    feel(true)
                    if (!expanded) view.postDelayed(pickUp, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> if (dragging) {
                    settings.buttonOffset = Pair(
                        start.first + ((event.rawX - downX) / density).toInt(),
                        start.second + ((event.rawY - downY) / density).toInt(),
                    )
                    arrange(gently = false)
                    place()
                }
                MotionEvent.ACTION_UP -> {
                    feel(false)
                    view.removeCallbacks(pickUp)
                    if (!dragging && view.isEnabled) view.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    feel(false)
                    view.removeCallbacks(pickUp)
                }
            }
            return true
        }

        private fun feel(pressed: Boolean) {
            main.isPressed = pressed
            fade()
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
        const val PRESSED = 0x40808080
        const val LIFT = 6 // the strip is 48 dp tall on some phones, 60 on others
    }
}

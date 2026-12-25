package com.gregmking.soonersaid

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.view.Display
import android.view.SurfaceControl
import android.view.SurfaceControlViewHost
import android.view.WindowManager
import android.widget.ImageView
import android.window.TrustedPresentationThresholds
import androidx.annotation.RequiresApi
import androidx.core.view.doOnAttach
import java.util.function.Consumer

/**
 * A picture of the button inside the keyboard's own window, so that it slides in and out as one with the keyboard. It
 * can't be touched: a window like that would take the focus from the app, and TalkBack wouldn't find it. The real button
 * lies over it, unseen.
 *
 * There is one for as long as the service runs, as Android holds on to everything that was ever attached.
 *
 * [onSeen] is told when it comes on the screen, and when it leaves it or is covered. Android 15 is the first to tell.
 */
@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
class KeyboardPicture(private val service: AccessibilityService, width: Int, height: Int, onSeen: (Boolean) -> Unit) {
    val view = ImageView(service).apply { scaleType = ImageView.ScaleType.CENTER }
    private val windows = service.getSystemService(WindowManager::class.java)
    private val display = service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    private val host = SurfaceControlViewHost(service, display, null as IBinder?)
    private val content: SurfaceControlViewHost.SurfacePackage
    private val listener = Consumer<Boolean> { onSeen(it) }

    init {
        view.doOnAttach {
            view.rootSurfaceControl?.setTouchableRegion(Region())
            // Any part of it will do, as soon as it has been there for a frame.
            windows.registerTrustedPresentationListener(view.windowToken, TrustedPresentationThresholds(0.01f, 0.01f, 10), service.mainExecutor, listener)
        }
        host.setView(view, width, height)
        content = checkNotNull(host.surfacePackage)
    }

    /** Nothing happens if that window isn't on the screen, or already has the picture. */
    fun attach(windowId: Int) = service.attachAccessibilityOverlayToWindow(windowId, content.surfaceControl)

    /** Pixels from the top left of the keyboard's window. */
    fun move(x: Int, y: Int) = change { setPosition(it, x.toFloat(), y.toFloat()).setLayer(it, 1) }

    fun show(shown: Boolean) = change { setVisibility(it, shown) }

    fun release() {
        windows.unregisterTrustedPresentationListener(listener)
        change { reparent(it, null) }
        content.release()
        host.release()
    }

    private fun change(what: SurfaceControl.Transaction.(SurfaceControl) -> Unit) = SurfaceControl.Transaction().use {
        it.what(content.surfaceControl)
        it.apply()
    }
}

/**
 * Where the keyboard is within its window. That stays the same while the window slides, or grows and shrinks with an app
 * that opens or closes. But Android tells of the two at different moments, so they are only compared when both are at rest.
 * Each way up of the screen, and each size of the window, has a place of its own.
 */
class Nook {
    private val places = HashMap<Rect, HashMap<Pair<Int, Int>, Rect>>()
    /** The size the window was last seen with, and the screen it was on. */
    private var now: Pair<Rect, Pair<Int, Int>>? = null

    /** Pixels from the top left of the window. Null until it is known. */
    fun keyboard(screen: Rect): Rect? {
        val places = places[screen] ?: return null
        val size = now?.takeIf { it.first == screen }?.second ?: return places.values.singleOrNull()
        return places[size]
    }

    /** Another app may give the window another size. */
    fun opening() {
        now = null
    }

    /**
     * [window] is where it is seen on the [screen], and [size] what it measures itself. [settled] means that nothing has
     * moved for a while. Returns whether everything was at rest. Until then, with [guess], a window that is new is taken
     * to be all keyboard.
     */
    fun look(keyboard: Rect?, window: Rect, size: Rect, screen: Rect, settled: Boolean, guess: Boolean): Boolean {
        if (size.isEmpty) return false
        val whole = window.width() == size.width() && window.height() == size.height() && !isSliding(window, screen)
        // Only a keyboard as wide as its window shows by itself that it isn't shrunk.
        val still = whole && keyboard != null && !keyboard.isEmpty && !isSliding(keyboard, screen) && window.contains(keyboard) &&
            (settled || keyboard.width() == size.width())
        val place = size.width() to size.height()
        now = Rect(screen) to place
        val places = places.getOrPut(Rect(screen)) { HashMap() }
        if (still) places[place] = Rect(keyboard).apply { offset(-window.left, -window.top) }
        else if (guess && place !in places) places[place] = Rect(0, 0, size.width(), size.height())
        return still
    }

    companion object {
        /** A keyboard comes from below the screen, and leaves that way. */
        fun isSliding(what: Rect, screen: Rect) = what.bottom > screen.bottom
    }
}

/**
 * Where the keyboard is, among all that its window takes taps for. Beside a keyboard that floats, that can be a strip along
 * the bottom of the screen, or something that pops up from a key. While it is dragged, and for a while after, it is
 * everything. Then it is still thought to be where it was [before].
 */
fun keyboardIn(taps: Region, screen: Rect, before: Rect?): Rect {
    val bands = ArrayList<Rect>()
    val each = RegionIterator(taps)
    val band = Rect()
    while (each.next(band)) bands += Rect(band)
    val main = bands.maxByOrNull { it.width().toLong() * it.height() } ?: return Rect()
    if (before != null && before.width() < main.width() && main.height() > screen.height() * 0.85f) return Rect(before)
    // A region comes in bands from top to bottom. Those of the keyboard touch, and are at least as wide as the largest.
    val found = Rect(main)
    fun belongs(it: Rect) = it.left <= main.left && it.right >= main.right
    for (it in bands.sortedByDescending { it.bottom }) if (it.bottom == found.top && belongs(it)) found.top = it.top
    for (it in bands.sortedBy { it.top }) if (it.top == found.bottom && belongs(it)) found.bottom = it.bottom
    return found
}

/** Whether the picture can be relied on to show the button. The real button covers it, after which Android calls it unseen. */
class Sighting {
    private var seen = false
    var reliable = false
        private set

    fun changed(seen: Boolean, covered: Boolean) {
        this.seen = seen
        if (seen) reliable = true else if (!covered) reliable = false
    }

    /** The keyboard has closed, or so it seems: just before it opens, that is old news. */
    fun closed() {
        reliable = seen
    }

    /** The keyboard opens with a new window surface, which doesn't have the picture yet. */
    fun reopened() {
        seen = false
        reliable = false
    }
}

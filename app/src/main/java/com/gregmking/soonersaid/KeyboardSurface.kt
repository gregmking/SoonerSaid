package com.gregmking.soonersaid

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.view.SurfaceControl
import android.view.SurfaceControlViewHost
import android.view.View
import android.window.InputTransferToken

/** One surface for drawing and input. All coordinates are relative to the IME window. */
internal class KeyboardSurface(private val service: AccessibilityService, context: Context, private val view: View) {
    private val host = SurfaceControlViewHost(context, context.display, null as InputTransferToken?)
    private var content: SurfaceControlViewHost.SurfacePackage? = null
    private var parent: Int? = null
    private var bounds = Rect()

    fun show(id: Int, rect: Rect) {
        if (parent == id && bounds == rect) return
        val layout = SurfaceControlViewHost.LayoutParams(rect.width(), rect.height(), false).apply { title = "Sooner Said" }
        if (content == null) {
            host.setView(view, layout)
            content = checkNotNull(host.surfacePackage)
        } else if (rect.width() != bounds.width() || rect.height() != bounds.height()) {
            host.relayout(layout)
        }
        val surface = checkNotNull(content).surfaceControl
        if (parent != id) {
            hide()
            service.attachAccessibilityOverlayToWindow(id, surface)
        }
        SurfaceControl.Transaction().use {
            it.setPosition(surface, rect.left.toFloat(), rect.top.toFloat()).setLayer(surface, 1).setVisibility(surface, true).apply()
        }
        bounds = Rect(rect)
        parent = id
    }

    fun hide() {
        parent = null
        view.rootSurfaceControl?.setTouchableRegion(Region())
        content?.surfaceControl?.let { surface ->
            SurfaceControl.Transaction().use { it.setVisibility(surface, false).apply() }
        }
    }

    fun release() {
        try {
            content?.surfaceControl?.let { surface ->
                SurfaceControl.Transaction().use { it.setVisibility(surface, false).reparent(surface, null).apply() }
            }
        } finally {
            content?.release()
            host.release()
        }
    }
}

/**
 * Where the keyboard is, among all that its window takes taps for. Beside a keyboard that floats, that can be a strip along
 * the bottom of the screen, or something that pops up from a key.
 */
fun keyboardIn(taps: Region): Rect {
    val bands = ArrayList<Rect>()
    val each = RegionIterator(taps)
    val band = Rect()
    while (each.next(band)) bands += Rect(band)
    val main = bands.maxByOrNull { it.width().toLong() * it.height() } ?: return Rect()
    // A region comes in bands from top to bottom. Those of the keyboard touch, and are at least as wide as the largest.
    val found = Rect(main)
    fun belongs(it: Rect) = it.left <= main.left && it.right >= main.right
    for (it in bands.sortedByDescending { it.bottom }) if (it.bottom == found.top && belongs(it)) found.top = it.top
    for (it in bands.sortedBy { it.top }) if (it.top == found.bottom && belongs(it)) found.bottom = it.bottom
    return found
}


/** The actual Android navigation row wins over estimates. Never straddle the parent boundary. */
internal fun slot(keys: Rect, frame: Rect, window: Rect, row: Rect?, density: Float, floating: Boolean): Rect? {
    if (keys.isEmpty || window.isEmpty || frame.isEmpty) return null
    val local = Rect(keys).apply { offset(window.left - frame.left, window.top - frame.top) }
    val height = (48 * density).toInt()
    val area = when {
        floating -> Rect(local.left, local.bottom - height, local.right, local.bottom)
        row != null && !row.isEmpty -> Rect(row)
        local.top - window.top >= height -> Rect(local.left, local.top - height, local.right, local.top)
        else -> return null
    }
    if (!area.intersect(window) || area.width() < 180 * density || area.height() < 32 * density) return null
    if (area.height() > height) {
        area.top = area.centerY() - height / 2
        area.bottom = area.top + height
    }
    return area
}

/** Logical start in dp for a 56 dp key. Leave room for system actions at both ends. */
internal fun anchor(width: Float, position: Float): Float {
    val margin = minOf(64f, ((width - 56f) / 2).coerceAtLeast(0f))
    return margin + (width - 56f - 2 * margin).coerceAtLeast(0f) * position.coerceIn(0f, 1f)
}

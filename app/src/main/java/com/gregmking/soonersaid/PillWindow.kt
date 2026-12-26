package com.gregmking.soonersaid

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager

/** A window of its own at the left of the screen, over every app and any keyboard. It never takes the cursor. */
internal class PillWindow(private val context: Context, private val view: View) {
    private val manager = context.getSystemService(WindowManager::class.java)
    private var hit: Rect? = null
    var open = false
        private set

    init {
        // A new window takes every tap until it is told otherwise.
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = tell()
            override fun onViewDetachedFromWindow(view: View) = Unit
        })
    }

    /** Clear of the camera and the navigation bar, which can be at the left when the phone is on its side. */
    @SuppressLint("RtlHardcoded")
    private fun place(width: Int, height: Int): WindowManager.LayoutParams {
        val screen = manager.maximumWindowMetrics
        val edge = screen.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout() or WindowInsets.Type.navigationBars()).left
        return WindowManager.LayoutParams(
            minOf(width, screen.bounds.width() - edge), height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            title = "Sooner Said"
            gravity = Gravity.LEFT or Gravity.TOP // Also where people read from right to left: it isn't part of their page.
            x = edge
            y = (screen.bounds.height() * DOWN).toInt() - height / 2
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            windowAnimations = 0
        }
    }

    /** Also when it is open, as the screen may have turned. */
    fun show(width: Int, height: Int) {
        try {
            if (open) manager.updateViewLayout(view, place(width, height)) else manager.addView(view, place(width, height))
            open = true
        } catch (e: RuntimeException) {
            // Dictation works without it.
            Log.w("SoonerSaid", "No pill: ${e.javaClass.simpleName}")
        }
    }

    fun close() {
        if (!open) return
        open = false
        manager.removeView(view) // Not at once: this may be its own tap or frame.
    }

    /** Taps anywhere else belong to the app below. */
    fun touchable(area: Rect) {
        if (area == hit) return
        hit = Rect(area)
        tell()
    }

    private fun tell() {
        view.rootSurfaceControl?.setTouchableRegion(hit?.let(::Region) ?: Region())
    }

    /** What is left of the width of the screen for the pill, in pixels. */
    fun room() = place(Int.MAX_VALUE, 0).width

    companion object {
        /** The middle of the pill, as a part of the height of the screen. */
        const val DOWN = 0.4f
    }
}

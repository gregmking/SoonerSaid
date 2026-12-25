package com.gregmking.soonersaid

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.ViewGroup

/**
 * What the bar is drawn on: as wide as the keyboard, and see-through but for the bar. So the bar can change its size without
 * its window doing so, which would stutter. Children are centered from top to bottom, and put in place with their translation.
 */
@SuppressLint("ViewConstructor")
class Strip(context: Context) : ViewGroup(context) {
    /** The bar once it has opened. */
    val full = RectF()
    /** The part of it that shows. */
    val bar = RectF()
    private val rest = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()

    var color = Color.TRANSPARENT
        set(value) {
            field = value
            invalidate()
        }

    /** Shows [full], or the part of it that has grown out of [rest] so far, from 0 to 1. */
    fun show(rest: RectF, full: RectF, grown: Float) {
        this.rest.set(rest)
        this.full.set(full)
        grow(grown)
    }

    fun grow(grown: Float) {
        fun between(from: Float, to: Float) = from + (to - from) * grown
        bar.set(between(rest.left, full.left), between(rest.top, full.top), between(rest.right, full.right), between(rest.bottom, full.bottom))
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        fun exactly(size: Int) =
            if (size < 0) MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED) else MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).run { measure(exactly(layoutParams.width), exactly(layoutParams.height)) }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        for (i in 0 until childCount) getChildAt(i).run {
            val above = (bottom - top - measuredHeight) / 2
            layout(0, above, measuredWidth, above + measuredHeight)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        // Only the button, which has a shape of its own.
        if (color == Color.TRANSPARENT) return super.dispatchDraw(canvas)
        val radius = bar.height() / 2
        paint.color = color
        canvas.drawRoundRect(bar, radius, radius, paint)
        shape.rewind()
        shape.addRoundRect(bar, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(shape)
        super.dispatchDraw(canvas)
        canvas.restore()
    }
}

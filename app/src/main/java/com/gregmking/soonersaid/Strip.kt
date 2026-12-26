package com.gregmking.soonersaid

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup

/**
 * Larger than what can be seen on it, so that things can move and change size without their window doing so, which would
 * stutter. Children are centered from top to bottom, and put in place with their translation.
 */
@SuppressLint("ViewConstructor")
open class Strip(context: Context) : ViewGroup(context) {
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
}

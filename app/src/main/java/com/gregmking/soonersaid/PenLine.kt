package com.gregmking.soonersaid

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Draws a line of looping handwriting with a pen at its end. Time is where in the writing something is, in seconds. */
class Handwriting(private val density: Float) {
    private val path = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Writes from the left until the line is full, then moves along with the pen. [size] gives the loops' size, 0 to 1. */
    fun draw(
        canvas: Canvas, width: Float, height: Float, lineColor: Int, penColor: Int, time: Double, penSize: Float = 1f,
        size: (Double) -> Float,
    ) {
        val left = 8 * density
        val room = width - left - 15 * density
        val baseline = height / 2 + 3 * density
        val speed = SPEED * density
        val end = min(room.toDouble(), time * speed)
        val first = time - end / speed
        var x = 0f
        var y = 0f
        fun move(at: Double) {
            val along = ((at - first) * speed).toFloat()
            // Loops shrink on their way out, so none is cut in half by the edge.
            val loop = size(at) * min(1f, along / (10 * density)) * density
            val turn = at * 2 * PI * LOOPS
            val sin = sin(turn).toFloat()
            val cos = cos(turn).toFloat()
            x = left + along + loop * (5.2f * sin + 2.6f * cos)
            y = baseline - loop * (10.5f * cos + 2)
        }
        path.rewind()
        move(first)
        path.moveTo(x, y)
        // Always the same points of the writing, or it would shimmer as it moves.
        var step = ceil(first / STEP).toLong()
        while (step * STEP < time) {
            move(step++ * STEP)
            path.lineTo(x, y)
        }
        move(time)
        path.lineTo(x, y)
        line.color = lineColor
        pen.color = penColor
        canvas.drawPath(path, line)
        canvas.drawCircle(x, y, 3.2f * density * penSize, pen)
    }

    companion object {
        /** In dp and loops a second. */
        private const val SPEED = 42
        private const val LOOPS = 4
        private const val STEP = 0.01

        /** For a picture that stands still. */
        const val SAMPLE_TIME = 2.6
        fun sample(at: Double) = (((at - 0.2) / 0.3).coerceIn(0.0, 1.0) * (0.65 + 0.3 * sin(at * 5.3) * sin(at * 2.1 + 1))).toFloat()
    }
}

/** Writes while someone talks, the louder the larger, and draws a plain line while they don't. */
class PenLine(context: Context) : View(context) {
    var lineColor = 0
        set(value) {
            if (value != field) invalidate()
            field = value
        }
    var penColor = 0
        set(value) {
            if (value != field) invalidate()
            field = value
        }

    private enum class Stage { Waiting, Writing, Settling }

    private val writing = Handwriting(resources.displayMetrics.density)
    private var stage = Stage.Waiting

    /** The latest sizes, ten a second, and how many there have been. */
    private val sizes = FloatArray(64)
    private var count = 0
    private var latest = 0f
    private var loudest = 0f

    private var time = 0.0
    private var drawnAt = 0L
    private var settlingSince = 0L

    /** Nothing is being recorded yet: the pen waits, dimmed. */
    fun clear() {
        stage = Stage.Waiting
        count = 0
        latest = 0f
        loudest = SOFT_SPEECH
        time = 0.0
        invalidate()
    }

    fun write() {
        stage = Stage.Writing
        drawnAt = SystemClock.uptimeMillis()
        invalidate()
    }

    /** The writing becomes a straight line, and the pen beats until the text is there. */
    fun settle() {
        if (stage == Stage.Settling) return
        stage = Stage.Settling
        settlingSince = SystemClock.uptimeMillis()
        invalidate()
    }

    /** Call for every tenth of a second recorded. */
    fun level(value: Float) {
        // Microphones and voices differ, so what counts is how this compares to the rest. A single bang is soon forgotten.
        loudest = maxOf(loudest * 0.995f, value, SOFT_SPEECH)
        val size = ((value / loudest - 0.12f) / 0.5f).coerceIn(0f, 1f)
        latest += (size - latest) * if (size > latest) 0.7f else 0.4f
        sizes[count++ % sizes.size] = latest
    }

    private fun dimmed(color: Int) = color and 0xFFFFFF or (0x66 shl 24)

    private fun size(at: Double): Float {
        val place = at * 10
        val index = place.toInt()
        val part = (place - index).toFloat()
        return sizeOf(index) * (1 - part) + sizeOf(index + 1) * part
    }

    private fun sizeOf(index: Int) = if (index < 0 || index >= count || index < count - sizes.size) 0f else sizes[index % sizes.size]

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (stage == Stage.Waiting) {
            return writing.draw(canvas, width.toFloat(), height.toFloat(), 0, dimmed(penColor), 0.0) { 0f }
        }
        val settling = if (stage == Stage.Settling) (now - settlingSince) / 1000f else 0f
        val still = !ValueAnimator.areAnimatorsEnabled()
        val loops = if (stage == Stage.Settling && still) 0f else 1 - (settling / 0.45f).coerceAtMost(1f)
        if (still) {
            writing.draw(canvas, width.toFloat(), height.toFloat(), lineColor, penColor, Handwriting.SAMPLE_TIME) { Handwriting.sample(it) * loops }
            return
        }
        if (stage == Stage.Writing) {
            // Sound comes in pieces, not always on time. The pen stays a little behind and evens that out.
            val known = maxOf(0, count - 1) / 10.0
            val pace = (1 + (known - time - 0.12) * 1.5).coerceIn(0.5, 2.0)
            time = min(known, time + (now - drawnAt) / 1000.0 * pace)
            drawnAt = now
        }
        val penSize = if (stage == Stage.Settling) 1 + 0.35f * sin(settling * 12) else 1f
        writing.draw(canvas, width.toFloat(), height.toFloat(), lineColor, penColor, time, penSize) { size(it) * loops }
        postInvalidateOnAnimation()
    }

    private companion object {
        const val SOFT_SPEECH = 0.02f
    }
}

package com.gregmking.soonersaid

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import androidx.core.graphics.ColorUtils

enum class ButtonStyle { Signature, Matching, Quiet }

/** The colors of the button, and of the pill: [bar] is the pill itself, [end] its round button and the keyboard's while it records. */
data class ButtonLook(
    val button: Int, val onButton: Int, val bar: Int, val onBar: Int, val mark: Int, val end: Int, val onEnd: Int,
) {
    /** On the way from this look to [other], from 0 to 1. */
    fun mix(other: ButtonLook, part: Float): ButtonLook {
        fun mix(from: Int, to: Int): Int {
            // What can't be seen has no color of its own.
            val start = if (Color.alpha(from) == 0) to and 0xFFFFFF else from
            val stop = if (Color.alpha(to) == 0) from and 0xFFFFFF else to
            return ColorUtils.blendARGB(start, stop, part)
        }
        return ButtonLook(
            mix(button, other.button), mix(onButton, other.onButton), mix(bar, other.bar), mix(onBar, other.onBar),
            mix(mark, other.mark), mix(end, other.end), mix(onEnd, other.onEnd),
        )
    }

    companion object {
        fun of(context: Context, style: ButtonStyle, dark: Boolean): ButtonLook {
            val blue = context.getColor(R.color.blue)
            val pink = context.getColor(R.color.pink)
            fun wallpaper(light: Int, night: Int) = context.getColor(if (dark) night else light)
            return when (style) {
                ButtonStyle.Signature -> ButtonLook(blue, Color.WHITE, blue, Color.WHITE, pink, pink, blue)
                ButtonStyle.Matching -> {
                    val button = wallpaper(android.R.color.system_accent1_100, android.R.color.system_accent1_700)
                    val onButton = wallpaper(android.R.color.system_accent1_900, android.R.color.system_accent1_100)
                    ButtonLook(
                        button, onButton,
                        wallpaper(android.R.color.system_neutral1_50, android.R.color.system_neutral1_800),
                        wallpaper(android.R.color.system_neutral1_900, android.R.color.system_neutral1_100),
                        wallpaper(android.R.color.system_accent1_600, android.R.color.system_accent1_200),
                        button, onButton,
                    )
                }
                ButtonStyle.Quiet -> {
                    fun gray(light: Long, night: Long) = (if (dark) night else light).toInt()
                    val mark = gray(0xFF44474F, 0xFFC5C7CF)
                    ButtonLook(
                        Color.TRANSPARENT, mark, gray(0xFFFFFFFF, 0xFF3A3C43), gray(0xFF1C1D20, 0xFFECEEF3), mark,
                        gray(0xFFD3D6DE, 0xFF575A63), gray(0xFF1C1D20, 0xFFFFFFFF),
                    )
                }
            }
        }

        /** Something went wrong. Only the signature style has a color to spare for it. */
        fun ofProblem(context: Context, style: ButtonStyle, dark: Boolean): ButtonLook {
            if (style != ButtonStyle.Signature) return of(context, style, dark)
            val blue = context.getColor(R.color.blue)
            return ButtonLook(blue, Color.WHITE, context.getColor(R.color.pink), context.getColor(R.color.ink), blue, blue, Color.WHITE)
        }

        /** Keyboards have themes of their own, which apps can't see, so the user's choice beats the phone's mode. */
        fun isDark(context: Context, settings: Settings) = settings.darkButton
            ?: (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    }
}

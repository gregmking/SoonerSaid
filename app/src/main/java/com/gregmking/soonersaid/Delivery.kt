package com.gregmking.soonersaid

/** What becomes of the text. */
internal enum class Outcome { Insert, Copy, Offer, Refuse }

/**
 * The text is for the field the take was started in, or, without one, for the field the cursor was in when it was stopped.
 * [unchanged] says whether that field and its cursor are still as they were then. It never goes anywhere else by itself.
 */
internal fun decide(start: Spot, stop: Spot, now: Spot, unchanged: Boolean, autoCopy: Boolean): Outcome {
    val target = if (start == Spot.None) stop else start
    return when {
        start.refused || stop.refused || now.refused -> Outcome.Refuse
        // Where nobody can tell, it may be a password field or an excluded app.
        start == Spot.Unknown || stop == Spot.Unknown || now == Spot.Unknown -> Outcome.Offer
        target.takesText && now.takesText && unchanged -> Outcome.Insert
        // Other apps can read the clipboard.
        start == Spot.Private || stop == Spot.Private -> Outcome.Offer
        else -> if (autoCopy) Outcome.Copy else Outcome.Offer
    }
}

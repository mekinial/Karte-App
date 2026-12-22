package com.mekinial.karte.core

/**
 * Why the phone keeps using its location with the screen off. The Android app runs one
 * foreground service for both, and its notification says which.
 */
enum class LocationUse {
    /** Your position is sent to the convoy (and also feeds directions, if they're on). */
    SHARING,

    /** In-app directions only: your position stays on this phone. */
    DIRECTIONS,
}

object LocationNotice {
    /** After arriving, directions (and their GPS) stop by themselves this much later. */
    const val ARRIVED_STOP_MS = 120_000L

    /**
     * Directions need GPS fixes in the background while they run or load: not after arriving, nor
     * while an error is shown (the card then only offers Close).
     */
    fun directionsNeedLocation(active: Boolean, arrived: Boolean, problem: String?): Boolean =
        active && !arrived && problem == null

    /** Only sharing sends your position to the convoy; directions alone keep it on the phone. */
    fun sendsToConvoy(use: LocationUse?): Boolean = use == LocationUse.SHARING

    /** What the notification says, and its one button. */
    data class Text(val title: String, val text: String, val action: String)

    /**
     * Sharing wins when both are on: it's the one that matters to others, and it has the End
     * convoy button. Null means nothing needs the location in the background: the service stops.
     */
    fun use(sharing: Boolean, directions: Boolean): LocationUse? = when {
        sharing -> LocationUse.SHARING
        directions -> LocationUse.DIRECTIONS
        else -> null
    }

    /**
     * Where directions started now lead first: the meeting point while gathering, else the next stop
     * still ahead, else the finish. The same place the "Navigate to …" button names.
     */
    fun directionsTarget(state: ConvoyState): String = state.nextTargetName

    /**
     * The place directions through [targets] are heading for now, from where they are in the list:
     * with [remaining] waypoints still to reach, the next one is `targets[targets.size - remaining]`.
     * Pass-through points have no name, so it is the first named one from there. Null when the count
     * doesn't fit the list (nothing is guessed from distances, so a loop meet whose finish is the
     * meeting point is never named after the meeting point once it has set off).
     */
    fun currentTarget(targets: List<NavPoint>, remaining: Int): String? {
        if (remaining <= 0 || remaining > targets.size) return null
        return targets.drop(targets.size - remaining).firstOrNull { !it.passThrough && it.name.isNotBlank() }?.name
    }

    /**
     * How the convoy is doing, for the notification: "Convoy together", "1 car cut off". No distances,
     * which would redraw it every second.
     */
    fun convoyNow(state: ConvoyState): String = when {
        state.reconnecting -> "No signal"
        state.cars.isEmpty() -> "Joining the convoy"
        state.isGathering -> "Gathering, ${state.headCount}"
        else -> state.statusTitle
    }

    /**
     * [endLabel] is the notification's button while sharing: "End convoy", or "Leave convoy" (see
     * [EndConvoyText]); [convoyNow] how the convoy is doing, so it can be checked with Waze in front.
     */
    fun text(
        use: LocationUse,
        convoyTitle: String,
        directionsTo: String,
        endLabel: String = EndConvoyText.END_FOR_EVERYONE.button,
        convoyNow: String = "",
    ): Text = when (use) {
        LocationUse.SHARING -> Text(
            "Sharing your location",
            if (convoyNow.isBlank()) "With $convoyTitle until you end or leave the convoy" else "$convoyNow · $convoyTitle",
            endLabel,
        )
        LocationUse.DIRECTIONS -> Text(
            if (directionsTo.isBlank()) "Directions" else "Directions to ${directionsTo.trim()}",
            "Your location stays on this phone",
            "Stop directions",
        )
    }
}

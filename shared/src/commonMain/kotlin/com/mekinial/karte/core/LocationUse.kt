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
    private const val SHARING = "Sharing your location"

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
     * How the convoy is doing, for the notification: "Together · 3rd of 6", "1 car cut off". It shows on
     * the lock screen, so it names nobody.
     */
    fun convoyNow(state: ConvoyState): String =
        if (state.cars.isEmpty() && !state.reconnecting) "Joining the convoy" else state.lockLine

    /** For the few letters Android shows beside the clock: "350 m" to the turn, "Split", "3rd". Null: only the icon. */
    fun chip(state: ConvoyState, distanceToTurn: String): String? = when {
        distanceToTurn.isNotBlank() -> distanceToTurn
        state.tone == ConvoyTone.SPLIT -> "Split"
        state.tone == ConvoyTone.TOGETHER -> state.myPlace?.substringBefore(" ")
        else -> null
    }

    /**
     * [endLabel] is the notification's button while sharing: "End convoy", or "Leave convoy" (see
     * [EndConvoyText]); [convoyNow] how the convoy is doing, so it can be checked with Waze in front;
     * [nextTurn] "350 m · Turn right onto Raffles Avenue", while Karte's directions are on.
     */
    fun text(
        use: LocationUse,
        convoyTitle: String,
        directionsTo: String,
        endLabel: String = EndConvoyText.END_FOR_EVERYONE.button,
        convoyNow: String = "",
        nextTurn: String = "",
    ): Text = when (use) {
        LocationUse.SHARING -> when {
            nextTurn.isNotBlank() -> Text(nextTurn, listOf(convoyNow, SHARING).filter { it.isNotBlank() }.joinToString(" · "), endLabel)
            convoyNow.isBlank() -> Text(SHARING, "With $convoyTitle until you end or leave the convoy", endLabel)
            else -> Text(convoyNow, "$SHARING · $convoyTitle", endLabel)
        }
        LocationUse.DIRECTIONS -> Text(
            nextTurn.ifBlank { if (directionsTo.isBlank()) "Directions" else "Directions to ${directionsTo.trim()}" },
            "Your location stays on this phone",
            "Stop directions",
        )
    }
}

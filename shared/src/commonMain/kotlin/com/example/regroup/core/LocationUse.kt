package com.example.regroup.core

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
     * The name of the place directions are heading for once under way: the meeting point, a stop or
     * the finish within [WAYPOINT_MATCH_METERS] of [point] (the next waypoint the directions drive
     * to), or null when [point] isn't one of them (a pass-through point, say).
     */
    fun placeAt(state: ConvoyState, point: LatLng): String? {
        val places = buildList {
            add(state.meetingPointName to state.route.points.first())
            state.stops.forEach { add(it.name to it.location) }
            add(state.destinationName to state.destination)
        }
        return places
            .map { (name, at) -> name to distanceMeters(at, point) }
            .filter { (_, d) -> d <= WAYPOINT_MATCH_METERS }
            .minByOrNull { (_, d) -> d }
            ?.first
    }

    /** How close a directions waypoint must be to a named place to be called by its name. */
    const val WAYPOINT_MATCH_METERS = 150.0

    /** [endLabel] is the notification's button while sharing: "End convoy", or "Leave convoy" (see [EndConvoyText]). */
    fun text(
        use: LocationUse,
        convoyTitle: String,
        directionsTo: String,
        endLabel: String = EndConvoyText.END_FOR_EVERYONE.button,
    ): Text = when (use) {
        LocationUse.SHARING -> Text("Sharing your location", "With $convoyTitle until you end the convoy", endLabel)
        LocationUse.DIRECTIONS -> Text(
            if (directionsTo.isBlank()) "Directions" else "Directions to ${directionsTo.trim()}",
            "Your location stays on this phone",
            "Stop directions",
        )
    }
}

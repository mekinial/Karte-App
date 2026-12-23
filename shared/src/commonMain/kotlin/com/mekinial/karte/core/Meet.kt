package com.mekinial.karte.core

data class Place(val name: String, val location: LatLng)

enum class RsvpStatus { GOING, MAYBE, NOT_GOING }

/** [userId] is the driver's account, for meets that come from the backend. */
data class Rsvp(val driver: String, val car: String, val status: RsvpStatus, val userId: String = "")

/**
 * A car meet or road trip: where everyone gathers, the stops on the way, where it ends,
 * and who is coming. The organiser sets a cap on cars.
 */
data class Meet(
    val id: String,
    val title: String,
    val organiser: String,
    val startsAtEpochMs: Long,
    val meetingPoint: Place,
    val stops: List<Place>,
    val destination: Place,
    val maxCars: Int,
    val notes: String = "",
    /** The road's shape, if known. Without it the route runs straight between the places. */
    val path: List<LatLng> = emptyList(),
    val rsvps: List<Rsvp> = emptyList(),
    /** The organiser's account, for meets from the backend. */
    val organiserId: String = "",
    /** A practice meet that lives only on this phone; its convoy is simulated. */
    val demo: Boolean = false,
    /** Pass-through points that bend the route (a scenic road), in order. Not stops: nobody stops there. */
    val via: List<LatLng> = emptyList(),
    /** Who invited you to this meet (see [Invites]), or null if nobody did. */
    val invitedBy: String? = null,
    /** The secret of this meet's invite link. Only its organiser has it (see [MeetLinks]). */
    val linkToken: String? = null,
    /** As it was when you were last online (see [SavedMeets]): to look at, not to answer or start, until the real one loads. */
    val savedCopy: Boolean = false,
) {
    val going: List<Rsvp> get() = rsvps.filter { it.status == RsvpStatus.GOING }
    val maybe: List<Rsvp> get() = rsvps.filter { it.status == RsvpStatus.MAYBE }
    val spotsLeft: Int get() = (maxCars - going.size).coerceAtLeast(0)
    val isFull: Boolean get() = spotsLeft == 0

    // Kept once worked out: the lists and maps ask for it over and over, and a long one has thousands of points and its corners to find.
    val route: Route by lazy {
        Route(path.ifEmpty { ScenicRoutes.orderedPlaces(meetingPoint.location, stops.map { it.location }, via, destination.location) })
    }

    /** The meeting point, each stop and the finish, for markers on the route map. */
    val routeMarkers: List<RouteMarker> get() = routeMarkersFor(meetingPoint, stops, destination)

    /** "21.0 km", or "about 21.5 km (straight line)" when there is no road path yet. */
    val routeSummary: String
        get() = if (path.isNotEmpty()) formatDistance(route.lengthMeters) else "about ${formatDistance(route.lengthMeters)} (straight line)"

    /** A rough finish time for calendars: the route at 50 km/h plus 30 minutes at the start, at least 1 hour. */
    val estimatedEndEpochMs: Long
        get() = startsAtEpochMs + maxOf(60 * 60_000L, (route.lengthMeters / 50_000.0 * 3_600_000).toLong() + 30 * 60_000L)

    /** What a calendar entry for this meet says. */
    val calendarNotes: String
        get() = listOf(notes, "Open in Karte: ${MeetLinks.build(id, null)}").filter { it.isNotBlank() }.joinToString("\n\n")

    /**
     * Link people tap to open this meet in the app. With the organiser's token it lets anyone
     * open and answer the meet; without one it only opens a meet you can already see.
     * Calendar entries get the link without the token, so a shared calendar can't invite people.
     */
    val inviteLink: String get() = MeetLinks.build(id, linkToken)

    /** Whether this phone can share an invite link: a practice meet, or a shared meet you organise once its token has loaded. */
    val canShareInvite: Boolean get() = demo || !linkToken.isNullOrEmpty()

    /**
     * [driver]'s answer. Shared meets match by account ([userId]), so two drivers with the same
     * name are kept apart; practice meets, which have no accounts, match by name.
     */
    fun rsvpOf(driver: String, userId: String = ""): Rsvp? = rsvps.firstOrNull { it.isDriver(driver, userId) }

    /** Whether [driver] can say they're going: there's a spot left, or they already have one. */
    fun canGo(driver: String, userId: String = ""): Boolean = !isFull || rsvpOf(driver, userId)?.status == RsvpStatus.GOING

    /**
     * Records [rsvp], replacing that driver's earlier answer.
     * Saying "going" to a full meet is refused, so the cap holds.
     */
    fun withRsvp(rsvp: Rsvp): Meet {
        if (rsvp.status == RsvpStatus.GOING) check(canGo(rsvp.driver, rsvp.userId)) { "$title is full" }
        val others = rsvps.filterNot { it.isDriver(rsvp.driver, rsvp.userId) }
        return copy(rsvps = others + rsvp)
    }
}

/** Who has arrived at a place, counted from where each car is. */
data class HeadCount(val arrived: List<String>, val missing: List<String>) {
    val total: Int get() = arrived.size + missing.size
    val summary: String get() = "${arrived.size} of $total here"
}

object CheckIn {
    /** A car within this distance of a place counts as there. */
    const val RADIUS_METERS = 150.0

    fun isAt(place: LatLng, position: LatLng): Boolean = distanceMeters(place, position) <= RADIUS_METERS

    /** [positions] maps each driver to where their car is now. Drivers with no position count as missing. */
    fun headCount(drivers: List<String>, place: LatLng, positions: Map<String, LatLng>): HeadCount {
        val (here, notHere) = drivers.partition { driver -> positions[driver]?.let { isAt(place, it) } == true }
        return HeadCount(here, notHere)
    }
}

/** The same driver: by account when both sides have one, otherwise by name. */
internal fun Rsvp.isDriver(name: String, id: String): Boolean =
    if (id.isNotEmpty() && userId.isNotEmpty()) userId == id else driver.equals(name, ignoreCase = true)

/** The start time in New meet, picked in 15-minute steps on both phones (the iPhone's picker uses the same step). */
object StartTimes {
    const val STEP_MINUTES = 15
    private const val DAY_MINUTES = 24 * 60

    /** [minuteOfDay] moved by [steps] steps of 15 minutes, wrapping round midnight and snapped to the step. */
    fun step(minuteOfDay: Int, steps: Int): Int {
        val snapped = (minuteOfDay / STEP_MINUTES) * STEP_MINUTES
        return ((snapped + steps * STEP_MINUTES) % DAY_MINUTES + DAY_MINUTES) % DAY_MINUTES
    }

    /** "7:15 am", "12 pm", "12:45 am". */
    fun label(minuteOfDay: Int): String {
        val hour = minuteOfDay / 60
        val minute = minuteOfDay % 60
        val h12 = if (hour % 12 == 0) 12 else hour % 12
        val half = if (hour < 12) "am" else "pm"
        return if (minute == 0) "$h12 $half" else "$h12:${minute.toString().padStart(2, '0')} $half"
    }
}

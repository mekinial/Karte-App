package com.example.regroup.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal val sharedScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** Stops a watch started from Swift. */
class Watcher internal constructor(private val job: Job) {
    fun cancel() = job.cancel()
}

/**
 * The meets this phone knows about. Today it holds sample meets in memory;
 * later it reads and writes them through the backend.
 */
object MeetStore {
    private val _meets = MutableStateFlow<List<Meet>>(emptyList())
    val meets: StateFlow<List<Meet>> = _meets
    private val loaded = MutableStateFlow(false)

    /** Loads the sample meets once, dated relative to [nowEpochMs]. */
    fun load(nowEpochMs: Long) {
        if (loaded.compareAndSet(expect = false, update = true)) {
            _meets.value = SampleMeets.create(nowEpochMs)
        }
    }

    fun current(): List<Meet> = _meets.value

    fun meet(id: String): Meet? = _meets.value.firstOrNull { it.id == id }

    /** Records an answer. Returns false if the meet is full and the driver asked for a spot. */
    fun rsvp(meetId: String, rsvp: Rsvp): Boolean {
        val meet = meet(meetId) ?: return false
        if (rsvp.status == RsvpStatus.GOING && !meet.canGo(rsvp.driver)) return false
        _meets.update { list -> list.map { if (it.id == meetId) it.withRsvp(rsvp) else it } }
        return true
    }

    /**
     * Creates a meet from [draft] with [organiser] already going. Returns null, and changes
     * nothing, if the draft still has [MeetDraft.problems].
     */
    fun create(draft: MeetDraft, organiser: String, organiserCar: String, nowEpochMs: Long): Meet? {
        if (draft.problems(nowEpochMs).isNotEmpty()) return null
        val base = draft.title.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "meet" }
        val taken = _meets.value.map { it.id }.toSet()
        val id = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
        val meet = Meet(
            id = id,
            title = draft.title.trim(),
            organiser = organiser,
            startsAtEpochMs = draft.startsAtEpochMs,
            meetingPoint = draft.meetingPoint!!,
            stops = draft.stops,
            destination = draft.destination!!,
            maxCars = draft.maxCars,
            notes = draft.notes.trim(),
            rsvps = listOf(Rsvp(organiser, organiserCar, RsvpStatus.GOING)),
        )
        _meets.update { list -> (list + meet).sortedBy { it.startsAtEpochMs } }
        return meet
    }

    /** Calls [onChange] with every new list, on a background thread. For Swift. */
    fun watch(onChange: (List<Meet>) -> Unit): Watcher =
        Watcher(sharedScope.launch { meets.collect { onChange(it) } })
}

/** Demo meets around Singapore. Routes are rough; real road routes come from the navigation service. */
object SampleMeets {
    private const val HOUR_MS = 60L * 60 * 1000
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** The road shape of the demo route, Marina Bay to Woodlands. */
    val sundayRunPath = listOf(
        LatLng(1.2834, 103.8607),
        LatLng(1.3000, 103.8450),
        LatLng(1.3300, 103.8420),
        LatLng(1.3600, 103.8300),
        LatLng(1.3900, 103.8050),
        LatLng(1.4200, 103.7800),
        LatLng(1.4430, 103.7690),
    )

    // 23:00 UTC is 7 am in Singapore, where the demo meets are.
    private fun dayAt(nowEpochMs: Long, daysAhead: Int, hourSgt: Int): Long =
        (nowEpochMs / DAY_MS + daysAhead) * DAY_MS + ((hourSgt - 8 + 24) % 24) * HOUR_MS

    fun create(nowEpochMs: Long): List<Meet> = listOf(
        sundayRun(dayAt(nowEpochMs, 2, 7)),
        eastCoastNight(dayAt(nowEpochMs, 5, 21)),
        desaruTrip(dayAt(nowEpochMs, 9, 6)),
    )

    fun sundayRun(startsAt: Long) = Meet(
        id = "sunday-run",
        title = "Sunday sunrise run",
        organiser = "Aisha",
        startsAtEpochMs = startsAt,
        meetingPoint = Place("Marina Bay car park", sundayRunPath.first()),
        stops = listOf(Place("Fuel stop, Thomson", sundayRunPath[3])),
        destination = Place("Woodlands waterfront", sundayRunPath.last()),
        maxCars = 12,
        notes = "Easy pace, no racing. Breakfast at the end.",
        path = sundayRunPath,
        rsvps = listOf(
            Rsvp("Aisha", "Honda Civic Type R", RsvpStatus.GOING),
            Rsvp("Ben", "Toyota GR86", RsvpStatus.GOING),
            Rsvp("Chen", "Mazda MX-5", RsvpStatus.GOING),
            Rsvp("Dev", "VW Golf GTI", RsvpStatus.GOING),
            Rsvp("Ethan", "Subaru WRX", RsvpStatus.GOING),
            Rsvp("Farah", "Mini Cooper S", RsvpStatus.MAYBE),
        ),
    )

    private fun eastCoastNight(startsAt: Long) = Meet(
        id = "east-coast-night",
        title = "Night drive: East Coast",
        organiser = "Ben",
        startsAtEpochMs = startsAt,
        meetingPoint = Place("East Coast Park, carpark C2", LatLng(1.3010, 103.9120)),
        stops = emptyList(),
        destination = Place("Changi Village", LatLng(1.3890, 103.9880)),
        maxCars = 4,
        notes = "Small group. Supper at Changi Village.",
        rsvps = listOf(
            Rsvp("Ben", "Toyota GR86", RsvpStatus.GOING),
            Rsvp("Gwen", "BMW M2", RsvpStatus.GOING),
            Rsvp("Hafiz", "Nissan 370Z", RsvpStatus.GOING),
            Rsvp("Ivan", "Hyundai i30 N", RsvpStatus.GOING),
        ),
    )

    private fun desaruTrip(startsAt: Long) = Meet(
        id = "desaru-trip",
        title = "Weekend trip to Desaru",
        organiser = "Chen",
        startsAtEpochMs = startsAt,
        meetingPoint = Place("Woodlands meeting point", LatLng(1.4430, 103.7690)),
        stops = listOf(Place("Causeway checkpoint", LatLng(1.4630, 103.7680))),
        destination = Place("Desaru Coast", LatLng(1.5530, 104.2600)),
        maxCars = 6,
        notes = "Passports, Touch 'n Go card and a full tank before the checkpoint.",
        rsvps = listOf(
            Rsvp("Chen", "Mazda MX-5", RsvpStatus.GOING),
            Rsvp("Dev", "VW Golf GTI", RsvpStatus.GOING),
            Rsvp("Jas", "Kia Stinger", RsvpStatus.MAYBE),
        ),
    )
}

/** What an organiser fills in to create a meet. */
data class MeetDraft(
    val title: String,
    val startsAtEpochMs: Long,
    val meetingPoint: Place?,
    val destination: Place?,
    val stops: List<Place>,
    val maxCars: Int,
    val notes: String,
) {
    /** What still needs fixing, in words for the organiser. Empty means it can be created. */
    fun problems(nowEpochMs: Long): List<String> = buildList {
        if (title.isBlank()) add("Give the meet a name")
        if (startsAtEpochMs <= nowEpochMs) add("Pick a time in the future")
        if (meetingPoint == null) add("Choose where to meet")
        if (destination == null) add("Choose where it ends")
        if (meetingPoint != null && meetingPoint == destination && stops.isEmpty()) add("Start and finish are the same place: add a stop")
        if (maxCars !in MIN_CARS..MAX_CARS) add("Allow between $MIN_CARS and $MAX_CARS cars")
    }

    companion object {
        const val MIN_CARS = 2
        const val MAX_CARS = 50
    }
}

/**
 * Places organisers can pick from until there is place search
 * (Apple's MKLocalSearch on iPhone; a geocoding service on Android).
 */
object KnownPlaces {
    val all: List<Place> = listOf(
        Place("Marina Bay car park", LatLng(1.2834, 103.8607)),
        Place("East Coast Park, carpark C2", LatLng(1.3010, 103.9120)),
        Place("Changi Village", LatLng(1.3890, 103.9880)),
        Place("Woodlands waterfront", LatLng(1.4430, 103.7690)),
        Place("Mandai lookout", LatLng(1.4040, 103.7900)),
        Place("Punggol Point", LatLng(1.4200, 103.9100)),
        Place("Jurong Lake Gardens", LatLng(1.3410, 103.7240)),
        Place("Sentosa Gateway", LatLng(1.2650, 103.8200)),
        Place("Kranji countryside", LatLng(1.4300, 103.7200)),
        Place("Desaru Coast", LatLng(1.5530, 104.2600)),
    )
}

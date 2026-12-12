package com.example.regroup.core

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toLocalDateTime

/**
 * Decides when this phone records its own attendance: once when your car is driving with the
 * convoy (from your GPS), and once more when it reaches the finish. Each step is reported once.
 */
class AttendanceTracker {
    enum class Step { CAME, ARRIVED }

    private var came = false
    private var arrived = false

    fun reset() {
        came = false
        arrived = false
    }

    /** The steps to record now that the convoy is in [s]. */
    fun steps(s: ConvoyState): List<Step> {
        val me = s.myCarId ?: return emptyList()
        if (!s.myPositionFromGps || s.isGathering) return emptyList()
        val car = s.cars.firstOrNull { it.id == me } ?: return emptyList()
        return buildList {
            if (!came) {
                came = true
                add(Step.CAME)
            }
            if (!arrived && car.metersAlongRoute >= s.route.lengthMeters) {
                arrived = true
                add(Step.ARRIVED)
            }
        }
    }
}

/** One driver on a past drive. */
data class DriverAttendance(val name: String, val car: String, val arrived: Boolean)

/**
 * A meet you organised that has started: who said they were going, who drove, who reached the
 * finish. Shown in the organiser's Past drives.
 */
data class PastDrive(
    val meetId: String,
    val title: String,
    val startsAtEpochMs: Long,
    val destinationName: String,
    /** False when nobody started the convoy. */
    val convoyStarted: Boolean,
    val came: List<DriverAttendance>,
    /** Said Going but didn't drive. */
    val noShows: List<String>,
) {
    val arrivedCount: Int get() = came.count { it.arrived }

    /** "6 of 8 came" / "No convoy" */
    val headline: String
        get() = when {
            !convoyStarted -> "No convoy"
            else -> "${came.size} of ${came.size + noShows.size} came"
        }

    /** "5 reached Woodlands waterfront" */
    val detail: String
        get() = when {
            !convoyStarted -> "Nobody started the convoy"
            came.isEmpty() -> "Nobody's drive was recorded"
            arrivedCount == came.size -> "Everyone reached $destinationName"
            else -> "$arrivedCount reached $destinationName"
        }

    /**
     * The headline is green only when everyone who drove also reached the finish; otherwise it is in
     * the normal text colour (green means "together", so it isn't used for a drive that split up).
     */
    val headlineIsGood: Boolean
        get() = convoyStarted && came.isNotEmpty() && arrivedCount == came.size

    /** "SUN 14 DEC 2026", in this phone's time zone: the same on both phones. */
    val dateText: String get() = driveDate(startsAtEpochMs, TimeZone.currentSystemDefault())

    /** What a screen reader says for the card, and the hint for tapping it. */
    val spokenLabel: String get() = "$title, ${dateText.lowercase()}. $headline. $detail"
    fun spokenHint(expanded: Boolean): String = if (expanded) "Hides who came" else "Shows who came"

    /** Whether the card can open to show who came. */
    val hasPeople: Boolean get() = came.isNotEmpty() || noShows.isNotEmpty()

    companion object {
        /** Shown on both phones when the list can't be loaded. */
        const val LOAD_FAILED = "Couldn't load past drives. Check your connection and try again."

        /**
         * Whether the meet list offers "Past drives": only to organisers, while online. [organisesListed]
         * is any meet in the list being yours; [organisedBefore] is the backend's answer, asked once per
         * sign-in, for organisers whose meets have all dropped off the list.
         */
        fun showEntry(online: Boolean, organisesListed: Boolean, organisedBefore: Boolean): Boolean =
            online && (organisesListed || organisedBefore)

        /** Builds a drive from what the backend returned. [drivers] maps a user id to (name, car). */
        internal fun of(
            meetId: String,
            title: String,
            startsAtEpochMs: Long,
            destinationName: String,
            going: List<Rsvp>,
            convoys: Int,
            attended: Map<String, Boolean>,
            names: Map<String, String>,
        ): PastDrive {
            val cars = going.associate { it.userId to it.car }
            val came = attended.map { (id, arrived) ->
                DriverAttendance(names[id] ?: going.firstOrNull { it.userId == id }?.driver ?: "Driver", cars[id].orEmpty(), arrived)
            }.sortedWith(compareBy({ !it.arrived }, { it.name.lowercase() }))
            return PastDrive(
                meetId = meetId,
                title = title,
                startsAtEpochMs = startsAtEpochMs,
                destinationName = destinationName,
                convoyStarted = convoys > 0,
                came = came,
                noShows = going.filter { it.userId !in attended }.map { it.driver }.sortedBy { it.lowercase() },
            )
        }
    }
}

private val DAYS = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
private val MONTHS = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")

/** "SUN 14 DEC 2026": a past drive's day, the same words on both phones. */
fun driveDate(epochMs: Long, zone: TimeZone): String {
    val d = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone)
    return "${DAYS[d.dayOfWeek.isoDayNumber - 1]} ${d.dayOfMonth} ${MONTHS[d.monthNumber - 1]} ${d.year}"
}

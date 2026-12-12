package com.example.regroup.core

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

    companion object {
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

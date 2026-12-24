package com.mekinial.karte.core

/**
 * Police, a hazard, an accident or roadworks, reported by a driver in this convoy for the cars
 * behind. Reports go only to this convoy (like quick calls), sit on the route where the reporting
 * car was, and fade out after [RoadReports.LIFETIME_MS] or once every car is well past them.
 */
enum class ReportKind(val icon: KarteIcon, val label: String) {
    POLICE(KarteIcon.POLICE, "Police"),
    HAZARD(KarteIcon.HAZARD, "Hazard"),
    ACCIDENT(KarteIcon.ACCIDENT, "Accident"),
    ROADWORKS(KarteIcon.ROADWORKS, "Roadworks"),
}

data class RoadReport(
    val kind: ReportKind,
    val from: String,
    val metersAlongRoute: Double,
    val atEpochMs: Long,
)

/** What the screens show about the next report ahead of you. */
data class ReportAhead(val report: RoadReport, val metersAhead: Double) {
    /** "Police 800 m ahead, reported by Aisha" */
    val text: String
        get() = "${report.kind.label} $where, reported by ${report.from}"

    /** "800 m ahead", or "just ahead" when it is closer than 50 m (rounding would say "0 m"). */
    private val where: String get() = if (metersAhead < 50) "just ahead" else "${formatDistance(roundedMeters)} ahead"

    private val roundedMeters: Double get() = if (metersAhead < 1000) (metersAhead / 50).toInt() * 50.0 else metersAhead
}

object RoadReports {
    /** A report is dropped after this long. */
    const val LIFETIME_MS = 45 * 60_000L
    /** Two reports of one kind closer than this are the same thing: the newer one replaces the older. */
    const val SAME_PLACE_METERS = 200.0
    /** Once the last car is this far past a report, nobody needs it. */
    const val PASSED_METERS = 300.0
    /** Warn about a report this far ahead of you, or closer. */
    const val WARN_METERS = 3000.0

    private const val SEPARATOR = "|"

    /** Message text: readable as a quick call on its own, with the kind and place after it. */
    fun encode(kind: ReportKind, metersAlongRoute: Double): String =
        "${kind.label} reported$SEPARATOR${kind.name}$SEPARATOR${metersAlongRoute.toLong()}"

    /** The note shown in the message list: "Police reported". */
    fun note(text: String): String = text.substringBefore(SEPARATOR)

    fun decode(from: String, text: String, atEpochMs: Long): RoadReport? {
        val parts = text.split(SEPARATOR)
        if (parts.size != 3) return null
        val kind = ReportKind.entries.firstOrNull { it.name == parts[1] } ?: return null
        val meters = parts[2].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: return null
        return RoadReport(kind, from, meters, atEpochMs)
    }

    /** Adds [report], replacing an older report of the same kind at the same place. */
    fun add(reports: List<RoadReport>, report: RoadReport): List<RoadReport> =
        reports.filterNot {
            it.kind == report.kind && kotlin.math.abs(it.metersAlongRoute - report.metersAlongRoute) < SAME_PLACE_METERS
        } + report

    /** Drops reports that are too old, or that every car has left well behind. */
    fun prune(reports: List<RoadReport>, now: Long, lastCarMeters: Double?): List<RoadReport> =
        reports.filter { r ->
            now - r.atEpochMs < LIFETIME_MS &&
                (lastCarMeters == null || r.metersAlongRoute > lastCarMeters - PASSED_METERS)
        }
}

/** The map marker a report is drawn with. */
val ReportKind.marker: MarkerKind
    get() = when (this) {
        ReportKind.POLICE -> MarkerKind.POLICE
        ReportKind.HAZARD -> MarkerKind.HAZARD
        ReportKind.ACCIDENT -> MarkerKind.ACCIDENT
        ReportKind.ROADWORKS -> MarkerKind.ROADWORKS
    }

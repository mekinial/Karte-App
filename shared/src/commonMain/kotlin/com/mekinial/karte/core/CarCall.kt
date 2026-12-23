package com.mekinial.karte.core

/**
 * The Report button on the car screens: one big button, then one tap, as on Waze. What's on the road
 * goes on everyone's map; the rest are the phone's quick calls. Most needed first, as some cars show
 * only the first six.
 */
enum class CarCall(
    val emoji: String,
    val label: String,
    /** Its picture's background, "#RRGGBB". */
    val color: String,
    private val kind: ReportKind?,
) {
    POLICE("🚓", "Police", "#2F6FD6", ReportKind.POLICE),
    HAZARD("⚠️", "Hazard", "#5A4300", ReportKind.HAZARD),
    ACCIDENT("💥", "Accident", "#7A1F1F", ReportKind.ACCIDENT),
    ROADWORKS("🚧", "Roadworks", "#4A4F55", ReportKind.ROADWORKS),
    PULLED_OVER("🅿️", "Pulled over", "#DDE6F7", null),
    FUEL("⛽", "Need fuel", "#1E5C38", null),
    BREAK("☕", "Need a break", "#5B4636", null),
    ;

    /** What the car answers after the tap. */
    val told: String get() = if (kind != null) "$label reported to the convoy" else "Told the convoy: ${label.lowercase()}"

    fun send() {
        if (kind != null) ConvoySession.report(kind) else ConvoySession.sendQuickCall(label)
    }

    companion object {
        const val BUTTON = "Report"
        const val TITLE = "Tell the convoy"

        /** Nothing tapped for this long: the map comes back by itself. */
        const val CLOSE_AFTER_MS = 15_000L

        /**
         * Whether the pictures should give the map back: the drive is over, or a car ahead stopped suddenly
         * since they were [opened]. Not for a stop from before: that may be what you're reporting.
         */
        fun inTheWay(opened: ConvoyState, now: ConvoyState): Boolean {
            val stop = now.suddenStopAhead?.stop
            val before = opened.suddenStopAhead?.stop
            return now.phase != ConvoyPhase.DRIVING || (stop != null && (stop.carId != before?.carId || stop.atEpochMs != before.atEpochMs))
        }
    }
}

package com.mekinial.karte.core

import kotlin.math.roundToInt

/** Wording for in-app turn-by-turn directions, shared by both phones. */
object TurnByTurnText {
    /** Shown instead of the next turn once you've left the route: the old turn no longer applies. */
    const val OFF_ROUTE = "Off route"

    /** Shown with the distance until you first reach the route, from a car park say (see [RouteStart]). */
    const val TO_START = "Go to the start of the route"

    /** Under the instruction while you're off the route or a new route is loading. */
    const val FINDING_ROUTE = "Finding a new route…"

    /**
     * Keeps only the first name of each road. OpenStreetMap often lists a road in several languages
     * ("Sheares Avenue; 薛尔思道; …"), which is too long to read at a glance or to hear spoken.
     */
    fun clean(text: String): String =
        text.replace(Regex(";[^;.]*"), "").replace(Regex("\\s+"), " ").replace(" .", ".").trim()

    /**
     * The line to show for the next turn: a short action, then the road, such as
     * "Turn left onto Raffles Avenue" or "U-turn onto Sheares Avenue". Routes give the road name
     * alone, which doesn't say what to do. [type] and [modifier] are Ferrostar's maneuver names
     * from either phone ("TURN" or "turn", "SLIGHT_LEFT" or "slightLeft").
     */
    fun instruction(type: String?, modifier: String?, road: String): String {
        val t = type?.replace("_", "")?.lowercase()
        val m = modifier?.replace("_", "")?.lowercase()
        val side = when (m) {
            "left", "sharpleft" -> "left"
            "right", "sharpright" -> "right"
            "slightleft" -> "slight left"
            "slightright" -> "slight right"
            else -> null
        }
        val name = clean(road)
        val action = when {
            t == "arrive" -> return "Arrive at $name"
            t == "depart" -> return "Head off on $name"
            m == "uturn" -> "U-turn"
            t in setOf("roundabout", "rotary", "roundaboutturn", "exitroundabout", "exitrotary") -> "At the roundabout, take"
            t == "merge" -> if (side == null) "Merge" else "Merge $side"
            t == "onramp" -> "Take the ramp"
            t == "offramp" -> if (side == null) "Take the exit" else "Take the exit on the ${side.removePrefix("slight ")}"
            t == "fork" -> if (side == null) "Keep ahead" else "Keep ${side.removePrefix("slight ")}"
            t == "newname" || t == "continue" || m == "straight" || side == null -> "Continue"
            side.startsWith("slight") -> "Bear ${side.removePrefix("slight ")}"
            else -> "Turn $side"
        }
        if (name.isBlank()) return action
        // A road name that already reads as an instruction (Valhalla sometimes sends one) stays as it is.
        if (name.split(" ").first() in setOf("Turn", "Keep", "Take", "Bear", "Continue", "Head", "Make", "Enter", "Exit", "Merge", "Arrive", "You")) return name
        return if (action == "At the roundabout, take") "$action $name" else "$action onto $name"
    }

    /** "350 m" (to the nearest 10 m, or 50 m further out), then "1.2 km". */
    fun distance(meters: Double): String = when {
        meters < 100 -> "${(meters / 10).roundToInt() * 10} m"
        meters < 975 -> "${(meters / 50).roundToInt() * 50} m"
        meters < 1000 -> "1.0 km"
        else -> formatDistance(meters)
    }

    /** "8 min", "1 h 05 min". */
    fun duration(seconds: Double): String {
        val minutes = (seconds / 60).roundToInt().coerceAtLeast(1)
        return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')} min"
    }
}

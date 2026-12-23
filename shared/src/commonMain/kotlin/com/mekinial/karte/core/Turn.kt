package com.mekinial.karte.core

/** The next turn, for its arrow on the phones, the car screens and the lock screen. */
enum class Turn(
    /** A plain character, so it works in every font. */
    val arrow: String,
    /** Its SF Symbol, on the iPhone. */
    val symbol: String,
) {
    STRAIGHT("↑", "arrow.up"),
    LEFT("←", "arrow.turn.up.left"),
    RIGHT("→", "arrow.turn.up.right"),
    SLIGHT_LEFT("↖", "arrow.up.left"),
    SLIGHT_RIGHT("↗", "arrow.up.right"),
    SHARP_LEFT("↙", "arrow.down.left"),
    SHARP_RIGHT("↘", "arrow.down.right"),

    /** Directions don't say which way round; to the right, as in Singapore and Malaysia, where people drive on the left. */
    U_TURN("↷", "arrow.uturn.right"),
    ROUNDABOUT("↻", "arrow.triangle.2.circlepath"),
    ARRIVE("◎", "mappin.circle.fill"),

    /** Not on the route yet (see [RouteStart]). */
    TO_START("◎", "mappin.circle.fill"),
    OFF_ROUTE("↺", "arrow.clockwise"),
    ;

    companion object {
        /** [type] and [modifier] are Ferrostar's maneuver names from either phone, as in [TurnByTurnText.instruction]. */
        fun of(type: String?, modifier: String?): Turn {
            val t = type?.replace("_", "")?.lowercase()
            if (t == "arrive") return ARRIVE
            if (t in ROUNDABOUTS) return ROUNDABOUT
            return when (modifier?.replace("_", "")?.lowercase()) {
                "left" -> LEFT
                "right" -> RIGHT
                "slightleft" -> SLIGHT_LEFT
                "slightright" -> SLIGHT_RIGHT
                "sharpleft" -> SHARP_LEFT
                "sharpright" -> SHARP_RIGHT
                "uturn" -> U_TURN
                else -> STRAIGHT
            }
        }

        private val ROUNDABOUTS = setOf("roundabout", "rotary", "roundaboutturn", "exitroundabout", "exitrotary")
    }
}

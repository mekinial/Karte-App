package com.example.regroup.core

import kotlin.math.roundToInt

/** Wording for in-app turn-by-turn directions, shared by both phones. */
object TurnByTurnText {
    /**
     * Keeps only the first name of each road. OpenStreetMap often lists a road in several languages
     * ("Sheares Avenue; 薛尔思道; …"), which is too long to read at a glance or to hear spoken.
     */
    fun clean(text: String): String =
        text.replace(Regex(";[^;.]*"), "").replace(Regex("\\s+"), " ").replace(" .", ".").trim()

    /** "350 m" (to the nearest 10 m, or 50 m further out), then "1.2 km". */
    fun distance(meters: Double): String = when {
        meters < 100 -> "${(meters / 10).roundToInt() * 10} m"
        meters < 1000 -> "${(meters / 50).roundToInt() * 50} m"
        else -> formatDistance(meters)
    }

    /** "8 min", "1 h 05 min". */
    fun duration(seconds: Double): String {
        val minutes = (seconds / 60).roundToInt().coerceAtLeast(1)
        return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')} min"
    }
}

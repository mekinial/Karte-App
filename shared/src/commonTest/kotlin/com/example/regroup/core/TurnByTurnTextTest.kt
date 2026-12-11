package com.example.regroup.core

import kotlin.test.Test
import kotlin.test.assertEquals

class TurnByTurnTextTest {
    @Test
    fun keepsOnlyTheFirstNameOfEachRoad() {
        assertEquals("Sheares Avenue", TurnByTurnText.clean("Sheares Avenue; 薛尔思道"))
        assertEquals(
            "Bear right onto East Coast Parkway. Then turn left.",
            TurnByTurnText.clean("Bear right onto East Coast Parkway; 东海岸公园大道; Lebuhraya Taman Pantai Timur. Then turn left."),
        )
        assertEquals("Continue for 700 meters.", TurnByTurnText.clean("Continue for 700 meters."))
    }

    @Test
    fun distancesAndTimesReadAtAGlance() {
        assertEquals("40 m", TurnByTurnText.distance(38.0))
        assertEquals("350 m", TurnByTurnText.distance(362.0))
        assertEquals("1.2 km", TurnByTurnText.distance(1240.0))
        assertEquals("8 min", TurnByTurnText.duration(470.0))
        assertEquals("1 h 05 min", TurnByTurnText.duration(3900.0))
    }
}

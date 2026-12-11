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

    @Test
    fun turnsSayWhatToDo() {
        assertEquals("Turn left onto Raffles Avenue", TurnByTurnText.instruction("TURN", "LEFT", "Raffles Avenue"))
        assertEquals("Turn right onto Raffles Avenue", TurnByTurnText.instruction("turn", "sharpRight", "Raffles Avenue"))
        assertEquals("Bear left onto Sheares Avenue", TurnByTurnText.instruction("turn", "slightLeft", "Sheares Avenue; 薛尔思道"))
        assertEquals("U-turn onto Sheares Avenue", TurnByTurnText.instruction("turn", "uTurn", "Sheares Avenue"))
        assertEquals("Continue onto East Coast Parkway", TurnByTurnText.instruction("NEW_NAME", "STRAIGHT", "East Coast Parkway"))
        assertEquals("Keep left onto PIE", TurnByTurnText.instruction("fork", "slightLeft", "PIE"))
        assertEquals("Take the exit on the left onto BKE", TurnByTurnText.instruction("OFF_RAMP", "SLIGHT_LEFT", "BKE"))
        assertEquals("At the roundabout, take Jalan Ibrahim", TurnByTurnText.instruction("roundabout", "right", "Jalan Ibrahim"))
        assertEquals("Arrive at Woodlands waterfront", TurnByTurnText.instruction("arrive", null, "Woodlands waterfront"))
        assertEquals("Turn left", TurnByTurnText.instruction("turn", "left", ""))
        // Already an instruction: left alone.
        assertEquals("Turn right onto Bayfront Avenue.", TurnByTurnText.instruction("turn", "right", "Turn right onto Bayfront Avenue."))
    }
}

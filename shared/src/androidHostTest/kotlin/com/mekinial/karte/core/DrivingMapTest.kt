package com.mekinial.karte.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DrivingMapTest {
    private fun styleLayerIds(name: String): String =
        File("../app/src/main/assets/map/$name.json").readText()

    @Test
    fun everyHiddenLabelIsALayerOfBothMapStyles() {
        for (style in listOf("karte-day", "karte-night")) {
            val json = styleLayerIds(style)
            for (id in DrivingMap.quietLabelLayers + DrivingMap.quietLineLayers + DrivingMap.FLAT_BUILDINGS_LAYER + "building-3d") {
                assertTrue("\"id\":\"$id\"" in json.replace(" ", ""), "$id is missing from $style")
            }
        }
    }

    @Test
    fun labelsHideOnlyWhileDriving() {
        assertTrue(DrivingMap.hidesLabels(ConvoyPhase.DRIVING))
        assertFalse(DrivingMap.hidesLabels(ConvoyPhase.GATHERING))
        assertFalse(DrivingMap.hidesLabels(ConvoyPhase.ENDED))
    }

    @Test
    fun landmarksAreTheFewMostImportantPlaces() {
        assertTrue(DrivingMap.LANDMARK_MAX_RANK in 1..5)
        assertTrue("attraction" in DrivingMap.landmarkClasses)
        assertFalse("shop" in DrivingMap.landmarkClasses)
    }

    @Test
    fun roadNamesStayOnTheMap() {
        assertEquals(emptyList(), DrivingMap.quietLabelLayers.filter { it.startsWith("highway") || it.startsWith("road") })
    }
}

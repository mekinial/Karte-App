package com.mekinial.karte.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaceSearchTest {
    private fun feature(at: String, vararg p: Pair<String, String>) =
        """{"type":"Feature","geometry":{"type":"Point","coordinates":$at},"properties":{${p.joinToString(",") { "\"${it.first}\":\"${it.second}\"" }}}}"""

    private fun answer(vararg f: String) = """{"type":"FeatureCollection","features":[${f.joinToString(",")}]}"""

    @Test
    fun readsNamesAndWhereTheyAre() {
        val found = PlaceSearch.parse(
            answer(feature("[103.5959,1.4512]", "name" to "Petronas", "street" to "Jalan Gelang Patah-Skudai", "district" to "Gelang Patah", "city" to "Iskandar Puteri", "state" to "Johor", "country" to "Malaysia", "osm_value" to "fuel")),
        ).single()
        assertEquals("Petronas", found.title)
        // The drivers coming see only the place's own name, so it says which Petronas.
        assertEquals(Place("Petronas, Jalan Gelang Patah-Skudai", LatLng(1.4512, 103.5959)), found.place)
        assertEquals("Jalan Gelang Patah-Skudai, Gelang Patah, Iskandar Puteri, Johor", found.detail)
    }

    @Test
    fun aSingaporeAddressDoesNotSayTheSameWordTwice() {
        val found = PlaceSearch.parse(answer(feature("[103.85,1.29]", "housenumber" to "10", "street" to "Bayfront Avenue", "city" to "Singapore", "country" to "Singapore"))).single()
        assertEquals("10 Bayfront Avenue", found.place.name)
        assertEquals("Singapore", found.detail)
    }

    @Test
    fun skipsBusStopsRepeatsAndAnythingUnreadable() {
        val shell = feature("[103.83,1.35]", "name" to "Shell", "street" to "Upper Thomson Road", "city" to "Singapore")
        val found = PlaceSearch.parse(
            answer(feature("[103.59,1.45]", "name" to "Opp Petronas", "osm_value" to "bus_stop"), shell, shell, feature("[]", "name" to "Nowhere"), feature("[103.8,1.3]", "city" to "Singapore")),
        )
        assertEquals(listOf("Shell"), found.map { it.title })
        assertTrue(PlaceSearch.parse("""{"features":[]}""").isEmpty())
    }

    @Test
    fun oneLetterIsNotSent() {
        assertFalse(PlaceSearch.canSearch(" a "))
        assertTrue(PlaceSearch.canSearch("KL"))
    }
}

package com.mekinial.karte.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Speed limits, petrol stations and rest stops along the route. */
class RoadAheadTest {
    private val route = Route(SampleMeets.sundayRunPath)
    private val end = route.lengthMeters

    /** [off] metres to the right of the route (negative: to the left), [along] metres down it. */
    private fun beside(along: Double, off: Double): LatLng {
        val p = route.pointAt(along)
        val h = (route.headingAt(along) + 90) * PI / 180
        return LatLng(p.lat + off * cos(h) / 111_320, p.lng + off * sin(h) / (111_320 * cos(p.lat * PI / 180)))
    }

    private fun place(at: LatLng, tags: String, way: Boolean = false) =
        if (way) """{"type":"way","id":1,"center":{"lat":${at.lat},"lon":${at.lng}},"tags":{$tags}}"""
        else """{"type":"node","id":1,"lat":${at.lat},"lon":${at.lng},"tags":{$tags}}"""

    private fun fuel(at: LatLng, brand: String) = place(at, """"amenity":"fuel","brand":"$brand"""", way = true)
    private fun rest(at: LatLng, name: String) = place(at, """"highway":"services","name":"$name"""")
    private fun answer(vararg e: String) = """{"version":0.6,"elements":[${e.joinToString(",")}]}"""
    private fun road(motorway: Boolean = false, oneWay: Boolean = false, right: Boolean = false) = listOf(RoadSection(0.0, end, 80, motorway, oneWay, right))
    private fun names(sections: List<RoadSection>, vararg e: String) = RoadStops.parse(answer(*e), route, sections)!!.map { it.name }

    /** A straight stretch, so a station beside it is beside nothing else. */
    private val spot = generateSequence(1500.0) { it + 50 }.first { m -> listOf(-60.0, -30.0, 30.0, 60.0).all { abs(route.project(beside(m, it)).metersAlong - m) < 15 } }

    private fun state(me: Double, kmh: Double = 70.0, sections: List<RoadSection> = road(), fix: MyFix? = null, stops: List<RoadStop> = emptyList()) = ConvoyState(
        route, listOf(Car("me", "You", me, kmh), Car("dev", "Dev", me - 500, kmh)), 600.0,
        myCarId = "me", roads = sections, roadStops = stops, myFix = fix, myPositionFromGps = fix != null,
    )

    // --- Speed limits ---

    /** Valhalla's answer for the whole route, split at [cuts] metres, with a limit for each part. */
    private fun traced(cuts: List<Double>, limits: List<Int?>, stretch: Double = 1.0): String {
        val ends = listOf(0.0) + cuts + end
        val shape = ends.map { route.pointAt(it) }
        val edges = limits.mapIndexed { i, l ->
            """{${l?.let { "\"speed_limit\":$it," }.orEmpty()}"length":${(ends[i + 1] - ends[i]) / 1000 * stretch},"begin_shape_index":$i,"road_class":"motorway","traversability":"forward","drive_on_right":false}"""
        }
        val line = encodePolyline(shape).replace("\\", "\\\\")
        return """{"units":"kilometers","shape":"$line","edges":[${edges.joinToString(",")}]}"""
    }

    @Test
    fun limitsAreReadWhereTheyChange() {
        val sections = RoadSections.parse(traced(listOf(3000.0, 6000.0), listOf(50, 90, null)), route, 0.0, end)!!
        assertEquals(listOf(50, 90, null), sections.map { it.limitKmh })
        assertTrue(abs(sections[1].from - 3000) < 5 && abs(sections[2].from - 6000) < 5)
        assertEquals(end, sections.last().to)
        assertTrue(sections.all { it.motorway && it.oneWay })
        assertEquals(50, RoadSections.at(sections, 2900.0)?.limitKmh)
        assertEquals(90, RoadSections.at(sections, 3100.0)?.limitKmh)
        assertNull(RoadSections.at(sections, 7000.0)?.limitKmh)
        assertNull(RoadSections.at(emptyList(), 10.0))
    }

    @Test
    fun anAnswerForOtherRoadsIsNoLimits() {
        assertNull(RoadSections.parse(traced(listOf(3000.0), listOf(50, 90), stretch = 1.3), route, 0.0, end)) // a detour
        assertNull(RoadSections.parse("""{"error_code":154,"error":"too long"}""", route, 0.0, end))
        assertNull(RoadSections.parse("<html>busy</html>", route, 0.0, end))
    }

    @Test
    fun shortGapsInTheMappingAreFilledButRealChangesStay() {
        fun tidy(vararg parts: Pair<Double, Int?>): List<Int?> {
            var at = 0.0
            return RoadSections.tidy(parts.map { (length, limit) -> RoadSection(at, at + length, limit).also { at += length } }).map { it.limitKmh }
        }
        assertEquals(listOf<Int?>(90, 90, 90), tidy(5000.0 to 90, 200.0 to null, 5000.0 to 90))
        assertEquals(listOf<Int?>(90, null, 90), tidy(5000.0 to 90, 900.0 to null, 5000.0 to 90)) // too long to guess
        assertEquals(listOf<Int?>(90, null, 80), tidy(5000.0 to 90, 200.0 to null, 5000.0 to 80)) // which one?
        assertEquals(listOf<Int?>(70, 70, 70), tidy(900.0 to 70, 40.0 to 50, 900.0 to 70))
        assertEquals(listOf<Int?>(70, 50, 70), tidy(900.0 to 70, 400.0 to 50, 900.0 to 70)) // a school, say
        assertEquals(listOf<Int?>(90, 90, 90, 90), tidy(900.0 to 90, 100.0 to null, 100.0 to null, 900.0 to 90))
        assertEquals(listOf<Int?>(null, 90, null), tidy(50.0 to null, 50.0 to 90, 50.0 to null))
        assertEquals(emptyList(), tidy())
    }

    @Test
    fun theSignShowsTheLimitAndYourSpeed() {
        assertEquals(SpeedSign(80, 70), state(1000.0).speedSign)
        assertFalse(SpeedSign(80, 82).isOver)
        assertTrue(SpeedSign(80, 83).isOver)
        // Your own GPS speed counts, and only on the route: on another road the limit isn't known.
        assertEquals(SpeedSign(80, 91), state(1000.0, fix = MyFix(12.0, 91.2, 0)).speedSign)
        assertNull(state(1000.0, fix = MyFix(90.0, 91.2, 0)).speedSign)
        assertNull(state(1000.0, sections = road().map { it.copy(limitKmh = null) }).speedSign)
        assertNull(state(1000.0).copy(phase = ConvoyPhase.GATHERING).speedSign)
        assertNull(state(1000.0).copy(phase = ConvoyPhase.ENDED).speedSign)
        assertNull(state(1000.0).copy(myCarId = null).speedSign) // watching
        assertNull(state(1000.0).copy(signalLostIds = setOf("me")).speedSign)
        assertNull(state(1000.0).copy(myPositionFromGps = true).speedSign) // out of GPS
        assertNull(state(end).speedSign) // arrived
    }

    @Test
    fun theLineSentComesBackTheSame() {
        val line = route.slice(0.0, 4000.0)
        val back = decodePolyline(encodePolyline(line))
        assertEquals(line.size, back.size)
        assertTrue(line.zip(back).all { (a, b) -> distanceMeters(a, b) < 0.2 })
        assertTrue("\"encoded_polyline\"" in RoadSections.request(line))
    }

    // --- Petrol stations and rest stops ---

    @Test
    fun onlyStationsYouCanTurnIntoAreKept() {
        val left = fuel(beside(spot, -40.0), "Shell")
        val right = fuel(beside(spot, 40.0), "Esso")
        assertEquals(setOf("Shell", "Esso"), names(road(), left, right).toSet()) // a two-way street
        assertEquals(listOf("Shell"), names(road(oneWay = true), left, right)) // a dual carriageway, driving on the left
        assertEquals(listOf("Esso"), names(road(oneWay = true, right = true), left, right)) // and on the right
        assertEquals(listOf("Shell"), names(road(motorway = true, oneWay = true), left, right))
        assertEquals(emptyList(), names(road(), fuel(beside(spot, -90.0), "Shell"))) // another street
        assertEquals(emptyList(), names(emptyList(), left)) // no idea which road: say nothing
        assertEquals(emptyList(), names(road(), place(beside(spot, -20.0), """"amenity":"fuel","brand":"Shell","access":"private"""")))
    }

    @Test
    fun aRestStopsOwnStationCountsFromAnExpressway() {
        val far = fuel(beside(spot, -100.0), "Shell")
        val expressway = road(motorway = true, oneWay = true)
        assertEquals(emptyList(), names(expressway, far))
        assertEquals(setOf("Shell", "R&R Pagoh"), names(expressway, far, rest(beside(spot, -50.0), "Kawasan Rehat Pagoh Arah Utara")).toSet())
        assertEquals(emptyList(), names(expressway, rest(beside(spot, 50.0), "Kawasan Rehat Pagoh Arah Selatan"))) // the other side's
        assertEquals(emptyList(), names(expressway, place(beside(spot, -20.0), """"highway":"rest_area""""))) // a verge
    }

    @Test
    fun namesAreShortened() {
        assertEquals("R&R Pagoh", RoadStops.restName("Kawasan Rehat Pagoh Arah Utara"))
        assertEquals("R&R Machap", RoadStops.restName("Kawasan Rehat dan Rawat Machap"))
        assertEquals("R&R Machap", RoadStops.restName("R&R Machap (Southbound)"))
        assertEquals("Skudai Rest Area", RoadStops.restName("Skudai Rest Area Southbound"))
        assertEquals("Hentian Sebelah Kulai", RoadStops.restName("Hentian Sebelah Kulai"))
    }

    @Test
    fun aStationMappedTwiceIsOne() {
        assertEquals(listOf("Shell"), names(road(), fuel(beside(spot, -30.0), "Shell"), fuel(beside(spot + 20, -30.0), "Shell")))
    }

    private fun stop(kind: RoadStopKind, name: String, along: Double) = RoadStop(kind, name, route.pointAt(along), along)

    @Test
    fun theNextOfEachIsShown() {
        val stops = listOf(
            stop(RoadStopKind.FUEL, "Shell", 1100.0), stop(RoadStopKind.FUEL, "Esso", 4000.0),
            stop(RoadStopKind.REST, "R&R Pagoh", 5000.0), stop(RoadStopKind.FUEL, "Caltex", 6000.0), stop(RoadStopKind.FUEL, "SPC", 7000.0),
        )
        assertEquals("Petrol: Shell 600 m  ·  Rest stop: R&R Pagoh 4.5 km", state(500.0, stops = stops).roadStopsLine)
        assertEquals("Petrol: Esso 3.0 km  ·  Rest stop: R&R Pagoh 4.0 km", state(1000.0, stops = stops).roadStopsLine) // too close to turn in now
        assertNull(state(8000.0, stops = stops).roadStopsLine)
        assertNull(state(500.0, stops = stops).copy(phase = ConvoyPhase.GATHERING).roadStopsLine)
        // On the map: only the next few, and not where the convoy is stopping anyway.
        fun pins(s: ConvoyState) = s.mapMarkers.filter { it.isSmall }.map { it.name }
        assertEquals(listOf("Shell", "Esso", "R&R Pagoh"), pins(state(500.0, stops = stops)))
        assertEquals(listOf("Shell", "R&R Pagoh", "Caltex"), pins(state(500.0, stops = stops).copy(stops = listOf(Place("Fuel stop", route.pointAt(4000.0))))))
    }

    @Test
    fun aCallForFuelNamesTheNextStation() {
        val stops = listOf(stop(RoadStopKind.REST, "R&R Pagoh", 2500.0), stop(RoadStopKind.FUEL, "Shell", 4000.0))
        val s = state(2000.0, stops = stops).copy(calls = listOf(ConvoyCall("dev", "Dev", "Need fuel", 0)))
        val note = s.driveNotes.first { it.kind == DriveNoteKind.CALL }
        assertEquals("Dev: Need fuel · Shell in 2.0 km", note.text)
        assertEquals("Dev: Need fuel. Shell, 2 kilometres ahead.", note.spoken)
        // Any other call, or none known: just what was said.
        assertEquals("Dev: Need a break", s.copy(calls = listOf(ConvoyCall("dev", "Dev", "Need a break", 0))).driveNotes.first { it.kind == DriveNoteKind.CALL }.text)
        assertEquals("Dev: Need fuel", s.copy(roadStops = emptyList()).driveNotes.first { it.kind == DriveNoteKind.CALL }.text)
        // The car that asked is in front: a station it has already passed is no use.
        assertNull(s.copy(cars = listOf(Car("me", "You", 2000.0, 70.0), Car("dev", "Dev", 4100.0, 70.0))).fuelFor("dev"))
        assertNotNull(s.fuelFor("dev"))
    }

    @Test
    fun oneQueryAsksForEverything() {
        val q = RoadPlaces.query(route)
        assertTrue(q.startsWith("[out:json]") && q.endsWith("out center tags;"))
        assertTrue("node[\"highway\"=\"speed_camera\"](" in q && "nwr[\"amenity\"=\"fuel\"](" in q)
        // Petrol stations in the answer aren't cameras, nor the other way round.
        val both = answer(fuel(beside(spot, -20.0), "Shell"), place(route.pointAt(3000.0), """"highway":"speed_camera""""))
        assertEquals(1, SpeedCameras.parse(both, route)!!.size)
        assertEquals(1, RoadStops.parse(both, route, road())!!.size)
        assertNull(RoadStops.parse("<html>busy</html>", route, road()))
    }
}

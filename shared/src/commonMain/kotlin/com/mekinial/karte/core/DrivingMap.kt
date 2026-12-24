package com.mekinial.karte.core

/**
 * How the convoy map looks once the convoy is on the road: calm and flat, as in driving apps like Waze.
 * Names of shops, buildings, bus stops, water and neighbourhoods are hidden, and the 3D buildings lie
 * down flat and fade, so the road names, the route and the cars stand out. A few famous landmarks
 * (attractions, museums, stadiums, monuments) keep a faint name, to help drivers know where they are. The ids are layers of Karte's own map styles (app/src/main/assets/map, built by
 * tools/map-style/build-styles.mjs); a test checks they are still there.
 */
object DrivingMap {
    val quietLabelLayers: List<String> = listOf(
        "poi_r20", "poi_r7", "poi_r1", "poi_transit",
        "water_name_point_label", "water_name_line_label", "waterway_line_label",
        "label_other",
    )

    /** Train lines and borders: of no use on the road, and easily taken for one. */
    val quietLineLayers: List<String> = listOf("tunnel", "road", "bridge").flatMap { on ->
        listOf("major_rail", "transit_rail").flatMap { listOf("${on}_$it", "${on}_${it}_hatching") }
    } + listOf("boundary_3", "boundary_2", "boundary_disputed")

    /** The 3D buildings: the style's own, and the one Karte adds when a style has none. */
    val buildings3dLayers: List<String> = listOf("building-3d", "karte-buildings-3d")

    /** The flat building outlines, shown faded while driving in place of the 3D ones. */
    const val FLAT_BUILDINGS_LAYER = "building"
    const val FLAT_BUILDINGS_OPACITY_DRIVING = 0.45

    /** How see-through a car is drawn while its phone has no signal (it stays where it was last seen). */
    const val LOST_CAR_OPACITY = 0.6

    /** Karte's own layer of landmark names, shown faintly only while driving. */
    const val LANDMARKS_LAYER = "karte-landmarks"
    val landmarkClasses: List<String> = listOf("attraction", "museum", "stadium", "monument", "castle", "zoo")

    /** Only the most important places in each map tile (1 = the most important). */
    const val LANDMARK_MAX_RANK = 3
    const val LANDMARK_TEXT_OPACITY = 0.6
    fun landmarkTextColor(dark: Boolean): String = if (dark) "#A2ADA5" else "#565E54"
    fun landmarkHaloColor(dark: Boolean): String = if (dark) "#111A16" else "#FFFFFF"

    // What Karte draws on the map itself, chosen to sit on the two map styles.

    /** The road every car has already driven. */
    fun drivenLineColor(dark: Boolean): String = if (dark) "#4E5C54" else "#A3AAA0"

    /** Your turn-by-turn directions: your blue, with an edge so it reads on every road. */
    fun directionsColor(dark: Boolean): String = if (dark) "#7FB0FF" else "#2F6FD6"
    fun directionsCasingColor(dark: Boolean): String = if (dark) "#0A1F44" else "#FFFFFF"

    /** The cars' names. */
    fun nameColor(dark: Boolean): String = if (dark) "#F0F1EA" else "#142019"
    fun nameHaloColor(dark: Boolean): String = if (dark) "#0A110E" else "#FFFFFF"

    /** The 3D buildings Karte adds when a style has none. */
    fun buildingColor(dark: Boolean): String = if (dark) "#1E2A24" else "#DEDED5"

    /** Hidden only while driving: at the meeting point, shops and landmarks help people find each other. */
    fun hidesLabels(phase: ConvoyPhase): Boolean = phase == ConvoyPhase.DRIVING

    /** The route's glow: how much wider than the line it spreads, how soft its edge, and how strong. */
    const val GLOW_EXTRA_WIDTH = 26.0
    const val GLOW_BLUR = 16.0
    fun glowOpacity(dark: Boolean): Double = if (dark) 0.8 else 0.6
}

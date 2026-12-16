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
    fun landmarkTextColor(dark: Boolean): String = if (dark) "#AEB6C0" else "#6A6F76"
    fun landmarkHaloColor(dark: Boolean): String = if (dark) "#1B2028" else "#FFFFFF"

    /** Hidden only while driving: at the meeting point, shops and landmarks help people find each other. */
    fun hidesLabels(phase: ConvoyPhase): Boolean = phase == ConvoyPhase.DRIVING

    /** The route's glow: how much wider than the line it spreads, how soft its edge, and how strong. */
    const val GLOW_EXTRA_WIDTH = 26.0
    const val GLOW_BLUR = 16.0
    fun glowOpacity(dark: Boolean): Double = if (dark) 0.8 else 0.6
}

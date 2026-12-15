package com.mekinial.karte.core

/**
 * How the convoy map looks once the convoy is on the road: calm, as in driving apps like Waze. Names of
 * shops, buildings, bus stops, water and neighbourhoods are hidden, so the road names, the route and
 * the cars stand out. The ids are layers of Karte's own map styles (app/src/main/assets/map, built by
 * tools/map-style/build-styles.mjs); a test checks they are still there.
 */
object DrivingMap {
    val quietLabelLayers: List<String> = listOf(
        "poi_r20", "poi_r7", "poi_r1", "poi_transit",
        "water_name_point_label", "water_name_line_label", "waterway_line_label",
        "label_other",
    )

    /** Hidden only while driving: at the meeting point, shops and landmarks help people find each other. */
    fun hidesLabels(phase: ConvoyPhase): Boolean = phase == ConvoyPhase.DRIVING

    /** The route's glow: how much wider than the line it spreads, how soft its edge, and how strong. */
    const val GLOW_EXTRA_WIDTH = 26.0
    const val GLOW_BLUR = 16.0
    fun glowOpacity(dark: Boolean): Double = if (dark) 0.8 else 0.6
}

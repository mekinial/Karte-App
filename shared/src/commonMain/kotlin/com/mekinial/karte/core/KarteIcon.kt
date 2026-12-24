package com.mekinial.karte.core

/**
 * Karte's drawn icons, in place of emoji (which look different on every phone): the same one for the
 * same thing on the map, the buttons, the warnings and the car screens. Android draws them from
 * res/drawable (KarteIcons.kt), the iPhone and CarPlay with the system's own [symbol].
 */
enum class KarteIcon(val symbol: String) {
    PIN("mappin"),
    FLAG("flag.checkered"),
    CAR("car.fill"),
    LOCK("lock.fill"),
    FUEL("fuelpump.fill"),
    REST("cup.and.saucer.fill"),
    PULLED_OVER("parkingsign"),
    CLOCK("clock.fill"),
    POLICE("light.beacon.max.fill"),
    HAZARD("exclamationmark.triangle.fill"),
    ACCIDENT("burst.fill"),
    ROADWORKS("wrench.and.screwdriver.fill"),
    CAMERA("camera.fill"),
    SLOW("tortoise.fill"),
}

/** What a pin on the map shows, and the colour of its disc: amber for what to watch out for, pine for where you're going. */
val MarkerKind.icon: KarteIcon
    get() = when (this) {
        MarkerKind.MEETING_POINT -> KarteIcon.PIN
        MarkerKind.FUEL, MarkerKind.ROAD_FUEL -> KarteIcon.FUEL
        MarkerKind.STOP, MarkerKind.ROAD_REST -> KarteIcon.REST
        MarkerKind.FINISH -> KarteIcon.FLAG
        MarkerKind.POLICE -> KarteIcon.POLICE
        MarkerKind.HAZARD -> KarteIcon.HAZARD
        MarkerKind.ACCIDENT -> KarteIcon.ACCIDENT
        MarkerKind.ROADWORKS -> KarteIcon.ROADWORKS
        MarkerKind.SPEED_CAMERA -> KarteIcon.CAMERA
    }

val MarkerKind.color: String
    get() = when (this) {
        MarkerKind.POLICE, MarkerKind.HAZARD, MarkerKind.ACCIDENT, MarkerKind.ROADWORKS, MarkerKind.SPEED_CAMERA -> PinColors.WATCH
        else -> PinColors.PINE
    }

/** Behind the pins' and the car screens' ivory icons (both give them at least 5:1). */
object PinColors {
    const val PINE = "#1F4D37"
    const val WATCH = "#9A5B00"
    const val ICON = "#F7F3E6"
}

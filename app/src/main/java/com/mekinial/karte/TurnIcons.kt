package com.mekinial.karte

import com.mekinial.karte.core.Turn

/** The arrow for each turn, white on clear: the car, the notification and the widget tint it. */
internal val Turn.icon: Int
    get() = when (this) {
        Turn.STRAIGHT -> R.drawable.ic_turn_straight
        Turn.LEFT -> R.drawable.ic_turn_left
        Turn.RIGHT -> R.drawable.ic_turn_right
        Turn.SLIGHT_LEFT -> R.drawable.ic_turn_slight_left
        Turn.SLIGHT_RIGHT -> R.drawable.ic_turn_slight_right
        Turn.SHARP_LEFT -> R.drawable.ic_turn_sharp_left
        Turn.SHARP_RIGHT -> R.drawable.ic_turn_sharp_right
        Turn.U_TURN -> R.drawable.ic_turn_u
        Turn.ROUNDABOUT -> R.drawable.ic_turn_roundabout
        Turn.ARRIVE, Turn.TO_START -> R.drawable.ic_turn_arrive
        Turn.OFF_ROUTE -> R.drawable.ic_turn_off_route
    }

package com.mekinial.karte.car

import androidx.car.app.CarContext
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Distance
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.core.graphics.drawable.IconCompat
import com.mekinial.karte.TurnByTurn
import com.mekinial.karte.core.Turn
import com.mekinial.karte.icon
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/** Karte's directions as the car's own parts: its turn card, its arrival bar, and the display behind the wheel. */
internal object CarTurns {
    fun routing(context: CarContext, guide: TurnByTurn.Guidance): RoutingInfo {
        val info = RoutingInfo.Builder()
        if (!guide.hasTurn) return info.setLoading(true).build()
        return info.setCurrentStep(step(context, guide), distance(guide.metersToTurn ?: 0.0)).build()
    }

    fun step(context: CarContext, guide: TurnByTurn.Guidance): Step =
        Step.Builder(guide.instruction)
            .setManeuver(Maneuver.Builder(type(guide.turn)).setIcon(icon(context, guide.turn.icon)).build())
            .build()

    /** What's left of the drive; null while the way is being worked out. */
    fun left(guide: TurnByTurn.Guidance): TravelEstimate.Builder? {
        val meters = guide.metersLeft ?: return null
        val seconds = guide.secondsLeft ?: return null
        return estimate(meters, seconds)
    }

    /** To the next turn, at the drive's average pace: the directions don't time each turn. */
    fun toTurn(guide: TurnByTurn.Guidance): TravelEstimate {
        val turn = guide.metersToTurn ?: 0.0
        val left = guide.metersLeft ?: 0.0
        return estimate(turn, if (left > 0) (guide.secondsLeft ?: 0.0) * (turn / left).coerceAtMost(1.0) else 0.0).build()
    }

    private fun estimate(meters: Double, seconds: Double): TravelEstimate.Builder {
        val s = seconds.coerceAtLeast(0.0).toLong()
        return TravelEstimate.Builder(distance(meters), ZonedDateTime.now().plusSeconds(s)).setRemainingTimeSeconds(s)
    }

    /** Rounded as on the phone ([com.mekinial.karte.core.TurnByTurnText.distance]). */
    fun distance(meters: Double): Distance {
        val m = meters.coerceAtLeast(0.0)
        return when {
            m < 100 -> Distance.create((m / 10).roundToInt() * 10.0, Distance.UNIT_METERS)
            m < 975 -> Distance.create((m / 50).roundToInt() * 50.0, Distance.UNIT_METERS)
            else -> Distance.create((m / 100).roundToInt() / 10.0, Distance.UNIT_KILOMETERS_P1)
        }
    }

    fun icon(context: CarContext, id: Int): CarIcon = CarIcon.Builder(IconCompat.createWithResource(context, id)).build()

    private fun type(turn: Turn): Int = when (turn) {
        Turn.STRAIGHT -> Maneuver.TYPE_STRAIGHT
        Turn.LEFT -> Maneuver.TYPE_TURN_NORMAL_LEFT
        Turn.RIGHT -> Maneuver.TYPE_TURN_NORMAL_RIGHT
        Turn.SLIGHT_LEFT -> Maneuver.TYPE_TURN_SLIGHT_LEFT
        Turn.SLIGHT_RIGHT -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
        Turn.SHARP_LEFT -> Maneuver.TYPE_TURN_SHARP_LEFT
        Turn.SHARP_RIGHT -> Maneuver.TYPE_TURN_SHARP_RIGHT
        Turn.U_TURN -> Maneuver.TYPE_U_TURN_RIGHT
        Turn.ROUNDABOUT -> Maneuver.TYPE_ROUNDABOUT_ENTER_CW // clockwise, where people drive on the left
        Turn.ARRIVE -> Maneuver.TYPE_DESTINATION
        Turn.TO_START, Turn.OFF_ROUTE -> Maneuver.TYPE_UNKNOWN
    }
}

package com.mekinial.karte

import android.content.Context
import android.graphics.Canvas
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mekinial.karte.core.KarteIcon
import kotlin.math.roundToInt

/** Karte's icons as drawn on Android (white, tinted where they're used). */
@get:DrawableRes
internal val KarteIcon.drawable: Int
    get() = when (this) {
        KarteIcon.PIN -> R.drawable.ic_k_pin
        KarteIcon.FLAG -> R.drawable.ic_k_flag
        KarteIcon.CAR -> R.drawable.ic_k_car
        KarteIcon.LOCK -> R.drawable.ic_k_lock
        KarteIcon.FUEL -> R.drawable.ic_k_fuel
        KarteIcon.REST -> R.drawable.ic_k_rest
        KarteIcon.PULLED_OVER -> R.drawable.ic_k_pulled_over
        KarteIcon.CLOCK -> R.drawable.ic_k_clock
        KarteIcon.POLICE -> R.drawable.ic_k_police
        KarteIcon.HAZARD -> R.drawable.ic_k_hazard
        KarteIcon.ACCIDENT -> R.drawable.ic_k_accident
        KarteIcon.ROADWORKS -> R.drawable.ic_k_roadworks
        KarteIcon.CAMERA -> R.drawable.ic_k_camera
        KarteIcon.SLOW -> R.drawable.ic_k_slow
    }

/** An icon beside words that say the same, so TalkBack skips it. */
@Composable
internal fun KarteIconImage(icon: KarteIcon, modifier: Modifier = Modifier, size: Dp = 24.dp, tint: Color = LocalContentColor.current) {
    Icon(painterResource(icon.drawable), contentDescription = null, modifier = modifier.size(size), tint = tint)
}

/** Draws the icon with its middle at [x], [y]: on map pins and the car screen's pictures. */
internal fun KarteIcon.draw(context: Context, canvas: Canvas, x: Float, y: Float, size: Float, color: Int) {
    val picture = ContextCompat.getDrawable(context, drawable)?.mutate() ?: return
    picture.setTint(color)
    picture.setBounds((x - size / 2).roundToInt(), (y - size / 2).roundToInt(), (x + size / 2).roundToInt(), (y + size / 2).roundToInt())
    picture.draw(canvas)
}

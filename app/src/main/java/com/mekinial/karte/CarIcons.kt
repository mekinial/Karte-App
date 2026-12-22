package com.mekinial.karte

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mekinial.karte.core.CarBody
import com.mekinial.karte.core.CarLook

/**
 * Cars drawn from above, front at the top, in their own paint colour: the shape a driver picked
 * (or the one their car's name suggests) so others can tell "the red hatchback" from "the white
 * SUV" at a glance. Drawn in code, so every shape and colour costs nothing to ship.
 *
 * Sizes are in dp; [ICON_DP] is the square each map icon fills, with room for the status ring.
 */
internal object CarIcons {
    const val ICON_DP = 52f
    /** Drawn for a car whose colour isn't known. */
    const val UNKNOWN_PAINT = "#8E959D"

    /**
     * A map icon: [look], over a soft ring in [ring] when the car's status needs one (yours, cut
     * off, out of signal), so the map still says at a glance who has fallen behind. A car that's
     * simply with the group gets no ring, so a bunched convoy doesn't turn into a pile of circles.
     */
    /** How a ring is drawn, so its meaning doesn't rest on its colour: thick for cut off, dashed for no signal or not here yet. */
    enum class RingStyle { PLAIN, THICK, DASHED }

    fun mapIcon(look: CarLook, ring: Int?, density: Float, style: RingStyle = RingStyle.PLAIN): Bitmap {
        val s = (ICON_DP * density).toInt()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val mid = s / 2f
        if (ring != null) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = withAlpha(ring, 0.26f)
            c.drawCircle(mid, mid, 25 * density, p)
            p.style = Paint.Style.STROKE
            p.color = ring
            p.strokeWidth = (if (style == RingStyle.THICK) 5f else 2.5f) * density
            if (style == RingStyle.DASHED) p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(7 * density, 5.57f * density), 0f)
            c.drawCircle(mid, mid, (if (style == RingStyle.THICK) 22.75f else 24f) * density, p)
        }
        drawCar(c, look, mid, mid, density)
        return bmp
    }

    /** Just the car, for the picker. */
    fun preview(look: CarLook, sizeDp: Float, density: Float): Bitmap {
        val s = (sizeDp * density).toInt()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val scale = sizeDp / 46f
        drawCar(Canvas(bmp), look, s / 2f, s / 2f, density * scale)
        return bmp
    }

    // The parts of each shape along its length (dp, front to back): bonnet, windscreen, roof, rear
    // window, and what's left is the boot. Width, and how round the corners are.
    private class Shape(val length: Float, val width: Float, val bonnet: Float, val windscreen: Float, val roof: Float, val rearWindow: Float, val corner: Float)

    private fun shapeOf(body: CarBody) = when (body) {
        CarBody.SEDAN -> Shape(40f, 18f, 11f, 5.5f, 10f, 4.5f, 6f)
        CarBody.HATCHBACK -> Shape(35f, 18f, 9.5f, 5.5f, 12f, 4f, 6f)
        CarBody.SUV -> Shape(41f, 20f, 10f, 5f, 17f, 3.5f, 4.5f)
        CarBody.COUPE -> Shape(39f, 19f, 14f, 6.5f, 7.5f, 6f, 7f)
        CarBody.CONVERTIBLE -> Shape(37f, 18.5f, 13f, 4.5f, 11f, 0f, 7f)
        CarBody.WAGON -> Shape(42f, 18f, 11f, 5.5f, 17.5f, 3f, 5f)
        CarBody.PICKUP -> Shape(44f, 20f, 11f, 5f, 9f, 2f, 4f)
        CarBody.VAN -> Shape(42f, 20f, 5f, 6f, 28f, 2f, 4.5f)
        CarBody.MOTORBIKE -> Shape(30f, 8f, 0f, 0f, 0f, 0f, 4f)
    }

    private const val GLASS = 0xFF26313D.toInt()
    private const val HEADLIGHT = 0xFFFFF4C2.toInt()
    private const val TAILLIGHT = 0xFFE0312F.toInt()

    private fun drawCar(c: Canvas, look: CarLook, cx: Float, cy: Float, d: Float) {
        val color = Color.parseColor(look.paint?.hex ?: UNKNOWN_PAINT)
        if (look.body == CarBody.MOTORBIKE) return drawBike(c, color, cx, cy, d)
        val sh = shapeOf(look.body)
        val l = sh.length * d
        val w = sh.width * d
        val top = cy - l / 2
        val left = cx - w / 2
        val body = RectF(left, top, left + w, top + l)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Shadow, then the body with a darker edge so a white car still shows on a light map.
        p.color = 0x47000000
        c.drawRoundRect(RectF(body).apply { offset(0f, 1.6f * d) }, sh.corner * d, sh.corner * d, p)
        p.color = color
        c.drawRoundRect(body, sh.corner * d, sh.corner * d, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 0.9f * d
        p.color = shade(color, -0.38f)
        c.drawRoundRect(body, sh.corner * d, sh.corner * d, p)
        p.style = Paint.Style.FILL

        // Mirrors, just ahead of the windscreen.
        val mirrorY = top + (sh.bonnet + 0.5f) * d
        p.color = shade(color, -0.25f)
        c.drawRoundRect(RectF(left - 2f * d, mirrorY, left + 0.5f * d, mirrorY + 2.2f * d), d, d, p)
        c.drawRoundRect(RectF(left + w - 0.5f * d, mirrorY, left + w + 2f * d, mirrorY + 2.2f * d), d, d, p)

        val screenTop = top + sh.bonnet * d
        val roofTop = screenTop + sh.windscreen * d
        val roofBottom = roofTop + sh.roof * d
        val rearBottom = roofBottom + sh.rearWindow * d
        val inset = 2.2f * d

        // Windscreen: wider at the bottom, like the real glass seen from above.
        p.color = GLASS
        c.drawPath(trapezoid(cx, screenTop, roofTop + 0.4f * d, w / 2 - inset - 1.2f * d, w / 2 - inset), p)

        if (look.body == CarBody.CONVERTIBLE) {
            // Roof down: the cabin, two seats and the folded top.
            p.color = 0xFF3A3F45.toInt()
            c.drawRoundRect(RectF(left + inset, roofTop, left + w - inset, roofBottom), 2f * d, 2f * d, p)
            p.color = 0xFF1F2328.toInt()
            val seatW = (w - 2 * inset) / 2 - 1.4f * d
            c.drawRoundRect(RectF(left + inset + 0.8f * d, roofTop + 2.5f * d, left + inset + 0.8f * d + seatW, roofTop + 8f * d), 1.5f * d, 1.5f * d, p)
            c.drawRoundRect(RectF(left + w - inset - 0.8f * d - seatW, roofTop + 2.5f * d, left + w - inset - 0.8f * d, roofTop + 8f * d), 1.5f * d, 1.5f * d, p)
            p.color = shade(color, -0.45f)
            c.drawRoundRect(RectF(left + inset, roofBottom - 2.2f * d, left + w - inset, roofBottom + 0.6f * d), d, d, p)
        } else {
            // Side windows as thin dark strips, then the roof panel a shade lighter than the paint.
            p.color = GLASS
            c.drawRoundRect(RectF(left + inset - 0.6f * d, roofTop, left + w - inset + 0.6f * d, roofBottom), 1.6f * d, 1.6f * d, p)
            p.color = shade(color, 0.10f)
            c.drawRoundRect(RectF(left + inset + 1.1f * d, roofTop + 0.3f * d, left + w - inset - 1.1f * d, roofBottom - 0.3f * d), 1.6f * d, 1.6f * d, p)
            if (sh.rearWindow > 0f) {
                p.color = GLASS
                c.drawPath(trapezoid(cx, roofBottom - 0.3f * d, rearBottom, w / 2 - inset, w / 2 - inset - 1f * d), p)
            }
        }

        if (look.body == CarBody.PICKUP) {
            // The load bed: a recessed tray behind the cab.
            p.color = shade(color, -0.30f)
            c.drawRoundRect(RectF(left + 1.8f * d, rearBottom + 1.2f * d, left + w - 1.8f * d, top + l - 1.8f * d), 1.2f * d, 1.2f * d, p)
            p.color = shade(color, -0.45f)
            for (i in 1..3) {
                val y = rearBottom + 1.2f * d + i * ((top + l - 1.8f * d) - (rearBottom + 1.2f * d)) / 4
                c.drawRect(left + 2.6f * d, y - 0.25f * d, left + w - 2.6f * d, y + 0.25f * d, p)
            }
        }

        // Lights: pale headlights at the front corners, red at the back.
        p.color = HEADLIGHT
        c.drawOval(RectF(left + 1.4f * d, top + 0.6f * d, left + 5.4f * d, top + 2.4f * d), p)
        c.drawOval(RectF(left + w - 5.4f * d, top + 0.6f * d, left + w - 1.4f * d, top + 2.4f * d), p)
        p.color = TAILLIGHT
        c.drawRoundRect(RectF(left + 1.4f * d, top + l - 2f * d, left + 4.8f * d, top + l - 0.7f * d), 0.6f * d, 0.6f * d, p)
        c.drawRoundRect(RectF(left + w - 4.8f * d, top + l - 2f * d, left + w - 1.4f * d, top + l - 0.7f * d), 0.6f * d, 0.6f * d, p)
    }

    /** A motorbike from above: two tyres, the tank and seat in the paint colour, bars and a helmet. */
    private fun drawBike(c: Canvas, color: Int, cx: Float, cy: Float, d: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val l = 30f * d
        val top = cy - l / 2
        p.color = 0x47000000
        c.drawRoundRect(RectF(cx - 4f * d, top + 1.6f * d, cx + 4f * d, top + l + 1.6f * d), 4f * d, 4f * d, p)
        p.color = 0xFF1E2226.toInt()
        c.drawRoundRect(RectF(cx - 2.2f * d, top, cx + 2.2f * d, top + 8f * d), 2f * d, 2f * d, p) // front tyre
        c.drawRoundRect(RectF(cx - 2.6f * d, top + l - 9f * d, cx + 2.6f * d, top + l), 2.4f * d, 2.4f * d, p) // back tyre
        p.color = color
        c.drawRoundRect(RectF(cx - 4f * d, top + 6f * d, cx + 4f * d, top + l - 6f * d), 3.5f * d, 3.5f * d, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 0.9f * d
        p.color = shade(color, -0.38f)
        c.drawRoundRect(RectF(cx - 4f * d, top + 6f * d, cx + 4f * d, top + l - 6f * d), 3.5f * d, 3.5f * d, p)
        p.style = Paint.Style.FILL
        p.color = 0xFF2A2F35.toInt()
        c.drawRoundRect(RectF(cx - 7.5f * d, top + 8f * d, cx + 7.5f * d, top + 9.6f * d), 0.8f * d, 0.8f * d, p) // bars
        c.drawCircle(cx, top + 15f * d, 3.6f * d, p) // helmet
        p.color = HEADLIGHT
        c.drawCircle(cx, top + 1.2f * d, 1.2f * d, p)
    }

    private fun trapezoid(cx: Float, y0: Float, y1: Float, halfTop: Float, halfBottom: Float) = Path().apply {
        moveTo(cx - halfTop, y0)
        lineTo(cx + halfTop, y0)
        lineTo(cx + halfBottom, y1)
        lineTo(cx - halfBottom, y1)
        close()
    }

    /** [color] lighter (amount > 0) or darker (amount < 0). */
    private fun shade(color: Int, amount: Float): Int {
        fun ch(v: Int) = if (amount >= 0) (v + (255 - v) * amount).toInt() else (v * (1 + amount)).toInt()
        return Color.argb(Color.alpha(color), ch(Color.red(color)), ch(Color.green(color)), ch(Color.blue(color)))
    }

    private fun withAlpha(color: Int, alpha: Float) = Color.argb((alpha * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))
}

/** A car drawn from above, for pickers and lists. */
@Composable
fun CarPreview(look: CarLook, size: Dp = 44.dp, modifier: Modifier = Modifier) {
    val density = LocalDensity.current.density
    val image = remember(look, size, density) { CarIcons.preview(look, size.value, density).asImageBitmap() }
    Image(image, contentDescription = null, modifier = modifier)
}

package com.mekinial.karte.car

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import com.mekinial.karte.core.ConvoyState
import com.mekinial.karte.core.GapStatus
import com.mekinial.karte.core.formatDistance

/**
 * Draws the convoy on the car display as a simple "radar": a vertical line with the
 * leader at the top and every car placed by its distance along the route.
 * Cars that are cut off are red. The fallback for a car screen the 3D map can't start on (CarMapSurface).
 */
class ConvoyRadarRenderer : SurfaceCallback {
    @Volatile private var container: SurfaceContainer? = null
    @Volatile private var visibleArea: Rect? = null
    @Volatile private var last: ConvoyState? = null

    // Same colours as the phone app (Theme.kt): asphalt road, green together, red cut off, blue you.
    private val asphalt = Color.rgb(17, 20, 23)
    private val road = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(48, 54, 61); strokeWidth = 44f; strokeCap = Paint.Cap.ROUND }
    private val centreLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 191, 242, 209); strokeWidth = 4f
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(22f, 18f), 0f)
    }
    private val okDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(31, 143, 72) }
    private val cutDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(210, 60, 60) }
    private val meDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(59, 123, 224) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 5f }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 30f; isFakeBoldText = true }
    private val gapLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(185, 192, 186); textSize = 24f; textAlign = Paint.Align.RIGHT }
    private val gapLabelBad = Paint(gapLabel).apply { color = Color.rgb(255, 138, 128); isFakeBoldText = true }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        container = surfaceContainer
        last?.let { render(it) }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        container = null
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea
        last?.let { render(it) }
    }

    fun render(state: ConvoyState) {
        last = state
        val c = container ?: return
        val surface = c.surface ?: return
        if (!surface.isValid) return
        val canvas = surface.lockCanvas(null)
        try {
            // Everything below is measured for a 160 dpi screen; sharper car screens get it larger to match.
            val scale = if (c.dpi > 0) c.dpi / 160f else 1f
            val seen = visibleArea?.takeUnless { it.isEmpty } ?: Rect(0, 0, c.width, c.height)
            canvas.drawColor(asphalt)
            canvas.scale(scale, scale)
            draw(canvas, state, RectF(seen.left / scale, seen.top / scale, seen.right / scale, seen.bottom / scale))
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }

    private fun draw(canvas: Canvas, state: ConvoyState, area: RectF) {
        val ordered = state.cars.sortedByDescending { it.metersAlongRoute }
        if (ordered.isEmpty()) return

        val cutOff = (state.status as? GapStatus.Spread)?.cutOff?.map { it.id }.orEmpty().toSet()
        val lead = ordered.first().metersAlongRoute
        val span = maxOf(lead - ordered.last().metersAlongRoute, state.maxGapMeters * 2)

        val x = area.left + area.width() * 0.35f
        val y0 = area.top + 60f
        val y1 = area.bottom - 60f
        canvas.drawLine(x, y0 - 20f, x, y1 + 20f, road)
        canvas.drawLine(x, y0 - 20f, x, y1 + 20f, centreLine)

        val ys = spread(ordered.map { y0 + ((lead - it.metersAlongRoute) / span).toFloat() * (y1 - y0) }, y1, ROW)
        var previousY: Float? = null
        var previousMeters = lead
        ordered.forEachIndexed { i, car ->
            val y = ys[i]
            previousY?.let { py ->
                val gap = previousMeters - car.metersAlongRoute
                val tooFar = gap > state.maxGapMeters
                canvas.drawText(formatDistance(gap), x - 40f, (py + y) / 2 + 8f, if (tooFar) gapLabelBad else gapLabel)
            }
            val mine = car.id == state.myCarId
            val dot = when {
                mine -> meDot
                car.id in cutOff -> cutDot
                else -> okDot
            }
            val r = if (mine) 22f else 18f
            canvas.drawCircle(x, y, r, dot)
            canvas.drawCircle(x, y, r, ring)
            canvas.drawText(if (mine) "You" else car.driver, x + 40f, y + 10f, label)
            previousY = y
            previousMeters = car.metersAlongRoute
        }
    }
}

/** Room for one name, so that cars close together don't print over each other. */
private const val ROW = 44f

/** Moves the cars' places [ys] (front to back, downwards) at least [row] apart, or evenly closer if they wouldn't fit above [bottom]. */
internal fun spread(ys: List<Float>, bottom: Float, row: Float): List<Float> {
    if (ys.size < 2) return ys
    val step = minOf(row, ((bottom - ys.first()) / (ys.size - 1)).coerceAtLeast(0f))
    val out = ys.toMutableList()
    for (i in 1..out.lastIndex) out[i] = maxOf(out[i], out[i - 1] + step)
    out[out.lastIndex] = minOf(out.last(), bottom)
    for (i in out.lastIndex - 1 downTo 1) out[i] = minOf(out[i], out[i + 1] - step)
    return out
}

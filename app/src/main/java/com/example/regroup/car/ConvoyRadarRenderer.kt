package com.example.regroup.car

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import com.example.regroup.core.ConvoyState
import com.example.regroup.core.RegroupStatus
import com.example.regroup.core.formatDistance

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
            draw(canvas, state, visibleArea ?: Rect(0, 0, c.width, c.height))
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }

    private fun draw(canvas: Canvas, state: ConvoyState, area: Rect) {
        canvas.drawColor(asphalt)
        val ordered = state.cars.sortedByDescending { it.metersAlongRoute }
        if (ordered.isEmpty()) return

        val cutOff = (state.status as? RegroupStatus.Spread)?.cutOff?.map { it.id }.orEmpty().toSet()
        val lead = ordered.first().metersAlongRoute
        val span = maxOf(lead - ordered.last().metersAlongRoute, state.maxGapMeters * 2)

        val x = area.left + area.width() * 0.35f
        val y0 = area.top + 60f
        val y1 = area.bottom - 60f
        canvas.drawLine(x, y0 - 20f, x, y1 + 20f, road)
        canvas.drawLine(x, y0 - 20f, x, y1 + 20f, centreLine)

        var previousY: Float? = null
        var previousMeters = lead
        ordered.forEach { car ->
            val y = y0 + ((lead - car.metersAlongRoute) / span).toFloat() * (y1 - y0)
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

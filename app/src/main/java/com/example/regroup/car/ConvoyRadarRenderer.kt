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
 * Cars that are cut off are red. A real map (from a navigation SDK) replaces this later.
 */
class ConvoyRadarRenderer : SurfaceCallback {
    @Volatile private var container: SurfaceContainer? = null
    @Volatile private var visibleArea: Rect? = null
    @Volatile private var last: ConvoyState? = null

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY; strokeWidth = 6f }
    private val okDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(76, 175, 80) }
    private val cutDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(229, 57, 53) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 30f }
    private val gapLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.LTGRAY; textSize = 24f }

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
        canvas.drawColor(Color.rgb(18, 18, 18))
        val ordered = state.cars.sortedByDescending { it.metersAlongRoute }
        if (ordered.isEmpty()) return

        val cutOff = (state.status as? RegroupStatus.Spread)?.cutOff?.map { it.id }.orEmpty().toSet()
        val lead = ordered.first().metersAlongRoute
        val span = maxOf(lead - ordered.last().metersAlongRoute, state.maxGapMeters * 2)

        val x = area.left + area.width() * 0.35f
        val y0 = area.top + 60f
        val y1 = area.bottom - 60f
        canvas.drawLine(x, y0, x, y1, track)

        var previousY: Float? = null
        var previousMeters = lead
        ordered.forEach { car ->
            val y = y0 + ((lead - car.metersAlongRoute) / span).toFloat() * (y1 - y0)
            previousY?.let { py ->
                val gap = previousMeters - car.metersAlongRoute
                canvas.drawText(formatDistance(gap), x - 150f, (py + y) / 2 + 8f, gapLabel)
            }
            canvas.drawCircle(x, y, 18f, if (car.id in cutOff) cutDot else okDot)
            canvas.drawText(car.driver, x + 36f, y + 10f, label)
            previousY = y
            previousMeters = car.metersAlongRoute
        }
    }
}

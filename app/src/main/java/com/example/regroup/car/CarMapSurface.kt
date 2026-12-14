package com.example.regroup.car

import android.graphics.Rect
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import com.example.regroup.TurnByTurn
import com.example.regroup.core.ConvoyState

/**
 * What the car screen draws behind its template: the 3D convoy map ([CarMap]), or the simple
 * radar ([ConvoyRadarRenderer]) if the map can't start on this car's screen.
 */
class CarMapSurface(carContext: CarContext) : SurfaceCallback {
    private val radar = ConvoyRadarRenderer()
    private val map = CarMap(carContext, onFailed = ::useRadar)
    private var container: SurfaceContainer? = null
    private var visibleArea: Rect? = null
    private var state: ConvoyState? = null
    private var radarOnly = false

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        container = surfaceContainer
        val surface = surfaceContainer.surface ?: return
        if (!radarOnly && map.start(surface, surfaceContainer.width, surfaceContainer.height, surfaceContainer.dpi)) {
            visibleArea?.let(map::visibleArea)
            state?.let(map::show)
        } else {
            useRadar()
        }
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea
        if (map.isRunning) map.visibleArea(visibleArea) else radar.onVisibleAreaChanged(visibleArea)
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        container = null
        map.stop()
        radar.onSurfaceDestroyed(surfaceContainer)
    }

    fun show(state: ConvoyState) {
        this.state = state
        if (map.isRunning) map.show(state) else radar.render(state)
    }

    fun guide(guide: TurnByTurn.Guidance) = map.guide(guide)

    /** The screen is gone: let the Surface go. */
    fun release() {
        map.stop()
    }

    private fun useRadar() {
        radarOnly = true // once the map has failed on this car, don't keep retrying it
        val c = container ?: return
        visibleArea?.let(radar::onVisibleAreaChanged)
        radar.onSurfaceAvailable(c)
        state?.let(radar::render)
    }
}

package com.mekinial.karte.car

import android.content.Context
import android.graphics.Rect
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import com.mekinial.karte.TurnByTurn
import com.mekinial.karte.core.ConvoyState
import kotlin.math.ln

/**
 * What the car screen draws behind its template: the 3D convoy map ([CarMap]), or the simple
 * radar ([ConvoyRadarRenderer]) if the map can't start on this car's screen. [mapAllowed] false
 * goes straight to the radar (the debug preview uses it to show the fallback).
 *
 * The car sends pans and pinches here (on cars that support them, in pan mode or on a touch
 * screen); the map follows the convoy again by itself a little after the last one.
 */
class CarMapSurface(context: Context, mapAllowed: Boolean = true, dark: Boolean = true) : SurfaceCallback {
    private val radar = ConvoyRadarRenderer()
    private val map = CarMap(context, onFailed = ::useRadar).apply { setDark(dark) }
    private var container: SurfaceContainer? = null
    private var visibleArea: Rect? = null
    private var state: ConvoyState? = null
    private var radarOnly = !mapAllowed

    /** True while the 3D map (not the radar) is drawing. */
    val showsMap: Boolean get() = map.isRunning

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

    // The car's own pan and zoom gestures (car API level 2 and up).
    override fun onScroll(distanceX: Float, distanceY: Float) {
        map.pan(-distanceX, -distanceY)
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        // A double tap arrives as a scale of 2 at the tapped point; zoom levels are powers of two.
        if (scaleFactor > 0f) map.zoom(ln(scaleFactor.toDouble()) / ln(2.0), focusX.takeIf { it >= 0 }, focusY.takeIf { it >= 0 })
    }

    fun show(state: ConvoyState) {
        this.state = state
        if (map.isRunning) map.show(state) else radar.render(state)
    }

    fun guide(guide: TurnByTurn.Guidance) = map.guide(guide)

    /** Night or day, as the car asks (many cars switch with their headlights). The radar is always dark. */
    fun setDark(dark: Boolean) = map.setDark(dark)

    /** The zoom buttons: one zoom level in or out. */
    fun zoomIn() = map.zoom(1.0)

    fun zoomOut() = map.zoom(-1.0)

    /** Back to following the convoy straight away. */
    fun recenter() = map.recenter()

    /** Your own car with the road ahead, or the whole convoy; straight away, also after a pan. */
    fun follow(me: Boolean) {
        map.follow(me)
        map.recenter()
    }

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

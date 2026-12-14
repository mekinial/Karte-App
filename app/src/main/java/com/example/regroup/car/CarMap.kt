package com.example.regroup.car

import android.app.Presentation
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.util.Log
import android.view.Surface
import com.example.regroup.DARK_STYLE
import com.example.regroup.MapFrame
import com.example.regroup.MapHolder
import com.example.regroup.TurnByTurn
import com.example.regroup.core.ConvoyState
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView

private const val TAG = "CarMap"

/**
 * The convoy map, drawn into a car screen's [Surface]: the same MapLibre map as the phone
 * ([MapHolder], moved smoothly on every frame by MapMotion), in the night style.
 *
 * MapLibre draws into views, not into a Surface it is handed. So the Surface becomes a private
 * virtual display, and the map is shown on it in a [Presentation] (a window on that display):
 * whatever the window draws lands on the car screen. This is the usual way to put a view-based
 * map on Android Auto. Nothing here takes touch input; the car screen has its own buttons.
 *
 * Main thread only. [onFailed] runs if the map can't start or can't load its style, after the
 * Surface has been let go again, so the caller can draw something else on it.
 */
internal class CarMap(private val context: Context, private val onFailed: () -> Unit = {}) {
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var frame: MapFrame? = null
    private var holder: MapHolder? = null
    private var state: ConvoyState? = null
    private var guide = TurnByTurn.Guidance()
    private var area: Rect? = null
    private var width = 0
    private var height = 0

    val isRunning: Boolean get() = display != null

    /** Starts drawing onto [surface], [width] by [height] pixels at [dpi]. False if the map couldn't start. */
    fun start(surface: Surface, width: Int, height: Int, dpi: Int): Boolean {
        stop()
        this.width = width
        this.height = height
        return try {
            MapLibre.getInstance(context.applicationContext) // the car can start before the phone screen ever has
            val dm = context.getSystemService(DisplayManager::class.java)
            val virtual = dm.createVirtualDisplay("CarMap", width, height, dpi, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
            display = virtual
            val shown = Presentation(context, virtual.display)
            presentation = shown
            val mapHolder = MapHolder(dark = true, density = shown.context.resources.displayMetrics.density)
            holder = mapHolder
            val mapView = MapView(shown.context)
            mapView.onCreate(null)
            mapView.addOnDidFailLoadingMapListener { message -> fail("map style didn't load: $message") }
            mapView.getMapAsync { map ->
                map.uiSettings.setAllGesturesEnabled(false) // no touch reaches this window
                mapHolder.attach(map, DARK_STYLE)
            }
            val mapFrame = MapFrame(shown.context, mapView)
            frame = mapFrame
            shown.setContentView(mapFrame)
            shown.show()
            mapView.onStart()
            mapView.onResume()
            applyInsets()
            state?.let { mapHolder.show(it, guide) }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Car map couldn't start", e)
            stop()
            false
        }
    }

    /** The part of the screen not covered by the car's own bars and buttons; the convoy is kept inside it. */
    fun visibleArea(area: Rect) {
        this.area = Rect(area)
        applyInsets()
    }

    fun show(state: ConvoyState) {
        this.state = state
        holder?.show(state, guide)
    }

    fun guide(guide: TurnByTurn.Guidance) {
        this.guide = guide
        state?.let { holder?.show(it, guide) }
    }

    /** Stops drawing and lets the Surface go. Safe to call more than once. */
    fun stop() {
        holder?.stop()
        holder = null
        frame?.let { f ->
            runCatching {
                f.releaseSurface() // frees the map's render surface before the window goes (MapViewHost.kt)
                f.mapView.onPause()
                f.mapView.onStop()
                f.mapView.onDestroy()
            }.onFailure { Log.w(TAG, "Car map didn't stop cleanly", it) }
        }
        frame = null
        presentation?.let { runCatching { it.dismiss() } }
        presentation = null
        display?.release()
        display = null
    }

    private fun applyInsets() {
        val a = area ?: return
        if (width <= 0 || height <= 0) return
        holder?.insets(
            topPx = a.top.coerceAtLeast(0),
            bottomPx = (height - a.bottom).coerceAtLeast(0),
            leftPx = a.left.coerceAtLeast(0),
            rightPx = (width - a.right).coerceAtLeast(0),
        )
    }

    private fun fail(why: String) {
        if (!isRunning) return
        Log.w(TAG, "Car map failed, falling back: $why")
        stop()
        onFailed()
    }
}

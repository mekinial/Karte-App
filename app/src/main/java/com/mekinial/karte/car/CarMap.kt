package com.mekinial.karte.car

import android.app.Presentation
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.util.Log
import android.view.Surface
import com.mekinial.karte.DARK_STYLE
import com.mekinial.karte.LIGHT_STYLE
import com.mekinial.karte.MapFrame
import com.mekinial.karte.MapHolder
import com.mekinial.karte.SpeedSignView
import com.mekinial.karte.TurnByTurn
import com.mekinial.karte.core.ConvoyState
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView

private const val TAG = "CarMap"

/** Cars, names and markers on the car screen, relative to the phone: it is read from further away. */
private const val CAR_SIZE = 1.4f
/** The speed limit sign, which is large already. */
private const val CAR_SIGN_SIZE = 1.15f

/**
 * The convoy map, drawn into a car screen's [Surface]: the same MapLibre map as the phone
 * ([MapHolder], moved smoothly on every frame by MapMotion), in the night style unless the car
 * asks for day ([dark], which follows the car's own setting, as on CarPlay).
 *
 * MapLibre draws into views, not into a Surface it is handed. So the Surface becomes a private
 * virtual display, and the map is shown on it in a [Presentation] (a window on that display):
 * whatever the window draws lands on the car screen. This is the usual way to put a view-based
 * map on Android Auto. No touch reaches the window: the car sends pans and zooms, passed on here.
 *
 * Main thread only. [onFailed] runs if the map can't start or can't load its style, after the
 * Surface has been let go again, so the caller can draw something else on it.
 */
internal class CarMap(private val context: Context, private val onFailed: () -> Unit = {}) {
    var dark = true
        private set
    private var surface: Surface? = null
    private var dpi = 160
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var frame: MapFrame? = null
    private var holder: MapHolder? = null
    private var state: ConvoyState? = null
    private var guide = TurnByTurn.Guidance()
    private var area: Rect? = null
    private var followMe = true
    private var width = 0
    private var height = 0

    val isRunning: Boolean get() = display != null

    /** Starts drawing onto [surface], [width] by [height] pixels at [dpi]. False if the map couldn't start. */
    fun start(surface: Surface, width: Int, height: Int, dpi: Int): Boolean {
        stop()
        this.surface = surface
        this.width = width
        this.height = height
        this.dpi = dpi
        return try {
            MapLibre.getInstance(context.applicationContext) // the car can start before the phone screen ever has
            val dm = context.getSystemService(DisplayManager::class.java)
            val virtual = dm.createVirtualDisplay("CarMap", width, height, dpi, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
            display = virtual
            val shown = Presentation(context, virtual.display)
            presentation = shown
            val mapHolder = MapHolder(dark, shown.context.resources.displayMetrics.density, CAR_SIZE)
            holder = mapHolder
            mapHolder.followMe = followMe
            val mapView = MapView(shown.context)
            mapView.onCreate(null)
            mapView.addOnDidFailLoadingMapListener { message -> fail("map style didn't load: $message") }
            mapView.getMapAsync { map ->
                map.uiSettings.setAllGesturesEnabled(false) // no touch reaches this window
                mapHolder.attach(map, if (dark) DARK_STYLE else LIGHT_STYLE)
            }
            val mapFrame = MapFrame(shown.context, mapView)
            frame = mapFrame
            mapHolder.sign = SpeedSignView(shown.context, CAR_SIGN_SIZE, showsStop = true).also(mapFrame::addView)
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

    /** Night or day map. The style is set once per map, so a change builds the map again on the same Surface. */
    fun setDark(value: Boolean) {
        if (value == dark) return
        dark = value
        val s = surface ?: return
        if (isRunning && s.isValid) start(s, width, height, dpi)
    }

    fun pan(dx: Float, dy: Float) = holder?.pan(dx, dy)

    fun zoom(steps: Double, focusX: Float? = null, focusY: Float? = null) = holder?.zoom(steps, focusX, focusY)

    fun recenter() = holder?.recenter()

    /** Your own car with the road ahead, or the whole convoy. */
    fun follow(me: Boolean) {
        followMe = me
        holder?.followMe = me
    }

    /** Stops drawing and lets the Surface go. Safe to call more than once. */
    fun stop() {
        holder?.stop()
        holder = null
        frame?.let { f ->
            runCatching {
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

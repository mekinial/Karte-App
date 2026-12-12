package com.example.regroup

import android.os.SystemClock
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.regroup.core.ConvoyState
import com.example.regroup.core.LatLng
import com.example.regroup.core.Route
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The convoy on a tilted 3D road map: MapLibre (open source) drawing OpenFreeMap's vector tiles,
 * which are free and need no account or key. The "Liberty" style has 3D buildings built in.
 * The camera follows the middle of the convoy, turned to face the way it is driving; after you
 * pan or pinch it leaves you alone for 15 seconds.
 *
 * Before a public release: OpenFreeMap is free and asks for no key, but check its usage terms
 * for an app with many drivers (or host the tiles yourself), and keep the attribution visible.
 */
private const val LIGHT_STYLE = "https://tiles.openfreemap.org/styles/liberty"
private const val DARK_STYLE = "https://tiles.openfreemap.org/styles/dark"

private const val ROUTE_SOURCE = "regroup-route"
private const val CARS_SOURCE = "regroup-cars"
private const val NAV_SOURCE = "regroup-directions"

@Composable
/** [topPx], [bottomPx] and [leftPx] (the side panel in landscape): how much of the map is covered by panels, so the convoy and the map credits stay in view. */
fun RoadMap3D(
    state: ConvoyState,
    modifier: Modifier = Modifier,
    topPx: Int = 0,
    bottomPx: Int = 0,
    leftPx: Int = 0,
    guide: TurnByTurn.Guidance = TurnByTurn.Guidance(),
) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val holder = remember { MapHolder(dark) }
    val view = remember {
        MapView(context).apply {
            onCreate(null)
            getMapAsync { map -> holder.attach(map, if (dark) DARK_STYLE else LIGHT_STYLE) }
        }
    }

    // MapView needs the screen's lifecycle passed on to it.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            view.onPause()
            view.onStop()
            view.onDestroy()
        }
    }

    AndroidView(factory = { view }, modifier = modifier, update = {
        holder.insets(topPx, bottomPx, leftPx)
        holder.show(state, guide)
    })
}

private class MapHolder(private val dark: Boolean) {
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var pending: ConvoyState? = null
    private var guide = TurnByTurn.Guidance()
    private var navShown: List<LatLng>? = null
    private var routeShown: Route? = null
    private var userMovedAt = 0L
    private var firstCamera = true
    private var top = 0
    private var bottom = 0
    private var left = 0
    private var baseAttrLeft = -1 // the map's own left margins, before any side panel
    private var baseLogoLeft = 0

    fun insets(topPx: Int, bottomPx: Int, leftPx: Int = 0) {
        top = topPx
        bottom = bottomPx
        left = leftPx
        map?.uiSettings?.let { ui ->
            // OpenStreetMap's credit must stay readable: keep it just above the bottom panel.
            if (baseAttrLeft < 0) { baseAttrLeft = ui.attributionMarginLeft; baseLogoLeft = ui.logoMarginLeft }
            ui.setAttributionMargins(baseAttrLeft + leftPx, 0, 0, bottomPx + 8)
            ui.setLogoMargins(baseLogoLeft + leftPx, 0, 0, bottomPx + 8)
        }
    }

    fun attach(map: MapLibreMap, styleUrl: String) {
        this.map = map
        map.uiSettings.isCompassEnabled = false // the camera turns with the convoy by itself
        insets(top, bottom)
        map.uiSettings.isRotateGesturesEnabled = true
        map.uiSettings.isTiltGesturesEnabled = true
        map.addOnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) userMovedAt = SystemClock.elapsedRealtime()
        }
        map.setStyle(Style.Builder().fromUri(styleUrl)) { loaded ->
            style = loaded
            addLayers(loaded)
            pending?.let { show(it, guide) }
        }
    }

    private fun addLayers(style: Style) {
        // The dark style has flat buildings; raise them so night drives get the same 3D city.
        if (style.getLayer("building-3d") == null && style.getSource("openmaptiles") != null) {
            style.addLayer(
                FillExtrusionLayer("regroup-buildings-3d", "openmaptiles").withProperties(
                    PropertyFactory.fillExtrusionColor("#2A3038"),
                    PropertyFactory.fillExtrusionHeight(Expression.get("render_height")),
                    PropertyFactory.fillExtrusionBase(Expression.get("render_min_height")),
                    PropertyFactory.fillExtrusionOpacity(0.9f),
                ).apply { sourceLayer = "building"; minZoom = 14f },
            )
        }
        style.addSource(GeoJsonSource(ROUTE_SOURCE))
        style.addSource(GeoJsonSource(CARS_SOURCE))
        style.addSource(GeoJsonSource(NAV_SOURCE))
        // A dark casing under a bright line, so the route reads over busy streets and 3D buildings.
        style.addLayer(
            LineLayer("regroup-route-casing", ROUTE_SOURCE).withProperties(
                PropertyFactory.lineColor("#0B3D1E"),
                PropertyFactory.lineWidth(11f),
                PropertyFactory.lineOpacity(0.55f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        style.addLayer(
            LineLayer("regroup-route", ROUTE_SOURCE).withProperties(
                PropertyFactory.lineColor("#2BD46E"),
                PropertyFactory.lineWidth(6f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        // Your turn-by-turn directions, in blue (your colour), over the convoy route.
        style.addLayer(
            LineLayer("regroup-directions", NAV_SOURCE).withProperties(
                PropertyFactory.lineColor("#2F6FD6"),
                PropertyFactory.lineWidth(5f),
                PropertyFactory.lineOpacity(0.9f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        style.addLayer(
            CircleLayer("regroup-cars", CARS_SOURCE).withProperties(
                PropertyFactory.circleColor(Expression.get("color")),
                PropertyFactory.circleRadius(Expression.get("radius")),
                PropertyFactory.circleStrokeColor("#FFFFFF"),
                PropertyFactory.circleStrokeWidth(3f),
                PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
            ),
        )
        style.addLayer(
            SymbolLayer("regroup-car-names", CARS_SOURCE).withProperties(
                PropertyFactory.textField(Expression.get("name")),
                PropertyFactory.textFont(arrayOf("Noto Sans Bold")), // a font OpenFreeMap serves
                PropertyFactory.textSize(12f),
                PropertyFactory.textOffset(arrayOf(0f, 1.6f)),
                PropertyFactory.textColor(if (dark) "#F2F4F2" else "#111417"),
                PropertyFactory.textHaloColor(if (dark) "#111417" else "#FFFFFF"),
                PropertyFactory.textHaloWidth(1.6f),
                PropertyFactory.textAllowOverlap(false),
            ),
        )
    }

    fun show(state: ConvoyState, guide: TurnByTurn.Guidance) {
        this.guide = guide
        val map = map
        val style = style
        if (map == null || style == null) {
            pending = state
            return
        }
        if (routeShown !== state.route) {
            routeShown = state.route
            style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE)?.setGeoJson(
                LineString.fromLngLats(state.route.points.map { Point.fromLngLat(it.lng, it.lat) }),
            )
        }
        val cutOff = state.cutOffIds
        val cars = state.carsInOrder.map { car ->
            val p = state.route.pointAt(car.metersAlongRoute)
            val mine = car.id == state.myCarId
            val color = when {
                mine -> "#2F6FD6"
                car.id in state.signalLostIds -> "#9AA0A6"
                state.isGathering && car.id !in state.checkedInIds -> "#9AA0A6"
                car.id in cutOff -> "#D93A3A"
                else -> "#1E9E4F"
            }
            Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).apply {
                addStringProperty("color", color)
                addNumberProperty("radius", if (mine) 10 else 8)
                addStringProperty("name", if (mine) "You" else car.driver)
            }
        }
        // With directions on, show where you are even when you're only watching the convoy.
        val meDot = guide.me?.takeIf { guide.active && state.myCarId == null }?.let { me ->
            Feature.fromGeometry(Point.fromLngLat(me.lng, me.lat)).apply {
                addStringProperty("color", "#2F6FD6")
                addNumberProperty("radius", 10)
                addStringProperty("name", "You")
            }
        }
        style.getSourceAs<GeoJsonSource>(CARS_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(cars + listOfNotNull(meDot)))

        if (navShown !== guide.line) {
            navShown = guide.line
            style.getSourceAs<GeoJsonSource>(NAV_SOURCE)?.setGeoJson(
                FeatureCollection.fromFeatures(
                    if (guide.line.size >= 2) listOf(Feature.fromGeometry(LineString.fromLngLats(guide.line.map { Point.fromLngLat(it.lng, it.lat) })))
                    else emptyList(),
                ),
            )
        }

        // Follow the middle of the convoy, facing the way it drives, unless you just moved the map.
        if (SystemClock.elapsedRealtime() - userMovedAt < 15_000) return
        // While you have directions, follow your own car, facing the way you drive.
        val me = guide.me
        if (guide.active && me != null) {
            val camera = CameraPosition.Builder()
                .target(org.maplibre.android.geometry.LatLng(me.lat, me.lng))
                .zoom(17.0)
                .tilt(60.0)
                .bearing(guide.heading ?: map.cameraPosition.bearing)
                .padding(left.toDouble(), top.toDouble(), 0.0, bottom.toDouble())
                .build()
            map.easeCamera(CameraUpdateFactory.newCameraPosition(camera), 900)
            firstCamera = false
            return
        }
        val middle = state.carsInOrder.getOrNull(state.cars.size / 2) ?: return
        val at = state.route.pointAt(middle.metersAlongRoute)
        val ahead = state.route.pointAt(middle.metersAlongRoute + 120)
        val camera = CameraPosition.Builder()
            .target(org.maplibre.android.geometry.LatLng(at.lat, at.lng))
            .zoom(if (state.isGathering) 16.5 else 15.5)
            .tilt(if (state.isGathering) 45.0 else 60.0)
            .bearing(if (state.isGathering) map.cameraPosition.bearing else bearing(at, ahead))
            .padding(left.toDouble(), top.toDouble(), 0.0, bottom.toDouble())
            .build()
        if (firstCamera) {
            firstCamera = false
            map.moveCamera(CameraUpdateFactory.newCameraPosition(camera))
        } else {
            map.easeCamera(CameraUpdateFactory.newCameraPosition(camera), 900)
        }
    }
}

/** Compass direction from a to b, in degrees. */
private fun bearing(a: LatLng, b: LatLng): Double {
    if (a == b) return 0.0
    val lat1 = Math.toRadians(a.lat)
    val lat2 = Math.toRadians(b.lat)
    val dLng = Math.toRadians(b.lng - a.lng)
    val y = sin(dLng) * cos(lat2)
    val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
    return (Math.toDegrees(atan2(y, x)) + 360) % 360
}

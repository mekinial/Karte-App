package com.example.regroup

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.regroup.core.Meet
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.snapshotter.MapSnapshotter
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Pictures already drawn, so scrolling back up the list doesn't draw them again. */
private val previews = LruCache<String, Bitmap>(24)

/**
 * Whether MapLibre's still pictures come out right on this phone. Some graphics drivers (the
 * Android emulator's, at least) hand back an empty picture; after the first one, every preview
 * uses a small live map instead.
 */
private var snapshotsWork: Boolean? = null

/**
 * A map of a meet's route (the same quiet style as the convoy map), with markers for the meeting
 * point, stops and finish. Drawn once as a still picture in the background; a plain tinted box
 * shows until it's ready. Taps go through to whatever holds it (the meet card opens the meet).
 */
@Composable
fun RoutePreview(meet: Meet, height: Dp, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth().height(height)) {
        val w = with(density) { maxWidth.roundToPx() }
        val h = with(density) { height.roundToPx() }
        val key = "${meet.id}|${meet.path.size}|${meet.stops.size}|$dark|$w|$h"
        var picture by remember(key) { mutableStateOf(previews.get(key)) }
        var live by remember(key) { mutableStateOf(snapshotsWork == false) }
        DisposableEffect(key, live) {
            var snapshotter: MapSnapshotter? = null
            if (!live && picture == null && w > 0 && h > 0) {
                val pixelRatio = density.density
                val options = MapSnapshotter.Options((w / pixelRatio).toInt(), (h / pixelRatio).toInt())
                    .withPixelRatio(pixelRatio)
                    .withStyleBuilder(previewStyle(meet, dark, pixelRatio))
                    .withRegion(previewBounds(meet))
                    .withLogo(false)
                snapshotter = MapSnapshotter(context, options).also { s ->
                    s.start({ snap ->
                        if (looksEmpty(snap.bitmap)) {
                            snapshotsWork = false
                            live = true
                        } else {
                            snapshotsWork = true
                            previews.put(key, snap.bitmap)
                            picture = snap.bitmap
                        }
                    }, { /* no network: the tinted box stays */ })
                }
            }
            onDispose { snapshotter?.cancel() }
        }
        val shown = picture
        when {
            shown != null -> Image(shown.asImageBitmap(), contentDescription = "Map of the route", contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            live -> LiveRouteMap(meet, dark, Modifier.matchParentSize())
            else -> Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceVariant))
        }
    }
}

private fun previewStyle(meet: Meet, dark: Boolean, pixelRatio: Float): Style.Builder {
    val line = FeatureCollection.fromFeatures(
        listOf(Feature.fromGeometry(LineString.fromLngLats(meet.route.points.map { Point.fromLngLat(it.lng, it.lat) }))),
    )
    val style = Style.Builder().fromUri(if (dark) DARK_STYLE else LIGHT_STYLE)
        .withSource(GeoJsonSource("preview-route", line))
        .withSource(GeoJsonSource("preview-markers", markersGeoJson(meet.routeMarkers)))
        .withLayers(*routeLayers("preview-route", "preview-route", MapColors.ROUTE, MapColors.ROUTE_CASING, 4f).toTypedArray())
        .withLayer(markerLayer("preview-markers", "preview-markers", size = 0.75f))
    markerImages(pixelRatio).forEach { (name, bmp) -> style.withImage(name, bmp) }
    return style
}

/** The route with a margin round it, and a little more at the top for the markers' pins. */
private fun previewBounds(meet: Meet, padded: Boolean = true): LatLngBounds {
    val lats = meet.route.points.map { it.lat }
    val lngs = meet.route.points.map { it.lng }
    val padLat = (lats.max() - lats.min()).coerceAtLeast(0.002) * 0.18
    val padLng = (lngs.max() - lngs.min()).coerceAtLeast(0.002) * 0.12
    if (!padded) return LatLngBounds.from(lats.max(), lngs.max(), lats.min(), lngs.min())
    return LatLngBounds.from(lats.max() + padLat * 1.8, lngs.max() + padLng, lats.min() - padLat, lngs.min() - padLng)
}

/** True when a still picture came back see-through, apart from the credits drawn in its corner. */
private fun looksEmpty(bmp: Bitmap): Boolean {
    for (i in 1..4) for (j in 1..4) {
        if (bmp.getPixel(bmp.width * i / 6, bmp.height * j / 6) ushr 24 != 0) return false
    }
    return true
}

/** A frame that keeps every touch from the map inside it and doesn't use it, so taps reach the card. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class PassThroughFrame(context: Context) : FrameLayout(context) {
    override fun onInterceptTouchEvent(ev: MotionEvent) = true
    override fun onTouchEvent(event: MotionEvent) = false
}

/** The same picture drawn by a small live map that can't be moved. */
@Composable
private fun LiveRouteMap(meet: Meet, dark: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val mapView = remember {
        MapView(context).apply {
            onCreate(null)
            getMapAsync { map ->
                map.uiSettings.setAllGesturesEnabled(false)
                map.uiSettings.isCompassEnabled = false
                map.uiSettings.isLogoEnabled = false
                // The required map credit, in a quiet grey instead of the default bright blue.
                map.uiSettings.setAttributionTintColor(0xFF8A9096.toInt())
                // The map credit stays (OpenStreetMap asks for it), tucked in the corner, off the route.
                map.uiSettings.attributionGravity = android.view.Gravity.BOTTOM or android.view.Gravity.END
                map.uiSettings.setAttributionMargins(0, 0, (6 * resources.displayMetrics.density).toInt(), (6 * resources.displayMetrics.density).toInt())
                map.setStyle(previewStyle(meet, dark, density)) { style ->
                    // Only the route and its markers: place names would crowd a map this small.
                    style.layers.filter { it is SymbolLayer && !it.id.startsWith("preview-") }
                        .forEach { it.setProperties(PropertyFactory.visibility(Property.NONE)) }
                    val px = { dp: Int -> (dp * density).toInt() }
                    val fit = { map.moveCamera(CameraUpdateFactory.newLatLngBounds(previewBounds(meet, padded = false), px(28), px(48), px(28), px(14))) }
                    // Fit the route once the map knows its size (a list lays it out after it is made).
                    if (width > 0 && height > 0) fit()
                    addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) fit() }
                }
            }
        }
    }
    val frame = remember { PassThroughFrame(context).apply { addView(mapView) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        // Adding the observer replays the screen's current state (start, then resume).
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }
    AndroidView(factory = { frame }, modifier = modifier.fillMaxSize())
}

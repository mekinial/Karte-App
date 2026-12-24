package com.mekinial.karte

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mekinial.karte.core.Meet
import kotlinx.coroutines.awaitCancellation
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
import kotlin.math.cos

/**
 * Whether MapLibre's still pictures come out right on this phone. Some graphics drivers (the
 * Android emulator's, at least) hand back an empty picture; after the first one, every preview
 * uses a small live map instead.
 */
private var snapshotsWork: Boolean? = null

/** The margins round a route in its picture, in dp: room for a pin at the top and half of one at the sides. */
private const val PIN_DP = 42f
private const val SIDE_DP = 26f
private const val EDGE_DP = 10f

/**
 * A map of a meet's route (the same quiet style as the convoy map), with markers for the meeting
 * point, stops and finish. Drawn once as a still picture in the background and kept ([RoutePictures]); until it's
 * ready (or while there's no network) the route is sketched without the map. Taps go through to whatever holds it (the meet card opens the meet).
 */
@Composable
fun RoutePreview(meet: Meet, height: Dp, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth().height(height)) {
        val w = with(density) { maxWidth.roundToPx() }
        val h = with(density) { height.roundToPx() }
        val pictureKey = "${meet.id}|${meet.route.lengthMeters}|${meet.stops.size}|$dark|$w|$h"
        var picture by remember(pictureKey) { mutableStateOf(RoutePictures.ready(pictureKey)) }
        var live by remember(pictureKey) { mutableStateOf(snapshotsWork == false) }
        LaunchedEffect(pictureKey, live) {
            if (live || picture != null || w <= 0 || h <= 0) return@LaunchedEffect
            picture = RoutePictures.saved(context, meet.id, pictureKey)
            if (picture != null) return@LaunchedEffect
            val pixelRatio = density.density
            val options = MapSnapshotter.Options((w / pixelRatio).toInt(), (h / pixelRatio).toInt())
                .withPixelRatio(pixelRatio)
                .withStyleBuilder(previewStyle(context, meet, dark, pixelRatio))
                .withRegion(previewBounds(meet, w / pixelRatio, h / pixelRatio))
                .withLogo(false)
            val snapshotter = MapSnapshotter(context, options)
            snapshotter.start({ snap ->
                if (looksEmpty(snap.bitmap)) {
                    snapshotsWork = false
                    live = true
                } else {
                    snapshotsWork = true
                    RoutePictures.keep(context, meet.id, pictureKey, snap.bitmap)
                    picture = snap.bitmap
                }
            }, { /* no network: the sketch stays */ })
            try {
                awaitCancellation()
            } finally {
                snapshotter.cancel() // off the screen; does nothing once the picture is there
            }
        }
        val shown = picture
        when {
            shown != null -> Image(shown.asImageBitmap(), contentDescription = "Map of the route", contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            live -> key(dark) { LiveRouteMap(meet, dark, Modifier.matchParentSize()) } // a map keeps its style: day or night is a new one
            else -> RouteSketch(meet, Modifier.matchParentSize())
        }
    }
}

/** The shape of the route on a plain background, for while its map isn't there. */
@Composable
private fun RouteSketch(meet: Meet, modifier: Modifier) {
    val points = meet.route.points
    val line = MaterialTheme.colorScheme.primary
    Canvas(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        val minLat = points.minOf { it.lat }
        val maxLat = points.maxOf { it.lat }
        val minLng = points.minOf { it.lng }
        // A degree of longitude is shorter than one of latitude, except at the equator.
        val narrow = cos(Math.toRadians((minLat + maxLat) / 2))
        val w = (points.maxOf { it.lng } - minLng) * narrow
        val h = maxLat - minLat
        val pad = 24.dp.toPx()
        val scale = minOf((size.width - 2 * pad) / w.coerceAtLeast(1e-6), (size.height - 2 * pad) / h.coerceAtLeast(1e-6))
        val left = (size.width - w * scale) / 2
        val top = (size.height - h * scale) / 2
        val path = Path()
        points.forEachIndexed { i, p ->
            val x = (left + (p.lng - minLng) * narrow * scale).toFloat()
            val y = (top + (maxLat - p.lat) * scale).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun previewStyle(context: Context, meet: Meet, dark: Boolean, pixelRatio: Float): Style.Builder {
    val line = FeatureCollection.fromFeatures(
        listOf(Feature.fromGeometry(LineString.fromLngLats(meet.route.points.map { Point.fromLngLat(it.lng, it.lat) }))),
    )
    val style = mapStyle(context, dark)
        .withSource(GeoJsonSource("preview-route", line))
        .withSource(GeoJsonSource("preview-markers", markersGeoJson(meet.routeMarkers)))
        .withSource(GeoJsonSource("preview-bends", linesGeoJson(meet.route.bendLines)))
        .withLayers(*kerbLayers("preview-bends", "preview-bends", 4f).toTypedArray())
        .withLayers(*routeLayers("preview-route", "preview-route", MapColors.ROUTE, MapColors.ROUTE_CASING, 4f).toTypedArray())
        .withLayer(markerLayer("preview-markers", "preview-markers", size = 0.75f))
    markerImages(context, pixelRatio).forEach { (name, bmp) -> style.withImage(name, bmp) }
    return style
}

private fun routeBounds(meet: Meet): LatLngBounds {
    val points = meet.route.points
    return LatLngBounds.from(points.maxOf { it.lat }, points.maxOf { it.lng }, points.minOf { it.lat }, points.minOf { it.lng })
}

/**
 * The route with a margin round it, on a picture [width] by [height] dp: more at the top, where the
 * pins stand above their places.
 */
private fun previewBounds(meet: Meet, width: Float, height: Float): LatLngBounds {
    val lats = meet.route.points.map { it.lat }
    val lngs = meet.route.points.map { it.lng }
    // Degrees per dp once the route fills what the margins leave.
    val latPerDp = (lats.max() - lats.min()).coerceAtLeast(0.002) / (height - PIN_DP - EDGE_DP).coerceAtLeast(20f)
    val lngPerDp = (lngs.max() - lngs.min()).coerceAtLeast(0.002) / (width - 2 * SIDE_DP).coerceAtLeast(20f)
    return LatLngBounds.from(lats.max() + PIN_DP * latPerDp, lngs.max() + SIDE_DP * lngPerDp, lats.min() - EDGE_DP * latPerDp, lngs.min() - SIDE_DP * lngPerDp)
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
private class PassThroughFrame(context: Context, mapView: MapView) : MapFrame(context, mapView) {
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
                map.setStyle(previewStyle(context, meet, dark, density)) { style ->
                    // Only the route and its markers: place names would crowd a map this small.
                    style.layers.filter { it is SymbolLayer && !it.id.startsWith("preview-") }
                        .forEach { it.setProperties(PropertyFactory.visibility(Property.NONE)) }
                    val px = { dp: Int -> (dp * density).toInt() }
                    val fit = { map.moveCamera(CameraUpdateFactory.newLatLngBounds(routeBounds(meet), px(28), px(48), px(28), px(14))) }
                    // Fit the route once the map knows its size (a list lays it out after it is made).
                    if (width > 0 && height > 0) fit()
                    addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) fit() }
                }
            }
        }
    }
    val frame = remember { PassThroughFrame(context, mapView) }
    // The map follows the screen's lifecycle and is torn down cleanly when it leaves (MapViewHost.kt).
    MapViewHost(frame, modifier.fillMaxSize())
}

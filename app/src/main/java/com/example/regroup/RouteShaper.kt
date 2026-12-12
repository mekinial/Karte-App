package com.example.regroup

import android.annotation.SuppressLint
import android.graphics.PointF
import android.view.MotionEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.regroup.core.Gpx
import com.example.regroup.core.GpxRoute
import com.example.regroup.core.LatLng
import com.example.regroup.core.MeetDraft
import com.example.regroup.core.MeetStore
import com.example.regroup.core.Place
import com.example.regroup.core.RouteShaping
import com.example.regroup.core.routeMarkersFor
import kotlinx.coroutines.delay
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * Where the organiser shapes the route: the fastest way by default, bent through pass-through
 * points tapped on the map (tap one again to remove it), or a route loaded from a GPX file.
 */
@Composable
fun RouteShaper(
    start: Place?,
    stops: List<Place>,
    finish: Place?,
    via: List<LatLng>,
    onVia: (List<LatLng>) -> Unit,
    loaded: GpxRoute?,
    onLoaded: (GpxRoute?) -> Unit,
) {
    val context = LocalContext.current
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Off the main thread: a file in Drive or another cloud is downloaded as it is read.
        scope.launch {
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    // Read at most 5 MB (readNBytes needs Android 13).
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    while (out.size() <= RouteShaping.MAX_GPX_BYTES) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                    if (out.size() > RouteShaping.MAX_GPX_BYTES) null else out.toString(Charsets.UTF_8.name())
                }
            }.getOrNull() }
            val route = text?.let { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { Gpx.parse(it) } }
            if (route == null) {
                problem = if (text == null) RouteShaping.UNREADABLE_FILE else RouteShaping.NO_ROUTE_IN_FILE
            } else {
                problem = null
                onVia(emptyList())
                onLoaded(route)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Route", fontWeight = FontWeight.Bold)
        if (start == null || finish == null) {
            Text(
                RouteShaping.PICK_PLACES_FIRST,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        val draft = MeetDraft("", 0, start, finish, stops, 2, "", via, loaded)
        var line by remember { mutableStateOf<List<LatLng>?>(null) }
        var fetching by remember { mutableStateOf(false) }
        LaunchedEffect(start, stops, finish, via, loaded) {
            fetching = true
            delay(250) // taps in quick succession make one request
            line = MeetStore.routeFor(draft)
            fetching = false
        }
        val shown = RouteShaping.line(draft, line)

        ShapingMap(
            start = start,
            stops = stops,
            finish = finish,
            via = if (loaded == null) via else emptyList(),
            line = shown,
            fitKey = listOf(start, finish, loaded, line == null),
            onTap = { tapped ->
                if (loaded != null) return@ShapingMap
                if (RouteShaping.room(draft) <= 0) problem = RouteShaping.tooMany(draft)
                else { problem = null; onVia(via + tapped) }
            },
            onTapPoint = { i -> problem = null; onVia(via.filterIndexed { j, _ -> j != i }) },
            modifier = Modifier.fillMaxWidth().height(280.dp).clip(RoundedCornerShape(16.dp)),
        )

        Text(RouteShaping.summary(draft, line, fetching), style = MaterialTheme.typography.bodyMedium)
        listOfNotNull(RouteShaping.startWarning(draft), problem).forEach {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (loaded == null) {
                OutlinedButton(onClick = { onVia(via.dropLast(1)) }, enabled = via.isNotEmpty()) { Text("Undo point") }
                if (via.isNotEmpty()) TextButton(onClick = { onVia(emptyList()); problem = null }) { Text("Fastest way") }
                OutlinedButton(onClick = { pickFile.launch(arrayOf("*/*")) }) { Text("Load GPX file") }
            } else {
                OutlinedButton(onClick = { onLoaded(null) }) { Text("Remove loaded route") }
            }
        }
    }
}

private const val LINE_SOURCE = "shape-route"
private const val MARKERS_SOURCE = "shape-markers"
private const val VIA_SOURCE = "shape-via"

/** A map that can be moved and zoomed, showing the route; a tap reports where. */
@SuppressLint("ClickableViewAccessibility")
@Composable
private fun ShapingMap(
    start: Place,
    stops: List<Place>,
    finish: Place,
    via: List<LatLng>,
    line: List<LatLng>,
    fitKey: Any,
    onTap: (LatLng) -> Unit,
    onTapPoint: (Int) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val density = context.resources.displayMetrics.density
    val tap by rememberUpdatedState(onTap)
    val tapPoint by rememberUpdatedState(onTapPoint)
    val latestVia by rememberUpdatedState(via)
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var fitted by remember { mutableStateOf<Any?>(null) }

    val view = remember {
        MapView(context).apply {
            onCreate(null)
            // Inside a scrolling form: while a finger is on the map, the map gets the drag.
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
            getMapAsync { m ->
                m.uiSettings.isRotateGesturesEnabled = false
                m.uiSettings.isTiltGesturesEnabled = false
                m.uiSettings.isCompassEnabled = false
                m.uiSettings.isLogoEnabled = false
                m.uiSettings.setAttributionTintColor(0xFF8A9096.toInt()) // the map credit, in a quiet grey
                m.addOnMapClickListener { p ->
                    val here = m.projection.toScreenLocation(p)
                    val hit = latestVia.indexOfFirst { v ->
                        val s: PointF = m.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(v.lat, v.lng))
                        kotlin.math.hypot((s.x - here.x).toDouble(), (s.y - here.y).toDouble()) < 28 * density
                    }
                    if (hit >= 0) tapPoint(hit) else tap(LatLng(p.latitude, p.longitude))
                    true
                }
                m.setStyle(
                    Style.Builder().fromUri(if (dark) DARK_STYLE else LIGHT_STYLE)
                        .withSource(GeoJsonSource(LINE_SOURCE))
                        .withSource(GeoJsonSource(MARKERS_SOURCE))
                        .withSource(GeoJsonSource(VIA_SOURCE))
                        .withLayers(*routeLayers(LINE_SOURCE, LINE_SOURCE, MapColors.ROUTE, MapColors.ROUTE_CASING, 5f).toTypedArray())
                        .withLayer(
                            CircleLayer("shape-via", VIA_SOURCE).withProperties(
                                PropertyFactory.circleRadius(8f),
                                PropertyFactory.circleColor("#FFFFFF"),
                                PropertyFactory.circleStrokeColor(MapColors.ROUTE_CASING),
                                PropertyFactory.circleStrokeWidth(3f),
                            ),
                        )
                        .withLayer(markerLayer(MARKERS_SOURCE, MARKERS_SOURCE, size = 0.8f)),
                ) { s ->
                    addMarkerImages(s, density)
                    style = s
                }
                map = m
            }
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        // Adding the observer replays the screen's current state (start, then resume).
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
        val s = style ?: return@AndroidView
        val m = map ?: return@AndroidView
        s.getSourceAs<GeoJsonSource>(LINE_SOURCE)?.setGeoJson(
            Feature.fromGeometry(LineString.fromLngLats(line.map { Point.fromLngLat(it.lng, it.lat) })),
        )
        s.getSourceAs<GeoJsonSource>(MARKERS_SOURCE)?.setGeoJson(markersGeoJson(routeMarkersFor(start, stops, finish)))
        s.getSourceAs<GeoJsonSource>(VIA_SOURCE)?.setGeoJson(
            FeatureCollection.fromFeatures(via.map { Feature.fromGeometry(Point.fromLngLat(it.lng, it.lat)) }),
        )
        // Fit the whole route when the places change, not on every tap (that would jump about).
        if (fitted != fitKey && line.size >= 2) {
            val all = line + start.location + finish.location
            val bounds = LatLngBounds.from(all.maxOf { it.lat }, all.maxOf { it.lng }, all.minOf { it.lat }, all.minOf { it.lng })
            val pad = (36 * density).toInt()
            fitted = fitKey
            // Once the map has its size (fitting before that lands somewhere odd).
            view.post { m.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, pad, (56 * density).toInt(), pad, pad)) }
        }
    })
}

package com.example.regroup

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import android.view.animation.LinearInterpolator
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.regroup.core.Car
import com.example.regroup.core.CarLook
import com.example.regroup.core.ConvoyState
import com.example.regroup.core.LatLng
import com.example.regroup.core.MarkerKind
import com.example.regroup.core.RouteMarker
import com.example.regroup.core.bearingDegrees
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs

/**
 * The convoy on a tilted 3D road map: MapLibre (open source) drawing OpenFreeMap's vector tiles,
 * which are free and need no account or key, in Karte's own day and night styles (the app's
 * assets/map, built by tools/map-style/build-styles.mjs): white streets, yellow main roads, orange
 * motorways, green parks, blue water and 3D buildings, like a current navigation app. The camera follows the middle of the convoy, turned to face the way it
 * is driving; after you pan or pinch it leaves you alone for 15 seconds.
 *
 * What's drawn: the road every car has driven (faded), the stretch the convoy covers (green when
 * together, amber when spread out), the road ahead (bright, with arrows), a marker for the meeting
 * point, each stop and the finish, and a badge for each car that points the way it is driving and
 * glides between updates.
 *
 * Before a public release: OpenFreeMap is free and asks for no key, but check its usage terms
 * for an app with many drivers (or host the tiles yourself), and keep the attribution visible.
 */
internal const val LIGHT_STYLE = "asset://map/karte-day.json"
internal const val DARK_STYLE = "asset://map/karte-night.json"

private const val DRIVEN_SOURCE = "regroup-driven"
private const val AHEAD_SOURCE = "regroup-ahead"
private const val CONVOY_SOURCE = "regroup-convoy"
private const val MARKERS_SOURCE = "regroup-markers"
private const val CARS_SOURCE = "regroup-cars"
private const val NAV_SOURCE = "regroup-directions"
private const val BENDS_SOURCE = "regroup-bends"

internal object MapColors {
    const val ROUTE = "#2BD46E"
    const val ROUTE_CASING = "#0B3D1E"
    const val SPREAD = "#F2A93B"
    const val SPREAD_CASING = "#5A3A00"
    const val ME = "#2F6FD6"
    const val TOGETHER = "#1E9E4F"
    const val CUT_OFF = "#D93A3A"
    const val QUIET = "#9AA0A6"
    const val KERB = "#E0342B"
}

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
    // The map style is set once per map, so a switch to dark at sunset builds the map again.
    val dark = isSystemInDarkTheme()
    androidx.compose.runtime.key(dark) { RoadMapView(state, modifier, topPx, bottomPx, leftPx, guide, dark) }
}

@Composable
private fun RoadMapView(
    state: ConvoyState,
    modifier: Modifier,
    topPx: Int,
    bottomPx: Int,
    leftPx: Int,
    guide: TurnByTurn.Guidance,
    dark: Boolean,
) {
    val context = LocalContext.current
    val holder = remember { MapHolder(dark, context.resources.displayMetrics.density) }
    val frame = remember {
        val view = MapView(context).apply {
            onCreate(null)
            getMapAsync { map -> holder.attach(map, if (dark) DARK_STYLE else LIGHT_STYLE) }
        }
        MapFrame(context, view)
    }

    // The map follows the screen's lifecycle and is torn down cleanly when it leaves (MapViewHost.kt).
    MapViewHost(frame, modifier, onDispose = { holder.stop() }, update = {
        holder.insets(topPx, bottomPx, leftPx)
        holder.show(state, guide)
    })
}

/** Raises the style's buildings into 3D, in a colour that suits the style. */
internal fun addBuildings3D(style: Style, dark: Boolean) {
    if (style.getLayer("building-3d") != null || style.getSource("openmaptiles") == null) return
    style.addLayer(
        FillExtrusionLayer("regroup-buildings-3d", "openmaptiles").withProperties(
            PropertyFactory.fillExtrusionColor(if (dark) "#2A3038" else "#D9DCE0"),
            PropertyFactory.fillExtrusionHeight(Expression.get("render_height")),
            PropertyFactory.fillExtrusionBase(Expression.get("render_min_height")),
            PropertyFactory.fillExtrusionOpacity(if (dark) 0.9f else 0.8f),
        ).apply { sourceLayer = "building"; minZoom = 14f },
    )
}

/** A road line with a darker casing under it, so it reads over busy streets and 3D buildings. */
internal fun routeLayers(prefix: String, source: String, color: String, casing: String, width: Float): List<Layer> = listOf(
    LineLayer("$prefix-casing", source).withProperties(
        PropertyFactory.lineColor(casing),
        PropertyFactory.lineWidth(zoomWidth(width + 4f)),
        PropertyFactory.lineOpacity(0.85f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    ),
    LineLayer(prefix, source).withProperties(
        PropertyFactory.lineColor(color),
        PropertyFactory.lineWidth(zoomWidth(width)),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    ),
)

/**
 * Red-and-white kerbs on the corners, as on a race track: a white line with red dashes over it, a
 * little wider than the route [routeWidth] drawn on top, so the stripes show along both its edges.
 */
internal fun kerbLayers(prefix: String, source: String, routeWidth: Float): List<Layer> = listOf(
    LineLayer("$prefix-white", source).withProperties(
        PropertyFactory.lineColor("#FFFFFF"),
        PropertyFactory.lineWidth(zoomWidth(routeWidth + 12f)),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    ),
    LineLayer("$prefix-red", source).withProperties(
        PropertyFactory.lineColor(MapColors.KERB),
        PropertyFactory.lineWidth(zoomWidth(routeWidth + 12f)),
        PropertyFactory.lineDasharray(arrayOf(0.5f, 0.5f)),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    ),
)

/** Several separate lines (the corners), as one source. */
internal fun linesGeoJson(lines: List<List<LatLng>>): FeatureCollection = FeatureCollection.fromFeatures(
    lines.filter { it.size >= 2 }.map { pts -> Feature.fromGeometry(LineString.fromLngLats(pts.map { Point.fromLngLat(it.lng, it.lat) })) },
)

/**
 * How big the cars are drawn: smaller zoomed out, where they'd cover the road, and a little under
 * full size close up, so the road and the cars around them stay visible.
 */
internal fun carScale(): Expression = Expression.interpolate(
    Expression.linear(), Expression.zoom(),
    Expression.stop(11, 0.55f),
    Expression.stop(15, 0.72f),
    Expression.stop(18, 0.85f),
)

/** A line [width] at street level (zoom 15), thinner zoomed out and bolder close up, as navigation apps draw the route. */
internal fun zoomWidth(width: Float): Expression = Expression.interpolate(
    Expression.exponential(1.5f), Expression.zoom(),
    Expression.stop(10, width * 0.45f),
    Expression.stop(15, width),
    Expression.stop(18, width * 1.9f),
)

/** Icons for the meeting point, stops and finish: an emoji on a white disc with a soft shadow. */
internal fun markerImages(density: Float): Map<String, Bitmap> =
    MarkerKind.entries.associate { "marker-${it.name}" to markerBitmap(markerEmoji(it), density) }

internal fun addMarkerImages(style: Style, density: Float) {
    markerImages(density).forEach { (name, bmp) -> style.addImage(name, bmp) }
}

internal fun markerEmoji(kind: MarkerKind) = when (kind) {
    MarkerKind.MEETING_POINT -> "📍"
    MarkerKind.FUEL -> "⛽"
    MarkerKind.STOP -> "☕"
    MarkerKind.FINISH -> "🏁"
    MarkerKind.POLICE -> "🚓"
    MarkerKind.HAZARD -> "⚠️"
    MarkerKind.ACCIDENT -> "💥"
    MarkerKind.ROADWORKS -> "🚧"
    MarkerKind.SPEED_CAMERA -> "📷"
}

internal fun markersGeoJson(markers: List<RouteMarker>): FeatureCollection = FeatureCollection.fromFeatures(
    markers.map { m ->
        Feature.fromGeometry(Point.fromLngLat(m.location.lng, m.location.lat)).apply {
            addStringProperty("icon", "marker-${m.kind.name}")
            addStringProperty("name", m.name)
        }
    },
)

internal fun markerLayer(id: String, source: String, size: Float = 1f): SymbolLayer =
    SymbolLayer(id, source).withProperties(
        PropertyFactory.iconImage(Expression.get("icon")),
        PropertyFactory.iconSize(size),
        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
        PropertyFactory.iconAllowOverlap(true),
        PropertyFactory.iconIgnorePlacement(true),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
    )

private fun markerBitmap(emoji: String, density: Float): Bitmap {
    val size = (40 * density).toInt()
    val tail = (7 * density)
    val bmp = Bitmap.createBitmap(size, (size + tail).toInt(), Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val r = size / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = 0x33000000
    c.drawCircle(r, r + density, r - density, paint) // shadow
    paint.color = 0xFFFFFFFF.toInt()
    // A small point at the bottom, so the marker sits on its spot.
    c.drawPath(Path().apply { moveTo(r - 7 * density, size - 9 * density); lineTo(r, size + tail - density); lineTo(r + 7 * density, size - 9 * density); close() }, paint)
    c.drawCircle(r, r, r - 2 * density, paint)
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 20 * density; textAlign = Paint.Align.CENTER }
    c.drawText(emoji, r, r - (text.ascent() + text.descent()) / 2, text)
    return bmp
}

/** White chevrons along the road ahead, showing which way the convoy goes. */
private fun arrowBitmap(density: Float): Bitmap {
    val s = (14 * density).toInt()
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 2.6f * density
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    // Points right: along the line, as symbols placed on a line face.
    Canvas(bmp).drawPath(Path().apply { moveTo(s * 0.3f, s * 0.2f); lineTo(s * 0.7f, s * 0.5f); lineTo(s * 0.3f, s * 0.8f) }, p)
    return bmp
}

/** The pointer under each car's badge, tinted per car (an SDF icon), turned the way the car drives. */
private fun pointerBitmap(density: Float): Bitmap {
    val s = (60 * density).toInt()
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }
    val mid = s / 2f
    // A wide arrowhead that reaches well past the badge, so the direction reads even on a tilted map.
    c.drawPath(Path().apply { moveTo(mid, 0f); lineTo(mid - 13 * density, 22 * density); lineTo(mid + 13 * density, 22 * density); close() }, p)
    c.drawCircle(mid, mid, 11 * density, p) // smaller than the badge, so only the arrowhead shows
    return bmp
}

/**
 * Your own car: a navigation arrow (blue, ringed in white, with a soft shadow) inside a pale halo,
 * pointing up; the map turns it the way you drive and lays it flat on the road.
 */
private fun puckBitmap(density: Float): Bitmap {
    val s = (56 * density).toInt()
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val mid = s / 2f
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = 0x332F6FD6
    c.drawCircle(mid, mid, 27 * density, p) // halo
    fun arrow(grow: Float, dy: Float) = Path().apply {
        moveTo(mid, mid - (15 + grow) * density + dy)
        lineTo(mid + (12 + grow) * density, mid + (13 + grow) * density + dy)
        lineTo(mid, mid + (7 + grow * 0.4f) * density + dy)
        lineTo(mid - (12 + grow) * density, mid + (13 + grow) * density + dy)
        close()
    }
    p.color = 0x40000000
    c.drawPath(arrow(3f, 1.5f * density), p) // shadow
    p.color = 0xFFFFFFFF.toInt()
    c.drawPath(arrow(3f, 0f), p) // white ring
    p.color = android.graphics.Color.parseColor(MapColors.ME)
    c.drawPath(arrow(0f, 0f), p)
    return bmp
}

/** A round badge with the driver's initial, ringed in white. */
private fun badgeBitmap(color: Int, initial: String, big: Boolean, density: Float): Bitmap {
    val r = (if (big) 15f else 13f) * density
    val s = (r * 2 + 4 * density).toInt()
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val mid = s / 2f
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = 0x30000000
    c.drawCircle(mid, mid + density, r, p) // soft shadow, so the badge lifts off the map
    p.color = 0xFFFFFFFF.toInt()
    c.drawCircle(mid, mid, r - 0.5f * density, p)
    p.color = color
    c.drawCircle(mid, mid, r - 2.5f * density, p)
    p.color = 0xFFFFFFFF.toInt()
    p.textSize = (if (big) 15f else 13f) * density
    p.typeface = Typeface.DEFAULT_BOLD
    p.textAlign = Paint.Align.CENTER
    c.drawText(initial, mid, mid - (p.ascent() + p.descent()) / 2, p)
    return bmp
}

private fun line(points: List<LatLng>): FeatureCollection = FeatureCollection.fromFeatures(
    if (points.size >= 2) listOf(Feature.fromGeometry(LineString.fromLngLats(points.map { Point.fromLngLat(it.lng, it.lat) }))) else emptyList(),
)

private class MapHolder(private val dark: Boolean, private val density: Float) {
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var pending: ConvoyState? = null
    private var guide = TurnByTurn.Guidance()
    private var navShown: List<LatLng>? = null
    private var markersShown: List<RouteMarker>? = null
    private var userMovedAt = 0L
    private var firstCamera = true
    private var top = 0
    private var bottom = 0
    private var left = 0
    private var baseAttrLeft = -1 // the map's own left margins, before any side panel
    private var baseLogoLeft = 0
    private val badges = HashSet<String>()

    // Gliding: where each car is drawn now, and the animation moving it to its latest place.
    private val drawnAt = HashMap<String, Double>()
    private var glide: ValueAnimator? = null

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

    fun stop() {
        glide?.cancel()
    }

    fun attach(map: MapLibreMap, styleUrl: String) {
        this.map = map
        map.uiSettings.isCompassEnabled = false // the camera turns with the convoy by itself
        map.uiSettings.setAttributionTintColor(0xFF8A9096.toInt()) // the map credit, in a quiet grey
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
        addBuildings3D(style, dark)
        listOf(DRIVEN_SOURCE, BENDS_SOURCE, AHEAD_SOURCE, CONVOY_SOURCE, MARKERS_SOURCE, CARS_SOURCE, NAV_SOURCE).forEach { style.addSource(GeoJsonSource(it)) }
        style.addImage("route-arrow", arrowBitmap(density))
        style.addImage("car-pointer", pointerBitmap(density), true)
        style.addImage("me-puck", puckBitmap(density))
        addMarkerImages(style, density)

        // Road already driven by every car: thin and faded, so the eye goes to what's ahead.
        style.addLayer(
            LineLayer("regroup-driven", DRIVEN_SOURCE).withProperties(
                PropertyFactory.lineColor(if (dark) "#5F6368" else "#A7ADB2"),
                PropertyFactory.lineWidth(5f),
                PropertyFactory.lineOpacity(0.8f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        // Kerbs on the corners still ahead, under the route, so a twisty stretch shows from afar.
        kerbLayers("regroup-bends", BENDS_SOURCE, 6f).forEach(style::addLayer)
        routeLayers("regroup-ahead", AHEAD_SOURCE, MapColors.ROUTE, MapColors.ROUTE_CASING, 6f).forEach(style::addLayer)
        style.addLayer(
            SymbolLayer("regroup-ahead-arrows", AHEAD_SOURCE).withProperties(
                PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE),
                PropertyFactory.symbolSpacing(90f),
                PropertyFactory.iconImage("route-arrow"),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
            ),
        )
        // The stretch of road the convoy covers, from the last car to the front: a wider line whose
        // colour says at a glance whether the group is together (green) or spread out (amber).
        routeLayers("regroup-convoy", CONVOY_SOURCE, MapColors.ROUTE, MapColors.ROUTE_CASING, 9f).forEach(style::addLayer)
        // Your turn-by-turn directions, in blue (your colour), over the convoy route.
        style.addLayer(
            LineLayer("regroup-directions", NAV_SOURCE).withProperties(
                PropertyFactory.lineColor(MapColors.ME),
                PropertyFactory.lineWidth(5f),
                PropertyFactory.lineOpacity(0.9f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        style.addLayer(markerLayer("regroup-markers", MARKERS_SOURCE))
        // Each car: a pointer turned the way it drives (lying flat on the road), with a badge on top.
        // Each car is drawn one of three ways ("kind"): its own car shape (most cars), a badge with an
        // initial and a pointer (a car whose look isn't known), or the navigation arrow (you, watching
        // with directions but not in the convoy).
        fun kind(k: String) = Expression.eq(Expression.get("kind"), Expression.literal(k))
        style.addLayer(
            SymbolLayer("regroup-car-pointers", CARS_SOURCE).withFilter(kind("badge")).withProperties(
                PropertyFactory.iconImage("car-pointer"),
                PropertyFactory.iconColor(Expression.get("color")),
                PropertyFactory.iconRotate(Expression.get("heading")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconOpacity(0.9f),
                PropertyFactory.iconSize(carScale()),
            ),
        )
        // Cars in their own shape and colour, turned the way they drive. They face the screen rather
        // than lying flat, so on the tilted 3D map they stay full size instead of squashing to a sliver.
        style.addLayer(
            SymbolLayer("regroup-car-shapes", CARS_SOURCE).withFilter(kind("shape")).withProperties(
                PropertyFactory.iconImage(Expression.get("shape")),
                PropertyFactory.iconSize(carScale()),
                PropertyFactory.iconRotate(Expression.get("heading")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.symbolSortKey(Expression.get("rank")),
            ),
        )
        // You, watching with directions: a navigation arrow lying on the road, turned the way you drive.
        style.addLayer(
            SymbolLayer("regroup-me-puck", CARS_SOURCE).withFilter(kind("puck")).withProperties(
                PropertyFactory.iconImage("me-puck"),
                PropertyFactory.iconRotate(Expression.get("heading")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
        // Badges are always drawn (every car must show), but they now take up room, so the name labels
        // under them give way instead of printing over another car's badge or label. A label that can't
        // fit under its badge tries above or beside it, and drops out last for your car, then lead / last.
        style.addLayer(
            SymbolLayer("regroup-car-badges", CARS_SOURCE).withProperties(
                PropertyFactory.iconImage(Expression.get("badge")),
                PropertyFactory.iconSize(carScale()),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(false),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.symbolSortKey(Expression.get("rank")),
                PropertyFactory.textField(Expression.get("name")),
                PropertyFactory.textFont(arrayOf("Noto Sans Bold")), // a font OpenFreeMap serves
                PropertyFactory.textSize(12f),
                PropertyFactory.textVariableAnchor(arrayOf(Property.TEXT_ANCHOR_TOP, Property.TEXT_ANCHOR_BOTTOM, Property.TEXT_ANCHOR_LEFT, Property.TEXT_ANCHOR_RIGHT)),
                PropertyFactory.textRadialOffset(1.5f),
                PropertyFactory.textAllowOverlap(false),
                PropertyFactory.textIgnorePlacement(false),
                PropertyFactory.textColor(if (dark) "#F2F4F2" else "#111417"),
                PropertyFactory.textHaloColor(if (dark) "#111417" else "#FFFFFF"),
                PropertyFactory.textHaloWidth(1.6f),
                PropertyFactory.textOptional(true),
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
        style.getSourceAs<GeoJsonSource>(DRIVEN_SOURCE)?.setGeoJson(line(state.drivenLine))
        style.getSourceAs<GeoJsonSource>(AHEAD_SOURCE)?.setGeoJson(line(state.aheadLine))
        style.getSourceAs<GeoJsonSource>(CONVOY_SOURCE)?.setGeoJson(line(state.convoyLine))
        style.getSourceAs<GeoJsonSource>(BENDS_SOURCE)?.setGeoJson(linesGeoJson(state.bendLines))
        val together = state.isTogether
        style.getLayer("regroup-convoy")?.setProperties(PropertyFactory.lineColor(if (together) MapColors.ROUTE else MapColors.SPREAD))
        style.getLayer("regroup-convoy-casing")?.setProperties(PropertyFactory.lineColor(if (together) MapColors.ROUTE_CASING else MapColors.SPREAD_CASING))
        val markers = state.mapMarkers
        if (markersShown != markers) {
            markersShown = markers
            style.getSourceAs<GeoJsonSource>(MARKERS_SOURCE)?.setGeoJson(markersGeoJson(markers))
        }
        glideCars(state, style)

        if (navShown !== guide.line) {
            navShown = guide.line
            style.getSourceAs<GeoJsonSource>(NAV_SOURCE)?.setGeoJson(line(guide.line))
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
        if (state.cars.isEmpty()) return
        // Halfway between the front and back car, zoomed out to fit both, so a car cut off stays in view.
        val centre = state.viewCenterMeters
        val span = state.viewSpanMeters
        val at = state.route.pointAt(centre)
        val ahead = state.route.pointAt(centre + 120)
        val zoomOut = kotlin.math.ln(maxOf(1.0, span / 450.0)) / kotlin.math.ln(2.0)
        val camera = CameraPosition.Builder()
            .target(org.maplibre.android.geometry.LatLng(at.lat, at.lng))
            .zoom(if (state.isGathering) 16.5 else (15.5 - zoomOut).coerceAtLeast(11.0))
            .tilt(if (state.isGathering) 45.0 else if (span > 900) 40.0 else 60.0)
            .bearing(if (state.isGathering) map.cameraPosition.bearing else bearingDegrees(at, ahead))
            .padding(left.toDouble(), top.toDouble(), 0.0, bottom.toDouble())
            .build()
        if (firstCamera) {
            firstCamera = false
            map.moveCamera(CameraUpdateFactory.newCameraPosition(camera))
        } else {
            map.easeCamera(CameraUpdateFactory.newCameraPosition(camera), 900)
        }
    }

    /**
     * Slides each car from where it is drawn to its new place over about a second, along the road,
     * instead of jumping. A car that moved a long way (a fresh GPS fix after a tunnel) jumps.
     */
    private var glidingTo: ConvoyState? = null

    private fun glideCars(state: ConvoyState, style: Style) {
        // The screen redraws often with the same state; only a new state starts a new glide.
        if (glidingTo === state) return
        glidingTo = state
        glide?.cancel()
        val from = state.cars.associate { car ->
            val was = drawnAt[car.id]
            car.id to if (was == null || abs(was - car.metersAlongRoute) > 1_500) car.metersAlongRoute else was
        }
        drawnAt.keys.retainAll(state.cars.map { it.id }.toSet())
        val hidden = state.mapHiddenIds
        val labels = state.mapLabels
        fun draw(t: Float) {
            val features = state.cars.map { car ->
                val m = from.getValue(car.id) + (car.metersAlongRoute - from.getValue(car.id)) * t
                drawnAt[car.id] = m
                if (car.id in hidden) null else carFeature(state, car, m, style, labels[car.id].orEmpty())
            }.filterNotNull()
            // With directions on, show where you are even when you're only watching the convoy.
            val meDot = guide.me?.takeIf { guide.active && state.myCarId == null }?.let { me ->
                Feature.fromGeometry(Point.fromLngLat(me.lng, me.lat)).apply {
                    addStringProperty("color", MapColors.ME)
                    addNumberProperty("heading", guide.heading ?: 0.0)
                    addStringProperty("badge", "") // the arrow (regroup-me-puck) stands for you
                    addStringProperty("kind", "puck")
                    addStringProperty("name", "You")
                    addNumberProperty("rank", 0)
                }
            }
            style.getSourceAs<GeoJsonSource>(CARS_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features + listOfNotNull(meDot)))
        }
        if (state.cars.all { abs(from.getValue(it.id) - it.metersAlongRoute) < 0.5 }) {
            draw(1f)
            return
        }
        draw(0f)
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 950
            interpolator = LinearInterpolator()
            addUpdateListener { draw(it.animatedValue as Float) }
            start()
        }
    }

    private fun carFeature(state: ConvoyState, car: Car, meters: Double, style: Style, label: String): Feature {
        val p = state.route.pointAt(meters)
        val mine = car.id == state.myCarId
        val color = when {
            mine -> MapColors.ME
            car.id in state.signalLostIds -> MapColors.QUIET
            state.isGathering && car.id !in state.checkedInIds -> MapColors.QUIET
            car.id in state.cutOffIds -> MapColors.CUT_OFF
            else -> MapColors.TOGETHER
        }
        return Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).apply {
            addStringProperty("color", color)
            addNumberProperty("heading", state.route.headingAt(meters))
            val look = state.looks[car.id]
            if (look != null) {
                // Its own shape and colour, on a ring in its status colour; the label still shows.
                addStringProperty("kind", "shape")
                addStringProperty("shape", shape(style, look, color.takeUnless { it == MapColors.TOGETHER }))
                addStringProperty("badge", "")
            } else {
                addStringProperty("kind", "badge")
                addStringProperty("badge", badge(style, color, car.initial, big = mine))
            }
            addStringProperty("name", label)
            // Which label keeps its place when they crowd: yours first, then lead / last, then the rest.
            addNumberProperty("rank", if (mine) 0 else if (label.isNotBlank()) 1 else 2)
        }
    }

    /** The image name for a car shape on its status ring, drawing it the first time it's needed. */
    private fun shape(style: Style, look: CarLook, ring: String?): String {
        val name = "car-${look.encode()}-${ring.orEmpty()}"
        if (badges.add(name)) style.addImage(name, CarIcons.mapIcon(look, ring?.let { android.graphics.Color.parseColor(it) }, density))
        return name
    }

    /** The image name for a badge, drawing it the first time it's needed. */
    private fun badge(style: Style, color: String, initial: String, big: Boolean): String {
        val name = "badge-$color-$initial-$big"
        if (badges.add(name)) style.addImage(name, badgeBitmap(android.graphics.Color.parseColor(color), initial, big, density))
        return name
    }
}

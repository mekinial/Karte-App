package com.mekinial.karte

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Choreographer
import android.util.DisplayMetrics
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.mekinial.karte.core.Car
import com.mekinial.karte.core.CarLook
import com.mekinial.karte.core.ConvoyState
import com.mekinial.karte.core.DrivingMap
import com.mekinial.karte.core.LatLng
import com.mekinial.karte.core.MapMotion
import com.mekinial.karte.core.MarkerKind
import com.mekinial.karte.core.RouteMarker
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
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.roundToInt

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
 * moves smoothly between updates (MapMotion, redrawn on every screen refresh).
 *
 * Before a public release: OpenFreeMap is free and asks for no key, but check its usage terms
 * for an app with many drivers (or host the tiles yourself), and keep the attribution visible.
 */
internal fun mapStyle(context: Context, dark: Boolean): Style.Builder {
    val name = if (dark) "karte-night" else "karte-day"
    // While a map is saved for offline, every map uses the tiles it was saved with.
    return Style.Builder().fromUri(OfflineMaps.pinnedStyle(context, name) ?: "asset://map/$name.json")
}

/** The map moves at most this often: 60 to 75 times a second on a 120 to 144 Hz screen, every refresh on 60 and 90 Hz ones. */
private const val MIN_FRAME_NANOS = 10_500_000L

private const val DRIVEN_SOURCE = "karte-driven"
private const val AHEAD_SOURCE = "karte-ahead"
private const val CONVOY_SOURCE = "karte-convoy"
private const val MARKERS_SOURCE = "karte-markers"
private const val CARS_SOURCE = "karte-cars"
private const val NAV_SOURCE = "karte-directions"
private const val BENDS_SOURCE = "karte-bends"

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
            getMapAsync { map -> holder.attach(map, mapStyle(context, dark)) }
        }
        MapFrame(context, view).also { SpeedSignView(context).let { sign -> it.addView(sign); holder.sign = sign } }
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
        FillExtrusionLayer("karte-buildings-3d", "openmaptiles").withProperties(
            PropertyFactory.fillExtrusionColor(if (dark) "#2A3038" else "#D9DCE0"),
            PropertyFactory.fillExtrusionHeight(Expression.get("render_height")),
            PropertyFactory.fillExtrusionBase(Expression.get("render_min_height")),
            PropertyFactory.fillExtrusionOpacity(if (dark) 0.9f else 0.8f),
        ).apply { sourceLayer = "building"; minZoom = 14f },
    )
}

/**
 * A few famous landmarks' names, faint, for while the convoy drives (the shop and building names are
 * hidden then). Starts hidden; the convoy map shows it on the road.
 */
internal fun addLandmarks(style: Style, dark: Boolean) {
    if (style.getSource("openmaptiles") == null) return
    style.addLayer(
        SymbolLayer(DrivingMap.LANDMARKS_LAYER, "openmaptiles").withProperties(
            PropertyFactory.textField(Expression.coalesce(Expression.get("name_en"), Expression.get("name"))),
            PropertyFactory.textFont(arrayOf("Noto Sans Italic")),
            PropertyFactory.textSize(12f),
            PropertyFactory.textMaxWidth(9f),
            PropertyFactory.textColor(DrivingMap.landmarkTextColor(dark)),
            PropertyFactory.textHaloColor(DrivingMap.landmarkHaloColor(dark)),
            PropertyFactory.textHaloWidth(1.5f),
            PropertyFactory.textOpacity(DrivingMap.LANDMARK_TEXT_OPACITY.toFloat()),
            PropertyFactory.visibility(Property.NONE),
        ).apply {
            sourceLayer = "poi"
            minZoom = 13f
            setFilter(
                Expression.all(
                    Expression.any(*DrivingMap.landmarkClasses.map { Expression.eq(Expression.get("class"), it) }.toTypedArray()),
                    Expression.lte(Expression.toNumber(Expression.get("rank")), DrivingMap.LANDMARK_MAX_RANK),
                ),
            )
        },
    )
}

/**
 * A road line with a darker casing under it, so it reads over busy streets and 3D buildings. With a
 * [glow] strength, a soft blurred halo of the same colour spreads under it (the convoy map's route).
 */
internal fun routeLayers(prefix: String, source: String, color: String, casing: String, width: Float, glow: Float? = null): List<Layer> = listOfNotNull(
    glow?.let {
        LineLayer("$prefix-glow", source).withProperties(
            PropertyFactory.lineColor(color),
            PropertyFactory.lineWidth(zoomWidth(width + DrivingMap.GLOW_EXTRA_WIDTH.toFloat())),
            PropertyFactory.lineBlur(zoomWidth(DrivingMap.GLOW_BLUR.toFloat())),
            PropertyFactory.lineOpacity(it),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
    },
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
 * full size close up, so the road and the cars around them stay visible. [size] scales it all (the car screen draws them bigger).
 */
internal fun carScale(size: Float = 1f): Expression = Expression.interpolate(
    Expression.linear(), Expression.zoom(),
    Expression.stop(11, 0.55f * size),
    Expression.stop(15, 0.72f * size),
    Expression.stop(18, 0.85f * size),
)

/** A line [width] at street level (zoom 15), thinner zoomed out and bolder close up, as navigation apps draw the route. */
internal fun zoomWidth(width: Float): Expression = Expression.interpolate(
    Expression.exponential(1.5f), Expression.zoom(),
    Expression.stop(10, width * 0.45f),
    Expression.stop(15, width),
    Expression.stop(18, width * 1.9f),
)

/**
 * Notes on the picture how sharp it was drawn. The map sizes icons by this note, and without it takes
 * the phone screen's own sharpness, which on a car screen (usually less sharp) made the cars and markers far too small.
 */
internal fun Bitmap.drawnAt(density: Float): Bitmap = apply { this.density = (density * DisplayMetrics.DENSITY_DEFAULT).roundToInt() }

/** Icons for the meeting point, stops and finish: an emoji on a white disc with a soft shadow. */
internal fun markerImages(density: Float): Map<String, Bitmap> =
    MarkerKind.entries.associate { "marker-${it.name}" to markerBitmap(markerEmoji(it), density).drawnAt(density) }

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
    MarkerKind.ROAD_FUEL -> "⛽"
    MarkerKind.ROAD_REST -> "☕"
}

internal fun markersGeoJson(markers: List<RouteMarker>): FeatureCollection = FeatureCollection.fromFeatures(
    markers.map { m ->
        Feature.fromGeometry(Point.fromLngLat(m.location.lng, m.location.lat)).apply {
            addStringProperty("icon", "marker-${m.kind.name}")
            addStringProperty("name", m.name)
            addNumberProperty("size", if (m.isSmall) SMALL_MARKER else 1f)
        }
    },
)

/** A petrol station or rest stop on the way, next to the convoy's own stops. */
private const val SMALL_MARKER = 0.7f

internal fun markerLayer(id: String, source: String, size: Float = 1f): SymbolLayer =
    SymbolLayer(id, source).withProperties(
        PropertyFactory.iconImage(Expression.get("icon")),
        PropertyFactory.iconSize(Expression.product(Expression.literal(size), Expression.get("size"))),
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

/**
 * The convoy map's contents and camera, shared by the phone map and the car screen (car/CarMap.kt).
 * [carSize] scales the cars, their names and the markers: the car screen is read from further away.
 */
internal class MapHolder(private val dark: Boolean, private val density: Float, private val carSize: Float = 1f) {
    /** Cars and markers are drawn with enough detail for the size they're shown at, so enlarging them doesn't blur them. */
    private val detail = density * carSize
    /** The speed limit in the map's corner, kept clear of what covers the map. */
    var sign: SpeedSignView? = null
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var pending: ConvoyState? = null
    private var guide = TurnByTurn.Guidance()
    private var navShown: List<LatLng>? = null
    private var markersShown: List<RouteMarker>? = null
    private var labelsHidden: Boolean? = null
    private var userMovedAt = 0L
    private var top = 0
    private var bottom = 0
    private var left = 0
    private var right = 0
    private var baseAttrLeft = -1 // the map's own left margins, before any side panel
    private var baseLogoLeft = 0
    private val badges = HashSet<String>()

    /**
     * The car screen's choice: true follows your own car with the road ahead, false the whole convoy.
     * Null, on the phone: the whole convoy, and your car while directions are on.
     */
    var followMe: Boolean? = null
        set(value) {
            field = value
            motion.followMe = value == true
        }

    // Smooth motion: the cars and camera are redrawn on every screen refresh (see tick).
    private val motion = MapMotion()
    private var state: ConvoyState? = null
    private var bendsShown: List<List<LatLng>>? = null
    private var togetherShown: Boolean? = null
    private var lastFrame = 0L
    private var drawnCamera: MapMotion.Camera? = null
    private var running = false
    // Zoom buttons (the car screen): levels closer (or, below 0, further) than the camera would choose, eased in.
    private var zoomOffset = 0.0
    private var shownZoomOffset = 0.0
    private var lastTick = 0L
    private val frames = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            Choreographer.getInstance().postFrameCallback(this)
            // On a 120 Hz screen every other refresh: 60 moves a second look just as smooth on a map, for half
            // the work and heat. Touches and the rest of the screen keep the full rate.
            if (frameTimeNanos - lastFrame < MIN_FRAME_NANOS) return
            lastFrame = frameTimeNanos
            tick()
        }
    }

    fun insets(topPx: Int, bottomPx: Int, leftPx: Int = 0, rightPx: Int = 0) {
        if (topPx != top || bottomPx != bottom || leftPx != left || rightPx != right) drawnCamera = null // the same view, in another part of the screen
        top = topPx
        bottom = bottomPx
        left = leftPx
        right = rightPx
        sign?.place(leftPx, bottomPx)
        map?.uiSettings?.let { ui ->
            // OpenStreetMap's credit must stay readable: keep it just above the bottom panel.
            if (baseAttrLeft < 0) { baseAttrLeft = ui.attributionMarginLeft; baseLogoLeft = ui.logoMarginLeft }
            ui.setAttributionMargins(baseAttrLeft + leftPx, 0, 0, bottomPx + 8)
            ui.setLogoMargins(baseLogoLeft + leftPx, 0, 0, bottomPx + 8)
        }
    }

    /** Moves the map by [dx], [dy] pixels (the car screen's pan); the camera leaves it there for a while, as after a touch. */
    fun pan(dx: Float, dy: Float) {
        val map = map ?: return
        userMovedAt = SystemClock.elapsedRealtime()
        map.scrollBy(dx, dy)
    }

    /**
     * Zooms in (or out, for a negative [steps]) while still following the convoy: the camera keeps
     * choosing where to look, this many levels closer. If the map was just panned, it zooms where it
     * is, around [focusX], [focusY] if given.
     */
    fun zoom(steps: Double, focusX: Float? = null, focusY: Float? = null) {
        val map = map ?: return
        zoomOffset = (zoomOffset + steps).coerceIn(-3.0, 3.0)
        if (SystemClock.elapsedRealtime() - userMovedAt < 15_000) {
            val update = if (focusX != null && focusY != null) CameraUpdateFactory.zoomBy(steps, android.graphics.Point(focusX.toInt(), focusY.toInt())) else CameraUpdateFactory.zoomBy(steps)
            map.moveCamera(update)
        }
    }

    /** Back to following the convoy now, at the camera's own zoom, rather than after the usual wait. */
    fun recenter() {
        userMovedAt = 0L
        zoomOffset = 0.0
    }

    fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frames)
    }

    fun attach(map: MapLibreMap, look: Style.Builder) {
        this.map = map
        map.uiSettings.isCompassEnabled = false // the camera turns with the convoy by itself
        map.uiSettings.setAttributionTintColor(0xFF8A9096.toInt()) // the map credit, in a quiet grey
        insets(top, bottom, left, right)
        map.uiSettings.isRotateGesturesEnabled = true
        map.uiSettings.isTiltGesturesEnabled = true
        map.addOnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) userMovedAt = SystemClock.elapsedRealtime()
        }
        map.setStyle(look) { loaded ->
            style = loaded
            labelsHidden = null
            togetherShown = null
            bendsShown = null
            markersShown = null
            navShown = null
            motion.redrawAll()
            // No fade-in when labels are placed: the cars and their names are redrawn every frame, and a
            // name fading in from nothing each time could stay invisible (seen on the car screen).
            loaded.transition = TransitionOptions(300, 0, false)
            addLayers(loaded)
            pending?.let { show(it, guide) }
        }
        if (!running) {
            running = true
            Choreographer.getInstance().postFrameCallback(frames)
        }
    }

    private fun addLayers(style: Style) {
        addBuildings3D(style, dark)
        addLandmarks(style, dark)
        listOf(DRIVEN_SOURCE, BENDS_SOURCE, AHEAD_SOURCE, CONVOY_SOURCE, MARKERS_SOURCE, CARS_SOURCE, NAV_SOURCE).forEach { style.addSource(GeoJsonSource(it)) }
        style.addImage("route-arrow", arrowBitmap(density).drawnAt(density))
        style.addImage("car-pointer", pointerBitmap(detail).drawnAt(detail), true)
        style.addImage("me-puck", puckBitmap(detail).drawnAt(detail))
        addMarkerImages(style, detail)

        // Road already driven by every car: thin and faded, so the eye goes to what's ahead.
        style.addLayer(
            LineLayer("karte-driven", DRIVEN_SOURCE).withProperties(
                PropertyFactory.lineColor(if (dark) "#5F6368" else "#A7ADB2"),
                PropertyFactory.lineWidth(5f),
                PropertyFactory.lineOpacity(0.8f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        // Kerbs on the corners still ahead, under the route, so a twisty stretch shows from afar.
        kerbLayers("karte-bends", BENDS_SOURCE, 6f).forEach(style::addLayer)
        val glow = DrivingMap.glowOpacity(dark).toFloat()
        routeLayers("karte-ahead", AHEAD_SOURCE, MapColors.ROUTE, MapColors.ROUTE_CASING, 6f, glow).forEach(style::addLayer)
        style.addLayer(
            SymbolLayer("karte-ahead-arrows", AHEAD_SOURCE).withProperties(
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
        routeLayers("karte-convoy", CONVOY_SOURCE, MapColors.ROUTE, MapColors.ROUTE_CASING, 9f, glow).forEach(style::addLayer)
        // Your turn-by-turn directions, in blue (your colour), over the convoy route.
        style.addLayer(
            LineLayer("karte-directions", NAV_SOURCE).withProperties(
                PropertyFactory.lineColor(MapColors.ME),
                PropertyFactory.lineWidth(5f),
                PropertyFactory.lineOpacity(0.9f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        style.addLayer(markerLayer("karte-markers", MARKERS_SOURCE, size = carSize))
        // Each car: a pointer turned the way it drives (lying flat on the road), with a badge on top.
        // Each car is drawn one of three ways ("kind"): its own car shape (most cars), a badge with an
        // initial and a pointer (a car whose look isn't known), or the navigation arrow (you, watching
        // with directions but not in the convoy).
        fun kind(k: String) = Expression.eq(Expression.get("kind"), Expression.literal(k))
        // A car without signal is drawn faded where it was last seen; its label stays readable.
        val fade = Expression.coalesce(Expression.get("fade"), Expression.literal(1.0))
        style.addLayer(
            SymbolLayer("karte-car-pointers", CARS_SOURCE).withFilter(kind("badge")).withProperties(
                PropertyFactory.iconImage("car-pointer"),
                PropertyFactory.iconColor(Expression.get("color")),
                PropertyFactory.iconRotate(Expression.get("heading")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconOpacity(Expression.product(Expression.literal(0.9), fade)),
                PropertyFactory.iconSize(carScale(carSize)),
            ),
        )
        // Cars in their own shape and colour, turned the way they drive. They face the screen rather
        // than lying flat, so on the tilted 3D map they stay full size instead of squashing to a sliver.
        style.addLayer(
            SymbolLayer("karte-car-shapes", CARS_SOURCE).withFilter(kind("shape")).withProperties(
                PropertyFactory.iconImage(Expression.get("shape")),
                PropertyFactory.iconOpacity(fade),
                PropertyFactory.iconSize(carScale(carSize)),
                PropertyFactory.iconRotate(Expression.get("heading")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.symbolSortKey(Expression.get("top")),
            ),
        )
        // You, watching with directions: a navigation arrow lying on the road, turned the way you drive.
        style.addLayer(
            SymbolLayer("karte-me-puck", CARS_SOURCE).withFilter(kind("puck")).withProperties(
                PropertyFactory.iconImage("me-puck"),
                PropertyFactory.iconSize(carSize),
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
            SymbolLayer("karte-car-badges", CARS_SOURCE).withProperties(
                PropertyFactory.iconImage(Expression.get("badge")),
                PropertyFactory.iconOpacity(fade),
                PropertyFactory.iconSize(carScale(carSize)),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(false),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.symbolSortKey(Expression.get("rank")),
                PropertyFactory.textField(Expression.get("name")),
                PropertyFactory.textFont(arrayOf("Noto Sans Bold")), // a font OpenFreeMap serves
                PropertyFactory.textSize(12f * carSize),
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
        sign?.show(state.speedSign, state.roadStopsLine)
        val map = map
        val style = style
        if (map == null || style == null) {
            pending = state
            return
        }
        this.state = state
        // The driven, convoy and ahead lines end at the cars, so they are drawn with them (tick).
        motion.update(state, SystemClock.uptimeMillis())
        // Only what changed: every hand-over makes the map work, and a state comes in every second or so.
        val bends = state.bendLines
        if (bendsShown != bends) {
            bendsShown = bends
            style.getSourceAs<GeoJsonSource>(BENDS_SOURCE)?.setGeoJson(linesGeoJson(bends))
        }
        val together = state.isTogether
        if (togetherShown != together) {
            togetherShown = together
            val line = PropertyFactory.lineColor(if (together) MapColors.ROUTE else MapColors.SPREAD)
            style.getLayer("karte-convoy")?.setProperties(line)
            style.getLayer("karte-convoy-glow")?.setProperties(line)
            style.getLayer("karte-convoy-casing")?.setProperties(PropertyFactory.lineColor(if (together) MapColors.ROUTE_CASING else MapColors.SPREAD_CASING))
        }
        // On the road, shop, building and water names go, so road names, the route and the cars stand out.
        val calm = DrivingMap.hidesLabels(state.phase)
        if (labelsHidden != calm) {
            labelsHidden = calm
            val shown = PropertyFactory.visibility(if (calm) Property.NONE else Property.VISIBLE)
            DrivingMap.quietLabelLayers.forEach { style.getLayer(it)?.setProperties(shown) }
            // The buildings lie flat and fade, as on Waze; back in 3D at the meeting point and the finish.
            DrivingMap.buildings3dLayers.forEach {
                style.getLayer(it)?.setProperties(PropertyFactory.visibility(if (calm) Property.NONE else Property.VISIBLE))
            }
            style.getLayer(DrivingMap.LANDMARKS_LAYER)?.setProperties(PropertyFactory.visibility(if (calm) Property.VISIBLE else Property.NONE))
            style.getLayer(DrivingMap.FLAT_BUILDINGS_LAYER)?.setProperties(
                PropertyFactory.fillOpacity(if (calm) DrivingMap.FLAT_BUILDINGS_OPACITY_DRIVING.toFloat() else 1f),
            )
        }
        val markers = state.mapMarkers
        if (markersShown != markers) {
            markersShown = markers
            style.getSourceAs<GeoJsonSource>(MARKERS_SOURCE)?.setGeoJson(markersGeoJson(markers))
        }
        if (navShown !== guide.line) {
            navShown = guide.line
            style.getSourceAs<GeoJsonSource>(NAV_SOURCE)?.setGeoJson(line(guide.line))
        }
        motion.redrawCars() // on the next frame, with the new state's colours and labels, and where you are now
    }

    /**
     * Every screen refresh: the cars where [MapMotion] says they are now, the lines that end at
     * them, and the camera following them. Skipped when nothing on the map would change.
     */
    private fun tick() {
        val state = state ?: return
        val map = map ?: return
        val style = style ?: return
        val now = SystemClock.uptimeMillis()
        // Ease the zoom buttons' change in over about a quarter of a second.
        val step = if (lastTick == 0L) 1.0 else ((now - lastTick) / 250.0).coerceIn(0.0, 1.0)
        lastTick = now
        shownZoomOffset += (zoomOffset - shownZoomOffset) * step
        if (kotlin.math.abs(zoomOffset - shownZoomOffset) < 0.001) shownZoomOffset = zoomOffset
        val me = guide.me
        val following = guide.active && me != null && followMe != false
        motion.viewHeight = ((map.height - top - bottom) / density).toDouble()
        val frame = motion.frame(state, now, withCamera = !following)
        if (frame.drawDriven) style.getSourceAs<GeoJsonSource>(DRIVEN_SOURCE)?.setGeoJson(line(frame.drivenLine))
        if (frame.drawAhead) style.getSourceAs<GeoJsonSource>(AHEAD_SOURCE)?.setGeoJson(line(frame.aheadLine))
        if (frame.drawConvoy) style.getSourceAs<GeoJsonSource>(CONVOY_SOURCE)?.setGeoJson(line(frame.convoyLine))
        if (frame.drawCars) drawCars(state, frame.meters, style)

        // Follow the middle of the convoy, facing the way it drives, unless you just moved the map;
        // then glide back from wherever you left it.
        if (SystemClock.elapsedRealtime() - userMovedAt < 15_000) {
            shownZoomOffset = zoomOffset // a zoom while panned is applied to the map straight away
            val here = map.cameraPosition
            val at = here.target
            if (at != null) motion.resetCamera(MapMotion.Camera(LatLng(at.latitude, at.longitude), here.zoom - shownZoomOffset, here.tilt, here.bearing), now)
            drawnCamera = null
            return
        }
        val chosen = if (following && me != null) {
            // While you have directions, follow your own car, facing the way you drive.
            motion.follow(MapMotion.Camera(me, 17.0, 60.0, guide.heading ?: map.cameraPosition.bearing), now)
        } else {
            frame.camera
        }
        val camera = chosen?.let { it.copy(zoom = it.zoom + shownZoomOffset) }
        if (camera == null || !MapMotion.isVisibleMove(drawnCamera, camera)) return
        drawnCamera = camera
        val position = CameraPosition.Builder()
            .target(org.maplibre.android.geometry.LatLng(camera.center.lat, camera.center.lng))
            .zoom(camera.zoom)
            .tilt(camera.pitch)
            .bearing(camera.heading ?: map.cameraPosition.bearing)
            .padding(left.toDouble(), top.toDouble(), right.toDouble(), bottom.toDouble())
            .build()
        map.moveCamera(CameraUpdateFactory.newCameraPosition(position))
    }

    private fun drawCars(state: ConvoyState, meters: Map<String, Double>, style: Style) {
        val hidden = state.mapHiddenIds
        val labels = state.mapLabels
        val features = state.cars.filter { it.id !in hidden }.map { car ->
            carFeature(state, car, meters[car.id] ?: car.metersAlongRoute, style, labels[car.id].orEmpty())
        }
        // With directions on, show where you are even when you're only watching the convoy.
        val meDot = guide.me?.takeIf { guide.active && state.myCarId == null }?.let { me ->
            Feature.fromGeometry(Point.fromLngLat(me.lng, me.lat)).apply {
                addStringProperty("color", MapColors.ME)
                addNumberProperty("heading", guide.heading ?: 0.0)
                addStringProperty("badge", "") // the arrow (karte-me-puck) stands for you
                addStringProperty("kind", "puck")
                addStringProperty("name", "You")
                addNumberProperty("rank", 0)
            }
        }
        style.getSourceAs<GeoJsonSource>(CARS_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features + listOfNotNull(meDot)))
    }

    private fun carFeature(state: ConvoyState, car: Car, meters: Double, style: Style, label: String): Feature {
        // Off the route (a detour): where the car really is, not its nearest point on the route.
        val p = car.offRoute ?: state.route.pointAt(meters)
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
            addNumberProperty("fade", if (state.isFaded(car.id)) DrivingMap.LOST_CAR_OPACITY else 1.0)
            // Which label keeps its place when they crowd: yours first, then lead / last, then the rest.
            addNumberProperty("rank", if (mine) 0 else if (label.isNotBlank()) 1 else 2)
            // Which car is drawn over the others when they're close together: yours, then one cut off.
            addNumberProperty("top", if (mine) 2 else if (color == MapColors.CUT_OFF) 1 else 0)
        }
    }

    /** The image name for a car shape on its status ring, drawing it the first time it's needed. */
    private fun shape(style: Style, look: CarLook, ring: String?): String {
        val name = "car-${look.encode()}-${ring.orEmpty()}"
        val ringStyle = when (ring) {
            MapColors.CUT_OFF -> CarIcons.RingStyle.THICK
            MapColors.QUIET -> CarIcons.RingStyle.DASHED
            else -> CarIcons.RingStyle.PLAIN
        }
        if (badges.add(name)) style.addImage(name, CarIcons.mapIcon(look, ring?.let { android.graphics.Color.parseColor(it) }, detail, ringStyle).drawnAt(detail))
        return name
    }

    /** The image name for a badge, drawing it the first time it's needed. */
    private fun badge(style: Style, color: String, initial: String, big: Boolean): String {
        val name = "badge-$color-$initial-$big"
        if (badges.add(name)) style.addImage(name, badgeBitmap(android.graphics.Color.parseColor(color), initial, big, detail).drawnAt(detail))
        return name
    }
}

package com.mekinial.karte

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.Meet
import com.mekinial.karte.core.OfflineRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.offline.OfflineGeometryRegionDefinition
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.Point
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The maps drivers saved for meets with little signal (see OfflineRoute for what's saved and why).
 * MapLibre keeps them beside its usual cache and uses them by itself, on the phone and on Android Auto:
 * nothing else in the app needs to know. Everything here runs on the main thread, as MapLibre asks.
 */
internal object OfflineMaps {
    sealed interface State {
        data class Saving(val done: Long, val needed: Long) : State
        /** [route] is the route it was saved for: an organiser may have changed it since. */
        data class Saved(val bytes: Long, val route: String) : State
        data object Failed : State
    }

    /** By meet id; nothing for a meet whose map was never saved. */
    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    val states: StateFlow<Map<String, State>> = _states

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val regions = HashMap<String, OfflineRegion>()
    private var loaded = false

    /**
     * Finds what was saved earlier, carries on with a download the app was closed during, and deletes the
     * maps of drives long over. By date, never because a meet isn't in the list: opened with no signal the
     * list may be short, and that's exactly when the map is needed.
     */
    fun load(context: Context, then: () -> Unit = {}) {
        if (loaded) return then()
        manager(context).listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                if (loaded) return then()
                loaded = true
                offlineRegions.orEmpty().forEach { region ->
                    val about = about(region)
                    val meet = about?.optString(MEET).orEmpty()
                    if (meet.isEmpty() || meet in regions || OfflineRoute.isOver(about!!.optLong(STARTS), System.currentTimeMillis())) return@forEach region.delete(Deleted)
                    regions[meet] = region
                    follow(meet, region)
                }
                if (regions.isEmpty()) OfflineRoute.unpin()
                then()
            }

            override fun onError(error: String) = then()
        })
    }

    /** Only ever from the driver's own tap: OpenFreeMap's terms. */
    fun save(context: Context, meet: Meet) {
        if (_states.value[meet.id] is State.Saving) return
        set(meet.id, State.Saving(0, 0))
        val app = context.applicationContext
        load(app) {
            scope.launch {
                regions.remove(meet.id)?.delete(Deleted)
                launch { ConvoySession.keepRoad(meet.route) } // the speed limits, cameras and stops too
                // While another map is saved, this one uses the same tiles' version, so both stay findable.
                val ready = (regions.isNotEmpty() && OfflineRoute.isPinned) || fetch(OfflineRoute.TILE_LIST_URL)?.let(OfflineRoute::pin) == true
                val style = if (!ready) null else withContext(Dispatchers.IO) {
                    runCatching { app.assets.open("map/karte-day.json").use { it.readBytes() }.decodeToString() }.getOrNull()?.let(OfflineRoute::pinned)
                }
                if (style == null) return@launch set(meet.id, State.Failed)
                if (_states.value[meet.id] !is State.Saving) return@launch // "Stop" meanwhile
                val now = System.currentTimeMillis()
                val m = manager(app)
                val url = OfflineRoute.styleUrl()
                m.putResourceWithUrl(url, style.toByteArray(), now / 1000, (now + OfflineRoute.KEEP_STYLE_MS) / 1000, "", false)
                val zoom = withContext(Dispatchers.Default) { OfflineRoute.maxZoom(meet.route.points) }
                val lines = withContext(Dispatchers.Default) {
                    MultiLineString.fromLngLats(OfflineRoute.lines(meet.route.points).map { l -> l.map { Point.fromLngLat(it.lng, it.lat) } })
                }
                val area = OfflineGeometryRegionDefinition(url, lines, 0.0, zoom.toDouble(), app.resources.displayMetrics.density, false)
                val about = JSONObject().put(MEET, meet.id).put(ROUTE, OfflineRoute.routeId(meet.route.points)).put(STARTS, meet.startsAtEpochMs).toString().toByteArray()
                m.createOfflineRegion(area, about, object : OfflineManager.CreateOfflineRegionCallback {
                    override fun onCreate(offlineRegion: OfflineRegion) {
                        if (_states.value[meet.id] !is State.Saving) return offlineRegion.delete(Deleted)
                        regions[meet.id] = offlineRegion
                        follow(meet.id, offlineRegion)
                    }

                    override fun onError(error: String) = set(meet.id, State.Failed)
                })
            }
        }
    }

    fun remove(meetId: String) {
        regions.remove(meetId)?.delete(Deleted)
        _states.update { it - meetId }
        if (regions.isEmpty()) OfflineRoute.unpin() // back to the newest map
    }

    /**
     * The address of Karte's style [name] with the tiles a map was saved with; null while none is saved.
     * A file, because MapLibre's still pictures crash on a style handed over as text (13.8).
     */
    fun pinnedStyle(context: Context, name: String): String? {
        if (!OfflineRoute.isPinned) return null
        val file = File(context.cacheDir, "$name-${OfflineRoute.styleUrl().substringAfterLast('=')}.json")
        // Once each time the app runs: an update of Karte may have changed its style.
        if (file.path !in written || !file.exists()) {
            val made = runCatching {
                val style = OfflineRoute.pinned(context.assets.open("map/$name.json").use { it.readBytes() }.decodeToString()) ?: return null
                file.writeText(style)
            }
            if (made.isFailure) return null
            written.add(file.path)
        }
        return "file://${file.path}"
    }

    private val written = HashSet<String>()

    private fun follow(meetId: String, region: OfflineRegion) {
        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                if (regions[meetId] !== region) return
                // The size limit is OpenFreeMap's. The coarser levels come first, so what's missing is detail.
                val full = status.completedResourceSize >= OfflineRoute.MAX_BYTES
                if (status.isComplete || full) {
                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    set(meetId, State.Saved(status.completedResourceSize, about(region)?.optString(ROUTE).orEmpty()))
                } else {
                    set(meetId, State.Saving(status.completedResourceCount, if (status.isRequiredResourceCountPrecise) status.requiredResourceCount else 0))
                }
            }

            // Mostly "no connection": MapLibre tries again by itself when it's back.
            override fun onError(error: OfflineRegionError) = Unit

            override fun mapboxTileCountLimitExceeded(limit: Long) = Unit
        })
        region.setDownloadState(OfflineRegion.STATE_ACTIVE)
    }

    private fun set(meetId: String, state: State) = _states.update { it + (meetId to state) }

    private fun about(region: OfflineRegion) = runCatching { JSONObject(String(region.metadata)) }.getOrNull()

    private fun manager(context: Context): OfflineManager {
        MapLibre.getInstance(context.applicationContext)
        return OfflineManager.getInstance(context.applicationContext)
    }

    private suspend fun fetch(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "Karte (convoy app)")
            }
            try {
                if (connection.responseCode == 200) connection.inputStream.use { it.readBytes() }.decodeToString() else null
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    private object Deleted : OfflineRegion.OfflineRegionDeleteCallback {
        override fun onDelete() = Unit
        override fun onError(error: String) = Unit
    }

    private const val MEET = "meet"
    private const val ROUTE = "route"
    private const val STARTS = "starts"
}

/** "Save map for offline" on a meet's page, under its route. */
@Composable
internal fun OfflineMapRow(meet: Meet) {
    val context = LocalContext.current
    val states by OfflineMaps.states.collectAsStateWithLifecycle()
    val state = states[meet.id]
    val routeId = remember(meet.route.points) { OfflineRoute.routeId(meet.route.points) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    when {
        state is OfflineMaps.State.Saving -> Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(OfflineRoute.savingText(state.done, state.needed), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(
                    progress = { if (state.needed > 0) (state.done.toFloat() / state.needed).coerceIn(0f, 1f) else 0f },
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                    drawStopIndicator = {},
                )
            }
            TextButton(onClick = { OfflineMaps.remove(meet.id) }) { Text("Stop") }
        }
        // A copy kept on the phone has a rougher line for the same route, so only the real one can tell it has changed.
        state is OfflineMaps.State.Saved && (meet.savedCopy || state.route == routeId) -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("✓ " + OfflineRoute.savedText(state.bytes), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { OfflineMaps.remove(meet.id) }) { Text("Remove") }
        }
        !meet.savedCopy -> Column {
            TextButton(onClick = { OfflineMaps.save(context, meet) }, contentPadding = PaddingValues(0.dp)) {
                Text(if (state is OfflineMaps.State.Saved) OfflineRoute.SAVE_AGAIN_LABEL else OfflineRoute.SAVE_LABEL)
            }
            Text(
                if (state is OfflineMaps.State.Failed) OfflineRoute.FAILED_TEXT else OfflineRoute.SAVE_HINT,
                style = MaterialTheme.typography.bodySmall,
                color = if (state is OfflineMaps.State.Failed) MaterialTheme.colorScheme.error else quiet,
            )
        }
    }
}

package com.example.regroup

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.regroup.core.ConvoySimulator
import com.example.regroup.core.ConvoyState
import com.example.regroup.core.RegroupStatus
import com.example.regroup.core.formatDistance
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // osmdroid asks every app to identify itself to the OpenStreetMap tile servers.
        Configuration.getInstance().userAgentValue = packageName
        ConvoySimulator.start()
        setContent {
            MaterialTheme {
                ConvoyScreen()
            }
        }
    }
}

@Composable
fun ConvoyScreen() {
    val state by ConvoySimulator.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val destination = state.route.points.last()

    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusBanner(state)
            ConvoyMap(state, Modifier.weight(1f).fillMaxWidth())

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { NavigationHandoff.openWaze(context, destination) }) { Text("Open in Waze") }
                Button(onClick = { NavigationHandoff.openGoogleMaps(context, destination) }) { Text("Open in Google Maps") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { ConvoySimulator.requestRegroup() }) { Text("Regroup") }
                OutlinedButton(onClick = { ConvoySimulator.sendQuickCall("You", "Need fuel") }) { Text("Need fuel") }
                OutlinedButton(onClick = { ConvoySimulator.sendQuickCall("You", "Need a stop") }) { Text("Need a stop") }
            }

            state.cars.sortedByDescending { it.metersAlongRoute }.forEach { car ->
                Text("${car.driver}: ${car.speedKmh.toInt()} km/h")
            }
            state.messages.take(3).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun StatusBanner(state: ConvoyState) {
    val (title, detail, color) = when (val s = state.status) {
        RegroupStatus.Together -> Triple("Convoy together", "${state.cars.size} cars, no big gaps", Color(0xFF2E7D32))
        is RegroupStatus.Spread -> Triple(
            "${s.cutOff.size} car(s) cut off",
            "${s.widest.behind.driver} is ${formatDistance(s.widest.meters)} behind ${s.widest.ahead.driver}",
            Color(0xFFC62828),
        )
    }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = color, contentColor = Color.White),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(detail)
        }
    }
}

@Composable
private fun ConvoyMap(state: ConvoyState, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            MapView(ctx).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                controller.setZoom(12.5)
                val start = state.route.points.first()
                controller.setCenter(GeoPoint(start.lat, start.lng))
            }
        },
        update = { map ->
            map.overlays.clear()
            map.overlays.add(Polyline().apply { setPoints(state.route.points.map { GeoPoint(it.lat, it.lng) }) })
            state.cars.forEach { car ->
                val p = state.route.pointAt(car.metersAlongRoute)
                map.overlays.add(
                    Marker(map).apply {
                        position = GeoPoint(p.lat, p.lng)
                        title = car.driver
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    },
                )
            }
            map.invalidate()
        },
        onRelease = { it.onDetach() },
    )
}

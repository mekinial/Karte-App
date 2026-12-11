package com.example.regroup

import android.graphics.drawable.GradientDrawable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.regroup.core.ConvoySimulator
import com.example.regroup.core.ConvoyState
import com.example.regroup.core.formatDistance
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConvoyScreen(onBack: () -> Unit) {
    val state by ConvoySimulator.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Location is used only while a convoy you're in is running; ending it switches GPS off.
    val gps = rememberMyLocation(enabled = state.myCarId != null && !state.isEnded)

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row {
                TextButton(onClick = onBack) { Text("‹ Meets") }
                Text(state.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp).weight(1f))
                if (!state.isEnded) TextButton(onClick = { ConvoySimulator.endConvoy() }) { Text("End convoy", color = RED_C) }
            }
            StatusBanner(state)
            if (state.amLeader) state.leaderPrompt?.let { LeaderPrompt(it) }
            Text(myLine(state, gps), style = MaterialTheme.typography.bodySmall)
            ConvoyMap(state, Modifier.weight(1f).fillMaxWidth().clipToBounds())

            when {
                state.isEnded -> {
                    Text("Your location is no longer shared with this convoy.")
                    Button(onClick = onBack) { Text("Back to meets") }
                }
                state.isGathering -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { ConvoySimulator.setOff() }) { Text("Set off now") }
                    OutlinedButton(onClick = { NavigationHandoff.openGoogleMaps(context, state.route.start) }) { Text("Directions to the start") }
                }
                else -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { NavigationHandoff.openWazeUrl(context, state.wazeUrl) }) { Text("Waze to ${state.nextTargetName}", maxLines = 1) }
                        Button(onClick = { NavigationHandoff.openGoogleMapsUrl(context, state.googleMapsUrl) }) { Text("Google Maps") }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { ConvoySimulator.requestRegroup() }) { Text("Regroup") }
                        OutlinedButton(onClick = { ConvoySimulator.sendQuickCall(ConvoySimulator.ME, "Need fuel") }) { Text("Need fuel") }
                        OutlinedButton(onClick = { ConvoySimulator.sendQuickCall(ConvoySimulator.ME, "Need a stop") }) { Text("Need a stop") }
                        OutlinedButton(onClick = { ConvoySimulator.sendQuickCall(ConvoySimulator.ME, "Pulled over") }) { Text("Pulled over") }
                    }
                }
            }
            state.messages.take(2).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private val RED_C = Color(0xFFC62828)

private fun myLine(state: ConvoyState, gps: MyLocationStatus): String {
    if (state.isEnded) return "Convoy ended."
    val remaining = state.myRemainingMeters ?: return "You're watching this convoy (you haven't said you're going)."
    if (state.isGathering) {
        return when {
            ConvoySimulator.MY_CAR_ID in state.checkedInIds -> "You're checked in at ${state.meetingPointName}."
            gps == MyLocationStatus.DENIED -> "Location is off, so you'll be checked in automatically in the demo."
            else -> "You'll be checked in when you reach ${state.meetingPointName}."
        }
    }
    val source = when {
        state.myPositionFromGps -> "your position is from GPS"
        gps == MyLocationStatus.DENIED -> "location is off, so your car is simulated"
        gps == MyLocationStatus.WAITING -> "waiting for GPS, your car is simulated"
        else -> "you're away from the route, so your car is simulated"
    }
    return "${formatDistance(remaining)} to ${state.destinationName} · $source"
}

@Composable
private fun StatusBanner(state: ConvoyState) {
    val color = when {
        state.isEnded -> Color(0xFF616161)
        state.isGathering -> Color(0xFF1565C0)
        state.isTogether -> Color(0xFF2E7D32)
        else -> RED_C
    }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = color, contentColor = Color.White),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(state.statusTitle, fontWeight = FontWeight.Bold)
            Text(state.statusDetail)
        }
    }
}

/** Shown only to the leader when the convoy splits. */
@Composable
private fun LeaderPrompt(text: String) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0), contentColor = Color(0xFF6D3A00)),
    ) {
        Row(Modifier.padding(12.dp)) {
            Text(text, modifier = Modifier.weight(1f))
            Spacer(Modifier.padding(4.dp))
            Button(onClick = { ConvoySimulator.requestRegroup() }) { Text("Regroup") }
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
                controller.setZoom(14.5)
            }
        },
        update = { map ->
            map.overlays.clear()
            map.overlays.add(
                Polyline().apply {
                    setPoints(state.route.points.map { GeoPoint(it.lat, it.lng) })
                    outlinePaint.color = android.graphics.Color.rgb(66, 133, 244)
                    outlinePaint.strokeWidth = 10f
                },
            )
            val cutOff = state.cutOffIds
            state.carsInOrder.forEach { car ->
                val p = state.route.pointAt(car.metersAlongRoute)
                val color = when {
                    car.id == state.myCarId -> BLUE
                    car.id in state.signalLostIds -> GREY
                    state.isGathering && car.id !in state.checkedInIds -> GREY
                    car.id in cutOff -> RED
                    else -> GREEN
                }
                map.overlays.add(
                    Marker(map).apply {
                        position = GeoPoint(p.lat, p.lng)
                        title = car.driver
                        icon = carDot(color)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    },
                )
            }
            // Follow the middle of the convoy.
            state.carsInOrder.getOrNull(state.cars.size / 2)?.let { middle ->
                val c = state.route.pointAt(middle.metersAlongRoute)
                map.controller.setCenter(GeoPoint(c.lat, c.lng))
            }
            map.invalidate()
        },
        onRelease = { it.onDetach() },
    )
}

private const val GREEN = 0xFF2E7D32.toInt()
private const val RED = 0xFFC62828.toInt()
private const val BLUE = 0xFF1565C0.toInt()
private const val GREY = 0xFF9E9E9E.toInt()

/** A round dot with a white ring, so cars are easy to tell apart from the route line. */
private fun carDot(color: Int) = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(color)
    setStroke(6, android.graphics.Color.WHITE)
    setSize(48, 48)
}

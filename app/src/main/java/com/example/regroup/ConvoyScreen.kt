package com.example.regroup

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
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.content.pm.PackageManager
import android.Manifest
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Surface
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.regroup.core.ConvoySession
import com.example.regroup.core.ConvoyState
import com.example.regroup.core.EndConvoyText
import com.example.regroup.core.LocationNotice
import com.example.regroup.core.TripRecap
import com.example.regroup.core.TurnByTurnText
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import com.example.regroup.core.formatDistance

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConvoyScreen(onBack: () -> Unit) {
    val state by ConvoySession.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Location is used only while a convoy you're in is running; ending it switches GPS off.
    // It starts while joining, so a join that finishes with Waze in front still shares.
    val gps = rememberMyLocation(enabled = state.myCarId != null && !state.isEnded || ConvoySession.wantsLocation())
    val guide by TurnByTurn.guidance.collectAsStateWithLifecycle()

    // In-app directions need your location even when you're only watching the convoy. They keep going
    // with the screen off (LocationShareService), sharing nothing when you're only watching.
    val navigate = rememberNavigateAction { TurnByTurn.start(context, state.navigationPoints, LocationNotice.directionsTarget(state)) }
    // Directions end with the convoy, and when you leave this screen.
    LaunchedEffect(state.isEnded) { if (state.isEnded) TurnByTurn.stop() }
    DisposableEffect(Unit) { onDispose { TurnByTurn.stop() } }

    // Sat-nav layout: the 3D map fills the screen, the convoy's status floats on top,
    // and the controls sit in a panel at the bottom within thumb reach.
    var askEnd by remember { mutableStateOf(false) }
    // The question goes away if the convoy ends meanwhile (the organiser, the notification, the car).
    LaunchedEffect(state.isEnded) { if (state.isEnded) askEnd = false }
    var topPx by remember { mutableIntStateOf(0) }
    var bottomPx by remember { mutableIntStateOf(0) }
    var sidePx by remember { mutableIntStateOf(0) }
    // Sideways (as many phones sit in a car mount), the controls move to a side panel on the left so
    // the map keeps the full height instead of a thin strip between the banner and the panel.
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val sideWidth = 360.dp
    Box(Modifier.fillMaxSize()) {
        RoadMap3D(state, Modifier.fillMaxSize(), topPx = topPx, bottomPx = if (landscape) WindowInsets.navigationBars.getBottom(LocalDensity.current) else bottomPx, leftPx = if (landscape) sidePx else 0, guide = guide)

        Column(
            Modifier.align(Alignment.TopEnd).fillMaxWidth().padding(start = if (landscape) sideWidth else 0.dp)
                .onSizeChanged { topPx = it.height }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FloatingPill(onClick = onBack) { Text("‹ Meets", fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.weight(1f))
                if (!state.isEnded) {
                    // Never one tap: the organiser ends it for everyone, anyone else leaves. Both ask first.
                    val ending = EndConvoyText.forState(state, practice = !ConvoySession.isLive)
                    FloatingPill(onClick = { askEnd = true }) {
                        Text(ending.button, color = signals.cutOff, fontWeight = FontWeight.SemiBold)
                    }
                    if (askEnd) EndConvoyDialog(ending, onDismiss = { askEnd = false }) {
                        askEnd = false
                        ConvoySession.endConvoy()
                    }
                }
            }
            if (guide.active) DirectionsCard(guide)
            StatusBanner(state, compact = guide.active)
            state.connectionNote?.let { SignalNote(it) }
            // A car stopped suddenly ahead comes first, in red, with a stronger buzz.
            state.suddenStopAhead?.let { RoadNote(it.text, it.stop, urgent = true) }
            state.reportAhead?.let { RoadNote(it.text, it.report) }
            state.cameraAhead?.let { RoadNote(it.text, it.camera) }
            // A slow car ahead: buzz once per car, not each time its distance changes.
            state.slowAhead?.let { RoadNote(it.text, it.car.id) }
            state.myPrompt?.let { LeaderPrompt(it) }
        }

        Surface(
            if (landscape) Modifier.align(Alignment.TopStart).width(sideWidth).fillMaxHeight().onSizeChanged { sidePx = it.width }
            else Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bottomPx = it.height },
            shape = if (landscape) RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            tonalElevation = 2.dp,
            shadowElevation = 12.dp,
        ) {
            Column(
                (if (landscape) Modifier.verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
                // On a small phone or with large text the panel scrolls, so the map keeps some of the screen.
                else Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.6f).dp)
                    .verticalScroll(rememberScrollState()).navigationBarsPadding())
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!landscape) Box(
                    Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.outlineVariant),
                )
                Text(state.title, style = MaterialTheme.typography.titleMedium)
                if (state.trip == null) Text(myLine(state, gps), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when {
                    state.isEnded -> {
                        state.trip?.let { TripCard(it); RecapShare(state) }
                        Text("Your location is no longer shared with this convoy.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = onBack, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Back to meets") }
                    }
                    state.isGathering -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { ConvoySession.setOff() }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Set off now") }
                            if (!guide.active) {
                                OutlinedButton(onClick = navigate, modifier = Modifier.height(52.dp)) { Text("Directions") }
                            }
                        }
                        OtherApps(
                            onWaze = { NavigationHandoff.openWazeUrl(context, state.wazeUrl) },
                            onMaps = { NavigationHandoff.openGoogleMaps(context, state.route.start) },
                        )
                    }
                    else -> {
                        // In-app turn-by-turn first (its controls are on the directions card); Waze and
                        // Google Maps stay one tap away.
                        if (!guide.active) {
                            Button(onClick = navigate, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                                Text("Navigate to ${state.nextTargetName}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        OtherApps(
                            onWaze = { NavigationHandoff.openWazeUrl(context, state.wazeUrl) },
                            onMaps = { NavigationHandoff.openGoogleMapsUrl(context, state.googleMapsUrl) },
                        )
                        if (state.isScenic) {
                            Text(
                                "Scenic route: Karte and Google Maps follow it, Waze takes the fastest way.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // Quick calls: one tap, big targets, the same order as on the car screen.
                        // In the narrower side panel (landscape) they go two by two so no word is cut off.
                        if (landscape) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                QuickCall("🔄", "Regroup", Modifier.weight(1f)) { ConvoySession.requestRegroup() }
                                QuickCall("⛽", "Fuel", Modifier.weight(1f)) { ConvoySession.sendQuickCall("Need fuel") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                QuickCall("☕", "Stop", Modifier.weight(1f)) { ConvoySession.sendQuickCall("Need a stop") }
                                QuickCall("🅿️", "Pulled over", Modifier.weight(1f)) { ConvoySession.sendQuickCall("Pulled over") }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                QuickCall("🔄", "Regroup", Modifier.weight(1f)) { ConvoySession.requestRegroup() }
                                QuickCall("⛽", "Fuel", Modifier.weight(1f)) { ConvoySession.sendQuickCall("Need fuel") }
                                QuickCall("☕", "Stop", Modifier.weight(1f)) { ConvoySession.sendQuickCall("Need a stop") }
                                QuickCall("🅿️", "Pulled over", Modifier.weight(1.3f)) { ConvoySession.sendQuickCall("Pulled over") }
                            }
                        }
                        ReportRow(columns = if (landscape) 2 else 4)
                    }
                }
                state.messages.take(2).forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun FloatingPill(onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(50), shadowElevation = 6.dp, tonalElevation = 2.dp) {
        Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) { content() }
    }
}

/**
 * "End the convoy for everyone?" for the organiser, "Leave the convoy?" for anyone else. Big
 * buttons, the safe answer on the right where the thumb rests, the destructive one in red.
 */
@Composable
private fun EndConvoyDialog(wording: EndConvoyText.Wording, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(wording.title) },
        confirmButton = {
            Button(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(wording.cancel) }
        },
        dismissButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = 48.dp),
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = signals.cutOff),
            ) { Text(wording.confirm, fontWeight = FontWeight.SemiBold) }
        },
    )
}

@Composable
private fun QuickCall(icon: String, text: String, modifier: Modifier, onClick: () -> Unit) {
    // A buzz confirms the tap, so a driver doesn't need to look at the screen; the label says "Sent" for a moment too.
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var sentAt by remember { mutableStateOf(0L) }
    androidx.compose.runtime.LaunchedEffect(sentAt) {
        if (sentAt != 0L) {
            kotlinx.coroutines.delay(2_000)
            sentAt = 0L
        }
    }
    val sent = sentAt != 0L
    FilledTonalButton(
        onClick = {
            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            onClick()
            sentAt = System.currentTimeMillis()
        },
        modifier = modifier.height(64.dp),
        contentPadding = PaddingValues(horizontal = 4.dp),
        colors = if (sent) androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = signals.together, contentColor = Color.White)
        else androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (sent) "✓" else icon, style = MaterialTheme.typography.titleMedium)
            Text(if (sent) "Sent" else text, maxLines = 1, style = MaterialTheme.typography.labelLarge)
        }
    }
}


private fun myLine(state: ConvoyState, gps: MyLocationStatus): String {
    if (state.isEnded) return "Convoy ended."
    val remaining = state.myRemainingMeters ?: return "Watching only: you haven't said you're going."
    if (state.isGathering) {
        return when {
            state.myCarId in state.checkedInIds -> "You're checked in at ${state.meetingPointName}."
            gps == MyLocationStatus.DENIED -> if (ConvoySession.isLive) {
                "Location is off, so you can't be checked in. Anyone can tap Set off now when you're all here."
            } else {
                "Location is off, so you'll be checked in automatically in the practice convoy."
            }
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
private fun StatusBanner(state: ConvoyState, compact: Boolean = false) {
    val color = when {
        state.isEnded && state.trip?.everyoneArrived == true -> signals.together
        state.isEnded -> signals.ended
        state.isGathering -> signals.gathering
        state.isTogether -> signals.together
        else -> signals.cutOff
    }
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        colors = CardDefaults.cardColors(containerColor = color, contentColor = Color.White),
    ) {
        if (compact) {
            // Under the directions card: just the headline ("1 car cut off"), so it fits and the map stays visible.
            Text(
                state.statusTitle,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        } else {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                Text(state.statusTitle, style = MaterialTheme.typography.titleLarge)
                Text(state.statusDetail, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Shown while this phone is offline: the map keeps the last positions, calls wait to be sent. */
@Composable
private fun SignalNote(text: String) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = signals.ended, contentColor = Color.White),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
    }
}

/** What you should do when the convoy splits: wait (leader) or catch up (car behind). */
@Composable
private fun LeaderPrompt(text: String) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        colors = CardDefaults.cardColors(containerColor = signals.warningSurface, contentColor = signals.onWarningSurface),
    ) {
        Row(Modifier.padding(12.dp)) {
            Text(text, modifier = Modifier.weight(1f))
            Spacer(Modifier.padding(4.dp))
            Button(onClick = { ConvoySession.requestRegroup() }) { Text("Regroup") }
        }
    }
}


/** The next turn, big enough to read at a glance: arrow, distance, road, then time to go. */
@Composable
private fun DirectionsCard(guide: TurnByTurn.Guidance) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF111417), contentColor = Color.White),
    ) {
        when {
            // Loading or failed, the card still has a way out, and Navigate comes back once it's closed.
            guide.problem != null || guide.loading -> Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    guide.problem ?: "Getting directions…",
                    Modifier.weight(1f),
                    style = if (guide.problem != null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.width(8.dp))
                CardPill(if (guide.problem != null) "Close" else "Cancel") { TurnByTurn.stop() }
            }
            else -> Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(guide.arrow, fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Color(0xFF5CD68A))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    if (!guide.arrived && guide.distanceToTurn.isNotBlank()) {
                        Text(guide.distanceToTurn, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    }
                    Text(guide.instruction, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val footer = when {
                        guide.rerouting -> TurnByTurnText.FINDING_ROUTE
                        guide.then != null -> "Then ${guide.then}"
                        else -> guide.remaining
                    }
                    if (footer.isNotBlank()) {
                        Text(footer, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB8C0C8), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(8.dp))
                // The directions controls live on the directions, as in other sat-navs, leaving the bottom
                // panel for the convoy.
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CardPill(if (guide.muted) "Sound on" else "Mute") { TurnByTurn.setMuted(!guide.muted) }
                    CardPill("Exit") { TurnByTurn.stop() }
                }
            }
        }
    }
}

/** A small button on the dark directions card. */
@Composable
private fun CardPill(text: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = Color.White.copy(alpha = 0.14f), contentColor = Color.White) {
        Box(Modifier.defaultMinSize(minWidth = 72.dp, minHeight = 44.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/**
 * Waze and Google Maps: the other way to navigate, kept one tap away but drawn as a quiet line of
 * links, so the quick calls (the convoy's own buttons) stand out.
 */
@Composable
internal fun OtherApps(onWaze: () -> Unit, onMaps: () -> Unit, lead: String = "Or open in") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(lead, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        TextButton(onClick = onWaze, modifier = Modifier.height(44.dp)) { Text("Waze ↗") }
        TextButton(onClick = onMaps, modifier = Modifier.height(44.dp)) { Text("Google Maps ↗") }
    }
}

/** Runs [start] once the app may use your location, asking first if it hasn't yet. */
@Composable
private fun rememberNavigateAction(start: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val location = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (location.any { result[it] == true }) start()
    }
    return {
        fun has(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        // On Android 13+ the "Directions to …" notice, shown while directions run with the screen off, needs
        // this. Asked for alongside, but directions never wait for it: they work without the notice showing.
        val notices = if (android.os.Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
        if (location.any(::has)) {
            start()
            if (notices.isNotEmpty()) launcher.launch(notices.toTypedArray()) // its answer starts nothing more
        } else {
            launcher.launch((location + notices).toTypedArray())
        }
    }
}

/** How the drive went: the last thing drivers see, so it should feel like an arrival, not a switch-off. */
@Composable
private fun TripCard(trip: com.example.regroup.core.TripSummary) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (trip.everyoneArrived) "🏁  ${trip.headline}" else trip.headline, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TripStat(trip.distanceValue, "driven", Modifier.weight(1f))
                TripStat(trip.durationValue, "on the road", Modifier.weight(1f))
                TripStat(trip.carsValue, if (trip.cars == 1) "car" else "cars", Modifier.weight(1f))
            }
            Text(trip.regroupLine, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A small preview of the shareable trip picture, and the button that shares it. */
@Composable
private fun RecapShare(state: ConvoyState) {
    val context = LocalContext.current
    val recap = remember(state.trip, state.title) {
        TripRecap.of(state, java.text.SimpleDateFormat("EEE d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date()))
    } ?: return
    val picture = remember(recap) { TripRecapImage.draw(recap).asImageBitmap() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(
            picture,
            contentDescription = "Trip recap picture",
            modifier = Modifier.width(96.dp).height(120.dp).clip(RoundedCornerShape(12.dp)),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Trip recap", style = MaterialTheme.typography.titleMedium)
            Text("A picture of the drive to post or send to the group.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = { TripRecapImage.share(context, recap) }, modifier = Modifier.height(48.dp)) { Text("Share recap") }
        }
    }
}

@Composable
private fun TripStat(value: String, label: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Police, a hazard, an accident or roadworks, for the cars behind: one "Report" button that opens
 * the four choices, so the drive screen doesn't grow a second row of big buttons. The choices close
 * again a moment after one is sent.
 */
@Composable
private fun ReportRow(columns: Int) {
    var open by remember { mutableStateOf(false) }
    var sentAt by remember { mutableStateOf(0L) }
    LaunchedEffect(sentAt) {
        if (sentAt != 0L) {
            kotlinx.coroutines.delay(2_200)
            open = false
            sentAt = 0L
        }
    }
    if (!open) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("🚨  Report police or a hazard")
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.example.regroup.core.ReportKind.entries.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { kind ->
                    QuickCall(kind.emoji, kind.label, Modifier.weight(1f)) {
                        ConvoySession.report(kind)
                        sentAt = System.currentTimeMillis()
                    }
                }
            }
        }
        TextButton(onClick = { open = false }, modifier = Modifier.align(Alignment.End)) { Text("Close") }
    }
}

/**
 * Something on the road ahead (a report, a slow car, or in red when [urgent], a sudden stop), with
 * a buzz when [key] changes, so you know without looking long.
 */
@Composable
private fun RoadNote(text: String, key: Any, urgent: Boolean = false) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    LaunchedEffect(key) {
        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        if (urgent) {
            // Three buzzes: hard to miss with the phone in a mount.
            repeat(2) {
                kotlinx.coroutines.delay(250)
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            }
        }
    }
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = if (urgent) CardDefaults.cardColors(containerColor = Color(0xFFC62828), contentColor = Color.White)
        else CardDefaults.cardColors(containerColor = Color(0xFFFFE08A), contentColor = Color(0xFF3A2A00)),
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
    }
}

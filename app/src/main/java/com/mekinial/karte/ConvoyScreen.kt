package com.mekinial.karte

import androidx.compose.foundation.shape.CircleShape
import com.mekinial.karte.core.KarteIcon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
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
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.GatherCall
import com.mekinial.karte.core.ConvoyState
import com.mekinial.karte.core.DriveNote
import com.mekinial.karte.core.DriveNoteKind
import com.mekinial.karte.core.EndConvoyText
import com.mekinial.karte.core.NoteAnnouncer
import com.mekinial.karte.core.SpokenWarnings
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.mekinial.karte.core.LocationNotice
import com.mekinial.karte.core.TripRecap
import com.mekinial.karte.core.TurnByTurnText
import com.mekinial.karte.core.WhereYouStand
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import com.mekinial.karte.core.formatDistance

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
    // Directions end with the convoy, and when you leave this screen (unless the car is showing them).
    DisposableEffect(Unit) {
        TurnByTurn.shownOn(TurnByTurn.Viewer.PHONE)
        onDispose { TurnByTurn.goneFrom(TurnByTurn.Viewer.PHONE) }
    }

    // Sat-nav layout: the 3D map fills the screen, the convoy's status floats on top,
    // and the controls sit in a panel at the bottom within thumb reach.
    var askEnd by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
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
                FloatingPill(onClick = onBack) { Text("‹ Meets", Modifier.semantics { contentDescription = "Back to meets" }, fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.weight(1f))
                if (!state.isEnded) {
                    // Never one tap: the organiser ends it for everyone, anyone else leaves. Both ask first.
                    val ending = EndConvoyText.forState(state, practice = !ConvoySession.isLive)
                    FloatingPill(onClick = { askEnd = true }) {
                        Text(ending.button, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                    }
                    if (askEnd) EndConvoyDialog(ending, onDismiss = { askEnd = false }) {
                        askEnd = false
                        ConvoySession.endConvoy()
                    }
                }
            }
            if (guide.active) DirectionsCard(guide)
            StatusBanner(state, compact = guide.active)
            DriveNotes(state)
        }

        Surface(
            if (landscape) Modifier.align(Alignment.TopStart).width(sideWidth).fillMaxHeight().onSizeChanged { sidePx = it.width }
            else Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bottomPx = it.height },
            shape = if (landscape) RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp) else RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = hairline(),
            shadowElevation = 4.dp,
        ) {
            Column(
                (if (landscape) Modifier.verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
                // On a small phone or with large text the panel scrolls, so the map keeps some of the screen.
                else Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.6f).dp)
                    .verticalScroll(rememberScrollState()).navigationBarsPadding())
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!landscape) Box(
                    Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.outlineVariant),
                )
                val driving = !state.isEnded && !state.isGathering
                // On the road only what a driver needs at a glance; the rest is one tap away. Sideways there is room for all of it.
                val showAll = !driving || landscape || expanded
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (showAll) Text(state.title, style = MaterialTheme.typography.titleMedium)
                        if (state.trip == null) MyLine(state, gps, large = driving)
                    }
                    if (driving && !landscape) TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(if (expanded) "Less ▾" else "More ▴")
                    }
                }
                when {
                    state.isEnded -> {
                        state.trip?.let { TripCard(it); RecapShare(state) }
                        MainButton(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Back to meets") }
                    }
                    state.isGathering -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MainButton(onClick = { ConvoySession.setOff() }, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Set off now") }
                            if (!guide.active) {
                                LineButton(onClick = navigate, modifier = Modifier.heightIn(min = 52.dp)) { Text("Directions") }
                            }
                        }
                        GatherCall.label(state)?.let { label ->
                            QuickCall(GatherCall.ICON, label, Modifier.fillMaxWidth()) { GatherCall.send() }
                        }
                        OtherApps(
                            onWaze = { NavigationHandoff.openWazeUrl(context, state.wazeUrl) },
                            onMaps = { NavigationHandoff.openGoogleMaps(context, state.route.start) },
                        )
                    }
                    else -> {
                        val bigText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
                        // In-app turn-by-turn first (its controls are on the directions card), with Report
                        // beside it; the four report choices take the row's place while they're open.
                        if (reporting) {
                            ReportChoices(columns = if (landscape || bigText) 2 else 4) { reporting = false }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!guide.active) {
                                    MainButton(onClick = navigate, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                                        Text(
                                            "Navigate to ${state.nextTargetName}", maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        )
                                    }
                                }
                                LineButton(
                                    onClick = { reporting = true },
                                    modifier = (if (guide.active) Modifier.weight(1f) else Modifier).heightIn(min = 52.dp)
                                        .semantics { contentDescription = "Report police or a hazard" },
                                ) {
                                    KarteIconImage(KarteIcon.HAZARD, size = 20.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Report", maxLines = 1)
                                }
                            }
                        }
                        // Quick calls: one tap, big targets, the same order as on the car screen.
                        // In the narrower side panel (landscape), or with large text, Pulled over gets its own row so no word is cut off.
                        // While a report is chosen in large text they make way, so the map stays in view.
                        val showCalls = !(reporting && bigText)
                        if (showCalls && (landscape || bigText)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                QuickCall(KarteIcon.FUEL, "Fuel", Modifier.weight(1f)) { ConvoySession.sendQuickCall("Need fuel") }
                                QuickCall(KarteIcon.REST, "Break", Modifier.weight(1f)) { ConvoySession.sendQuickCall("Need a break") }
                            }
                            QuickCall(KarteIcon.PULLED_OVER, "Pulled over", Modifier.fillMaxWidth()) { ConvoySession.sendQuickCall("Pulled over") }
                        } else if (showCalls) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                QuickCall(KarteIcon.FUEL, "Fuel", Modifier.weight(1f)) { ConvoySession.sendQuickCall("Need fuel") }
                                QuickCall(KarteIcon.REST, "Break", Modifier.weight(1f)) { ConvoySession.sendQuickCall("Need a break") }
                                QuickCall(KarteIcon.PULLED_OVER, "Pulled over", Modifier.weight(1f)) { ConvoySession.sendQuickCall("Pulled over") }
                            }
                        }
                        if (showAll) {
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
                            if (state.myCarId != null) SpokenWarningsSwitch()
                        }
                    }
                }
                if (showAll) state.messages.take(if (driving) 5 else 2).forEach {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun FloatingPill(onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(onClick = onClick, shape = Brand.Control, color = MaterialTheme.colorScheme.surfaceContainerLow, border = hairline(), shadowElevation = 2.dp) {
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
            MainButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(wording.cancel) }
        },
        dismissButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = 48.dp),
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(wording.confirm, fontWeight = FontWeight.SemiBold) }
        },
    )
}

@Composable
private fun QuickCall(icon: KarteIcon, text: String, modifier: Modifier, onClick: () -> Unit) {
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
    SoftButton(
        onClick = {
            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            onClick()
            sentAt = System.currentTimeMillis()
        },
        modifier = modifier.heightIn(min = 64.dp),
        contentPadding = PaddingValues(horizontal = 4.dp),
        colors = if (sent) androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = signals.together, contentColor = Color.White)
        else androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (sent) Text("✓", style = Glance.Line) else KarteIconImage(icon, Modifier.padding(bottom = 2.dp))
            Text(if (sent) "Sent" else text, maxLines = 1, style = MaterialTheme.typography.labelLarge)
        }
    }
}


/** Where you stand: how far to go ([large] on the road, to read at a glance), and anything wrong with your location. */
@Composable
private fun MyLine(state: ConvoyState, gps: MyLocationStatus, large: Boolean) {
    val remaining = state.myRemainingMeters
    val note = WhereYouStand.note(state, denied = gps == MyLocationStatus.DENIED, waiting = gps == MyLocationStatus.WAITING, live = ConvoySession.isLive)
    if (large && remaining != null) {
        Text(
            "${formatDistance(remaining)} to ${state.destinationName}",
            style = Glance.Line, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    // Where you could stop next, should someone need to.
    val stops = state.nextRoadStops
    if (stops.isNotEmpty()) Row(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        stops.forEach { stop ->
            Row(
                Modifier.weight(1f, fill = false).semantics(mergeDescendants = true) { contentDescription = stop.words },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                KarteIconImage(stop.stop.kind.icon, size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stop.text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** "Spoken warnings": on for every driver until they switch it off here. */
@Composable
private fun SpokenWarningsSwitch() {
    var on by remember { mutableStateOf(SpokenWarnings.isOn()) }
    fun change(to: Boolean) {
        on = to
        WarningVoice.setOn(to)
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = ::change),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Spoken warnings", style = MaterialTheme.typography.bodyLarge)
            Text("Sudden stops, slow cars, reports and calls, read aloud", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = null)
    }
}

@Composable
private fun StatusBanner(state: ConvoyState, compact: Boolean = false) {
    // Only trouble fills the panel. When all is well a dot in the convoy's colour is enough, so red stands out.
    val dot = when {
        state.isEnded && state.trip?.everyoneArrived == true -> signals.together
        state.isEnded -> signals.ended
        state.isGathering -> signals.gathering
        state.isTogether -> signals.together
        else -> null
    }
    Card(
        Modifier.fillMaxWidth(),
        shape = Brand.Panel,
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        border = if (dot != null) hairline() else null,
        colors = if (dot != null) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, contentColor = MaterialTheme.colorScheme.onSurface)
        else CardDefaults.cardColors(containerColor = signals.cutOff, contentColor = Color.White),
    ) {
        Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (dot != null) Box(
                Modifier.size(22.dp).clip(CircleShape).background(dot.copy(alpha = 0.2f)).padding(5.dp).clip(CircleShape).background(dot),
            )
            if (compact) {
                // Under the directions card: one line, so it fits and the map stays visible. Together (green) it
                // says who is around you; split (red), what's wrong ("1 car cut off").
                Text(
                    if (state.isTogether) state.orderLine ?: state.statusTitle else state.statusTitle,
                    style = Glance.Line,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = if (dot != null) 12.dp else 0.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                )
            } else {
                Column(Modifier.padding(start = if (dot != null) 14.dp else 2.dp, end = 16.dp, top = 12.dp, bottom = 14.dp)) {
                    Text(state.statusTitle, style = Glance.Title)
                    Text(state.statusDetail, style = MaterialTheme.typography.bodyLarge, color = if (dot != null) MaterialTheme.colorScheme.onSurfaceVariant else Color.White)
                }
            }
        }
    }
}

/**
 * What to tell the driver: only the most urgent note ([ConvoyState.driveNotes]), so the map stays
 * visible, with a count of the others that opens them for a while. A buzz says something new came up,
 * three for a sudden stop: hard to miss with the phone in a mount.
 */
@Composable
private fun DriveNotes(state: ConvoyState) {
    val notes = state.driveNotes
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val announcer = remember { NoteAnnouncer() }
    var buzzes by remember { mutableIntStateOf(0) }
    var urgent by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        val fresh = announcer.fresh(state, android.os.SystemClock.elapsedRealtime()).filter { it.kind != DriveNoteKind.OFFLINE }
        if (fresh.isNotEmpty()) {
            urgent = fresh.any { it.urgent }
            buzzes++
        }
    }
    LaunchedEffect(buzzes) {
        if (buzzes == 0) return@LaunchedEffect
        repeat(if (urgent) 3 else 1) { i ->
            if (i > 0) kotlinx.coroutines.delay(250)
            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        }
    }

    var showAll by remember { mutableStateOf(false) }
    LaunchedEffect(showAll) {
        if (showAll) {
            kotlinx.coroutines.delay(8_000)
            showAll = false
        }
    }
    val first = notes.firstOrNull() ?: return
    NoteCard(first, more = if (showAll) 0 else notes.size - 1) { showAll = true }
    if (showAll) notes.drop(1).forEach { NoteCard(it, more = 0) {} }
}

@Composable
private fun NoteCard(note: DriveNote, more: Int, onMore: () -> Unit) {
    val (back, front) = when (note.kind) {
        DriveNoteKind.SUDDEN_STOP -> Brand.Red to Color.White
        DriveNoteKind.OFFLINE -> signals.ended to Color.White
        DriveNoteKind.CALL -> MaterialTheme.colorScheme.surfaceContainerLow to MaterialTheme.colorScheme.onSurface
        else -> signals.warningSurface to signals.onWarningSurface
    }
    Card(
        Modifier.fillMaxWidth(),
        shape = Brand.Panel,
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        border = if (note.kind == DriveNoteKind.CALL) hairline() else null,
        colors = CardDefaults.cardColors(containerColor = back, contentColor = front),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            note.icon?.let {
                KarteIconImage(it)
                Spacer(Modifier.width(12.dp))
            }
            Text(
                note.text,
                Modifier.weight(1f).padding(top = 10.dp, bottom = 10.dp, end = 10.dp),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (more > 0) TextButton(
                onClick = onMore,
                modifier = Modifier.semantics { contentDescription = if (more == 1) "Show 1 more warning" else "Show $more more warnings" },
                colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = front),
            ) { Text("+$more more") }
        }
    }
}

/** The next turn, big enough to read at a glance: arrow, distance, road, then time to go. */
@Composable
private fun DirectionsCard(guide: TurnByTurn.Guidance) {
    Card(
        Modifier.fillMaxWidth(),
        shape = Brand.Panel,
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Brand.NightLine),
        colors = CardDefaults.cardColors(containerColor = Brand.NightRaised, contentColor = Color(0xFFF0F1EA)),
    ) {
        when {
            // Loading or failed, the card still has a way out, and Navigate comes back once it's closed.
            guide.problem != null || guide.loading -> Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    guide.problem ?: "Getting directions…",
                    Modifier.weight(1f),
                    style = if (guide.problem != null) MaterialTheme.typography.bodyLarge else Glance.Line,
                )
                Spacer(Modifier.width(8.dp))
                CardPill(if (guide.problem != null) "Close" else "Cancel") { TurnByTurn.stop() }
            }
            else -> Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(guide.arrow, fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Color(0xFF9CC2FF)) // your blue
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    if (!guide.arrived && guide.distanceToTurn.isNotBlank()) {
                        Text(guide.distanceToTurn, style = Glance.Big)
                    }
                    Text(guide.instruction, style = Glance.Line, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val footer = when {
                        guide.rerouting -> TurnByTurnText.FINDING_ROUTE
                        guide.then != null -> "Then ${guide.then}"
                        else -> guide.remaining
                    }
                    if (footer.isNotBlank()) {
                        Text(footer, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFA2ADA5), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    Surface(onClick = onClick, shape = Brand.Control, color = Color.White.copy(alpha = 0.1f), contentColor = Color(0xFFF0F1EA)) {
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
    // With large text Google Maps moves to the next line whole, instead of leaving its arrow behind.
    androidx.compose.foundation.layout.FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
        Text(lead, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        TextButton(onClick = onWaze, modifier = Modifier.heightIn(min = 48.dp)) { Text("Waze ↗", maxLines = 1) }
        TextButton(onClick = onMaps, modifier = Modifier.heightIn(min = 48.dp)) { Text("Google Maps ↗", maxLines = 1) }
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
private fun TripCard(trip: com.mekinial.karte.core.TripSummary) {
    Card(
        Modifier.fillMaxWidth(),
        shape = Brand.Panel,
        border = hairline(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (trip.everyoneArrived) KarteIconImage(KarteIcon.FLAG, size = 26.dp, tint = signals.together)
                Text(trip.headline, style = MaterialTheme.typography.titleLarge)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TripStat(trip.distanceValue, "driven", Modifier.weight(1f))
                TripStat(trip.durationValue, "on the road", Modifier.weight(1f))
                TripStat(trip.carsValue, if (trip.cars == 1) "car" else "cars", Modifier.weight(1f))
            }
            Text(trip.splitLine, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    val picture = remember(recap) { TripRecapImage.draw(context, recap).asImageBitmap() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(
            picture,
            contentDescription = "Trip recap picture",
            modifier = Modifier.width(96.dp).height(120.dp).clip(Brand.Control),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Trip recap", style = MaterialTheme.typography.titleMedium)
            Text("A picture of the drive to post or send to the group.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SoftButton(onClick = { TripRecapImage.share(context, recap) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Share recap") }
        }
    }
}

@Composable
private fun TripStat(value: String, label: String, modifier: Modifier) {
    Column(
        modifier.clip(Brand.Control).background(MaterialTheme.colorScheme.surfaceVariant).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Police, a hazard, an accident or roadworks, for the cars behind: the four choices the Report
 * button opens. They close again a moment after one is sent.
 */
@Composable
private fun ReportChoices(columns: Int, onClose: () -> Unit) {
    var sentAt by remember { mutableStateOf(0L) }
    LaunchedEffect(sentAt) {
        if (sentAt != 0L) {
            kotlinx.coroutines.delay(2_200)
            onClose()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.mekinial.karte.core.ReportKind.entries.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { kind ->
                    QuickCall(kind.icon, kind.label, Modifier.weight(1f)) {
                        ConvoySession.report(kind)
                        sentAt = System.currentTimeMillis()
                    }
                }
            }
        }
        TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text("Close") }
    }
}

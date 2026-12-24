package com.mekinial.karte

import android.Manifest
import android.content.Intent
import android.provider.CalendarContract
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.text.style.TextOverflow
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.ConvoyState
import com.mekinial.karte.core.Meet
import com.mekinial.karte.core.MeetLinks
import com.mekinial.karte.core.MeetStore
import com.mekinial.karte.core.Rsvp
import com.mekinial.karte.core.RsvpStatus
import java.text.DateFormat
import java.util.Date

private fun whenText(meet: Meet): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(meet.startsAtEpochMs))

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class) // PullToRefreshBox
@Composable
fun MeetListScreen(onOpen: (String) -> Unit, onCreate: () -> Unit, onOpenConvoy: () -> Unit, onPastDrives: () -> Unit = {}) {
    val meets by MeetStore.meets.collectAsStateWithLifecycle()
    // Only its title and status: the list would otherwise be worked out again every time a car moves.
    val running by remember { ConvoySession.state.map(::runningConvoy).distinctUntilChanged() }
        .collectAsStateWithLifecycle(runningConvoy(ConvoySession.current()))
    val account by MeetStore.account.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    if (account.needsProfile) {
        WelcomeScreen()
        return
    }
    if (editing) ProfileDialog(account) { editing = false }
    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onCreate,
                shape = Brand.Control,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                elevation = androidx.compose.material3.FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp),
                // The button only reads its icon aloud, so the icon carries the words for TalkBack.
                icon = { Text("+", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.clearAndSetSemantics { contentDescription = "New meet" }) },
                text = { Text("New meet") },
            )
        },
    ) { padding ->
        // Pull down to refresh, as on iPhone (meets also update live while online).
        var refreshing by remember { mutableStateOf(false) }
        // A live convoy that was still sharing when Karte was closed (by you, or by the phone to save battery).
        var interruptedGone by remember { mutableStateOf(false) }
        val interrupted = if (interruptedGone) null else ConvoySession.interruptedMeetId()?.let { id -> meets.firstOrNull { it.id == id } }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                MeetStore.refresh()
                scope.launch { kotlinx.coroutines.delay(900); refreshing = false }
            },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                Modifier.fillMaxSize().readableWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 96.dp),
            ) {
                item {
                    Text(
                        "Upcoming meets",
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.padding(top = 16.dp, bottom = 12.dp),
                    )
                    AccountBar(account) { editing = true }
                }
                // The way back to a convoy that is still running (and sharing your location).
                running?.let { (title, status) ->
                    item(key = "running-convoy") { RunningConvoyCard(title, status, onOpenConvoy) }
                }
                if (interrupted != null) {
                    item(key = "interrupted-convoy") {
                        InterruptedConvoyCard(
                            interrupted.title,
                            onOpen = { onOpen(interrupted.id) },
                            onDismiss = { ConvoySession.dismissInterrupted(); interruptedGone = true },
                        )
                    }
                }
                // Meets are invite-link only, so a new driver has only the practice meets: say how others arrive.
                if (account.online && meets.none { !it.demo }) {
                    item(key = "no-meets-yet") { NoMeetsYet() }
                }
                items(meets, key = { it.id }) { meet ->
                    MeetCard(meet) { onOpen(meet.id) }
                }
                // Organisers look back at who came: shown only to organisers, and only while online (it needs the backend).
                if (MeetStore.showsPastDrives(account, meets)) {
                    item(key = "past-drives") { PastDrivesRow(onPastDrives) }
                }
            }
        }
    }
}

/** "Sharing stopped": Karte was closed mid-convoy; the way back to its meet, where Start convoy rejoins. */
@Composable
private fun InterruptedConvoyCard(title: String, onOpen: () -> Unit, onDismiss: () -> Unit) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        border = hairline(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Sharing stopped", style = MaterialTheme.typography.titleMedium)
            Text(
                "Karte was closed during \"$title\". Open it and tap Start convoy to rejoin.",
                style = MaterialTheme.typography.bodyMedium,
            )
            // Many phones close apps in the background to save battery, however visible their notification.
            val context = LocalContext.current
            val saver = remember { BatterySaver.mayClose(context) }
            if (saver) {
                Text(
                    "Didn't close it yourself? Your phone may have, to save battery. Tap Battery settings, then Battery, and ${BatterySaver.CHOICE}.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (saver) TextButton(onClick = { BatterySaver.openSettings(context) }) { Text("Battery settings") }
                TextButton(onClick = onDismiss) { Text("Dismiss") }
                TextButton(onClick = onOpen) { Text("Open", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** "Convoy running", at the top of the meet list while you're in one. */
@Composable
private fun RunningConvoyCard(title: String, detail: String, onOpen: () -> Unit) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        border = hairline(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Convoy running", style = MaterialTheme.typography.titleMedium)
                Text("$title · $detail", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Text("Open", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
fun MeetDetailScreen(meetId: String, onBack: () -> Unit, onStartConvoy: (Meet) -> Unit) {
    val meets by MeetStore.meets.collectAsStateWithLifecycle()
    val account by MeetStore.account.collectAsStateWithLifecycle()
    val me = account.me.name
    // Fresh answers each time the page opens (others may have replied since).
    // The organiser's invite link too, in case a new one was made on another phone.
    LaunchedEffect(meetId) {
        MeetStore.refresh()
        MeetStore.refreshLinkToken(meetId)
    }
    // Recomposes when an opened invite link has been checked.
    val linkStatus by MeetStore.linkStatus.collectAsStateWithLifecycle()
    val meet = meets.firstOrNull { it.id == meetId }
    if (meet == null) {
        MissingMeet(
            MeetLinks.missingText(linkStatus[meetId], account.online),
            canRetry = MeetLinks.canRetry(linkStatus[meetId], account.online),
            onRetry = { MeetStore.retryMissing(meetId) },
            onBack = onBack,
        )
        return
    }
    val context = LocalContext.current
    val mine = MeetStore.myRsvp(meet)?.status
    var showQr by remember { mutableStateOf(false) }
    // Reminders need notifications; asked the first time you say you're going (Android 13+).
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { MeetReminders.sync(context) }

    fun answer(status: RsvpStatus) {
        val ok = MeetStore.rsvp(meet.id, Rsvp(me, account.me.car, status))
        if (!ok) Toast.makeText(context, "This meet is full", Toast.LENGTH_SHORT).show()
        if (ok && status == RsvpStatus.GOING && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(
        // The main action stays at the bottom of the screen, within thumb reach.
        bottomBar = {
            BottomBar {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().readableWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Already running: go back to it instead of starting it again (which would reset the trip).
                    val convoyState by ConvoySession.state.collectAsStateWithLifecycle()
                    val running = !convoyState.isEnded && ConvoySession.isRunning(meet.id)
                    // A shared meet's convoy is for drivers who are going; practice meets can be watched.
                    MainButton(
                        enabled = meet.demo || (mine == RsvpStatus.GOING && !meet.savedCopy),
                        onClick = { onStartConvoy(meet) },
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    ) { Text(if (running) "Back to convoy" else "Start convoy", fontSize = 16.sp) }
                    // Meets are invite-link only and only the organiser has the link; it waits for the link to load.
                    if (meet.demo || MeetStore.isMine(meet)) {
                        LineButton(
                            enabled = meet.canShareInvite,
                            onClick = {
                                val text = "Join \"${meet.title}\" on Karte: ${meet.inviteLink}"
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                                context.startActivity(Intent.createChooser(send, "Invite drivers"))
                            },
                            modifier = Modifier.heightIn(min = 52.dp),
                        ) { Text("Invite") }
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).readableWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            TextButton(onClick = onBack, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("‹ All meets") }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                DateBlock(meet)
                Column(Modifier.weight(1f)) {
                    Text(meet.title, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "${timeText(meet)} · organised by ${meet.organiser}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            InvitedPill(meet)
            if (meet.notes.isNotBlank()) Text(meet.notes, style = MaterialTheme.typography.bodyLarge)
            if (meet.demo) {
                Pill("Practice meet: only on this phone, and its convoy is simulated", signals.warningSurface, signals.onWarningSurface)
            }

            if (meet.savedCopy) Pill(MeetLinks.SAVED_COPY, signals.warningSurface, signals.onWarningSurface)

            SectionCard {
                SectionLabel("Are you coming?")
                val s = signals
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnswerButton(
                        if (MeetStore.canIGo(meet)) "Going" else "Full", mine == RsvpStatus.GOING, s.together,
                        enabled = MeetStore.canIGo(meet) && !meet.savedCopy, modifier = Modifier.weight(1f),
                    ) { answer(RsvpStatus.GOING) }
                    AnswerButton("Maybe", mine == RsvpStatus.MAYBE, s.maybe, enabled = !meet.savedCopy, modifier = Modifier.weight(1f)) { answer(RsvpStatus.MAYBE) }
                    AnswerButton("Can't", mine == RsvpStatus.NOT_GOING, s.ended, enabled = !meet.savedCopy, modifier = Modifier.weight(1f)) { answer(RsvpStatus.NOT_GOING) }
                }
                TextButton(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                    onClick = {
                        // The phone's calendar app adds it; Karte needs no calendar permission.
                        val add = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                            .putExtra(CalendarContract.Events.TITLE, meet.title)
                            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, meet.startsAtEpochMs)
                            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, meet.estimatedEndEpochMs)
                            .putExtra(CalendarContract.Events.EVENT_LOCATION, meet.meetingPoint.name)
                            .putExtra(CalendarContract.Events.DESCRIPTION, meet.calendarNotes)
                        runCatching { context.startActivity(add) }
                            .onFailure { Toast.makeText(context, "No calendar app found", Toast.LENGTH_SHORT).show() }
                    },
                ) { Text("+ Add to calendar") }
            }

            SectionCard {
                SectionLabel("Route · ${meet.routeSummary}")
                RoutePreview(meet, height = 170.dp, modifier = Modifier.clip(Brand.Control))
                RouteTimeline(meet.meetingPoint.name, meet.stops.map { it.name }, meet.destination.name)
                OfflineMapRow(meet)
                OtherApps(
                    onWaze = { NavigationHandoff.openWaze(context, meet.meetingPoint.location) },
                    onMaps = { NavigationHandoff.openGoogleMaps(context, meet.meetingPoint.location) },
                    lead = "To the start:",
                )
            }

            SectionCard {
                SectionLabel("${meet.going.size} of ${meet.maxCars} cars going")
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { (meet.going.size.toFloat() / meet.maxCars.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp)),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    drawStopIndicator = {},
                )
                meet.going.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Initials(r.driver)
                        Column {
                            Text(r.driver + if (r.driver == meet.organiser) " · organiser" else "", style = MaterialTheme.typography.titleSmall)
                            if (r.car.isNotBlank()) {
                                Text(r.car, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (meet.maybe.isNotEmpty()) {
                    Text(
                        "Maybe: " + meet.maybe.joinToString { it.driver },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // The QR code is the invite link, so only the organiser gets it, as with Invite.
            val canShowQr = (meet.demo || MeetStore.isMine(meet)) && meet.canShareInvite
            if (canShowQr) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        if (!showQr) MeetStore.refreshLinkToken(meet.id)
                        showQr = !showQr
                    }) { Text(if (showQr) "Hide QR code" else "Show QR code") }
                }
            }
            if (showQr && canShowQr) {
                InviteQr(meet.inviteLink, Modifier.align(Alignment.CenterHorizontally))
                Text("Scan to open this meet", style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.CenterHorizontally))
            }
            // Beside the QR code: the organiser can swap a link that was shared too widely.
            NewInviteLinkButton(meet)
            if (MeetStore.isMine(meet) && !meet.savedCopy) {
                InvitePastDriversButton(meet)
                var editing by remember { mutableStateOf(false) }
                TextButton(onClick = { editing = true }) { Text("Edit time, cars or notes") }
                if (editing) EditMeetDialog(meet) { editing = false }
                var confirming by remember { mutableStateOf(false) }
                TextButton(onClick = { confirming = true }) { Text("Cancel this meet", color = MaterialTheme.colorScheme.error) }
                if (confirming) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { confirming = false },
                        title = { Text("Cancel ${meet.title}?") },
                        text = { Text("It disappears for everyone, with all their answers. This can't be undone.") },
                        confirmButton = { TextButton(onClick = { MeetStore.cancel(meet.id); onBack() }) { Text("Cancel meet") } },
                        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep it") } },
                    )
                }
            }
            Text(
                "Your location is shared with this convoy only from Start convoy until you end or leave the convoy. " +
                    "Nothing is shared between meets.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
    }
}

/** The bar the main action sits in: a hairline above it, no shadow. */
@Composable
internal fun BottomBar(content: @Composable () -> Unit) {
    androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surface) {
        Column {
            androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            content()
        }
    }
}

@Composable
internal fun SectionCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = Brand.Panel,
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = hairline(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** One of the three answers: filled in its colour when chosen. */
@Composable
private fun AnswerButton(
    text: String,
    selected: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    if (selected) {
        MainButton(
            onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
        ) { Text("✓ $text", maxLines = 1) }
    } else {
        LineButton(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp)) { Text(text, maxLines = 1) }
    }
}

/** The title and status of the convoy that is running (and sharing your location), or null. */
private fun runningConvoy(convoy: ConvoyState): Pair<String, String>? =
    if (!convoy.isEnded && ConvoySession.isAnyRunning()) convoy.title to convoy.statusTitle else null

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun MeetCard(meet: Meet, onOpen: () -> Unit) {
    val mine = MeetStore.myRsvp(meet)?.status
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onOpen),
        shape = Brand.Panel,
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = hairline(),
    ) {
        RoutePreview(meet, height = 112.dp)
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            DateBlock(meet)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(meet.title, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                Text(
                    "${timeText(meet)} · ${meet.meetingPoint.name} → ${meet.destination.name}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
                // Wraps to a second line with large text.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    InvitedPill(meet)
                    val s = signals
                    when (mine) {
                        RsvpStatus.GOING -> Pill("You're going", s.togetherPill, s.onSignal)
                        RsvpStatus.MAYBE -> Pill("Maybe", s.warningSurface, s.onWarningSurface)
                        else -> {}
                    }
                    if (meet.isFull) Pill("Full", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                    else Pill("${meet.going.size}/${meet.maxCars} cars", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                    if (meet.demo) Pill("Practice", Color.Transparent, MaterialTheme.colorScheme.onSurfaceVariant, outlined = true)
                }
            }
        }
    }
}

private fun label(status: RsvpStatus) = when (status) {
    RsvpStatus.GOING -> "going"
    RsvpStatus.MAYBE -> "maybe"
    RsvpStatus.NOT_GOING -> "not going"
}

/** An invite link being checked or found wrong, a meet still loading, or one that no longer exists. */
@Composable
private fun MissingMeet(text: String, canRetry: Boolean, onRetry: () -> Unit, onBack: () -> Unit) {
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = onBack) { Text("‹ All meets") }
            Text(text)
            if (canRetry) LineButton(onClick = onRetry) { Text("Try again") }
        }
    }
}

/** Under the meets when none are shared with you yet: how meets get here. */
@Composable
private fun NoMeetsYet() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = Brand.Panel,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = hairline(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(MeetLinks.EMPTY_TITLE, style = MaterialTheme.typography.titleMedium)
            Text(MeetLinks.EMPTY_TEXT, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


/** The way into Past drives, under the meet list. */
@Composable
private fun PastDrivesRow(onOpen: () -> Unit) {
    Card(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        shape = Brand.Panel,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = hairline(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Past drives", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Who came on meets you organised",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Text("›", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

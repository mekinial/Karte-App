package com.example.regroup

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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.regroup.core.Meet
import com.example.regroup.core.MeetStore
import com.example.regroup.core.Rsvp
import com.example.regroup.core.RsvpStatus
import java.text.DateFormat
import java.util.Date

private fun whenText(meet: Meet): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(meet.startsAtEpochMs))

@Composable
fun MeetListScreen(onOpen: (String) -> Unit, onCreate: () -> Unit) {
    val meets by MeetStore.meets.collectAsStateWithLifecycle()
    val account by MeetStore.account.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    if (editing || account.needsProfile) ProfileDialog(account) { editing = false }
    Scaffold(
        floatingActionButton = { ExtendedFloatingActionButton(onClick = onCreate) { Text("New meet") } },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Upcoming meets", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(vertical = 12.dp).weight(1f))
                    if (account.online) TextButton(onClick = { MeetStore.refresh() }) { Text("Refresh") }
                }
                AccountBar(account) { editing = true }
            }
            items(meets, key = { it.id }) { meet ->
                MeetCard(meet) { onOpen(meet.id) }
            }
        }
    }
}

@Composable
fun MeetDetailScreen(meetId: String, onBack: () -> Unit, onStartConvoy: (Meet) -> Unit) {
    val meets by MeetStore.meets.collectAsStateWithLifecycle()
    val account by MeetStore.account.collectAsStateWithLifecycle()
    val me = account.me.name
    // Fresh answers each time the page opens (others may have replied since).
    LaunchedEffect(meetId) { MeetStore.refresh() }
    val meet = meets.firstOrNull { it.id == meetId }
    if (meet == null) {
        MissingMeet(account.online, onBack)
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

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(onClick = onBack) { Text("‹ All meets") }
            Text(meet.title, style = MaterialTheme.typography.headlineSmall)
            Text("${whenText(meet)} · organised by ${meet.organiser}")
            TextButton(onClick = {
                // The phone's calendar app adds it; Regroup needs no calendar permission.
                val add = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, meet.title)
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, meet.startsAtEpochMs)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, meet.estimatedEndEpochMs)
                    .putExtra(CalendarContract.Events.EVENT_LOCATION, meet.meetingPoint.name)
                    .putExtra(CalendarContract.Events.DESCRIPTION, meet.calendarNotes)
                runCatching { context.startActivity(add) }
                    .onFailure { Toast.makeText(context, "No calendar app found", Toast.LENGTH_SHORT).show() }
            }) { Text("Add to calendar") }
            if (meet.notes.isNotBlank()) Text(meet.notes, style = MaterialTheme.typography.bodyMedium)
            if (meet.demo) Text("Practice meet: only on this phone, and its convoy is simulated.", style = MaterialTheme.typography.bodySmall)

            HorizontalDivider()
            Text("Route · ${meet.routeSummary}", fontWeight = FontWeight.Bold)
            Text("Meet at: ${meet.meetingPoint.name}")
            meet.stops.forEach { Text("Stop: ${it.name}") }
            Text("Finish: ${meet.destination.name}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { NavigationHandoff.openWaze(context, meet.meetingPoint.location) }) { Text("Waze to start") }
                OutlinedButton(onClick = { NavigationHandoff.openGoogleMaps(context, meet.meetingPoint.location) }) { Text("Maps to start") }
            }

            HorizontalDivider()
            Text("Are you coming?", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = mine == RsvpStatus.GOING,
                    enabled = MeetStore.canIGo(meet),
                    onClick = { answer(RsvpStatus.GOING) },
                    label = { Text(if (MeetStore.canIGo(meet)) "Going" else "Full") },
                )
                FilterChip(selected = mine == RsvpStatus.MAYBE, onClick = { answer(RsvpStatus.MAYBE) }, label = { Text("Maybe") })
                FilterChip(selected = mine == RsvpStatus.NOT_GOING, onClick = { answer(RsvpStatus.NOT_GOING) }, label = { Text("Can't make it") })
            }

            Text("${meet.going.size} of ${meet.maxCars} cars going", fontWeight = FontWeight.Bold)
            meet.going.forEach { Text("${it.driver} · ${it.car}") }
            if (meet.maybe.isNotEmpty()) {
                Text("Maybe: " + meet.maybe.joinToString { it.driver }, style = MaterialTheme.typography.bodySmall)
            }

            HorizontalDivider()
            Row {
                // A shared meet's convoy is for drivers who are going; practice meets can be watched.
                Button(enabled = meet.demo || mine == RsvpStatus.GOING, onClick = { onStartConvoy(meet) }) { Text("Start convoy") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = {
                    val text = "Join \"${meet.title}\" on Regroup: ${meet.inviteLink}"
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                    context.startActivity(Intent.createChooser(send, "Invite drivers"))
                }) { Text("Invite") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { showQr = !showQr }) { Text(if (showQr) "Hide QR" else "QR code") }
            }
            if (showQr) {
                InviteQr(meet.inviteLink, Modifier.align(Alignment.CenterHorizontally))
                Text("Scan to open this meet", style = MaterialTheme.typography.bodySmall, modifier = Modifier.align(Alignment.CenterHorizontally))
            }
            if (MeetStore.isMine(meet)) {
                var editing by remember { mutableStateOf(false) }
                TextButton(onClick = { editing = true }) { Text("Edit time, cars or notes") }
                if (editing) EditMeetDialog(meet) { editing = false }
                var confirming by remember { mutableStateOf(false) }
                TextButton(onClick = { confirming = true }) { Text("Cancel this meet", color = androidx.compose.ui.graphics.Color(0xFFC62828)) }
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
                "Your location is shared with this convoy only from Start convoy until End convoy. " +
                    "Nothing is shared between meets.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun label(status: RsvpStatus) = when (status) {
    RsvpStatus.GOING -> "going"
    RsvpStatus.MAYBE -> "maybe"
    RsvpStatus.NOT_GOING -> "not going"
}

/** An invite link opened before the meet has loaded, or for a meet that no longer exists. */
@Composable
private fun MissingMeet(online: Boolean, onBack: () -> Unit) {
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = onBack) { Text("‹ All meets") }
            Text(if (online) "This meet isn't listed. It may have been cancelled." else "Loading this meet…")
            if (online) OutlinedButton(onClick = { MeetStore.refresh() }) { Text("Try again") }
        }
    }
}

@Composable
private fun MeetCard(meet: Meet, onOpen: () -> Unit) {
    val mine = MeetStore.myRsvp(meet)?.status
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onOpen),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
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
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    val s = signals
                    when (mine) {
                        RsvpStatus.GOING -> Pill("You're going", s.together, s.onSignal)
                        RsvpStatus.MAYBE -> Pill("Maybe", s.warningSurface, s.onWarningSurface)
                        else -> {}
                    }
                    if (meet.isFull) Pill("Full", s.cutOff.copy(alpha = 0.15f), s.cutOff)
                    else Pill("${meet.going.size}/${meet.maxCars} cars", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                    if (meet.demo) Pill("Practice", Color.Transparent, MaterialTheme.colorScheme.onSurfaceVariant, outlined = true)
                }
            }
        }
    }
}

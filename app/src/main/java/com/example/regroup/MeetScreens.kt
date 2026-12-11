package com.example.regroup

import android.content.Intent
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.regroup.core.ConvoySimulator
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
    Scaffold(
        floatingActionButton = { ExtendedFloatingActionButton(onClick = onCreate) { Text("New meet") } },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text("Upcoming meets", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(vertical = 12.dp))
            }
            items(meets, key = { it.id }) { meet ->
                Card(Modifier.fillMaxWidth().clickable { onOpen(meet.id) }) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(meet.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Text(whenText(meet), style = MaterialTheme.typography.bodyMedium)
                        Text("From ${meet.meetingPoint.name} to ${meet.destination.name}", style = MaterialTheme.typography.bodySmall)
                        val spots = if (meet.isFull) "Full" else "${meet.spotsLeft} spots left"
                        val mine = meet.rsvpOf(ConvoySimulator.ME)?.status?.let { " · You: ${label(it)}" }.orEmpty()
                        Text("${meet.going.size} going · $spots$mine", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
fun MeetDetailScreen(meetId: String, onBack: () -> Unit, onStartConvoy: (Meet) -> Unit) {
    val meets by MeetStore.meets.collectAsStateWithLifecycle()
    val meet = meets.firstOrNull { it.id == meetId } ?: return
    val context = LocalContext.current
    val mine = meet.rsvpOf(ConvoySimulator.ME)?.status
    var showQr by remember { mutableStateOf(false) }

    fun answer(status: RsvpStatus) {
        val ok = MeetStore.rsvp(meet.id, Rsvp(ConvoySimulator.ME, "My car", status))
        if (!ok) Toast.makeText(context, "This meet is full", Toast.LENGTH_SHORT).show()
    }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(onClick = onBack) { Text("‹ All meets") }
            Text(meet.title, style = MaterialTheme.typography.headlineSmall)
            Text("${whenText(meet)} · organised by ${meet.organiser}")
            if (meet.notes.isNotBlank()) Text(meet.notes, style = MaterialTheme.typography.bodyMedium)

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
                    enabled = meet.canGo(ConvoySimulator.ME),
                    onClick = { answer(RsvpStatus.GOING) },
                    label = { Text(if (meet.canGo(ConvoySimulator.ME)) "Going" else "Full") },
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
                Button(onClick = { onStartConvoy(meet) }) { Text("Start convoy") }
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

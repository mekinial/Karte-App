package com.example.regroup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.regroup.core.DriverAttendance
import com.example.regroup.core.MeetStore
import com.example.regroup.core.PastDrive
import kotlinx.coroutines.suspendCancellableCoroutine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

/** The organiser's past drives: for each meet you ran, who came and who reached the finish. */
@Composable
fun PastDrivesScreen(onBack: () -> Unit) {
    var drives by remember { mutableStateOf<List<PastDrive>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(tries) {
        problem = null
        val (list, error) = suspendCancellableCoroutine { cont ->
            MeetStore.loadPastDrives { list, error -> cont.resume(list to error) }
        }
        drives = list ?: drives
        problem = error
    }
    Scaffold { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).readableWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            item {
                TextButton(onClick = onBack, modifier = Modifier.padding(top = 4.dp)) { Text("‹ All meets") }
                Text("Past drives", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Who came on meets you organised",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            val list = drives
            when {
                problem != null && list == null -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(problem!!, style = MaterialTheme.typography.bodyLarge)
                        OutlinedButton(onClick = { tries++ }) { Text("Try again") }
                    }
                }
                list == null -> item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                list.isEmpty() -> item {
                    SectionCard {
                        Text("No past drives yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Once a meet you organise has started, it shows here with who drove and who reached the finish.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> items(list, key = { it.meetId }) { drive ->
                    PastDriveCard(drive, expanded = drive.meetId in open) {
                        open = if (drive.meetId in open) open - drive.meetId else open + drive.meetId
                    }
                }
            }
        }
    }
}

@Composable
private fun PastDriveCard(drive: PastDrive, expanded: Boolean, onToggle: () -> Unit) {
    val signals = LocalSignals.current
    Card(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth(),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()).format(Date(drive.startsAtEpochMs)).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(drive.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    drive.headline,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (drive.convoyStarted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    drive.detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (drive.came.isNotEmpty() || drive.noShows.isNotEmpty()) {
                    Text(
                        if (expanded) "Hide" else "Who",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (expanded) {
                HorizontalDivider()
                if (drive.came.isNotEmpty()) {
                    Label("Came")
                    drive.came.forEach { DriverRow(it, signals.together) }
                }
                if (drive.noShows.isNotEmpty()) {
                    Label("Said going, didn't come")
                    drive.noShows.forEach { name ->
                        PersonRow(name, "", dot = MaterialTheme.colorScheme.outline, note = "No show")
                    }
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun DriverRow(d: DriverAttendance, arrivedColor: Color) {
    PersonRow(
        d.name,
        d.car,
        dot = if (d.arrived) arrivedColor else LocalSignals.current.gathering,
        note = if (d.arrived) "Reached the finish" else "Didn't reach the finish",
    )
}

@Composable
private fun PersonRow(name: String, car: String, dot: Color, note: String) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "$name, $note" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).background(dot, CircleShape))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (car.isNotBlank()) {
                Text(car, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

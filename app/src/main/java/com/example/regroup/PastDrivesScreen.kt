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
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.regroup.core.DriverAttendance
import com.example.regroup.core.MeetStore
import com.example.regroup.core.PastDrive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** The organiser's past drives: for each meet you ran, who came and who reached the finish. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PastDrivesScreen(onBack: () -> Unit) {
    var drives by remember { mutableStateOf<List<PastDrive>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var pulled by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(tries) {
        // Try again clears the error and shows the spinner (or the pull indicator) until the answer comes.
        problem = null
        loading = true
        val (list, error) = suspendCancellableCoroutine { cont ->
            MeetStore.loadPastDrives { list, error -> cont.resume(list to error) }
        }
        drives = list ?: drives
        problem = error
        loading = false
        pulled = false
    }
    Scaffold { padding ->
        // Pull down to load again, as on iPhone.
        PullToRefreshBox(
            isRefreshing = pulled && loading,
            onRefresh = { pulled = true; tries++ },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                Modifier.fillMaxSize().readableWidth().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                item {
                    TextButton(onClick = onBack, modifier = Modifier.padding(top = 4.dp).heightIn(min = 48.dp)) { Text("‹ All meets") }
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
                            OutlinedButton(onClick = { tries++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Try again") }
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
}

@Composable
private fun PastDriveCard(drive: PastDrive, expanded: Boolean, onToggle: () -> Unit) {
    val signals = LocalSignals.current
    // With large text the headline gets its own line, so the meet's name isn't squeezed to a sliver.
    val largeText = LocalDensity.current.fontScale >= 1.3f
    val headline: @Composable () -> Unit = {
        Text(
            drive.headline,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            // Green only when everyone who drove reached the finish (green means "together").
            color = if (drive.headlineIsGood) signals.together else MaterialTheme.colorScheme.onSurface,
        )
    }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    // A card with nobody to show isn't a button at all (not a "disabled" one for TalkBack to announce).
    Card(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape)
            .then(
                if (drive.hasPeople) {
                    Modifier.clickable(onClickLabel = drive.spokenHint(expanded), role = Role.Button, onClick = onToggle)
                } else {
                    Modifier
                },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = drive.spokenLabel
                if (drive.hasPeople) stateDescription = if (expanded) "Expanded" else "Collapsed"
            },
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        drive.dateText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(drive.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (!largeText) {
                    Spacer(Modifier.width(12.dp))
                    headline()
                }
            }
            if (largeText) headline()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    drive.detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (drive.hasPeople) {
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
                    drive.came.forEach { DriverRow(it, signals.together, signals.spread) }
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
        modifier = Modifier.padding(top = 4.dp).semantics { heading() },
    )
}

@Composable
private fun DriverRow(d: DriverAttendance, arrivedColor: Color, missedColor: Color) {
    PersonRow(
        d.name,
        d.car,
        // Amber: the driver came but didn't reach the finish (the "watch the gap" colour).
        dot = if (d.arrived) arrivedColor else missedColor,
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

package com.mekinial.karte

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mekinial.karte.core.GpxRoute
import com.mekinial.karte.core.KnownPlaces
import com.mekinial.karte.core.LatLng
import com.mekinial.karte.core.MeetDraft
import com.mekinial.karte.core.StartTimes
import com.mekinial.karte.core.MeetStore
import com.mekinial.karte.core.Place
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** The organiser's form for a new meet. Places come from a fixed list until there is place search. */
@Composable
fun CreateMeetScreen(onCancel: () -> Unit, onCreated: (String) -> Unit) {
    // What was typed survives Android closing the app in the background (the GPX file picker can cause that).
    var title by rememberSaveable { mutableStateOf("") }
    var daysAhead by rememberSaveable { mutableIntStateOf(1) }
    var minuteOfDay by rememberSaveable { mutableIntStateOf(7 * 60) }
    var start by remember { mutableStateOf<Place?>(null) }
    var stop by remember { mutableStateOf<Place?>(null) }
    var finish by remember { mutableStateOf<Place?>(null) }
    var via by remember { mutableStateOf<List<LatLng>>(emptyList()) }
    var loaded by remember { mutableStateOf<GpxRoute?>(null) }
    var maxCars by rememberSaveable { mutableIntStateOf(10) }
    var notes by rememberSaveable { mutableStateOf("") }
    var tried by remember { mutableStateOf(false) }

    val startsAt = startTime(daysAhead, minuteOfDay)
    val draft = MeetDraft(title, startsAt, start, finish, listOfNotNull(stop), maxCars, notes, via, loaded)
    val problems = draft.problems(System.currentTimeMillis())

    Scaffold(
        // The main action stays at the bottom of the screen, within thumb reach, as on the meet page.
        bottomBar = {
            androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().imePadding().readableWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (tried) problems.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    Button(
                        onClick = {
                            tried = true
                            MeetStore.create(draft, MeetStore.myName(), MeetStore.myCar(), System.currentTimeMillis())?.let { onCreated(it.id) }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) { Text("Create meet", style = MaterialTheme.typography.titleMedium) }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).readableWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = onCancel, modifier = Modifier.padding(top = 8.dp)) { Text("Cancel") }
            Text("New meet", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

            OutlinedTextField(title, { title = it.take(80) }, label = { Text("Name") }, singleLine = true, isError = tried && title.isBlank(), modifier = Modifier.fillMaxWidth())

            // The same cards as the meet page: when, where, then the details.
            SectionCard {
                SectionLabel("When")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..14).forEach { d ->
                        FilterChip(selected = daysAhead == d, onClick = { daysAhead = d }, label = { Text(dayLabel(d)) })
                    }
                }
                // 15-minute steps, as the iPhone's time picker.
                Stepper("Start time", StartTimes.label(minuteOfDay), onMinus = { minuteOfDay = StartTimes.step(minuteOfDay, -1) }, onPlus = { minuteOfDay = StartTimes.step(minuteOfDay, 1) })
            }
            SectionCard {
                SectionLabel("Route")
                PlacePicker("Meet at", start, missing = tried && start == null) { start = it }
                PlacePicker("Stop on the way (optional)", stop, optional = true) { stop = it }
                PlacePicker("Finish", finish, finish = true, missing = tried && finish == null) { finish = it }
                RouteShaper(start, listOfNotNull(stop), finish, via, { via = it }, loaded, { loaded = it })
            }
            SectionCard {
                SectionLabel("Cars and notes")
                Stepper(
                    "Car limit",
                    "$maxCars",
                    onMinus = { maxCars = (maxCars - 1).coerceAtLeast(MeetDraft.MIN_CARS) },
                    onPlus = { maxCars = (maxCars + 1).coerceAtMost(MeetDraft.MAX_CARS) },
                )
                OutlinedTextField(notes, { notes = it.take(500) }, label = { Text("Notes for drivers") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onMinus, modifier = Modifier.semantics { contentDescription = "$label, less" }) { Text("–") }
        Text(value, style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = onPlus, modifier = Modifier.semantics { contentDescription = "$label, more" }) { Text("+") }
    }
}

/** One place on the route, with the same dot as the meet page's route list. Tap to choose. */
@Composable
private fun PlacePicker(label: String, chosen: Place?, optional: Boolean = false, finish: Boolean = false, missing: Boolean = false, onPick: (Place?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Box {
            androidx.compose.material3.Surface(
                onClick = { open = true },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                // Still to be chosen after Create meet was tapped: outlined in red, as the Name field.
                border = if (missing) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.error)
                else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(if (optional) 10.dp else 14.dp).clip(androidx.compose.foundation.shape.CircleShape)
                            .background(if (finish) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary),
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.width(if (optional) 16.dp else 14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                        Text(
                            chosen?.name ?: if (optional) "None" else "Choose a place",
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (chosen == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(if (chosen == null) "Choose" else "Change", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                if (optional) DropdownMenuItem(text = { Text("No stop") }, onClick = { onPick(null); open = false })
                KnownPlaces.all.forEach { place ->
                    DropdownMenuItem(text = { Text(place.name) }, onClick = { onPick(place); open = false })
                }
            }
        }
    }
}

private fun startTime(daysAhead: Int, minuteOfDay: Int): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, daysAhead)
    set(Calendar.HOUR_OF_DAY, minuteOfDay / 60)
    set(Calendar.MINUTE, minuteOfDay % 60)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun dayLabel(daysAhead: Int): String =
    if (daysAhead == 1) "Tomorrow"
    else SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(startTime(daysAhead, 12 * 60))

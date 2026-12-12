package com.example.regroup

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.regroup.core.GpxRoute
import com.example.regroup.core.KnownPlaces
import com.example.regroup.core.LatLng
import com.example.regroup.core.MeetDraft
import com.example.regroup.core.MeetStore
import com.example.regroup.core.Place
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** The organiser's form for a new meet. Places come from a fixed list until there is place search. */
@Composable
fun CreateMeetScreen(onCancel: () -> Unit, onCreated: (String) -> Unit) {
    // What was typed survives Android closing the app in the background (the GPX file picker can cause that).
    var title by rememberSaveable { mutableStateOf("") }
    var daysAhead by rememberSaveable { mutableIntStateOf(1) }
    var hour by rememberSaveable { mutableIntStateOf(7) }
    var start by remember { mutableStateOf<Place?>(null) }
    var stop by remember { mutableStateOf<Place?>(null) }
    var finish by remember { mutableStateOf<Place?>(null) }
    var via by remember { mutableStateOf<List<LatLng>>(emptyList()) }
    var loaded by remember { mutableStateOf<GpxRoute?>(null) }
    var maxCars by rememberSaveable { mutableIntStateOf(10) }
    var notes by rememberSaveable { mutableStateOf("") }
    var tried by remember { mutableStateOf(false) }

    val startsAt = startTime(daysAhead, hour)
    val draft = MeetDraft(title, startsAt, start, finish, listOfNotNull(stop), maxCars, notes, via, loaded)
    val problems = draft.problems(System.currentTimeMillis())

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).readableWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            Text("New meet", style = MaterialTheme.typography.headlineSmall)

            OutlinedTextField(title, { title = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Text("Day", fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..14).forEach { d ->
                    FilterChip(selected = daysAhead == d, onClick = { daysAhead = d }, label = { Text(dayLabel(d)) })
                }
            }
            Stepper("Start time", hourLabel(hour), onMinus = { hour = (hour + 23) % 24 }, onPlus = { hour = (hour + 1) % 24 })

            PlacePicker("Meet at", start) { start = it }
            PlacePicker("Stop on the way (optional)", stop, optional = true) { stop = it }
            PlacePicker("Finish", finish) { finish = it }
            RouteShaper(start, listOfNotNull(stop), finish, via, { via = it }, loaded, { loaded = it })

            Stepper(
                "Most cars",
                "$maxCars",
                onMinus = { maxCars = (maxCars - 1).coerceAtLeast(MeetDraft.MIN_CARS) },
                onPlus = { maxCars = (maxCars + 1).coerceAtMost(MeetDraft.MAX_CARS) },
            )
            OutlinedTextField(notes, { notes = it }, label = { Text("Notes for drivers") }, modifier = Modifier.fillMaxWidth(), minLines = 2)

            if (tried) problems.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    tried = true
                    MeetStore.create(draft, MeetStore.myName(), MeetStore.myCar(), System.currentTimeMillis())?.let { onCreated(it.id) }
                },
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(bottom = 0.dp),
            ) { Text("Create meet", style = MaterialTheme.typography.titleMedium) }
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onMinus) { Text("–") }
        Text(value, style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = onPlus) { Text("+") }
    }
}

@Composable
private fun PlacePicker(label: String, chosen: Place?, optional: Boolean = false, onPick: (Place?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, fontWeight = FontWeight.Bold)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                Text(chosen?.name ?: "Choose a place")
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

private fun startTime(daysAhead: Int, hour: Int): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, daysAhead)
    set(Calendar.HOUR_OF_DAY, hour)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun dayLabel(daysAhead: Int): String =
    if (daysAhead == 1) "Tomorrow"
    else SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(startTime(daysAhead, 12))

private fun hourLabel(hour: Int): String = when {
    hour == 0 -> "12 am"
    hour < 12 -> "$hour am"
    hour == 12 -> "12 pm"
    else -> "${hour - 12} pm"
}

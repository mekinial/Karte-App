package com.example.regroup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.regroup.core.Meet
import com.example.regroup.core.MeetStore
import java.text.DateFormat
import java.util.Date

private const val HOUR_MS = 60 * 60 * 1000L

/** Lets the organiser move a meet, change how many cars can come, or update the notes. */
@Composable
fun EditMeetDialog(meet: Meet, onDone: () -> Unit) {
    var startsAt by remember { mutableLongStateOf(meet.startsAtEpochMs) }
    var maxCars by remember { mutableIntStateOf(meet.maxCars) }
    var notes by remember { mutableStateOf(meet.notes) }
    val problems = MeetStore.editProblems(meet, startsAt, maxCars, System.currentTimeMillis())

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Edit ${meet.title}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(startsAt)), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { startsAt -= 24 * HOUR_MS }) { Text("−1 day") }
                    OutlinedButton(onClick = { startsAt += 24 * HOUR_MS }) { Text("+1 day") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { startsAt -= HOUR_MS / 2 }) { Text("−30 min") }
                    OutlinedButton(onClick = { startsAt += HOUR_MS / 2 }) { Text("+30 min") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Most cars")
                    OutlinedButton(onClick = { maxCars-- }) { Text("–") }
                    Text("$maxCars")
                    OutlinedButton(onClick = { maxCars++ }) { Text("+") }
                }
                OutlinedTextField(notes, { notes = it.take(500) }, label = { Text("Notes for drivers") }, modifier = Modifier.fillMaxWidth())
                problems.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                Text("Everyone going sees the change straight away.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = problems.isEmpty(),
                onClick = { if (MeetStore.edit(meet.id, startsAt, maxCars, notes, System.currentTimeMillis())) onDone() },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

package com.example.regroup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.regroup.core.Account
import com.example.regroup.core.MeetStore

/** Who you are to other drivers, and whether the app is online. Sits at the top of the meet list. */
@Composable
fun AccountBar(account: Account, onEdit: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val car = account.me.car.ifBlank { "no car set" }
                Text("Driving as ${account.me.name} · $car", style = MaterialTheme.typography.bodyMedium)
                val status = when {
                    account.notice != null -> account.notice!!
                    account.online -> "Online: meets are shared with other drivers"
                    account.needsProfile -> "Add your name to see and share meets"
                    else -> "Connecting…"
                }
                Text(status, style = MaterialTheme.typography.bodySmall, color = if (account.notice != null) Color(0xFFC62828) else Color.Unspecified)
            }
            TextButton(onClick = onEdit) { Text("Change") }
            if (account.notice != null && !account.online) TextButton(onClick = { MeetStore.connect() }) { Text("Retry") }
        }
    }
}

/** Asks for the name and car other drivers will see. */
@Composable
fun ProfileDialog(account: Account, onDone: () -> Unit) {
    var name by remember { mutableStateOf(if (account.needsProfile) "" else account.me.name) }
    var car by remember { mutableStateOf(if (account.needsProfile) "" else account.me.car) }
    AlertDialog(
        onDismissRequest = { if (!account.needsProfile) onDone() },
        title = { Text("Your name and car") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Other drivers in your meets see these.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(car, { car = it.take(60) }, label = { Text("Car (optional)") }, singleLine = true)
                if (account.online && !account.needsProfile) {
                    var confirming by remember { mutableStateOf(false) }
                    TextButton(onClick = { confirming = true }) { Text("Delete my data", color = androidx.compose.ui.graphics.Color(0xFFC62828)) }
                    if (confirming) {
                        AlertDialog(
                            onDismissRequest = { confirming = false },
                            title = { Text("Delete your data?") },
                            text = {
                                Text(
                                    "This deletes your name and car, your answers, and the meets you organise " +
                                        "(for everyone going). It can't be undone.",
                                )
                            },
                            confirmButton = { TextButton(onClick = { MeetStore.deleteMyData(); confirming = false; onDone() }) { Text("Delete") } },
                            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep it") } },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                MeetStore.saveProfile(name, car)
                onDone()
            }) { Text("Save") }
        },
        dismissButton = { if (!account.needsProfile) TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

package com.mekinial.karte

import com.mekinial.karte.core.KarteIcon
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import com.mekinial.karte.core.Account
import com.mekinial.karte.core.MeetStore

/** Who you are to other drivers, and whether the app is online. Sits at the top of the meet list. */
@Composable
fun AccountBar(account: Account, onEdit: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = Brand.Panel,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background),
        border = hairline(),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
            Box {
                Initials(account.me.name, size = 40)
                // Online dot: green when meets are shared, grey while connecting or offline.
                Box(
                    Modifier.align(Alignment.BottomEnd).size(12.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(MaterialTheme.colorScheme.background).padding(2.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (account.online) signals.together else signals.ended),
                )
            }
            Column(Modifier.weight(1f)) {
                val car = account.me.car.ifBlank { "no car set" }
                Text(account.me.name, style = MaterialTheme.typography.titleSmall)
                Text(car, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // The green dot already says "online"; words only when something needs saying.
                val status = when {
                    account.notice != null -> account.notice!!
                    account.online -> null
                    account.needsProfile -> "Add your name to see and share meets"
                    else -> "Connecting…"
                }
                if (status != null) {
                    Text(status, style = MaterialTheme.typography.bodySmall, color = if (account.notice != null) MaterialTheme.colorScheme.error else Color.Unspecified)
                }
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
    var body by remember { mutableStateOf(com.mekinial.karte.core.MyCarLook.pickedBody()) }
    var paint by remember { mutableStateOf(com.mekinial.karte.core.MyCarLook.pickedPaint()) }
    AlertDialog(
        onDismissRequest = { if (!account.needsProfile) onDone() },
        title = { Text("Your name and car") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Other drivers in your meets see these.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(car, { car = it.take(60) }, label = { Text("Car (optional)") }, singleLine = true)
                CarLookPicker(car, body, paint) { b, p -> body = b; paint = p }
                KeepAccountSection(account, onSwitched = onDone)
                if (account.online && !account.needsProfile) {
                    var confirming by remember { mutableStateOf(false) }
                    TextButton(onClick = { confirming = true }) { Text("Delete my data", color = MaterialTheme.colorScheme.error) }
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
                com.mekinial.karte.core.MyCarLook.save(body, paint)
                onDone()
            }) { Text("Save") }
        },
        dismissButton = { if (!account.needsProfile) TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

/**
 * The first thing a new driver sees: what Karte is, in three lines, then their name and car.
 * Replaces the bare name prompt, so nobody lands on a list of meets with no idea what this is.
 */
@Composable
fun WelcomeScreen() {
    var name by remember { mutableStateOf("") }
    var car by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState()).systemBarsPadding().imePadding().readableWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(88.dp).clip(Brand.Panel).background(androidx.compose.ui.res.colorResource(R.color.ic_launcher_background)),
        ) {
            Image(
                painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().scale(1.5f), // as launchers crop it
            )
        }
        Text("Karte", style = MaterialTheme.typography.displaySmall)
        Text("Drive together. Nobody lost.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            WelcomePoint(KarteIcon.PIN, "Plan a meet", "Meeting point, stops and finish. Friends answer Going, Maybe or Can't.")
            WelcomePoint(KarteIcon.CAR, "See the whole convoy", "Every car on one map, and a warning the moment someone falls behind.")
            WelcomePoint(KarteIcon.LOCK, "Private", "No sign-up. Your location goes only to your convoy, and is never stored.")
        }
        Text("What should other drivers call you?", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(name, { name = it.take(40) }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(car, { car = it.take(60) }, label = { Text("Your car (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        MainButton(
            onClick = { MeetStore.saveProfile(name.trim(), car.trim()) },
            enabled = name.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) { Text("Let's go", fontSize = 16.sp) }
        var recovering by remember { mutableStateOf(false) }
        GetAccountBackButton { recovering = true }
        if (recovering) EmailCodeDialog(EmailFlow.RECOVER, onDismiss = { recovering = false }) { recovering = false }
    }
}

@Composable
private fun WelcomePoint(icon: KarteIcon, title: String, body: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(44.dp).clip(Brand.Control).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { KarteIconImage(icon, size = 22.dp, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

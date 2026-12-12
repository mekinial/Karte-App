package com.example.regroup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.example.regroup.core.Meet
import com.example.regroup.core.MeetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * "Invite past drivers" on an upcoming meet's page, for its organiser: invites everyone who came
 * on their earlier drives. A quiet outlined button, so it doesn't compete with Start convoy.
 */
@Composable
fun InvitePastDriversButton(meet: Meet) {
    if (!MeetStore.canInvitePastDrivers(meet, System.currentTimeMillis())) return
    var sending by remember(meet.id) { mutableStateOf(false) }
    var result by remember(meet.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(
            enabled = !sending,
            onClick = {
                sending = true
                result = null
                MeetStore.invitePastDrivers(meet.id) { text ->
                    scope.launch(Dispatchers.Main) {
                        result = text
                        sending = false
                    }
                }
            },
        ) { Text(if (sending) "Inviting…" else "Invite past drivers") }
        result?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "Invited by Aisha", in the accent colour, on a meet you were invited to and haven't answered. */
@Composable
fun InvitedPill(meet: Meet) {
    val label = MeetStore.invitedLabel(meet) ?: return
    Pill(label, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
}

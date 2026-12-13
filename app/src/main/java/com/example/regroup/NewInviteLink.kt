package com.example.regroup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.example.regroup.core.Meet
import com.example.regroup.core.MeetLinks
import com.example.regroup.core.MeetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * "Make a new invite link" beside Show QR code, for the organiser of a shared meet whose link was
 * shared too widely. A quiet text button behind a confirm dialog; afterwards Invite and the QR code
 * use the new link (the store swaps it on the meet). The same words as on iPhone ([MeetLinks]).
 */
@Composable
fun NewInviteLinkButton(meet: Meet) {
    if (!MeetStore.canMakeNewLink(meet)) return
    var confirming by remember(meet.id) { mutableStateOf(false) }
    var making by remember(meet.id) { mutableStateOf(false) }
    var result by remember(meet.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(enabled = !making, onClick = { confirming = true }) {
            Text(if (making) MeetLinks.NEW_LINK_BUSY else MeetLinks.NEW_LINK)
        }
        result?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(MeetLinks.NEW_LINK_CONFIRM_TITLE) },
            text = { Text(MeetLinks.NEW_LINK_CONFIRM_TEXT) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    making = true
                    result = null
                    MeetStore.makeNewLink(meet.id) { text ->
                        scope.launch(Dispatchers.Main) {
                            result = text
                            making = false
                        }
                    }
                }) { Text(MeetLinks.NEW_LINK_CONFIRM) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(MeetLinks.NEW_LINK_CANCEL) } },
        )
    }
}

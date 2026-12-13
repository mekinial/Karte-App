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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.regroup.core.Meet
import com.example.regroup.core.MeetLinks
import com.example.regroup.core.MeetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * "Make a new invite link" beside Show QR code, for the organiser of a shared meet whose link was
 * shared too widely. A quiet text button behind a confirm dialog; afterwards Invite and the QR code
 * use the new link (the store swaps it on the meet). The same words, and the same red confirm
 * button (it breaks the old link), as on iPhone ([MeetLinks]).
 */
@Composable
fun NewInviteLinkButton(meet: Meet) {
    // Collected, so going offline or online redraws it.
    val account by MeetStore.account.collectAsStateWithLifecycle()
    if (!MeetLinks.canMakeNew(meet, MeetStore.isMine(meet), account.online)) return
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
                }) { Text(MeetLinks.NEW_LINK_CONFIRM, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(MeetLinks.NEW_LINK_CANCEL) } },
        )
    }
}

package com.example.regroup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.regroup.core.Account
import com.example.regroup.core.AccountEmail
import com.example.regroup.core.AccountLink
import com.example.regroup.core.ConvoySession
import com.example.regroup.core.MeetStore
import kotlinx.coroutines.launch

/** Linking an email to the account on this phone, or getting another account back with one. */
enum class EmailFlow { KEEP, RECOVER }

/**
 * In the profile dialog: whether the account is linked to an email, "Keep my account" when it
 * isn't, and "Get it back" for an account from another phone. [onSwitched] runs after getting
 * another account back (the dialog's name and car are then out of date).
 */
@Composable
fun KeepAccountSection(account: Account, onSwitched: () -> Unit) {
    var flow by remember { mutableStateOf<EmailFlow?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (account.isLinked) {
            Text("✓ Linked to ${account.maskedEmail}", style = MaterialTheme.typography.titleSmall, color = signals.together)
            Text(
                "You can get this account back on a new phone with this email.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SignOutOtherPhonesButton()
        } else if (account.online && !account.needsProfile) {
            OutlinedButton(onClick = { flow = EmailFlow.KEEP }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Keep my account")
            }
            Text(
                "Link an email so you can get your meets back if you lose this phone. No password.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        GetAccountBackButton { flow = EmailFlow.RECOVER }
    }
    flow?.let { f ->
        EmailCodeDialog(f, onDismiss = { flow = null }) {
            flow = null
            if (f == EmailFlow.RECOVER) onSwitched()
        }
    }
}

/**
 * "Already have an account? Get it back", on the welcome screen and in the profile dialog.
 * While a convoy is running it says to end or leave it first instead.
 */
@Composable
fun GetAccountBackButton(onClick: () -> Unit) {
    // Read the convoy so this updates when one starts or ends.
    @Suppress("UNUSED_VARIABLE")
    val convoy by ConvoySession.state.collectAsState()
    if (AccountLink.convoyBlocksSwitch()) {
        Text(
            "Already have an account? End or leave the convoy first.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Already have an account? Get it back")
        }
    }
}

/** Signs this account out on every other phone, so a lost one can't use it. */
@Composable
fun SignOutOtherPhonesButton() {
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    TextButton(
        enabled = !busy,
        onClick = {
            busy = true
            scope.launch {
                result = AccountLink.signOutOtherPhonesNow() ?: "Other phones are signed out of this account."
                busy = false
            }
        },
        modifier = Modifier.heightIn(min = 48.dp),
    ) { Text("Sign out other phones") }
    result?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

/**
 * The steps of either flow: type an email, then the code that was mailed to it. Getting an
 * account back first says what the account on this phone would leave behind, and afterwards
 * offers to sign out other phones (a lost one).
 */
@Composable
fun EmailCodeDialog(flow: EmailFlow, onDismiss: () -> Unit, onFinished: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var codeSent by remember { mutableStateOf(false) }
    var recovered by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val warning = remember(flow) { if (flow == EmailFlow.RECOVER) AccountLink.leaveBehindWarning() else null }
    val scope = rememberCoroutineScope()

    fun send() {
        if (busy || !AccountEmail.looksValid(email)) return
        busy = true
        problem = null
        scope.launch {
            val p = if (flow == EmailFlow.KEEP) AccountLink.sendLinkCodeNow(email) else AccountLink.sendRecoveryCodeNow(email)
            busy = false
            problem = p
            when {
                p != null -> {}
                // Already linked to this email (no code needed): done.
                flow == EmailFlow.KEEP && MeetStore.currentAccount().isLinked -> onFinished()
                else -> codeSent = true
            }
        }
    }

    fun confirm() {
        if (busy || !AccountEmail.codeReady(code)) return
        busy = true
        problem = null
        scope.launch {
            val p = if (flow == EmailFlow.KEEP) AccountLink.confirmLinkCodeNow(email, code) else AccountLink.confirmRecoveryCodeNow(email, code)
            busy = false
            problem = p
            if (p == null) {
                if (flow == EmailFlow.RECOVER) recovered = true else onFinished()
            }
        }
    }

    if (recovered) {
        AlertDialog(
            onDismissRequest = onFinished,
            title = { Text("You're back in") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Your name, car and meets are loading. Lost your old phone? Sign out other phones so it can't use your account.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    SignOutOtherPhonesButton()
                }
            },
            confirmButton = { Button(onClick = onFinished, modifier = Modifier.heightIn(min = 48.dp)) { Text("Done") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (flow == EmailFlow.KEEP) "Keep my account" else "Get your account back") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!codeSent) {
                    Text(
                        if (flow == EmailFlow.KEEP) {
                            "Type your email. We'll send a 6-digit code. Your email is only for getting this account back: other drivers never see it."
                        } else {
                            "Type the email you linked to your account. We'll send a 6-digit code."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    warning?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                    OutlinedTextField(
                        email,
                        { email = it.take(254); problem = null },
                        label = { Text("Email") },
                        singleLine = true,
                        enabled = !busy,
                        textStyle = MaterialTheme.typography.bodyLarge,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Send, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text("We sent a code to ${AccountEmail.clean(email)}. Type it here.", style = MaterialTheme.typography.bodyLarge)
                    OutlinedTextField(
                        code,
                        { code = AccountEmail.cleanCode(it); problem = null },
                        label = { Text("Code") },
                        singleLine = true,
                        enabled = !busy,
                        textStyle = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 6.sp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { confirm() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "No email? Check your spam folder, or send a new code.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(enabled = !busy, onClick = { send() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Send a new code") }
                    TextButton(
                        enabled = !busy,
                        onClick = { codeSent = false; code = ""; problem = null },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Use a different email") }
                }
                problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && if (codeSent) AccountEmail.codeReady(code) else AccountEmail.looksValid(email),
                onClick = { if (codeSent) confirm() else send() },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(if (codeSent) "Confirm" else "Send code") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}

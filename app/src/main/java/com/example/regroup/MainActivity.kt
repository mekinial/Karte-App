package com.example.regroup

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.regroup.core.ConvoySession
import com.example.regroup.core.MeetStore
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Which screen the phone shows. Kept as simple state; a handful of screens don't need a navigation library. */
sealed interface PhoneScreen {
    data object Meets : PhoneScreen
    data class MeetDetail(val meetId: String) : PhoneScreen
    data object Convoy : PhoneScreen
    data object CreateMeet : PhoneScreen
}

class MainActivity : ComponentActivity() {
    private var screen by mutableStateOf<PhoneScreen>(PhoneScreen.Meets)

    // The app handles light/dark switches itself (uiMode in the manifest), so the bar icons must be
    // set again: otherwise they stay dark on a dark screen when the phone turns dark at sunset.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Draws behind the status and navigation bars, with their icons readable in light and dark.
        enableEdgeToEdge()
        // The OpenStreetMap tile servers block apps that don't identify themselves clearly.
        // Change this to the real app name and contact before release.
        // Sets up the 3D map library once, before any map is shown.
        org.maplibre.android.MapLibre.getInstance(this)
        MeetStore.load(System.currentTimeMillis())
        MeetStore.connect() // signs in as a guest the first time, then loads shared meets
        // Keeps this phone's meet reminders in step with your answers.
        lifecycleScope.launch { MeetStore.meets.collect { MeetReminders.sync(applicationContext) } }
        openFromLink(intent)
        setContent {
            RegroupTheme {
                RegroupApp(screen) { screen = it }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromLink(intent)
    }

    /** Invite links look like regroup://meet/<id>; the location notification opens the convoy. */
    private fun openFromLink(intent: Intent?) {
        if (intent?.action == ACTION_OPEN_CONVOY) {
            screen = PhoneScreen.Convoy
            return
        }
        val uri = intent?.data ?: return
        if (uri.scheme == "regroup" && uri.host == "meet") {
            val id = uri.lastPathSegment ?: return
            // A shared meet may still be loading; its page waits for it.
            screen = PhoneScreen.MeetDetail(id)
        }
    }

    companion object {
        const val ACTION_OPEN_CONVOY = "com.example.regroup.OPEN_CONVOY"
    }
}

@Composable
fun RegroupApp(screen: PhoneScreen, go: (PhoneScreen) -> Unit) {
    when (screen) {
        PhoneScreen.Meets -> MeetListScreen(onOpen = { go(PhoneScreen.MeetDetail(it)) }, onCreate = { go(PhoneScreen.CreateMeet) })
        PhoneScreen.CreateMeet -> {
            BackHandler { go(PhoneScreen.Meets) }
            CreateMeetScreen(onCancel = { go(PhoneScreen.Meets) }, onCreated = { go(PhoneScreen.MeetDetail(it)) })
        }
        is PhoneScreen.MeetDetail -> {
            BackHandler { go(PhoneScreen.Meets) }
            MeetDetailScreen(
                meetId = screen.meetId,
                onBack = { go(PhoneScreen.Meets) },
                onStartConvoy = { meet ->
                    ConvoySession.startConvoy(meet)
                    go(PhoneScreen.Convoy)
                },
            )
        }
        PhoneScreen.Convoy -> {
            BackHandler { go(PhoneScreen.Meets) }
            ConvoyScreen(onBack = { go(PhoneScreen.Meets) })
        }
    }
}

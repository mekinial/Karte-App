package com.mekinial.karte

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
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.MeetStore
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Which screen the phone shows. Kept as simple state; a handful of screens don't need a navigation library. */
sealed interface PhoneScreen {
    data object Meets : PhoneScreen
    data class MeetDetail(val meetId: String) : PhoneScreen
    data object Convoy : PhoneScreen
    data object CreateMeet : PhoneScreen
    data object PastDrives : PhoneScreen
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
        OfflineMaps.load(this)
        MeetStore.load(System.currentTimeMillis())
        MeetStore.connect() // signs in as a guest the first time, then loads shared meets
        WarningVoice.start(this) // says the driving warnings of whatever convoy runs
        KarteWidget.watch(this)
        // Keeps this phone's meet reminders in step with your answers.
        lifecycleScope.launch { MeetStore.meets.collect { MeetReminders.sync(applicationContext) } }
        lifecycleScope.launch {
            MeetStore.meets.map { meets -> meets.map { it.id } }.distinctUntilChanged().collect { RoutePictures.keepOnly(applicationContext, it) }
        }
        if (savedInstanceState == null) {
            openFromLink(intent)
        } else {
            screen = restoreScreen(savedInstanceState.getString(KEY_SCREEN))
        }
        setContent {
            KarteTheme {
                KarteApp(screen) { screen = it }
            }
        }
    }

    // A convoy started in the car with the phone locked: Android may only let sharing start from here.
    override fun onResume() {
        super.onResume()
        if (ConvoySession.wantsLocation() && !LocationShareService.running.value && hasPermission(this)) LocationShareService.start(this)
    }

    // Android may close the app while it is in the background (opening a file picker on a small phone,
    // say); coming back then shows the same screen.
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(
            KEY_SCREEN,
            when (val s = screen) {
                PhoneScreen.Meets -> "meets"
                PhoneScreen.CreateMeet -> "create"
                PhoneScreen.Convoy -> "convoy"
                PhoneScreen.PastDrives -> "past"
                is PhoneScreen.MeetDetail -> "meet:${s.meetId}"
            },
        )
    }

    private fun restoreScreen(saved: String?): PhoneScreen = when {
        saved == "create" -> PhoneScreen.CreateMeet
        saved == "past" -> PhoneScreen.PastDrives
        // After the app was closed the convoy isn't running any more, so show the list instead.
        saved == "convoy" -> if (ConvoySession.isLive || ConvoySession.isAnyRunning()) PhoneScreen.Convoy else PhoneScreen.Meets
        saved?.startsWith("meet:") == true -> PhoneScreen.MeetDetail(saved.removePrefix("meet:"))
        else -> PhoneScreen.Meets
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromLink(intent)
    }

    /** Invite links look like karte://meet/<id>?t=<token>; the location notification opens the convoy. */
    private fun openFromLink(intent: Intent?) {
        if (intent?.action == ACTION_OPEN_CONVOY) {
            // From an old notification or widget there may be none any more.
            screen = if (ConvoySession.wasStarted()) PhoneScreen.Convoy else PhoneScreen.Meets
            return
        }
        val uri = intent?.data ?: return
        // The shared code checks the link's token; the meet's page waits for it (or says the link is wrong).
        val id = MeetStore.openLink(uri.toString()) ?: return
        screen = PhoneScreen.MeetDetail(id)
    }

    companion object {
        const val ACTION_OPEN_CONVOY = "com.mekinial.karte.OPEN_CONVOY"
        private const val KEY_SCREEN = "screen"
    }
}

@Composable
fun KarteApp(screen: PhoneScreen, go: (PhoneScreen) -> Unit) {
    when (screen) {
        PhoneScreen.Meets -> MeetListScreen(
            onOpen = { go(PhoneScreen.MeetDetail(it)) },
            onCreate = { go(PhoneScreen.CreateMeet) },
            onOpenConvoy = { go(PhoneScreen.Convoy) },
            onPastDrives = { go(PhoneScreen.PastDrives) },
        )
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
                    if (!ConvoySession.isRunning(meet.id) || ConvoySession.current().isEnded) ConvoySession.startConvoy(meet)
                    go(PhoneScreen.Convoy)
                },
            )
        }
        PhoneScreen.PastDrives -> {
            BackHandler { go(PhoneScreen.Meets) }
            PastDrivesScreen(onBack = { go(PhoneScreen.Meets) })
        }
        PhoneScreen.Convoy -> {
            BackHandler { go(PhoneScreen.Meets) }
            ConvoyScreen(onBack = { go(PhoneScreen.Meets) })
        }
    }
}

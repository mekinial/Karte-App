package com.mekinial.karte

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.ConvoyState
import com.mekinial.karte.core.NoteAnnouncer
import com.mekinial.karte.core.SpokenWarnings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Says the driving warnings aloud ("Careful. Aisha stopped suddenly, 800 metres ahead"), so nobody
 * has to look at the phone: also with the screen off, or with Waze or Google Maps in front, for as
 * long as [LocationShareService] keeps the app running. Through the car's speakers when the phone is
 * connected to them. Music is lowered meanwhile. The words, and what counts as new, come from the
 * shared code ([NoteAnnouncer]), the same as on the iPhone.
 *
 * Quiet when you're only watching, when it's switched off ([SpokenWarnings]), and during a phone call.
 */
object WarningVoice {
    private val announcer = NoteAnnouncer()
    private val handler = Handler(Looper.getMainLooper())
    private var scope: CoroutineScope? = null
    private var engine: TextToSpeech? = null
    private var ready = false
    private var noVoice = false
    /** Said once the voice has started up, if that doesn't take too long to still be news. */
    private var waiting: List<Pair<String, Long>> = emptyList()
    /** The sentences still being said, and by when they should be done. */
    private val speaking = mutableSetOf<String>()
    private var doneBy = 0L
    private var readySince = 0L

    /** The voice engine can die mid-sentence and never say it's done: the music comes back up anyway. */
    private val giveUp = Runnable(::release)

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private var audio: AudioManager? = null
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()

    /** Listens to the convoy from now on. Safe to call again. */
    fun start(context: Context) {
        if (scope != null) return
        val app = context.applicationContext
        audio = app.getSystemService(AudioManager::class.java)
        scope = MainScope().also { it.launch(Dispatchers.Main) { ConvoySession.state.collect { onState(app, it) } } }
    }

    /** The switch in the driving panel. */
    fun setOn(on: Boolean) {
        SpokenWarnings.set(on)
        if (!on) {
            engine?.stop()
            release()
        }
    }

    private fun onState(context: Context, state: ConvoyState) {
        if (!ConvoySession.wasStarted()) return
        if (state.isEnded) {
            shutDown()
            noVoice = false // a voice may have been installed by the next convoy
            return
        }
        // Always asked, so what came up while it was off isn't all read out when it's switched on.
        val fresh = announcer.fresh(state, SystemClock.elapsedRealtime())
        if (state.myCarId == null || !SpokenWarnings.isOn()) return
        val urgent = fresh.any { it.urgent }
        fresh.mapNotNull { it.spoken }.take(MAX_AT_ONCE).forEachIndexed { i, text -> say(context, text, interrupt = urgent && i == 0) }
    }

    private fun say(context: Context, text: String, interrupt: Boolean) {
        if (noVoice) return
        val voice = engine
        if (voice == null || !ready) {
            waiting = waiting + (text to SystemClock.elapsedRealtime())
            if (voice == null) startEngine(context)
            return
        }
        // Refused during a phone call: the note on the screen (and its buzz) has to do.
        if (audio?.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        val now = SystemClock.elapsedRealtime()
        if (interrupt) speaking.clear()
        if (speaking.isEmpty()) doneBy = now
        val id = "warning-${SystemClock.elapsedRealtimeNanos()}"
        speaking += id
        doneBy = maxOf(doneBy, now) + 1_500L + text.length * 100L // slower than anyone reads aloud
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, doneBy - now + 2_000L)
        val mode = if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        if (voice.speak(text, mode, Bundle.EMPTY, id) == TextToSpeech.SUCCESS) return
        finished(id)
        // It worked before, so the engine was stopped or updated: start it again and say it then.
        if (now - readySince > STALE_MS) {
            shutDown()
            waiting = listOf(text to now)
            startEngine(context)
        }
    }

    private fun startEngine(context: Context) {
        engine = TextToSpeech(context) { status -> handler.post { onEngine(context, status) } }
    }

    private fun onEngine(context: Context, status: Int) {
        val voice = engine ?: return
        if (status != TextToSpeech.SUCCESS) { // no voice on this phone
            noVoice = true
            shutDown()
            return
        }
        voice.setAudioAttributes(attributes)
        // The warnings are in English, whatever the phone's language.
        voice.language = Locale.getDefault().takeIf { it.language == "en" } ?: Locale.UK
        voice.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) { handler.post { finished(id) } }

            @Deprecated("Called only by old engines")
            override fun onError(id: String?) { handler.post { finished(id) } }
            override fun onError(id: String?, code: Int) { handler.post { finished(id) } }
        })
        ready = true
        val now = SystemClock.elapsedRealtime()
        readySince = now
        waiting.filter { now - it.second < STALE_MS }.forEach { say(context, it.first, interrupt = false) }
        waiting = emptyList()
    }

    /** One sentence done: the music comes back up after the last. */
    private fun finished(id: String?) {
        // One an urgent warning cut off isn't in the list any more, so it can't bring the music up over it.
        if (speaking.remove(id) && speaking.isEmpty()) release()
    }

    private fun release() {
        speaking.clear()
        handler.removeCallbacks(giveUp)
        audio?.abandonAudioFocusRequest(focus)
    }

    private fun shutDown() {
        val voice = engine ?: return
        engine = null
        ready = false
        waiting = emptyList()
        voice.stop()
        voice.shutdown()
        release()
    }

    private const val MAX_AT_ONCE = 2
    private const val STALE_MS = 6_000L
}

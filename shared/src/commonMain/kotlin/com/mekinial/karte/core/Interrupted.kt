package com.mekinial.karte.core

import com.russhwolf.settings.Settings

/**
 * Remembers on the phone which live convoy is sharing your location, so if the app is closed
 * mid-drive (swiped away, or ended by the phone to save battery) the meet list can offer the way
 * back. Only the meet's id and the time are kept, never a position; forgotten when the convoy ends.
 */
internal object Interrupted {
    /** After this long a remembered convoy is no longer offered (convoys end by themselves after 12 h). */
    const val KEEP_MS = 12 * 60 * 60_000L
    private const val KEY = "karte-running-convoy"

    /** Where it's kept; the app's plain settings, or a map in tests. */
    var store: KeyValueStore? = null
        get() = field ?: runCatching { SettingsKeyValue(Settings()) }.getOrNull()?.also { field = it }

    fun remember(meetId: String, now: Long) {
        store?.put(KEY, "$now|$meetId")
    }

    fun forget() {
        store?.remove(KEY)
    }

    fun meetId(now: Long): String? {
        val saved = store?.get(KEY) ?: return null
        val at = saved.substringBefore('|').toLongOrNull() ?: return null
        val id = saved.substringAfter('|', "")
        return id.takeIf { it.isNotEmpty() && now - at in 0..KEEP_MS }
    }
}

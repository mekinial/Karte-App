package com.mekinial.karte.core

import com.russhwolf.settings.Settings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToLong

/**
 * Your name, car and next meets as they were when you were last online, kept on this phone so the
 * app still shows where and when to meet with no signal (a basement car park, say). They come back
 * as [Meet.savedCopy]: to look at only, until the real list loads and replaces them.
 *
 * Invite-link tokens are never written here. It's forgotten when you delete your data or switch account.
 */
internal object SavedMeets {
    private const val KEY = "karte-saved-meets"
    private const val MAX = 10
    /** Enough points for a small map; the full road line loads again with the meet. */
    private const val MAX_PATH_POINTS = 300
    private const val DAY_MS = 24 * 60 * 60_000L
    private val json = Json { ignoreUnknownKeys = true }

    /** Where it's kept; the app's plain settings, or a map in tests. */
    var store: KeyValueStore? = null
        get() = field ?: runCatching { SettingsKeyValue(Settings()) }.getOrNull()?.also { field = it }

    class Copy(val userId: String, val me: Profile, val meets: List<Meet>)

    /** Keeps the next few of [meets] (the backend's, soonest first) for the account [userId]. */
    fun save(userId: String, me: Profile, meets: List<Meet>, nowEpochMs: Long) {
        val next = meets.filter { !it.demo && it.startsAtEpochMs > nowEpochMs - DAY_MS }.sortedBy { it.startsAtEpochMs }.take(MAX)
        val text = json.encodeToString(CopyJson.serializer(), CopyJson(userId, me.name, me.car, next.map(::toJson)))
        runCatching { if (store?.get(KEY) != text) store?.put(KEY, text) }
    }

    /** The saved copy without meets that are over; null when there's none or it can't be read. */
    fun load(nowEpochMs: Long): Copy? {
        val text = runCatching { store?.get(KEY) }.getOrNull() ?: return null
        val saved = runCatching { json.decodeFromString(CopyJson.serializer(), text) }.getOrNull() ?: return null
        val meets = saved.meets.filter { it.startsAt > nowEpochMs - DAY_MS }.map { it.toMeet() }
        return Copy(saved.userId, Profile(saved.name, saved.car), meets)
    }

    fun forget() {
        runCatching { store?.remove(KEY) }
    }

    private fun toJson(m: Meet) = MeetJson(
        id = m.id,
        title = m.title,
        organiser = m.organiser,
        organiserId = m.organiserId,
        startsAt = m.startsAtEpochMs,
        meetingPoint = PlaceJson.of(m.meetingPoint),
        stops = m.stops.map(PlaceJson::of),
        destination = PlaceJson.of(m.destination),
        maxCars = m.maxCars,
        notes = m.notes,
        path = ScenicRoutes.simplify(m.path, MAX_PATH_POINTS).map { LatLngJson(short(it.lat), short(it.lng)) },
        via = m.via.map { LatLngJson(it.lat, it.lng) },
        rsvps = m.rsvps.map { RsvpJson(it.driver, it.car, it.status.name, it.userId) },
        invitedBy = m.invitedBy,
    )

    /** Five decimals: about a metre. */
    private fun short(degrees: Double) = (degrees * 100_000).roundToLong() / 100_000.0

    @Serializable
    private class CopyJson(val userId: String, val name: String, val car: String, val meets: List<MeetJson>)

    @Serializable
    private class RsvpJson(val driver: String, val car: String, val status: String, val userId: String)

    @Serializable
    private class MeetJson(
        val id: String,
        val title: String,
        val organiser: String,
        val organiserId: String,
        val startsAt: Long,
        val meetingPoint: PlaceJson,
        val stops: List<PlaceJson>,
        val destination: PlaceJson,
        val maxCars: Int,
        val notes: String,
        val path: List<LatLngJson>,
        val via: List<LatLngJson>,
        val rsvps: List<RsvpJson>,
        val invitedBy: String? = null,
    ) {
        fun toMeet() = Meet(
            id = id,
            title = title,
            organiser = organiser,
            organiserId = organiserId,
            startsAtEpochMs = startsAt,
            meetingPoint = meetingPoint.toPlace(),
            stops = stops.map { it.toPlace() },
            destination = destination.toPlace(),
            maxCars = maxCars,
            notes = notes,
            path = path.map { LatLng(it.lat, it.lng) },
            via = via.map { LatLng(it.lat, it.lng) },
            rsvps = rsvps.map { r ->
                Rsvp(r.driver, r.car, RsvpStatus.entries.firstOrNull { it.name == r.status } ?: RsvpStatus.MAYBE, r.userId)
            },
            invitedBy = invitedBy,
            savedCopy = true,
        )
    }
}

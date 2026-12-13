package com.example.regroup.core

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemoryCodeVerifierCache
import io.github.jan.supabase.auth.MemorySessionManager
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.RealtimeChannelBuilder
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.broadcast
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The project the apps talk to. The publishable key is meant to ship inside apps: what each
 * person can read or change is decided by the database's row-level security, not by the key.
 */
object BackendConfig {
    const val URL = "https://xwlijvsbjfjbcaphwgtd.supabase.co"
    const val PUBLISHABLE_KEY = "sb_publishable_gVTQLN2y5FpLGg62WvPmcg_BXo-PEM3"
}

/** Your name and car as other drivers see them. */
data class Profile(val name: String, val car: String)

/**
 * The backend (Supabase): accounts, meets and RSVPs in Postgres, and one private realtime
 * channel per live convoy. Positions only ever travel over the channel; they are never stored.
 *
 * Accounts are guest (anonymous) sign-ins for now, kept on the phone between launches.
 * Apple and Google sign-in can be linked to the same account later.
 */
class Cloud(private val client: SupabaseClient) {

    val userId: String? get() = client.auth.currentUserOrNull()?.id

    /** For linking an email and getting an account back (AccountLink.kt). */
    internal val auth: Auth get() = client.auth

    /** Signs in as a guest if this phone isn't signed in yet. Returns the account id. */
    suspend fun signIn(): String {
        client.auth.awaitInitialization()
        client.auth.currentUserOrNull()?.let { return it.id }
        client.auth.signInAnonymously()
        return client.auth.currentUserOrNull()?.id ?: error("Sign-in didn't return an account")
    }

    suspend fun myProfile(): Profile? {
        val id = userId ?: return null
        return client.from("profiles").select { filter { eq("id", id) } }
            .decodeSingleOrNull<ProfileRow>()?.let { Profile(it.displayName, it.car) }
    }

    suspend fun saveProfile(profile: Profile) {
        val id = userId ?: error("Not signed in")
        client.from("profiles").upsert(ProfileRow(id, profile.name.trim().take(40), profile.car.trim().take(60)))
    }

    /**
     * Your meets from a day ago onwards, soonest first: ones you organise, have answered or are
     * invited to. The backend's row-level security does the choosing; nobody else's meets come back.
     */
    suspend fun meets(nowEpochMs: Long): List<Meet> {
        val since = Instant.fromEpochMilliseconds(nowEpochMs - DAY_MS).toString()
        return client.from("meets")
            .select(Columns.raw(MEET_COLUMNS)) {
                filter { gte("starts_at", since) }
                order("starts_at", Order.ASCENDING)
                limit(MAX_MEETS.toLong())
            }
            .decodeList<MeetRow>()
            .map { it.toMeet() }
    }

    /** One meet with its latest answers, or null if it no longer exists. */
    suspend fun meet(meetId: String): Meet? =
        client.from("meets").select(Columns.raw(MEET_COLUMNS)) { filter { eq("id", meetId) } }
            .decodeSingleOrNull<MeetRow>()?.toMeet()

    suspend fun createMeet(meet: Meet) {
        client.from("meets").insert(
            NewMeetRow(
                id = meet.id,
                title = meet.title,
                startsAt = Instant.fromEpochMilliseconds(meet.startsAtEpochMs).toString(),
                meetingPoint = PlaceJson.of(meet.meetingPoint),
                stops = meet.stops.map(PlaceJson::of) + meet.via.map { PlaceJson("", it.lat, it.lng, via = true) },
                destination = PlaceJson.of(meet.destination),
                path = meet.path.map { LatLngJson(it.lat, it.lng) },
                maxCars = meet.maxCars,
                notes = meet.notes,
            ),
        )
    }

    /** Deletes a meet you organise (its RSVPs and convoys go with it). */
    suspend fun updateMeet(meet: Meet) {
        client.from("meets").update(
            MeetChangesRow(
                startsAt = Instant.fromEpochMilliseconds(meet.startsAtEpochMs).toString(),
                maxCars = meet.maxCars,
                notes = meet.notes,
            ),
        ) { filter { eq("id", meet.id) } }
    }

    suspend fun deleteMeet(meetId: String) {
        client.from("meets").delete { filter { eq("id", meetId) } }
    }

    /**
     * Returns false when asking for a spot in a meet that is already full. Refused (an error)
     * unless you can already see the meet or pass its invite link's [token].
     */
    suspend fun rsvp(meetId: String, status: RsvpStatus, car: String, token: String? = null): Boolean =
        client.postgrest.rpc(
            "rsvp",
            buildJsonObject {
                put("p_meet_id", meetId)
                put("p_status", status.wire)
                put("p_car", car)
                if (token != null) put("p_token", token)
            },
        ).decodeAs<Boolean>()

    /** The secret token of a meet you organise, for its invite link. An error for anyone else. */
    suspend fun meetLinkToken(meetId: String): String =
        client.postgrest.rpc("meet_link_token", buildJsonObject { put("p_meet_id", meetId) }).decodeAs<String>()

    /**
     * Swaps the invite link of a meet you organise for a new one and returns its token. The old link
     * stops working for anyone who hasn't answered; drivers who answered or were invited keep the meet.
     * An error for anyone else.
     */
    suspend fun newMeetLink(meetId: String): String =
        client.postgrest.rpc("new_meet_link", buildJsonObject { put("p_meet_id", meetId) }).decodeAs<String>()

    /** The meet an invite link opens, or null when the token is wrong or the meet is gone. */
    suspend fun meetByLink(meetId: String, token: String): Meet? {
        val result = client.postgrest.rpc(
            "get_meet_by_link",
            buildJsonObject {
                put("p_meet_id", meetId)
                put("p_token", token)
            },
        )
        if (result.data.isBlank() || result.data.trim() == "null") return null
        return result.decodeAs<MeetRow>().toMeet()
    }

    /** Starts the meet's live convoy, or joins the one already running. Returns its id. */
    suspend fun startConvoy(meetId: String): String =
        client.postgrest.rpc("start_convoy", buildJsonObject { put("p_meet_id", meetId) }).decodeAs<String>()

    /** Ends the convoy for everyone (organiser, or whoever started it). */
    /** Whether the backend counts this convoy as over (ended, or forgotten for 12 hours). */
    suspend fun convoyEnded(convoyId: String): Boolean {
        val row = client.from("convoys").select(Columns.list("ended_at", "started_at")) {
            filter { eq("id", convoyId) }
        }.decodeSingleOrNull<ConvoyRow>() ?: return true
        if (row.endedAt != null) return true
        return Clock.System.now() - Instant.parse(row.startedAt) > 12.hours
    }

    /** Records that you drove in this convoy, and with [arrived] that you reached the finish. */
    suspend fun recordAttendance(convoyId: String, arrived: Boolean) {
        client.postgrest.rpc(
            "record_attendance",
            buildJsonObject {
                put("p_convoy_id", convoyId)
                put("p_arrived", arrived)
            },
        )
    }

    /**
     * Whether you have organised any meet, past or upcoming: one tiny query (one id at most), asked
     * once per sign-in, so organisers whose meets have all dropped off the list still see Past drives.
     */
    suspend fun organisesAnyMeet(): Boolean {
        val id = userId ?: return false
        return client.from("meets")
            .select(Columns.list("id")) {
                filter { eq("organiser_id", id) }
                limit(1)
            }
            .decodeList<IdRow>()
            .isNotEmpty()
    }

    /** Meets you organise that have started, newest first, with who drove in them. */
    suspend fun pastDrives(nowEpochMs: Long): List<PastDrive> {
        val id = userId ?: return emptyList()
        return client.from("meets")
            .select(Columns.raw(PAST_COLUMNS)) {
                filter {
                    eq("organiser_id", id)
                    lt("starts_at", Instant.fromEpochMilliseconds(nowEpochMs).toString())
                }
                order("starts_at", Order.DESCENDING)
                limit(MAX_PAST_DRIVES.toLong())
            }
            .decodeList<PastMeetRow>()
            .map { it.toPastDrive() }
    }

    /** Invites everyone who came on your earlier drives to this upcoming meet. Returns how many new invites. */
    suspend fun invitePastDrivers(meetId: String): Int =
        client.postgrest.rpc("invite_past_drivers", buildJsonObject { put("p_meet_id", meetId) }).decodeAs<Int>()

    /** The meets you're invited to: meet id to the name of who invited you. */
    suspend fun myInvites(): Map<String, String> {
        val id = userId ?: return emptyMap()
        return client.from("invites")
            .select(Columns.raw("meet_id, inviter:profiles!invites_invited_by_fkey(display_name)")) {
                filter { eq("user_id", id) }
                order("created_at", Order.DESCENDING)
                limit(MAX_INVITES.toLong())
            }
            .decodeList<InviteRow>()
            .associate { it.meetId to (it.inviter?.displayName ?: "the organiser") }
    }

    /** Deletes this account and everything it owns, then forgets it on this phone. */
    suspend fun deleteMyAccount() {
        client.postgrest.rpc("delete_my_account")
        runCatching { client.auth.clearSession() }
    }

    suspend fun endConvoy(convoyId: String) {
        client.postgrest.rpc("end_convoy", buildJsonObject { put("p_convoy_id", convoyId) })
    }

    /**
     * Emits whenever any meet or answer changes, so lists can reload straight away.
     * Collecting it keeps one realtime channel open; stopping the collection closes it.
     * The channel is private and your own ([changesChannel]); the changes on it are still only the
     * rows your account may read.
     *
     * Fails (so the caller's retry loop joins again) when the channel isn't joined, or drops out and
     * doesn't come back, within [STALLED_AFTER]: see [watchChannel].
     */
    fun meetChanges(): Flow<Unit> = meetChanges(onJoined = {})

    /** The same, calling [onJoined] once the channel is first joined (for the live test). */
    internal fun meetChanges(onJoined: () -> Unit): Flow<Unit> = channelFlow {
        val channel = freshChannel(changesChannel(MEET_CHANGES, userId)) { isPrivate = true }
        try {
            val meets = channel.postgresChangeFlow<PostgresAction>(schema = "public") { table = "meets" }
            val rsvps = channel.postgresChangeFlow<PostgresAction>(schema = "public") { table = "rsvps" }
            launch { merge(meets, rsvps).collect { send(Unit) } }
            channel.subscribe()
            watchChannel(channel, onJoined)
        } finally {
            withContext(NonCancellable) { removeIfCurrent(channel) }
        }
    }

    /**
     * Emits whenever you're invited to a meet. On its own channel, so a problem with invites
     * can never stop live updates of meets and answers.
     */
    fun inviteChanges(): Flow<Unit> = channelFlow {
        val channel = freshChannel(changesChannel(INVITE_CHANGES, userId)) { isPrivate = true }
        try {
            val invites = channel.postgresChangeFlow<PostgresAction>(schema = "public") { table = "invites" }
            launch { invites.collect { send(Unit) } }
            channel.subscribe()
            watchChannel(channel)
        } finally {
            withContext(NonCancellable) { removeIfCurrent(channel) }
        }
    }

    /**
     * Watches a channel for as long as it's wanted, and throws once it has been out of SUBSCRIBED for
     * [STALLED_AFTER] in a row. supabase-kt 3.6 throws nothing when a join is refused (it retries a few
     * times, then leaves the channel UNSUBSCRIBED), so without this a refused or lost channel would
     * sit silent for ever. A normal reconnect also passes through UNSUBSCRIBED (the library marks
     * every channel UNSUBSCRIBED when the socket drops, then rejoins them about 7 s later), which is
     * why only a long gap counts. [onJoined] is called the first time the channel is joined.
     */
    private suspend fun watchChannel(channel: RealtimeChannel, onJoined: () -> Unit = {}): Nothing =
        watchJoined(channel.status, STALLED_AFTER, onJoined)

    /**
     * Whether this account may join the private changes channel [channelId] (for the live test's
     * privacy check): true once it is joined, false if it isn't within [within].
     */
    internal suspend fun canJoinChangesChannel(channelId: String, within: Duration): Boolean = coroutineScope {
        val channel = freshChannel(channelId) { isPrivate = true }
        val changes = channel.postgresChangeFlow<PostgresAction>(schema = "public") { table = "meets" }
        val listening = launch { changes.collect {} }
        try {
            channel.subscribe()
            withTimeoutOrNull(within) { channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED } } != null
        } finally {
            listening.cancel()
            withContext(NonCancellable) { removeIfCurrent(channel) }
        }
    }

    /**
     * A new channel for [channelId]. The client library hands back the channel it already has for
     * that name, which may be an old one still closing (after a quick restart or an account
     * switch), so that one is removed first and never reused.
     */
    private suspend fun freshChannel(channelId: String, setup: RealtimeChannelBuilder.() -> Unit = {}): RealtimeChannel {
        // The library names a channel's topic "realtime:" + its id.
        client.realtime.subscriptions["realtime:$channelId"]?.let { client.realtime.removeChannel(it) }
        return client.channel(channelId, setup)
    }

    /** Removes [channel], unless a newer channel with the same name has already replaced it. */
    internal suspend fun removeIfCurrent(channel: RealtimeChannel) {
        if (client.realtime.subscriptions[channel.topic] === channel) client.realtime.removeChannel(channel)
    }

    /** Who is invited to [meetId], as far as this account may see (for the live test's privacy check). */
    internal suspend fun invitedTo(meetId: String): List<String> =
        client.from("invites").select(Columns.list("user_id")) { filter { eq("meet_id", meetId) } }
            .decodeList<InvitedUserRow>().map { it.userId }

    /** The answers to [meetId] this account may read, with no other filter (for the live test's privacy check). */
    internal suspend fun visibleAnswerers(meetId: String): List<String> =
        client.from("rsvps").select(Columns.list("user_id")) { filter { eq("meet_id", meetId) } }
            .decodeList<InvitedUserRow>().map { it.userId }

    /** The convoys of [meetId] this account may read (for the live test's privacy check). */
    internal suspend fun visibleConvoyCount(meetId: String): Int =
        client.from("convoys").select(Columns.list("ended_at", "started_at")) { filter { eq("meet_id", meetId) } }
            .decodeList<ConvoyRow>().size

    /** Another account's name, if this account may see it (for the live test's privacy check). */
    internal suspend fun visibleProfileName(userId: String): String? =
        client.from("profiles").select(Columns.list("display_name")) { filter { eq("id", userId) } }
            .decodeSingleOrNull<NameRow>()?.displayName

    /** Joins a convoy's private channel. Only drivers going to the meet are let in. */
    suspend fun joinConvoy(convoyId: String): SupabaseConvoyBackend {
        val channel = freshChannel("convoy:$convoyId") {
            isPrivate = true
            broadcast { receiveOwnBroadcasts = true }
        }
        val backend = SupabaseConvoyBackend(convoyId, channel, this)
        // Waits for the connection as before, then for the join itself, but not for ever: a refused
        // join throws nothing in supabase-kt 3.6 and would leave "Joining the convoy…" up for good.
        channel.subscribe()
        val joined = withTimeoutOrNull(CONVOY_JOIN_TIMEOUT) { channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED } }
        if (joined == null) {
            withContext(NonCancellable) { removeIfCurrent(channel) }
            error("the convoy didn't answer. Try again in a moment")
        }
        return backend
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000

        /** How long a live-updates channel may be out of SUBSCRIBED before it's left and joined again ([watchChannel]). */
        internal val STALLED_AFTER = 30.seconds

        /** How long joining a convoy's channel may take once connected. */
        internal val CONVOY_JOIN_TIMEOUT = 20.seconds

        /** Channel name prefixes for live meet and invite updates (see [changesChannel]). */
        internal const val MEET_CHANGES = "meet-changes"
        internal const val INVITE_CHANGES = "invite-changes"

        /**
         * `meet-changes:<uid>` / `invite-changes:<uid>`: a private channel of your own. The backend's
         * policy on realtime.messages lets only the account [userId] join it, so the project can turn
         * off public Realtime access. Not signed in: an error, which the listeners' retry loops catch.
         */
        internal fun changesChannel(prefix: String, userId: String?): String {
            require(!userId.isNullOrEmpty()) { "Not signed in" }
            return "$prefix:$userId"
        }

        /** The most meets one list load brings back. */
        const val MAX_MEETS = 200

        /** The most drives Past drives loads, newest first. */
        const val MAX_PAST_DRIVES = 50

        /** The most invites one load brings back, newest first. */
        const val MAX_INVITES = 200

        // The organiser is picked by the foreign key's name: meets also reach profiles through rsvps.
        private const val MEET_COLUMNS =
            "*, organiser:profiles!meets_organiser_id_fkey(display_name), rsvps(status, car, user_id, profiles(display_name))"

        private const val PAST_COLUMNS =
            "id, title, starts_at, destination, rsvps(status, car, user_id, profiles(display_name)), " +
                "convoys(id, attendance(user_id, arrived_at, profiles(display_name)))"

        /**
         * [rememberSignIn] false keeps the session in memory only (tests run several accounts at once).
         * [followAppLifecycle] false is for JVM tests, which have no Android app lifecycle: on Android the
         * sign-in library only finishes starting up when the app comes to the foreground.
         */
        fun create(
            url: String = BackendConfig.URL,
            key: String = BackendConfig.PUBLISHABLE_KEY,
            rememberSignIn: Boolean = true,
            followAppLifecycle: Boolean = true,
        ): Cloud = Cloud(
            createSupabaseClient(url, key) {
                install(Auth) {
                    // supabase-kt 3.6 refreshes an expired session before each request (3.0 left that to the
                    // automatic refresh alone) and no longer reads its checkSessionOnRequest switch. Offline,
                    // that refresh fails with TokenExpiredException, which Wording treats as no signal.
                    if (!rememberSignIn) {
                        sessionManager = MemorySessionManager()
                        codeVerifierCache = MemoryCodeVerifierCache()
                    }
                    if (!followAppLifecycle) enableLifecycleCallbacks = false
                }
                install(Postgrest) {
                    // Newer supabase-kt retries failed reads up to 3 times and waits up to 30 s for an
                    // answer; 3.0 did not retry and gave up after the client's 10 s. Kept as it was.
                    maxRetries = 0
                    timeout = 10.seconds
                }
                install(Realtime) {
                    // The session's token as it is, as 3.0 did. The default also tries to refresh an expired
                    // one, and throws when that fails offline (after a long screen-off drive), inside the
                    // library's reconnect, where nothing can catch it.
                    accessToken = { auth.currentAccessTokenOrNull() }
                }
            },
        )
    }
}

/**
 * A convoy's realtime channel. Positions and quick calls are broadcast to everyone on it,
 * including the sender, so every phone builds the convoy from the same stream.
 */
class SupabaseConvoyBackend internal constructor(
    private val convoyId: String,
    private val channel: RealtimeChannel,
    private val cloud: Cloud,
) : ConvoyBackend {
    private val left = MutableStateFlow(false)

    // Registered before the channel subscribes, as the client library requires.
    private val positionFlow: Flow<PositionWire> = channel.broadcastFlow(POSITION)
    private val messageFlow: Flow<MessageWire> = channel.broadcastFlow(MESSAGE)

    override suspend fun publish(convoyId: String, update: PositionUpdate) {
        channel.broadcast(POSITION, PositionWire.of(update))
    }

    override fun positions(convoyId: String): Flow<PositionUpdate> = positionFlow.map { it.toUpdate() }

    override suspend fun send(convoyId: String, message: ConvoyMessage) {
        channel.broadcast(
            MESSAGE,
            MessageWire(ConvoyInput.name(message.from), ConvoyInput.text(message.text), message.atEpochMs, message.kind, message.carId),
        )
    }

    override fun messages(convoyId: String): Flow<ConvoyMessage> =
        messageFlow.map { ConvoyMessage(it.from, it.text, it.at, it.kind, it.carId) }

    /** Leaves the channel, once. A newer join of the same convoy (End, then Start again) is left alone. */
    suspend fun leave() {
        if (left.compareAndSet(expect = false, update = true)) cloud.removeIfCurrent(channel)
    }

    private companion object {
        const val POSITION = "position"
        const val MESSAGE = "message"
    }
}

private val RsvpStatus.wire: String
    get() = when (this) {
        RsvpStatus.GOING -> "going"
        RsvpStatus.MAYBE -> "maybe"
        RsvpStatus.NOT_GOING -> "not_going"
    }

private fun rsvpStatus(wire: String) = when (wire) {
    "going" -> RsvpStatus.GOING
    "maybe" -> RsvpStatus.MAYBE
    else -> RsvpStatus.NOT_GOING
}

@Serializable
internal data class PositionWire(
    val carId: String,
    val driver: String,
    val lat: Double,
    val lng: Double,
    val speedKmh: Double,
    val at: Long,
) {
    fun toUpdate() = PositionUpdate(carId, driver, LatLng(lat, lng), speedKmh, at)

    companion object {
        fun of(u: PositionUpdate) = PositionWire(u.carId, u.driver, u.position.lat, u.position.lng, u.speedKmh, u.atEpochMs)
    }
}

@Serializable
internal data class MessageWire(
    val from: String,
    val text: String,
    val at: Long,
    val kind: String = ConvoyMessage.CHAT,
    /** The sender's car (account id). Phones on an older version leave it out; theirs are dropped in meets from the backend. */
    val carId: String = "",
)

@Serializable
internal data class ProfileRow(
    val id: String,
    @SerialName("display_name") val displayName: String,
    val car: String = "",
)

@Serializable
internal data class NameRow(@SerialName("display_name") val displayName: String)

@Serializable
internal data class LatLngJson(val lat: Double, val lng: Double)

@Serializable
/** A place in a meet. [via] marks a pass-through point, kept in the stops list so the table needs no new column. */
internal data class PlaceJson(val name: String, val lat: Double, val lng: Double, val via: Boolean = false) {
    fun toPlace() = Place(name, LatLng(lat, lng))

    companion object {
        fun of(p: Place) = PlaceJson(p.name, p.location.lat, p.location.lng)
    }
}

@Serializable
internal data class RsvpRow(
    val status: String,
    val car: String = "",
    @SerialName("user_id") val userId: String,
    val profiles: NameRow? = null,
)

@Serializable
internal data class MeetRow(
    val id: String,
    val title: String,
    @SerialName("organiser_id") val organiserId: String,
    @SerialName("starts_at") val startsAt: String,
    @SerialName("meeting_point") val meetingPoint: PlaceJson,
    val stops: List<PlaceJson> = emptyList(),
    val destination: PlaceJson,
    val path: List<LatLngJson> = emptyList(),
    @SerialName("max_cars") val maxCars: Int,
    val notes: String = "",
    val organiser: NameRow? = null,
    val rsvps: List<RsvpRow> = emptyList(),
) {
    fun toMeet() = Meet(
        id = id,
        title = title,
        organiser = organiser?.displayName ?: "Organiser",
        organiserId = organiserId,
        startsAtEpochMs = Instant.parse(startsAt).toEpochMilliseconds(),
        meetingPoint = meetingPoint.toPlace(),
        stops = stops.filterNot { it.via }.map { it.toPlace() },
        via = stops.filter { it.via }.map { LatLng(it.lat, it.lng) },
        destination = destination.toPlace(),
        maxCars = maxCars,
        notes = notes,
        path = path.map { LatLng(it.lat, it.lng) },
        rsvps = rsvps.map { Rsvp(it.profiles?.displayName ?: "Driver", it.car, rsvpStatus(it.status), it.userId) },
    )
}

@Serializable
internal data class AttendanceRow(
    @SerialName("user_id") val userId: String,
    @SerialName("arrived_at") val arrivedAt: String? = null,
    val profiles: NameRow? = null,
)

@Serializable
internal data class PastConvoyRow(val id: String, val attendance: List<AttendanceRow> = emptyList())

@Serializable
internal data class PastMeetRow(
    val id: String,
    val title: String,
    @SerialName("starts_at") val startsAt: String,
    val destination: PlaceJson,
    val rsvps: List<RsvpRow> = emptyList(),
    val convoys: List<PastConvoyRow> = emptyList(),
) {
    fun toPastDrive(): PastDrive {
        // A meet whose convoy was restarted has several: anyone in any of them came.
        val rows = convoys.flatMap { it.attendance }
        val attended = rows.groupBy { it.userId }.mapValues { (_, r) -> r.any { it.arrivedAt != null } }
        val names = rows.mapNotNull { r -> r.profiles?.let { r.userId to it.displayName } }.toMap()
        return PastDrive.of(
            meetId = id,
            title = title,
            startsAtEpochMs = Instant.parse(startsAt).toEpochMilliseconds(),
            destinationName = destination.name,
            going = rsvps.filter { it.status == "going" }
                .map { Rsvp(it.profiles?.displayName ?: "Driver", it.car, RsvpStatus.GOING, it.userId) },
            convoys = convoys.size,
            attended = attended,
            names = names,
        )
    }
}

@Serializable
internal data class InviteRow(
    @SerialName("meet_id") val meetId: String,
    val inviter: NameRow? = null,
)

@Serializable
internal data class InvitedUserRow(@SerialName("user_id") val userId: String)

@Serializable
internal data class ConvoyRow(
    @SerialName("ended_at") val endedAt: String? = null,
    @SerialName("started_at") val startedAt: String,
)

@Serializable
internal data class MeetChangesRow(
    @SerialName("starts_at") val startsAt: String,
    @SerialName("max_cars") val maxCars: Int,
    val notes: String,
)

@Serializable
internal data class NewMeetRow(
    val id: String,
    val title: String,
    @SerialName("starts_at") val startsAt: String,
    @SerialName("meeting_point") val meetingPoint: PlaceJson,
    val stops: List<PlaceJson>,
    val destination: PlaceJson,
    val path: List<LatLngJson>,
    @SerialName("max_cars") val maxCars: Int,
    val notes: String,
)

@Serializable
internal data class IdRow(val id: String)

/**
 * The watchdog behind [Cloud]'s live-update channels: follows a channel's [status] and throws once
 * it has been out of SUBSCRIBED for [stalledAfter] in a row (never joined, or dropped and not back).
 * A shorter gap, such as a normal reconnect, is let through. [onJoined] is called on the first join.
 */
internal suspend fun watchJoined(
    status: Flow<RealtimeChannel.Status>,
    stalledAfter: Duration,
    onJoined: () -> Unit = {},
): Nothing {
    var joined = false
    // Only joined or not counts: SUBSCRIBING, UNSUBSCRIBING and UNSUBSCRIBED in turn (the library retrying
    // a refused join) are one gap, not a fresh start each time.
    status.map { it == RealtimeChannel.Status.SUBSCRIBED }.distinctUntilChanged().collectLatest { subscribed ->
        if (subscribed) {
            if (!joined) {
                joined = true
                onJoined()
            }
        } else {
            delay(stalledAfter)
            error(if (joined) "Live updates stopped" else "Live updates couldn't start")
        }
    }
    error("Live updates stopped")
}

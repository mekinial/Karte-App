package com.mekinial.karte.core

import io.github.jan.supabase.auth.exception.TokenExpiredException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.random.Random

internal val sharedScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** Stops a watch started from Swift. */
class Watcher internal constructor(private val job: Job) {
    fun cancel() = job.cancel()
}

/**
 * This phone's connection to the backend, as the screens show it.
 * [needsProfile]: signed in, but other drivers can't see you until you give a name.
 * [notice]: something to tell the driver, such as being offline.
 */
data class Account(
    val me: Profile,
    val online: Boolean = false,
    val needsProfile: Boolean = false,
    val notice: String? = null,
    /** Your data was just deleted: nothing shared is left, so reminders for shared meets go too. */
    val deleted: Boolean = false,
    /** The email this account is linked to, masked ("k•••@example.com"); null for a guest account. See [AccountLink]. */
    val maskedEmail: String? = null,
    /** You have organised a meet before (the backend says so, asked once per sign-in); see [MeetStore.showsPastDrives]. */
    val organisedBefore: Boolean = false,
) {
    /** Whether this account can be got back on another phone with its email. */
    val isLinked: Boolean get() = maskedEmail != null
}

/**
 * The meets this phone knows about: meets from the backend once signed in, plus practice meets
 * that live only on this phone (their convoys are simulated). Changes are shown straight away and
 * sent to the backend behind the scenes; the backend's answer wins if the two disagree.
 */
object MeetStore {
    private val _meets = MutableStateFlow<List<Meet>>(emptyList())
    val meets: StateFlow<List<Meet>> = _meets
    private val loaded = MutableStateFlow(false)
    private val connecting = MutableStateFlow(false)
    private var listening: Job? = null
    private var connectJob: Job? = null
    private const val FIRST_RETRY_MS = 5_000L
    private const val MAX_RETRY_MS = 60_000L
    private var retryDelayMs = FIRST_RETRY_MS / 2

    /** Invite-link tokens of meets you organise, by meet id, once loaded from the backend. */
    private val linkTokens = MutableStateFlow<Map<String, String>>(emptyMap())

    /** When each of those tokens was last fetched (epoch ms), so they're checked again now and then ([loadLinkTokens]). */
    private val tokenFetchedAt = MutableStateFlow<Map<String, Long>>(emptyMap())
    private const val TOKEN_REFETCH_MS = 60_000L

    /** Tokens of invite links opened on this phone, by meet id: answering such a meet passes it on. */
    private val openedLinks = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Meets opened by invite link that you haven't answered yet (so the backend doesn't list them for you). */
    private val linkedMeets = MutableStateFlow<Map<String, Meet>>(emptyMap())

    /** Invite links whose check failed (no connection, say), kept with their token so Try again checks them again. */
    private val failedLinks = MutableStateFlow<Map<String, MeetLink>>(emptyMap())

    private val _linkStatus = MutableStateFlow<Map<String, LinkStatus>>(emptyMap())

    /** Invite links being checked, found wrong, or that couldn't be checked, by meet id. */
    val linkStatus: StateFlow<Map<String, LinkStatus>> = _linkStatus

    private val _account = MutableStateFlow(Account(Profile(ConvoySimulator.ME, "My car")))
    val account: StateFlow<Account> = _account

    /** Set once [connect] has run; null in tests and while offline. */
    internal var cloud: Cloud? = null
        private set

    fun currentAccount(): Account = _account.value
    fun myName(): String = _account.value.me.name
    fun myCar(): String = _account.value.me.car

    /** The account the saved copy belongs to, until signed in: your own meets and answers are recognised by it. */
    private val savedUserId = MutableStateFlow<String?>(null)

    /** Your account id: signed in, or the one the saved copy was kept for. */
    private fun myUserId(): String? = cloud?.userId ?: savedUserId.value

    /** Loads the practice meets once, dated relative to [nowEpochMs], and what was kept from when you were last online. */
    fun load(nowEpochMs: Long) {
        if (loaded.compareAndSet(expect = false, update = true)) {
            val saved = SavedMeets.load(nowEpochMs)
            if (saved != null) {
                savedUserId.value = saved.userId
                _account.update { it.copy(me = saved.me) }
            }
            _meets.value = (SampleMeets.create(nowEpochMs) + saved?.meets.orEmpty()).sortedBy { it.startsAtEpochMs }
        }
    }

    /**
     * For the car screen, which can start the app without its phone screen: loads your meets, and
     * connects if this phone has been signed in before (a new account waits for the phone's screen).
     */
    fun startFromCar(nowEpochMs: Long) {
        load(nowEpochMs)
        if (savedUserId.value != null) connect()
    }

    /** Forgets the name, car and meets kept from when you were last online (another account, or your data was deleted). */
    private fun forgetSaved() {
        SavedMeets.forget()
        RoadCache.forget()
        savedUserId.value = null
        _meets.update { list -> list.filterNot { it.savedCopy } }
    }

    /** Signs in (as a guest the first time) and loads meets from the backend. Safe to call again to retry. */
    fun connect() {
        if (!connecting.compareAndSet(expect = false, update = true)) return
        connectJob = sharedScope.launch {
            try {
                val c = cloud ?: Cloud.create().also { cloud = it }
                c.signIn()
                _account.update { it.copy(maskedEmail = c.refreshedLinkedEmail()?.let(AccountEmail::mask)) }
                if (savedUserId.value != null && c.userId != null && c.userId != savedUserId.value) forgetSaved()
                val profile = c.myProfile()
                if (profile == null) {
                    forgetSaved()
                    _account.update { it.copy(needsProfile = true, notice = null) }
                    connecting.value = false // Retry works if saving the name then fails
                } else {
                    renameMeInPractice(profile.name)
                    _account.update { it.copy(me = profile, online = true, needsProfile = false, notice = null) }
                    refreshNow()
                    launch { replaceSavedCopies() }
                    launch { checkOrganiser(c) } // a child of connectJob: an account switch cancels it
                    listenForChanges(c)
                }
            } catch (e: Throwable) {
                val notice = if (e is SessionUnreadableException) SessionUnreadableException.SESSION_UNREADABLE else offlineNotice()
                _account.update { it.copy(online = false, notice = notice) }
                connecting.value = false
                // Try again by itself: the phone may just be between networks.
                retryDelayMs = (retryDelayMs * 2).coerceAtMost(MAX_RETRY_MS)
                delay(retryDelayMs)
                if (!_account.value.online) connect()
                return@launch
            }
            retryDelayMs = FIRST_RETRY_MS / 2
        }
    }

    private fun offlineNotice(): String =
        if (_meets.value.any { it.savedCopy }) "Offline: showing your meets as last seen" else "Offline: showing practice meets only"

    /**
     * Practice meets know you by name only, so when your name changes your answers and the practice
     * meets you made follow it. Otherwise you'd be "watching only" in a convoy you said yes to, with
     * your own car on the map as a stranger.
     */
    private fun renameMeInPractice(newName: String) {
        val old = myName()
        if (old == newName) return
        _meets.update { list ->
            list.map { m ->
                if (!m.demo || m.rsvps.any { it.driver == newName } || m.organiser == newName) return@map m
                m.copy(
                    organiser = if (m.organiser == old) newName else m.organiser,
                    rsvps = m.rsvps.map { if (it.driver == old) it.copy(driver = newName) else it },
                )
            }
        }
    }

    /** Saves the name and car other drivers see, and goes online. */
    fun saveProfile(name: String, car: String) {
        val profile = Profile(name.trim().ifEmpty { ConvoySimulator.ME }, car.trim())
        renameMeInPractice(profile.name)
        _account.update { it.copy(me = profile) }
        val c = cloud ?: return
        sharedScope.launch {
            try {
                c.saveProfile(profile)
                _account.update { it.copy(online = true, needsProfile = false, notice = null) }
                refreshNow()
                listenForChanges(c)
            } catch (e: Throwable) {
                _account.update { it.copy(notice = "Couldn't save your name: ${plain(e)}") }
            }
        }
    }

    /**
     * Deletes your account from the backend: your name and car, the meets you organise (for
     * everyone) and your answers. This phone keeps only the practice meets. Retry starts a new,
     * empty guest account. The result shows in the account notice; [onDone] (on a background
     * thread) gets null when it worked, or the reason it didn't.
     */
    fun deleteMyData(onDone: (String?) -> Unit = {}) {
        val c = cloud ?: return onDone("Not connected")
        sharedScope.launch {
            try {
                if (ConvoySession.isLive) ConvoySession.endConvoy()
                listening?.cancel()
                listening = null
                c.deleteMyAccount()
                connecting.value = false // so Retry signs in again as a new guest
                accountChanges.update { it + 1 }
                renameMeInPractice(ConvoySimulator.ME)
                _meets.update { list -> list.filter { it.demo } }
                forgetLinks()
                forgetSaved()
                _account.value = Account(
                    me = Profile(ConvoySimulator.ME, ""),
                    online = false,
                    deleted = true,
                    notice = "Your data was deleted. Tap Retry to start again as a new driver.",
                )
                onDone(null)
            } catch (e: Throwable) {
                _account.update { it.copy(notice = "Couldn't delete your data: ${plain(e)}") }
                onDone(plain(e))
            }
        }
    }

    /** The account on this phone was just linked to an email (see [AccountLink]). */
    internal fun emailLinked(maskedEmail: String) {
        _account.update { it.copy(maskedEmail = maskedEmail) }
    }

    /**
     * This phone just signed in to another account (see [AccountLink]): forget the old account's
     * meets and load the new one's name, car and meets. Never touches a convoy: [AccountLink]
     * refuses to switch while one is running, as ending it now would act as the new account.
     */
    internal suspend fun switchedAccount() {
        // Stop the old account's work first, so only one connect runs and the old live list is closed.
        connectJob?.cancelAndJoin()
        connectJob = null
        listening?.cancelAndJoin()
        listening = null
        accountChanges.update { it + 1 }
        renameMeInPractice(ConvoySimulator.ME)
        _meets.update { list -> list.filter { it.demo } }
        forgetLinks()
        forgetSaved()
        _account.value = Account(me = Profile(ConvoySimulator.ME, ""))
        connecting.value = false
        retryDelayMs = FIRST_RETRY_MS / 2
        connect()
    }

    /**
     * Forgets everything invite links brought to this phone: the organiser's tokens, links opened
     * here, meets opened by link and link checks. They belong to the account that's going away.
     */
    private fun forgetLinks() {
        linkTokens.value = emptyMap()
        tokenFetchedAt.value = emptyMap()
        openedLinks.value = emptyMap()
        linkedMeets.value = emptyMap()
        failedLinks.value = emptyMap()
        _linkStatus.value = emptyMap()
    }

    /** Reloads the list whenever anyone changes a meet or an answer. Reconnects by itself. */
    @OptIn(FlowPreview::class)
    private fun listenForChanges(c: Cloud) {
        if (listening?.isActive == true) return
        listening = sharedScope.launch {
            // Invites listen on their own channel and loop, so trouble there can't stop the one below.
            launch { listenForInvites(c) }
            while (isActive) {
                try {
                    c.meetChanges().debounce(800).collect { refreshNow() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Dropped connection: wait a little, catch up, and listen again.
                }
                delay(10_000)
                refreshNow()
            }
        }
    }

    /** Reloads the list when you're invited to a meet. Errors stay here; it retries every minute. */
    @OptIn(FlowPreview::class)
    private suspend fun listenForInvites(c: Cloud) {
        while (sharedScope.isActive) {
            try {
                c.inviteChanges().debounce(800).collect { refreshNow() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Ignored: invites still load with every refresh of the list.
            }
            delay(60_000)
        }
    }

    /**
     * Asks the backend once per sign-in whether you've organised any meet (one tiny query), so
     * organisers whose meets have dropped off the list still see Past drives. Runs inside
     * [connectJob], so switching account cancels it, and an answer for an account that is no longer
     * signed in here is thrown away.
     */
    private suspend fun checkOrganiser(c: Cloud) {
        val asked = c.userId ?: return
        val organised = try { c.organisesAnyMeet() } catch (e: CancellationException) { throw e } catch (e: Throwable) { return }
        if (cloud !== c || c.userId != asked) return
        _account.update { it.copy(organisedBefore = organised) }
    }

    /** Whether the meet list offers Past drives: only to organisers, and only while online. */
    fun showsPastDrives(account: Account, meets: List<Meet>): Boolean =
        PastDrive.showEntry(account.online, meets.any { !it.demo && isMine(it) }, account.organisedBefore)

    /** Reloads meets from the backend. */
    fun refresh() {
        sharedScope.launch { refreshNow() }
    }

    private val savingIds = MutableStateFlow<Set<String>>(emptySet())

    /** Counts deletions and account switches, so a list that was still loading then is thrown away. */
    private val accountChanges = MutableStateFlow(0)

    private suspend fun refreshNow() {
        val c = cloud ?: return
        val asOf = accountChanges.value
        if (!_account.value.online) return
        try {
            // Invites only add a label, so the list still loads if they can't be read.
            val invites = try { c.myInvites() } catch (e: CancellationException) { throw e } catch (e: Throwable) { emptyMap() }
            val account = c.userId
            val listed = Invites.applyTo(c.meets(Clock.System.now().toEpochMilliseconds()), invites)
            loadLinkTokens(c, listed)
            refreshLinkedMeets(c, listed.map { it.id }.toSet())
            // Meets created here that are still being saved stay in the list until the backend has them.
            val saving = savingIds.value
            _meets.update { list ->
                if (accountChanges.value != asOf) return@update list
                // Tokens read here, not earlier, so a new invite link made meanwhile isn't swapped back for the old one.
                val tokens = linkTokens.value
                val fromBackend = listed.map { m -> tokens[m.id]?.let { m.copy(linkToken = it) } ?: m }
                val stillSaving = list.filter { it.id in saving && fromBackend.none { b -> b.id == it.id } }
                // Read here, not earlier, so a link opened meanwhile doesn't drop out.
                val linked = linkedMeets.value.values.filter { l -> fromBackend.none { it.id == l.id } }
                (fromBackend + linked + stillSaving + list.filter { it.demo }).sortedBy { it.startsAtEpochMs }
            }
            if (account != null && accountChanges.value == asOf) keepCopy(account, listed, asOf)
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            // Only "no connection" (a retry after a dropped live channel, say) is left unsaid: the list catches up by itself.
            val reason = plain(e)
            if (reason != NO_CONNECTION) _account.update { it.copy(notice = "Couldn't load meets: $reason") }
        }
    }

    /** Online but the list didn't load (a weak signal, say): tried again until the saved copies are real meets again. */
    private suspend fun replaceSavedCopies() {
        var wait = FIRST_RETRY_MS
        while (_meets.value.any { it.savedCopy }) {
            delay(wait)
            wait = (wait * 2).coerceAtMost(MAX_RETRY_MS)
            refreshNow()
        }
    }

    /** Keeps your name, car and next meets on this phone for when there's no signal ([SavedMeets]). */
    private fun keepCopy(account: String, listed: List<Meet>, asOf: Int) {
        SavedMeets.save(account, _account.value.me, listed, Clock.System.now().toEpochMilliseconds())
        savedUserId.value = account
        // Deleted or switched just now: it isn't this phone's to keep.
        if (accountChanges.value != asOf) forgetSaved()
    }

    /** Fetches the invite-link token of each meet you organise that doesn't have one yet. One failure doesn't stop the rest. */
    private suspend fun loadLinkTokens(c: Cloud, meets: List<Meet>) {
        val me = c.userId ?: return
        val missing = meets.filter { it.organiserId == me && it.id !in linkTokens.value }
        for (m in missing) {
            try {
                fetchLinkToken(c, m.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Tried again with the next refresh; until then the Invite button waits.
            }
        }
    }

    /** Fetches one meet's token and keeps it, unless a new link was made on this phone meanwhile (that one is newer). */
    private suspend fun fetchLinkToken(c: Cloud, meetId: String) {
        val before = linkTokens.value[meetId]
        val asked = Clock.System.now().toEpochMilliseconds()
        val token = c.meetLinkToken(meetId)
        tokenFetchedAt.update { it + (meetId to asked) }
        if (linkTokens.value[meetId] != before) return
        linkTokens.update { if (it[meetId] == before) it + (meetId to token) else it }
        _meets.update { list -> list.map { if (it.id == meetId && linkTokens.value[meetId] == token) it.copy(linkToken = token) else it } }
    }

    /**
     * Checks the invite link of a meet you organise again when its page, or its QR code, opens, if
     * it was last fetched over a minute ago: a new link made on another phone signed in to the same
     * account then reaches this one before it's shared. One meet, in the background; a failure
     * keeps the link as it was.
     */
    fun refreshLinkToken(meetId: String) {
        val c = cloud ?: return
        val meet = meet(meetId) ?: return
        if (meet.demo || !isMine(meet) || !_account.value.online) return
        val fetched = tokenFetchedAt.value[meetId] ?: 0L
        if (meetId in linkTokens.value && Clock.System.now().toEpochMilliseconds() - fetched <= TOKEN_REFETCH_MS) return
        sharedScope.launch {
            try {
                fetchLinkToken(c, meetId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Kept as it was; tried again next time the page opens.
            }
        }
    }

    /**
     * Reloads meets opened by invite link that the backend doesn't list for you yet (you haven't
     * answered). Once you answer, the backend lists them and the link isn't needed. A meet whose
     * link stops working (cancelled, say) drops out.
     */
    private suspend fun refreshLinkedMeets(c: Cloud, listedIds: Set<String>) {
        linkedMeets.update { it - listedIds }
        for ((id, token) in openedLinks.value) {
            if (id !in linkedMeets.value) continue
            val meet = try {
                c.meetByLink(id, token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                continue // keep what we had while the connection is down
            }
            linkedMeets.update { if (meet == null) it - id else it + (id to meet) }
        }
    }

    /**
     * Opens an invite link (`karte://meet/<id>?t=<token>`). Returns the meet id to show, or null
     * if [link] isn't a meet link. A meet you can already see opens straight away. Otherwise the
     * link is checked in the background ([linkStatus]); its page shows [missingMeetText] meanwhile.
     */
    fun openLink(link: String): String? {
        val parsed = MeetLinks.parse(link) ?: return null
        val id = parsed.meetId
        // A copy from last time isn't proof you can still open it, so its link is checked too.
        if (meet(id)?.savedCopy == false) return id
        startLinkCheck(parsed)
        return id
    }

    private fun startLinkCheck(link: MeetLink) {
        failedLinks.update { it - link.meetId }
        _linkStatus.update { it + (link.meetId to LinkStatus.CHECKING) }
        sharedScope.launch { checkLink(link.meetId, link.token) }
    }

    private suspend fun checkLink(id: String, token: String?) {
        try {
            // Opened as the app starts: wait until signed in (the page says "Loading" meanwhile).
            _account.first { it.online }
            val c = cloud ?: return
            refreshNow()
            val found = when {
                meet(id) != null -> null // yours already: nothing more to do
                token == null -> null
                else -> c.meetByLink(id, token)
            }
            if (found != null) {
                openedLinks.update { it + (id to token!!) }
                linkedMeets.update { it + (id to found) }
                _meets.update { list -> (list.filterNot { it.id == id } + found).sortedBy { it.startsAtEpochMs } }
            }
            _linkStatus.update { if (meet(id) != null) it - id else it + (id to LinkStatus.BAD) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Keep the link, token and all, so Try again checks it again.
            failedLinks.update { it + (id to MeetLink(id, token)) }
            _linkStatus.update { it + (id to LinkStatus.FAILED) }
        }
    }

    /** What a meet's page says when the meet isn't on this phone: loading, a bad link, or gone. */
    fun missingMeetText(meetId: String): String = MeetLinks.missingText(_linkStatus.value[meetId], _account.value.online)

    /** Whether that page offers "Try again" (see [MeetLinks.canRetry]). */
    fun canRetryMissing(meetId: String): Boolean = MeetLinks.canRetry(_linkStatus.value[meetId], _account.value.online)

    /**
     * "Try again" on a meet's page when the meet isn't here: checks its invite link again (with
     * the token it came with) if that check failed, otherwise reloads the list.
     */
    fun retryMissing(meetId: String) {
        val failed = failedLinks.value[meetId]
        if (failed != null) startLinkCheck(failed) else refresh()
    }

    fun current(): List<Meet> = _meets.value

    fun meet(id: String): Meet? = _meets.value.firstOrNull { it.id == id }

    /** Records an answer. Returns false if the meet is full and the driver asked for a spot. */
    fun rsvp(meetId: String, rsvp: Rsvp): Boolean {
        val meet = meet(meetId) ?: return false
        if (meet.savedCopy) return false
        val c = cloud
        val mine = if (!meet.demo && c?.userId != null) rsvp.copy(userId = c.userId!!) else rsvp
        if (rsvp.status == RsvpStatus.GOING && !meet.canGo(mine.driver, mine.userId)) return false
        _meets.update { list -> list.map { if (it.id == meetId) it.withRsvp(mine) else it } }
        if (!meet.demo && c != null) {
            sharedScope.launch {
                try {
                    // A meet opened by invite link passes the link's token, which the backend needs until you've answered.
                    if (!c.rsvp(meetId, rsvp.status, rsvp.car, openedLinks.value[meetId])) {
                        _account.update { it.copy(notice = "${meet.title} filled up before your answer arrived") }
                    }
                } catch (e: Throwable) {
                    _account.update { it.copy(notice = "Couldn't send your answer: ${plain(e)}") }
                }
                refreshNow()
            }
        }
        return true
    }

    /**
     * Creates a meet from [draft] with [organiser] already going. Returns null, and changes
     * nothing, if the draft still has [MeetDraft.problems]. Online, the meet is saved to the
     * backend for others to see; offline it stays on this phone as a practice meet.
     */
    fun create(draft: MeetDraft, organiser: String, organiserCar: String, nowEpochMs: Long): Meet? {
        if (draft.problems(nowEpochMs).isNotEmpty()) return null
        val c = cloud
        val online = _account.value.online && c?.userId != null
        val base = draft.title.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(60).ifEmpty { "meet" }
        val taken = _meets.value.map { it.id }.toSet()
        val id = if (online) {
            // Shared meets get a random id that says nothing about the meet: when a meet is cancelled the
            // backend tells every connected phone its id (see docs/BACKEND.md), so a title in it would leak.
            sharedMeetId()
        } else {
            generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
        }
        val myId = if (online) c!!.userId!! else ""
        val meet = Meet(
            id = id,
            title = draft.title.trim(),
            organiser = organiser,
            organiserId = myId,
            startsAtEpochMs = draft.startsAtEpochMs,
            meetingPoint = draft.meetingPoint!!,
            stops = draft.stops,
            destination = draft.destination!!,
            maxCars = draft.maxCars,
            notes = draft.notes.trim().take(500),
            via = draft.loadedRoute?.let { ScenicRoutes.viaAlong(it.points, max = ScenicRoutes.MAX_PLACES - draft.stops.size) } ?: draft.via,
            path = draft.loadedRoute?.let { ScenicRoutes.simplify(it.points) } ?: emptyList(),
            rsvps = listOf(Rsvp(organiser, organiserCar, RsvpStatus.GOING, myId)),
            demo = !online,
        )
        _meets.update { list -> (list + meet).sortedBy { it.startsAtEpochMs } }
        if (online) savingIds.update { it + meet.id }
        // Apps (which have called connect) look up the road route; tests stay offline.
        if (c == null) return meet
        sharedScope.launch {
            // A loaded route is kept as it is; otherwise the road route through every place, in order.
            val path = if (meet.path.isNotEmpty()) null else withTimeoutOrNull(8_000) { RoadRoutes.fetch(placesOf(meet)) }?.let { ScenicRoutes.simplify(it) }
            val routed = if (path != null) meet.copy(path = path) else meet
            if (path != null) _meets.update { list -> list.map { if (it.id == meet.id) it.copy(path = path) else it } }
            if (online) {
                try {
                    c.createMeet(routed)
                } catch (e: Throwable) {
                    // Nothing typed is lost: the meet stays on this phone as a practice meet.
                    _meets.update { list -> list.map { if (it.id == meet.id) it.copy(demo = true) else it } }
                    _account.update { it.copy(notice = "Couldn't save ${meet.title} for others (${plain(e)}). It's kept on this phone as a practice meet") }
                }
                savingIds.update { it - meet.id }
                refreshNow()
            }
        }
        return meet
    }

    private fun placesOf(meet: Meet): List<LatLng> =
        ScenicRoutes.orderedPlaces(meet.meetingPoint.location, meet.stops.map { it.location }, meet.via, meet.destination.location)

    /**
     * The road line [draft] would follow, for the new-meet map: the loaded route, or the road through
     * every place in order. [onResult] gets null when it can't be fetched (no signal); call it again
     * after each change. Runs in the background; Swift hops back to the main thread itself.
     */
    fun previewRoute(draft: MeetDraft, onResult: (List<LatLng>?) -> Unit) {
        sharedScope.launch { onResult(routeFor(draft)) }
    }

    /**
     * Your past drives as organiser, with who came. [onResult] (on a background thread) gets the
     * drives, or null and the reason when they can't be loaded.
     */
    fun loadPastDrives(onResult: (List<PastDrive>?, String?) -> Unit) {
        val c = cloud
        if (c == null || !_account.value.online) return onResult(null, "You're offline. Past drives load when you're connected.")
        sharedScope.launch {
            try {
                onResult(c.pastDrives(Clock.System.now().toEpochMilliseconds()), null)
            } catch (e: Throwable) {
                onResult(null, PastDrive.LOAD_FAILED)
            }
        }
    }

    /** Whether you can invite past drivers to [meet]: your shared meet, not started yet, while online. */
    fun canInvitePastDrivers(meet: Meet, nowEpochMs: Long): Boolean =
        Invites.canInvite(meet, isMine(meet), _account.value.online, nowEpochMs)

    /**
     * Invites everyone who came on your earlier drives to [meetId]. [onResult] (on a background
     * thread) gets the words to show: "Invited 6 drivers", or why it didn't work.
     */
    fun invitePastDrivers(meetId: String, onResult: (String) -> Unit) {
        val c = cloud
        if (c == null || !_account.value.online) return onResult(Invites.errorText("you're offline"))
        sharedScope.launch {
            try {
                onResult(Invites.resultText(c.invitePastDrivers(meetId)))
            } catch (e: Throwable) {
                onResult(Invites.errorText(plain(e)))
            }
        }
    }

    /** Whether the meet page offers "Make a new invite link" (see [MeetLinks.canMakeNew]). */
    fun canMakeNewLink(meet: Meet): Boolean = MeetLinks.canMakeNew(meet, isMine(meet), _account.value.online)

    /**
     * "Make a new invite link", after the organiser has confirmed: the backend swaps the meet's link
     * token, and Invite and the QR code use the new link straight away. [onResult] (on a background
     * thread) gets the words to show: [MeetLinks.NEW_LINK_DONE], or why it didn't work.
     */
    fun makeNewLink(meetId: String, onResult: (String) -> Unit) {
        val c = cloud
        if (c == null || !_account.value.online) return onResult(MeetLinks.newLinkFailed("you're offline"))
        sharedScope.launch { onResult(replaceLinkToken(meetId) { c.newMeetLink(it) }) }
    }

    /**
     * Asks [newToken] for the meet's new link token and puts it in place of the old one, on the meet
     * and in the tokens later refreshes use. On failure the old link stays. Returns the words to show.
     */
    internal suspend fun replaceLinkToken(meetId: String, newToken: suspend (String) -> String): String {
        val token = try {
            newToken(meetId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return MeetLinks.newLinkFailed(plain(e))
        }
        if (!MeetLinks.isToken(token)) return MeetLinks.newLinkFailed("the backend sent back something unexpected")
        linkTokens.update { it + (meetId to token) }
        tokenFetchedAt.update { it + (meetId to Clock.System.now().toEpochMilliseconds()) }
        _meets.update { list -> list.map { if (it.id == meetId) it.copy(linkToken = token) else it } }
        return MeetLinks.NEW_LINK_DONE
    }

    /** "Invited by Aisha" on a meet you were invited to and haven't answered yet, else null. */
    fun invitedLabel(meet: Meet): String? = Invites.label(meet, answered = myRsvp(meet) != null)

    /** The same, for Kotlin callers. */
    suspend fun routeFor(draft: MeetDraft): List<LatLng>? {
        draft.loadedRoute?.let { return ScenicRoutes.simplify(it.points) }
        val start = draft.meetingPoint ?: return null
        val finish = draft.destination ?: return null
        val places = ScenicRoutes.orderedPlaces(start.location, draft.stops.map { it.location }, draft.via, finish.location)
        return withTimeoutOrNull(8_000) { RoadRoutes.fetch(places) }?.let { ScenicRoutes.simplify(it) }
    }

    /** Your answer to [meet], if any. */
    fun myRsvp(meet: Meet): Rsvp? = meet.rsvpOf(myName(), myIdFor(meet))

    /** Whether you can say you're going to [meet]. */
    fun canIGo(meet: Meet): Boolean = meet.canGo(myName(), myIdFor(meet))

    private fun myIdFor(meet: Meet): String = if (meet.demo) "" else myUserId().orEmpty()

    /** Whether you organise [meet] (and so may cancel it). */
    fun isMine(meet: Meet): Boolean =
        if (meet.demo) meet.organiser == myName() else meet.organiserId.isNotEmpty() && meet.organiserId == myUserId()

    /**
     * What's wrong with changing [meet] to these values, in words for the organiser; empty when
     * the change is fine. The car limit can't drop below the drivers already going.
     */
    fun editProblems(meet: Meet, startsAtEpochMs: Long, maxCars: Int, nowEpochMs: Long): List<String> = buildList {
        if (startsAtEpochMs <= nowEpochMs) add("Pick a time in the future")
        if (maxCars !in MeetDraft.MIN_CARS..MeetDraft.MAX_CARS) add("Allow between ${MeetDraft.MIN_CARS} and ${MeetDraft.MAX_CARS} cars")
        if (maxCars < meet.going.size) add("${meet.going.size} drivers are already going")
    }

    /** Changes the time, car limit or notes of a meet you organise. Returns false if it can't. */
    fun edit(meetId: String, startsAtEpochMs: Long, maxCars: Int, notes: String, nowEpochMs: Long): Boolean {
        val meet = meet(meetId) ?: return false
        if (meet.savedCopy || !isMine(meet) || editProblems(meet, startsAtEpochMs, maxCars, nowEpochMs).isNotEmpty()) return false
        val changed = meet.copy(startsAtEpochMs = startsAtEpochMs, maxCars = maxCars, notes = notes.trim().take(500))
        _meets.update { list -> list.map { if (it.id == meetId) changed else it }.sortedBy { it.startsAtEpochMs } }
        val c = cloud
        if (!meet.demo && c != null) {
            sharedScope.launch {
                try {
                    c.updateMeet(changed)
                } catch (e: Throwable) {
                    _account.update { it.copy(notice = "Couldn't save changes to ${meet.title}: ${plain(e)}") }
                }
                refreshNow()
            }
        }
        return true
    }

    /** Cancels a meet you organise: it disappears for everyone, with its answers. */
    fun cancel(meetId: String) {
        val meet = meet(meetId) ?: return
        if (meet.savedCopy || !isMine(meet)) return
        _meets.update { list -> list.filterNot { it.id == meetId } }
        val c = cloud
        if (!meet.demo && c != null) {
            sharedScope.launch {
                try {
                    c.deleteMeet(meetId)
                } catch (e: Throwable) {
                    _account.update { it.copy(notice = "Couldn't cancel ${meet.title}: ${plain(e)}") }
                }
                refreshNow()
            }
        }
    }

    /** Calls [onChange] with every new list, on a background thread. For Swift. */
    fun watch(onChange: (List<Meet>) -> Unit): Watcher =
        Watcher(sharedScope.launch { meets.collect { onChange(it) } })

    /** Calls [onChange] whenever an invite link's check starts or ends ([linkStatus]), on a background thread. For Swift. */
    fun watchLinks(onChange: () -> Unit): Watcher =
        Watcher(sharedScope.launch { linkStatus.collect { onChange() } })

    /** Calls [onChange] whenever the connection or your profile changes, on a background thread. For Swift. */
    fun watchAccount(onChange: (Account) -> Unit): Watcher =
        Watcher(sharedScope.launch { account.collect { onChange(it) } })
}

/** Where checking an opened invite link has got to. */
enum class LinkStatus {
    CHECKING,

    /** Wrong token, or no token, for a meet you can't otherwise see. */
    BAD,

    /** Couldn't be checked (no connection, say); Try again checks it again. */
    FAILED,
}

/** "m-" and 16 random letters and digits (about 79 bits): unique, and says nothing about the meet. */
internal fun sharedMeetId(random: Random = Random.Default): String =
    "m-" + (1..16).map { "abcdefghjkmnpqrstuvwxyz23456789"[random.nextInt(31)] }.joinToString("")

/** Demo meets around Singapore, on real road routes (see [SampleRoutes]). */
object SampleMeets {

    /** The road shape of the demo route, Marina Bay to Woodlands, along real roads. */
    val sundayRunPath: List<LatLng> get() = SampleRoutes.sundayRun

    /** [hour] o'clock on this phone's own clock, [daysAhead] days from today. */
    private fun dayAt(nowEpochMs: Long, daysAhead: Int, hour: Int): Long {
        val zone = TimeZone.currentSystemDefault()
        val today = Instant.fromEpochMilliseconds(nowEpochMs).toLocalDateTime(zone).date
        return LocalDateTime(today.plus(daysAhead, DateTimeUnit.DAY), LocalTime(hour, 0)).toInstant(zone).toEpochMilliseconds()
    }

    fun create(nowEpochMs: Long): List<Meet> = listOf(
        sundayRun(dayAt(nowEpochMs, 2, 7)),
        eastCoastNight(dayAt(nowEpochMs, 5, 21)),
        desaruTrip(dayAt(nowEpochMs, 9, 6)),
    )

    fun sundayRun(startsAt: Long) = Meet(
        demo = true,
        id = "sunday-run",
        title = "Sunrise run to Woodlands",
        organiser = "Aisha",
        startsAtEpochMs = startsAt,
        meetingPoint = Place("Marina Bay car park", sundayRunPath.first()),
        stops = listOf(Place("Fuel stop, Thomson", LatLng(1.36001, 103.83057))),
        destination = Place("Woodlands waterfront", sundayRunPath.last()),
        maxCars = 12,
        notes = "Easy pace, no racing. Breakfast at the end.",
        path = sundayRunPath,
        rsvps = listOf(
            Rsvp("Aisha", "Honda Civic Type R", RsvpStatus.GOING),
            Rsvp("Ben", "Toyota GR86", RsvpStatus.GOING),
            Rsvp("Chen", "Mazda MX-5", RsvpStatus.GOING),
            Rsvp("Dev", "VW Golf GTI", RsvpStatus.GOING),
            Rsvp("Ethan", "Subaru WRX", RsvpStatus.GOING),
            Rsvp("Farah", "Mini Cooper S", RsvpStatus.MAYBE),
        ),
    )

    private fun eastCoastNight(startsAt: Long) = Meet(
        demo = true,
        id = "east-coast-night",
        title = "Night drive: East Coast",
        organiser = "Ben",
        startsAtEpochMs = startsAt,
        meetingPoint = Place("East Coast Park, carpark C2", LatLng(1.3010, 103.9120)),
        stops = emptyList(),
        destination = Place("Changi Village", LatLng(1.3890, 103.9880)),
        path = SampleRoutes.eastCoast,
        maxCars = 4,
        notes = "Small group. Supper at Changi Village.",
        rsvps = listOf(
            Rsvp("Ben", "Toyota GR86", RsvpStatus.GOING),
            Rsvp("Gwen", "BMW M2", RsvpStatus.GOING),
            Rsvp("Hafiz", "Nissan 370Z", RsvpStatus.GOING),
            Rsvp("Ivan", "Hyundai i30 N", RsvpStatus.GOING),
        ),
    )

    private fun desaruTrip(startsAt: Long) = Meet(
        demo = true,
        id = "desaru-trip",
        title = "Weekend trip to Desaru",
        organiser = "Chen",
        startsAtEpochMs = startsAt,
        meetingPoint = Place("Woodlands meeting point", LatLng(1.4430, 103.7690)),
        stops = listOf(Place("Causeway checkpoint", LatLng(1.4630, 103.7680))),
        destination = Place("Desaru Coast", LatLng(1.5530, 104.2600)),
        path = SampleRoutes.desaru,
        maxCars = 6,
        notes = "Passports, Touch 'n Go card and a full tank before the checkpoint.",
        rsvps = listOf(
            Rsvp("Chen", "Mazda MX-5", RsvpStatus.GOING),
            Rsvp("Dev", "VW Golf GTI", RsvpStatus.GOING),
            Rsvp("Jas", "Kia Stinger", RsvpStatus.MAYBE),
        ),
    )
}

/** What an organiser fills in to create a meet. */
data class MeetDraft(
    val title: String,
    val startsAtEpochMs: Long,
    val meetingPoint: Place?,
    val destination: Place?,
    val stops: List<Place>,
    val maxCars: Int,
    val notes: String,
    /** Pass-through points dropped on the map, in order (see [ScenicRoutes]). */
    val via: List<LatLng> = emptyList(),
    /** A route loaded from a GPX file; when set, the meet follows it exactly. */
    val loadedRoute: GpxRoute? = null,
) {
    /** What still needs fixing, in words for the organiser. Empty means it can be created. */
    fun problems(nowEpochMs: Long): List<String> = buildList {
        if (title.isBlank()) add("Give the meet a name")
        if (startsAtEpochMs <= nowEpochMs) add("Pick a time in the future")
        if (meetingPoint == null) add("Choose where to meet")
        if (destination == null) add("Choose where it ends")
        if (meetingPoint != null && meetingPoint == destination && stops.isEmpty()) add("Start and finish are the same place: add a stop")
        if (maxCars !in MIN_CARS..MAX_CARS) add("Allow between $MIN_CARS and $MAX_CARS cars")
        if (stops.size + via.size > ScenicRoutes.MAX_PLACES) add("Use up to ${ScenicRoutes.MAX_PLACES} stops and pass-through points")
    }

    companion object {
        const val MIN_CARS = 2
        const val MAX_CARS = 50
    }
}

/** Popular meeting places, offered before a search ([PlaceSearch]) and when there's no signal. */
object KnownPlaces {
    val all: List<Place> = listOf(
        Place("Marina Bay car park", LatLng(1.2834, 103.8607)),
        Place("East Coast Park, carpark C2", LatLng(1.3010, 103.9120)),
        Place("Changi Village", LatLng(1.3890, 103.9880)),
        Place("Woodlands waterfront", LatLng(1.4430, 103.7690)),
        Place("Mandai lookout", LatLng(1.4040, 103.7900)),
        Place("Punggol Point", LatLng(1.4200, 103.9100)),
        Place("Jurong Lake Gardens", LatLng(1.3410, 103.7240)),
        Place("Sentosa Gateway", LatLng(1.2650, 103.8200)),
        Place("Kranji countryside", LatLng(1.4300, 103.7200)),
        Place("Desaru Coast", LatLng(1.5530, 104.2600)),
    )
}

/** What [plain] says when the phone has no connection (or a sign-in ran out offline). */
internal const val NO_CONNECTION = "no connection"

/** A short reason for a failed request: the database's own message when it gave one, not the whole HTTP dump. */
internal fun plain(e: Throwable): String {
    // The sign-in ran out while offline and couldn't be renewed.
    if (e is TokenExpiredException) return NO_CONNECTION
    val text = e.message.orEmpty()
    Regex("(You can |The convoy opens |This meet is over|This meet no longer exists|This invite link |Only the organiser |Sign in first)[^\"\n]*").find(text)?.let { return it.value }
    if (text.contains("Unable to resolve host", ignoreCase = true) || text.contains("timeout", ignoreCase = true)) {
        return NO_CONNECTION
    }
    return text.lineSequence().firstOrNull()?.take(120) ?: "unknown error"
}

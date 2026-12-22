package com.mekinial.karte.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The copy of your next meets kept for when there's no signal. */
class SavedMeetsTest {
    private class MapStore : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private val store = MapStore()
    private val hour = 60 * 60_000L
    private val now = 1_800_000_000_000L
    private val me = Profile("Tester", "Civic")
    private val run = SampleMeets.sundayRun(now + 5 * hour).copy(
        demo = false, id = "m-1", organiserId = "u-aisha", linkToken = "secret-token", invitedBy = "Aisha",
        via = listOf(LatLng(1.31, 103.85)),
        rsvps = listOf(Rsvp("Aisha", "Type R", RsvpStatus.GOING, "u-aisha"), Rsvp("Tester", "Civic", RsvpStatus.MAYBE, "u-me")),
    )

    @BeforeTest fun useMap() { SavedMeets.store = store }
    @AfterTest fun putBack() { SavedMeets.store = null }

    @Test
    fun aMeetComesBackAsItWasButMarkedAsACopy() {
        SavedMeets.save("u-me", me, listOf(run), now)
        val copy = assertNotNull(SavedMeets.load(now))
        assertEquals("u-me", copy.userId)
        assertEquals(me, copy.me)
        val meet = copy.meets.single()
        assertTrue(meet.savedCopy)
        assertEquals(run.copy(linkToken = null, savedCopy = true, path = meet.path), meet)
        assertTrue(meet.path.size in 2..300)
        assertEquals(run.route.lengthMeters, meet.route.lengthMeters, run.route.lengthMeters * 0.02, "the short road line is still about as long")
        assertEquals(RsvpStatus.MAYBE, meet.rsvpOf("Someone else", "u-me")?.status)
    }

    @Test
    fun inviteLinkSecretsAreNeverWritten() {
        SavedMeets.save("u-me", me, listOf(run), now)
        assertFalse(store.map.values.any { "secret-token" in it })
    }

    @Test
    fun onlyTheNextTenAndNothingThatIsOver() {
        val many = (0 until 15).map { run.copy(id = "m-$it", startsAtEpochMs = now + it * hour) }
        SavedMeets.save("u-me", me, many + run.copy(id = "practice", demo = true), now)
        assertEquals((0 until 10).map { "m-$it" }, SavedMeets.load(now)!!.meets.map { it.id })
        assertTrue(SavedMeets.load(now + 48 * hour)!!.meets.isEmpty())
    }

    @Test
    fun forgottenOrUnreadableMeansNothing() {
        assertNull(SavedMeets.load(now))
        SavedMeets.save("u-me", me, listOf(run), now)
        SavedMeets.forget()
        assertTrue(store.map.isEmpty())
        store.map["karte-saved-meets"] = "{not json"
        assertNull(SavedMeets.load(now))
    }

    @Test
    fun startingASavedCopyNeverSimulatesRealDrivers() {
        ConvoySession.startConvoy(run.copy(savedCopy = true))
        assertTrue(ConvoySession.current().isEnded)
        assertFalse(ConvoySession.wantsLocation())
        assertFalse(ConvoySession.isRunning("m-1"))
    }
}

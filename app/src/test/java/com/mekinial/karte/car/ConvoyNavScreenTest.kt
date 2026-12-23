package com.mekinial.karte.car

import android.app.Application
import android.os.Looper
import androidx.car.app.CarContext
import androidx.car.app.HandshakeInfo
import androidx.car.app.model.CarColor
import androidx.car.app.OnDoneCallback
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.testing.navigation.TestNavigationManager
import com.mekinial.karte.core.CarCall
import com.mekinial.karte.core.Turn
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import androidx.car.app.testing.ScreenController
import androidx.car.app.testing.TestAppManager
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import com.mekinial.karte.TurnByTurn
import com.mekinial.karte.core.Car
import com.mekinial.karte.core.CarIdle
import com.mekinial.karte.core.ConvoyCall
import com.mekinial.karte.core.ConvoyPhase
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.ConvoyState
import com.mekinial.karte.core.LatLng
import com.mekinial.karte.core.Route
import com.mekinial.karte.core.SuddenStop
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The Android Auto screen, with Google's car test library: each template is built the way the car
 * asks for it, so one with parts the car would refuse (and close the app over) fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ConvoyNavScreenTest {
    private val route = Route(listOf(LatLng(1.30, 103.60), LatLng(1.30, 103.90)))
    private fun car(id: String, meters: Double, name: String) = Car(id, name, meters, 70.0)
    private val together = ConvoyState(
        route,
        listOf(car("a", 7300.0, "Aisha (leader)"), car("me", 7000.0, "You"), car("d", 6800.0, "Dev")),
        600.0,
        myCarId = "me",
        leaderCarId = "a",
    )

    private val convoy = MutableStateFlow(together)
    private val directions = MutableStateFlow(TurnByTurn.Guidance())
    private val looper = shadowOf(Looper.getMainLooper())
    private lateinit var car: TestCarContext
    private lateinit var controller: ScreenController

    /** The first template, before anything on it has changed: built when the car asks. */
    private fun redraw() {
        controller.screen.invalidate()
        pass(1)
    }

    private fun open(level: Int) {
        car = TestCarContext.createCarContext(RuntimeEnvironment.getApplication())
        // The car says how much it can show when it connects; the test library leaves that out.
        CarContext::class.java.getDeclaredMethod("updateHandshakeInfo", HandshakeInfo::class.java)
            .apply { isAccessible = true }.invoke(car, HandshakeInfo("test", level))
        controller = ScreenController(ConvoyNavScreen(car, convoy, convoy.value, directions)).moveToState(Lifecycle.State.RESUMED)
        pass(1)
    }

    private fun pass(seconds: Long) = looper.idleFor(Duration.ofSeconds(seconds))

    private fun show(state: ConvoyState, seconds: Long = 1) {
        convoy.value = state
        pass(seconds)
    }

    private val templates get() = controller.templatesReturned.map { it as NavigationTemplate }
    private val card get() = (templates.last().navigationInfo as MessageInfo).let { "${it.title} | ${it.text}" }
    private val toasts get() = car.getCarService(TestAppManager::class.java).toastsShown.map { it.toString() }

    private fun moved(byMeters: Double) = together.copy(cars = together.cars.map { if (it.id == "d") it.copy(metersAlongRoute = it.metersAlongRoute - byMeters) else it })

    @Test
    fun theCardFollowsTheConvoy() {
        for (level in listOf(1, 2, 5, 6)) {
            convoy.value = together.copy(phase = ConvoyPhase.GATHERING)
            open(level)
            show(together)
            assertEquals("Convoy together | 2nd of 3 · Aisha 300 m ahead · Dev 200 m behind", card)
            show(moved(1500.0))
            assertTrue(card, card.startsWith("1 car cut off | Dev is 1.7 km"))
            show(together.copy(phase = ConvoyPhase.ENDED))
        }
    }

    @Test
    fun distancesAloneDoNotRedrawTheCardEverySecond() {
        open(5)
        pass(10)
        show(moved(50.0))
        val before = templates.size
        for (i in 2..5) show(moved(50.0 * i))
        assertEquals(before, templates.size)
        pass(5)
        show(moved(300.0))
        assertEquals(before + 1, templates.size)
        assertTrue(card, card.endsWith("Dev 500 m behind"))
    }

    private val turn = TurnByTurn.Guidance(
        active = true, instruction = "Turn right onto Raffles Avenue", turn = Turn.RIGHT, distanceToTurn = "350 m", metersToTurn = 352.0,
        remaining = "12.4 km · 18 min", metersLeft = 12_400.0, secondsLeft = 1080.0, to = "Woodlands waterfront",
    )

    @Test
    fun onOldCarsTheNextTurnIsText() {
        open(1)
        directions.value = turn
        pass(1)
        assertEquals("→ 350 m · Turn right onto Raffles Avenue | ${together.statusDetail}", card)
        show(moved(1500.0))
        assertTrue(card, card.contains("| 1 car cut off: Dev is"))
        assertEquals(listOf("Report", "Mute", "Exit"), buttons())
    }

    @Test
    fun theNextTurnIsOnTheCarsOwnCard() {
        for (level in listOf(5, 6, 7)) {
            convoy.value = together
            directions.value = TurnByTurn.Guidance()
            open(level)
            redraw()
            assertEquals(listOf("Report", "Navigate", "Maps"), buttons())
            directions.value = TurnByTurn.Guidance(active = true, loading = true, to = "Woodlands waterfront")
            pass(1)
            assertTrue((templates.last().navigationInfo as RoutingInfo).isLoading)
            directions.value = turn
            pass(1)
            val info = templates.last().navigationInfo as RoutingInfo
            assertEquals("Turn right onto Raffles Avenue", info.currentStep!!.cue.toString())
            assertEquals(Maneuver.TYPE_TURN_NORMAL_RIGHT, info.currentStep!!.maneuver!!.type)
            assertEquals(350.0, info.currentDistance!!.displayDistance, 0.0)
            val bar = templates.last().destinationTravelEstimate!!
            assertEquals(12.4, bar.remainingDistance!!.displayDistance, 0.0)
            assertEquals(1080, bar.remainingTimeSeconds)
            // The convoy stays in view, naming nobody.
            assertEquals("Together · 2nd of 3", bar.tripText.toString())
            show(moved(1500.0))
            assertEquals("1 car cut off", templates.last().destinationTravelEstimate!!.tripText.toString())
            assertEquals(CarColor.RED, templates.last().backgroundColor)
            assertEquals(listOf("Report", "Mute", "Exit"), buttons())
            directions.value = turn.copy(problem = "Couldn't get directions")
            pass(1)
            assertEquals("Couldn't get directions", toasts.last())
            assertTrue(card, card.startsWith("1 car cut off"))
            assertEquals(listOf("Report", "Navigate", "Maps"), buttons())
        }
    }

    @Test
    fun everyKindOfTurnCanBeShown() {
        open(5)
        for (kind in Turn.entries) {
            directions.value = turn.copy(turn = kind, instruction = kind.name)
            pass(1)
            assertEquals(kind.name, (templates.last().navigationInfo as RoutingInfo).currentStep!!.cue.toString())
        }
    }

    @Test
    fun theMapFollowsYouOrTheConvoy() {
        open(5)
        redraw()
        fun last() = templates.last().mapActionStrip!!.actions.last()
        val convoyIcon = last().icon
        last().onClickDelegate!!.sendClick(done)
        pass(1)
        assertTrue(last().icon != convoyIcon)
        last().onClickDelegate!!.sendClick(done)
        pass(1)
        assertEquals(convoyIcon, last().icon)
    }

    @Test
    fun oneTapTellsTheConvoy() {
        for (level in listOf(1, 2, 5, 7)) {
            convoy.value = together
            open(level)
            val sent = ArrayList<CarCall>()
            val report = ScreenController(ReportScreen(car, convoy) { sent += it }).moveToState(Lifecycle.State.RESUMED)
            val grid = report.screen.onGetTemplate() as GridTemplate
            val items = grid.singleList!!.items.map { it as GridItem }
            assertTrue(items.size >= 6)
            assertEquals(listOf("Police", "Hazard", "Accident", "Roadworks", "Pulled over", "Need fuel"), items.take(6).map { it.title.toString() })
            items[4].onClickDelegate!!.sendClick(done)
            pass(1)
            assertEquals(listOf(CarCall.PULLED_OVER), sent)
            assertEquals("Told the convoy: pulled over", toasts.last())
        }
    }

    @Test
    fun theCarHearsAboutTheTrip() {
        open(5)
        var stopped = 0
        val navigation = CarNavigation(car, directions) { stopped++ }
        val manager = car.getCarService(TestNavigationManager::class.java)
        val scope = MainScope()
        scope.launch { navigation.run() }
        pass(1)
        assertEquals(0, manager.navigationStartedCount)
        directions.value = TurnByTurn.Guidance(active = true, loading = true, to = "Woodlands waterfront")
        pass(1)
        directions.value = turn
        pass(1)
        assertEquals(1, manager.navigationStartedCount)
        val trip = manager.tripsSent.last()
        assertEquals("Woodlands waterfront", trip.destinations.single().name.toString())
        assertEquals("Turn right onto Raffles Avenue", trip.steps.single().cue.toString())
        // Waze or Google Maps starts navigating. (The test car doesn't pass that on, so the callback is called directly.)
        manager.navigationManagerCallback!!.onStopNavigation()
        assertEquals(1, stopped)
        directions.value = TurnByTurn.Guidance()
        pass(1)
        directions.value = turn
        pass(1)
        assertEquals(2, manager.navigationStartedCount)
        directions.value = TurnByTurn.Guidance()
        pass(1)
        assertEquals(1, manager.navigationEndedCount)
        navigation.close()
        scope.cancel()
    }

    @Test
    fun yourNextMeetStartsFromTheCarOnlyWhenItsTime() {
        open(5)
        val meet = together.copy(cars = emptyList(), phase = ConvoyPhase.GATHERING, idleNote = "Next: Sunday run, tomorrow 7 am.")
        show(meet)
        assertEquals(listOf("Navigate", "Maps"), buttons())
        show(meet.copy(canStart = true))
        assertEquals(listOf("Start convoy", "Navigate", "Maps"), buttons())
    }

    private val done = object : OnDoneCallback {}
    private fun buttons() = templates.last().actionStrip!!.actions.map { it.title.toString() }

    @Test
    fun warningsPopUpOnOldAndNewCars() {
        val busy = together.copy(
            calls = listOf(ConvoyCall("d", "Dev", "Need fuel", 1)),
            suddenStops = listOf(SuddenStop("a", "Aisha (leader)", 7300.0, 1)),
        )
        open(1)
        show(busy)
        assertEquals(1, toasts.size)
        assertTrue(toasts[0], toasts[0].contains("stopped suddenly"))
        // A car with proper alerts gets those instead.
        convoy.value = together
        open(5)
        show(busy)
        assertTrue(toasts.isEmpty())
    }

    @Test
    fun withNoConvoyStartedTheCarNeverShowsThePracticeOne() {
        // The app's own source, as in the car: the practice convoy is standing by, and nobody started it.
        val idle = CarIdle.current()
        assertTrue(!ConvoySession.wasStarted() && !ConvoySession.wantsLocation() && !ConvoySession.isPractice())
        for (level in listOf(1, 5)) {
            convoy.value = idle
            open(level)
            // Nothing on the card changes, so the car is never asked to redraw it: build it as the car first does.
            val first = controller.screen.onGetTemplate() as NavigationTemplate
            val info = first.navigationInfo as MessageInfo
            assertEquals("No convoy running | Open a meet on your phone and tap Start convoy.", "${info.title} | ${info.text}")
            assertTrue(toasts.isEmpty())
            assertEquals(listOf("Practice"), first.actionStrip!!.actions.map { it.title.toString() })
        }
    }

    @Test
    fun theButtonsAtTheMeetingPoint() {
        val waiting = together.copy(phase = ConvoyPhase.GATHERING)
        for (level in listOf(1, 5)) {
            convoy.value = together
            open(level)
            show(waiting)
            assertEquals("Running late", buttons().first())
            show(waiting.copy(checkedInIds = setOf("me")))
            assertTrue(buttons().toString(), "Running late" !in buttons())
            show(waiting.copy(leaderCarId = "me"))
            assertEquals(listOf("Set off", "In 5 min", "Navigate", "Maps"), buttons())
        }
    }

    @Test
    fun theCardHasThePhonesColours() {
        fun colour() = templates.last().backgroundColor
        for (level in listOf(1, 5)) {
            convoy.value = together.copy(phase = ConvoyPhase.ENDED)
            open(level)
            show(together.copy(phase = ConvoyPhase.GATHERING))
            assertEquals(CarColor.BLUE, colour())
            show(together)
            assertEquals(CarColor.GREEN, colour())
            show(moved(1500.0))
            assertEquals(CarColor.RED, colour())
            show(moved(1500.0).copy(connectionLost = true))
            assertEquals(null, colour())
            show(together.copy(phase = ConvoyPhase.ENDED))
            assertEquals(null, colour())
        }
    }
}

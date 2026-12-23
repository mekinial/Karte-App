package com.mekinial.karte.car

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import androidx.car.app.AppManager
import androidx.car.app.versioning.CarAppApiLevels
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Alert
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarText
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.mekinial.karte.LocationShareService
import com.mekinial.karte.R
import com.mekinial.karte.TurnByTurn
import com.mekinial.karte.core.CarAlert
import com.mekinial.karte.core.CarAlerts
import com.mekinial.karte.core.CarCall
import com.mekinial.karte.core.CarIdle
import com.mekinial.karte.core.ConvoyPhase
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.ConvoyState
import com.mekinial.karte.core.GapStatus
import com.mekinial.karte.core.GatherCall
import com.mekinial.karte.core.LocationNotice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The dashboard screen, laid out as in Waze: the road ahead of you on the 3D map (CarMapSurface), the car's own
 * turn card and arrival bar while Karte's directions are on, one Report button (ReportScreen), and how the convoy
 * is doing always in view. Nothing here needs reading or typing while driving.
 */
class ConvoyNavScreen(
    carContext: CarContext,
    /** The convoy, or with none started your next meet (see [CarIdle]). */
    private val convoy: Flow<ConvoyState> = CarIdle.state,
    private var state: ConvoyState = CarIdle.current(),
    private val directions: StateFlow<TurnByTurn.Guidance> = TurnByTurn.guidance,
) : Screen(carContext) {
    private val surface = CarMapSurface(carContext, dark = carContext.isDarkMode)
    private var guide = directions.value
    /** The map follows your own car (Waze's way), or shows the whole convoy. */
    private var followMe = true
    private val navigating get() = guide.needsLocation
    private val alerts = CarAlerts()
    // The card as last drawn, and when.
    private var shownCard = card()
    private var shownKey = cardKey()
    private var shownAt = 0L

    init {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(surface)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = surface.release()
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    directions.collect {
                        // The card has no room for it; the reason says what to do instead.
                        if (it.problem != null && it.problem != guide.problem) say(it.problem)
                        guide = it
                        surface.guide(it)
                        refreshCard()
                    }
                }
                convoy.collect {
                    state = it
                    surface.show(it) // the map updates every tick
                    alerts.next(it, SystemClock.elapsedRealtime())?.let(::show)
                    refreshCard()
                }
            }
        }
    }

    /** A pop-up over the map: a proper alert on cars that have them (car API level 5), else a line of text. */
    private fun show(alert: CarAlert) {
        if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_5) {
            carContext.getCarService(AppManager::class.java).showAlert(
                Alert.Builder(alert.key.hashCode(), CarText.create(alert.title), alert.seconds * 1000L)
                    .setSubtitle(CarText.create(alert.text))
                    .build(),
            )
        } else {
            CarToast.makeText(carContext, alert.text, CarToast.LENGTH_LONG).show()
        }
    }

    /** Directions on the car's own turn card. Older cars can't show the convoy beside it (car API level 5), so there they stay text. */
    private fun showsTurn() = navigating && !state.isEnded && carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_5

    /** The card's title and text: how the convoy is, or, with directions on, the next turn with the convoy under it. */
    private fun card(): Pair<String, String> {
        val g = guide
        if (!g.hasTurn || state.isEnded) return state.statusTitle to state.statusDetail
        val convoy = if (state.isTogether) state.statusDetail else "${state.statusTitle}: ${state.statusDetail}"
        return "${g.arrow} ${g.distanceToTurn} · ${g.instruction}" to convoy
    }

    /** What the card is about, without its distances. */
    private fun cardKey(): String {
        val split = state.status as? GapStatus.Spread
        return listOf(
            state.phase, state.reconnecting, state.idleNote, state.amLeader, state.checkedInIds.size, state.arrived.size,
            ConvoySession.isPractice(), split?.cutOff?.size, split?.widest?.behind?.id, guide.instruction,
            navigating, guide.loading, guide.muted, guide.turn, state.canStart,
        ).joinToString(":")
    }

    /** Redraws the card at once when it's about something else; when only a distance changed, every few seconds. */
    private fun refreshCard() {
        val card = card().let { (title, text) -> title to "$text · ${guide.remaining}" }
        val key = cardKey()
        if (card == shownCard && key == shownKey) return
        val now = SystemClock.elapsedRealtime()
        if (key == shownKey && now - shownAt < if (guide.active) 2_000 else 5_000) return
        shownCard = card
        shownKey = key
        shownAt = now
        invalidate()
    }

    override fun onGetTemplate(): Template {
        val template = NavigationTemplate.Builder().setActionStrip(buttons())
        if (showsTurn()) {
            // The car's own turn card and arrival bar, with the convoy in the bar.
            template.setNavigationInfo(CarTurns.routing(carContext, guide))
            CarTurns.left(guide)?.let { left ->
                left.setTripText(CarText.create(if (state.isIdle) "To ${guide.to}" else state.lockLine))
                template.setDestinationTravelEstimate(left.build())
            }
        } else {
            val (title, text) = card()
            template.setNavigationInfo(MessageInfo.Builder(title).setText(text).build())
        }
        cardColor()?.let(template::setBackgroundColor)
        // The map's own buttons, on cars that have them (car API level 2): pan, zoom, and what it follows.
        if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_2) {
            template.setMapActionStrip(mapActions())
            template.setPanModeListener { panning -> if (!panning) surface.recenter() }
        }
        return template.build()
    }

    /** The buttons follow the convoy: none yet, waiting at the meeting point, driving, or ended. Four at most. */
    private fun buttons(): ActionStrip {
        val buttons = ArrayList<Action>()
        val practice = ConvoySession.isPractice()
        val waiting = state.isGathering && !state.isIdle
        val driving = state.phase == ConvoyPhase.DRIVING
        if (state.canStart) buttons += button(CarIdle.START, onClick = ::startConvoy)
        if (waiting && state.amLeader) buttons += button("Set off") { ConvoySession.setOff() }
        if (waiting) GatherCall.shortLabel(state)?.let { label ->
            buttons += button(label) {
                CarToast.makeText(carContext, GatherCall.told(state), CarToast.LENGTH_SHORT).show()
                GatherCall.send()
            }
        }
        if (driving) buttons += button(CarCall.BUTTON, R.drawable.ic_car_report) { screenManager.push(ReportScreen(carContext, convoy)) }
        if (navigating) {
            // Exit, as on the phone: End would read like ending the convoy.
            buttons += if (guide.muted) button("Sound on", R.drawable.ic_car_muted) { TurnByTurn.setMuted(false) }
            else button("Mute", R.drawable.ic_car_sound) { TurnByTurn.setMuted(true) }
            buttons += button("Exit", R.drawable.ic_car_close) { TurnByTurn.stop() }
        } else if (!practice && (state.hasNextMeet || waiting || driving)) {
            buttons += button(CarIdle.NAVIGATE, R.drawable.ic_car_navigate, ::navigate)
        }
        when {
            state.isIdle && !state.hasNextMeet -> buttons += button(CarIdle.PRACTICE) { CarIdle.startPractice() }
            // A drive with real cars is ended on the phone; a practice one, which may have been started here, here too.
            practice -> buttons += button("End practice") { ConvoySession.endConvoy() }
            !navigating -> buttons += button("Maps", onClick = ::openMaps)
        }
        return ActionStrip.Builder().apply { buttons.take(MAX_BUTTONS).forEach(::addAction) }.build()
    }

    private fun button(title: String, icon: Int? = null, onClick: () -> Unit): Action =
        Action.Builder().setTitle(title).setOnClickListener(onClick).apply { icon?.let { setIcon(CarTurns.icon(carContext, it)) } }.build()

    /** Karte's own directions, on the car's turn card: to the meeting point, then the stops and the finish. */
    private fun navigate() = withLocation {
        TurnByTurn.start(carContext, state.navigationPoints, LocationNotice.directionsTarget(state))
    }

    private fun startConvoy() {
        if (!CarIdle.startNextMeet()) return
        withLocation {
            LocationShareService.start(carContext)
            lifecycleScope.launch {
                // Android may not let the app start using the location while the phone shows something else.
                delay(4_000)
                if (ConvoySession.wantsLocation() && !LocationShareService.running.value) say("Open Karte on your phone to share your location")
            }
        }
    }

    /** Runs [then] once location is allowed; the question shows on the phone. */
    private fun withLocation(then: () -> Unit) {
        val either = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (either.any { ContextCompat.checkSelfPermission(carContext, it) == PackageManager.PERMISSION_GRANTED }) return then()
        say("Allow location on your phone")
        carContext.requestPermissions(either) { granted, _ -> if (granted.isNotEmpty()) then() }
    }

    private fun say(text: String) = CarToast.makeText(carContext, text, CarToast.LENGTH_LONG).show()

    /**
     * Hands turn-by-turn to the driver's default navigation app (Waze or Google Maps) on the car screen.
     * Only one navigation app shows at a time, so the convoy goes to the background until the driver
     * switches back.
     */
    private fun openMaps() {
        val to = state.nextTarget // the next stop, or the finish
        carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, Uri.parse("geo:0,0?q=${to.lat},${to.lng}")))
    }

    /**
     * The phone's colours: blue while gathering, green together, red when someone is cut off, else the
     * car's own grey. The words say the same, so nothing rests on the colour; the car picks the shade,
     * and may leave it out.
     */
    private fun cardColor(): CarColor? = when {
        state.isIdle || state.isEnded || state.reconnecting -> null
        state.isGathering -> CarColor.BLUE
        state.isTogether -> CarColor.GREEN
        else -> CarColor.RED
    }

    /** The car's setting for night or day changed (many cars switch with their headlights). */
    fun onCarDarkModeChanged() = surface.setDark(carContext.isDarkMode)

    private fun mapActions(): ActionStrip {
        fun button(icon: Int, onClick: () -> Unit) = Action.Builder()
            .setIcon(CarTurns.icon(carContext, icon))
            .setOnClickListener(onClick)
            .build()
        return ActionStrip.Builder()
            .addAction(Action.PAN)
            .addAction(button(R.drawable.ic_car_zoom_in, surface::zoomIn))
            .addAction(button(R.drawable.ic_car_zoom_out, surface::zoomOut))
            .addAction(
                button(if (followMe) R.drawable.ic_car_convoy else R.drawable.ic_car_recenter) {
                    followMe = !followMe
                    surface.follow(followMe)
                    invalidate()
                },
            )
            .build()
    }

    private companion object {
        /** All the car takes. */
        const val MAX_BUTTONS = 4
    }
}

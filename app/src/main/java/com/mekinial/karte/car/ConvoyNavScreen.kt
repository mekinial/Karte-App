package com.mekinial.karte.car

import android.content.Intent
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
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.mekinial.karte.R
import com.mekinial.karte.TurnByTurn
import com.mekinial.karte.core.CarAlert
import com.mekinial.karte.core.CarAlerts
import com.mekinial.karte.core.CarIdle
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.ConvoyState
import com.mekinial.karte.core.GapStatus
import com.mekinial.karte.core.GatherCall
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The dashboard screen: the convoy on its 3D map on the car display (CarMapSurface), the together-or-split status
 * at the top, and a few big buttons. Nothing here needs reading or typing while driving.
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
                        guide = it
                        surface.guide(it) // with directions on, the map follows your car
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

    /** The card's title and text: how the convoy is, or, with directions on, the next turn with the convoy under it. */
    private fun card(): Pair<String, String> {
        val g = guide
        val turn = g.active && !g.arrived && g.problem == null && g.instruction.isNotBlank()
        if (!turn || state.isEnded) return state.statusTitle to state.statusDetail
        val convoy = if (state.isTogether) state.statusDetail else "${state.statusTitle}: ${state.statusDetail}"
        return "${g.arrow} ${g.distanceToTurn} · ${g.instruction}" to convoy
    }

    /** What the card is about, without its distances. */
    private fun cardKey(): String {
        val split = state.status as? GapStatus.Spread
        return listOf(
            state.phase, state.reconnecting, state.idleNote, state.amLeader, state.checkedInIds.size, state.arrived.size,
            ConvoySession.isPractice(), split?.cutOff?.size, split?.widest?.behind?.id, guide.active, guide.instruction,
        ).joinToString(":")
    }

    /** Redraws the card at once when it's about something else; when only a distance changed, every few seconds. */
    private fun refreshCard() {
        val card = card()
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
        val fuel = Action.Builder()
            .setTitle("Need fuel")
            .setOnClickListener { ConvoySession.sendQuickCall("Need fuel at the next stop") }
            .build()

        val pulledOver = Action.Builder()
            .setTitle("Pulled over")
            .setOnClickListener { ConvoySession.sendQuickCall("Pulled over") }
            .build()

        // Hands turn-by-turn to the driver's default navigation app (Waze or Google Maps)
        // on the car screen. Only one navigation app shows at a time, so the convoy view
        // goes to the background until the driver switches back.
        val openMaps = Action.Builder()
            .setTitle("Maps")
            .setOnClickListener {
                val to = state.nextTarget // the next stop, or the finish
                carContext.startCarApp(
                    Intent(CarContext.ACTION_NAVIGATE, Uri.parse("geo:0,0?q=${to.lat},${to.lng}")),
                )
            }
            .build()

        val setOff = Action.Builder()
            .setTitle("Set off")
            .setOnClickListener { ConvoySession.setOff() }
            .build()

        val gatherCall = GatherCall.shortLabel(state)?.let {
            Action.Builder()
                .setTitle(it)
                .setOnClickListener {
                    CarToast.makeText(carContext, GatherCall.told(state), CarToast.LENGTH_SHORT).show()
                    GatherCall.send()
                }
                .build()
        }

        // A drive with real cars is ended on the phone; a practice one, which may have been started here, here too.
        val end = Action.Builder()
            .setTitle("End practice")
            .setOnClickListener { ConvoySession.endConvoy() }
            .build()
        val last = if (ConvoySession.isPractice()) end else openMaps

        val practice = Action.Builder()
            .setTitle(CarIdle.PRACTICE)
            .setOnClickListener { CarIdle.startPractice() }
            .build()

        val (title, text) = card()
        val info = MessageInfo.Builder(title).setText(text).build()

        // The buttons follow the convoy: waiting at the meeting point, driving, or ended.
        val actions = ActionStrip.Builder()
        when {
            // No convoy yet: directions to your next meet, or a practice drive to see how it works.
            state.isIdle -> actions.addAction(if (state.hasNextMeet) openMaps else practice)
            state.isEnded -> actions.addAction(openMaps)
            state.isGathering -> {
                if (state.amLeader) actions.addAction(setOff)
                gatherCall?.let(actions::addAction)
                actions.addAction(last)
            }
            else -> actions.addAction(fuel).addAction(pulledOver).addAction(last)
        }

        val template = NavigationTemplate.Builder()
            .setNavigationInfo(info)
            .setActionStrip(actions.build())
        cardColor()?.let(template::setBackgroundColor)
        // The map's own buttons, on cars that have them (car API level 2): pan, zoom, and back to the convoy.
        if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_2) {
            template.setMapActionStrip(mapActions())
            template.setPanModeListener { panning -> if (!panning) surface.recenter() }
        }
        return template.build()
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
            .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, icon)).build())
            .setOnClickListener(onClick)
            .build()
        return ActionStrip.Builder()
            .addAction(Action.PAN)
            .addAction(button(R.drawable.ic_car_zoom_in, surface::zoomIn))
            .addAction(button(R.drawable.ic_car_zoom_out, surface::zoomOut))
            .addAction(button(R.drawable.ic_car_recenter, surface::recenter))
            .build()
    }
}

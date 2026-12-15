package com.example.regroup.car

import android.content.Intent
import android.net.Uri
import androidx.car.app.AppManager
import androidx.car.app.versioning.CarAppApiLevels
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.regroup.R
import com.example.regroup.TurnByTurn
import com.example.regroup.core.ConvoySession
import com.example.regroup.core.ConvoyState
import com.example.regroup.core.RegroupStatus
import kotlinx.coroutines.launch

/**
 * The dashboard screen: the convoy on its 3D map on the car display (CarMapSurface), the regroup status
 * at the top, and a few big buttons. Nothing here needs reading or typing while driving.
 */
class ConvoyNavScreen(carContext: CarContext) : Screen(carContext) {
    private val surface = CarMapSurface(carContext, dark = carContext.isDarkMode)
    private var state: ConvoyState = ConvoySession.state.value
    private var shownStatus: String = statusText(state)
    // The slow car last told about, so each one pops up once.
    private var toldSlowCar: String? = state.slowAhead?.car?.id
    // The sudden stop last told about.
    private var toldStop: Any? = state.suddenStopAhead?.stop

    init {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(surface)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = surface.release()
        })
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { TurnByTurn.guidance.collect { surface.guide(it) } } // with directions on, the map follows your car
                ConvoySession.state.collect { newState ->
                    val justSplit = state.isTogether && !newState.isTogether
                    state = newState
                    if (justSplit) {
                        // Glanceable heads-up; the leader gets told what to do.
                        val text = newState.myPrompt ?: "Convoy split: ${newState.statusDetail}"
                        CarToast.makeText(carContext, text ?: newState.statusTitle, CarToast.LENGTH_LONG).show()
                    }
                    val stop = newState.suddenStopAhead
                    if (stop != null && stop.stop != toldStop) {
                        CarToast.makeText(carContext, stop.text, CarToast.LENGTH_LONG).show()
                    }
                    toldStop = stop?.stop
                    val slow = newState.slowAhead
                    if (slow != null && slow.car.id != toldSlowCar && !justSplit && stop == null) {
                        CarToast.makeText(carContext, slow.text, CarToast.LENGTH_LONG).show()
                    }
                    toldSlowCar = slow?.car?.id
                    surface.show(newState) // the map updates every tick
                    val text = statusText(newState)
                    if (text != shownStatus) { // the template only when its words change
                        shownStatus = text
                        invalidate()
                    }
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val regroup = Action.Builder()
            .setTitle("Regroup")
            .setOnClickListener {
                ConvoySession.requestRegroup()
                CarToast.makeText(carContext, "Asked the convoy to regroup", CarToast.LENGTH_SHORT).show()
            }
            .build()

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

        val runningLate = Action.Builder()
            .setTitle("Running late")
            .setOnClickListener {
                ConvoySession.sendQuickCall("Running late, go without me if you need to")
                CarToast.makeText(carContext, "Told the convoy you're running late", CarToast.LENGTH_SHORT).show()
            }
            .build()

        val info = MessageInfo.Builder(state.statusTitle).setText(state.statusDetail).build()

        // The buttons follow the convoy: waiting at the meeting point, driving, or ended.
        val actions = ActionStrip.Builder()
        when {
            state.isEnded -> actions.addAction(openMaps)
            state.isGathering -> {
                if (state.amLeader) actions.addAction(setOff) else actions.addAction(runningLate)
                actions.addAction(openMaps)
            }
            else -> actions.addAction(regroup).addAction(fuel).addAction(pulledOver).addAction(openMaps)
        }

        val template = NavigationTemplate.Builder()
            .setNavigationInfo(info)
            .setActionStrip(actions.build())
        // The map's own buttons, on cars that have them (car API level 2): pan, zoom, and back to the convoy.
        if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_2) {
            template.setMapActionStrip(mapActions())
            template.setPanModeListener { panning -> if (!panning) surface.recenter() }
        }
        return template.build()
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

    private fun statusText(s: ConvoyState): String = when (val st = s.status) {
        RegroupStatus.Together -> "${s.phase}:${s.amLeader}:${s.checkedInIds.size}:${s.arrived.size}"
        // Rounded to 100 m so the template is not rebuilt every second.
        is RegroupStatus.Spread -> "${s.phase}:${s.amLeader}:${st.cutOff.size}:${st.widest.behind.id}:${(st.widest.meters / 100).toInt()}"
    }
}

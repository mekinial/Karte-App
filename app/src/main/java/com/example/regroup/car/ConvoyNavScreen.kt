package com.example.regroup.car

import android.content.Intent
import android.net.Uri
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.regroup.core.ConvoySimulator
import com.example.regroup.core.ConvoyState
import com.example.regroup.core.RegroupStatus
import com.example.regroup.core.formatDistance
import kotlinx.coroutines.launch

/**
 * The dashboard screen: the convoy drawn on the car display, the regroup status
 * at the top, and a few big buttons. Nothing here needs reading or typing while driving.
 */
class ConvoyNavScreen(carContext: CarContext) : Screen(carContext) {
    private val renderer = ConvoyRadarRenderer()
    private var state: ConvoyState = ConvoySimulator.state.value
    private var shownStatus: String = statusText(state)

    init {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(renderer)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ConvoySimulator.state.collect { newState ->
                    state = newState
                    renderer.render(newState) // the drawing updates every tick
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
                ConvoySimulator.requestRegroup()
                CarToast.makeText(carContext, "Asked the convoy to regroup", CarToast.LENGTH_SHORT).show()
            }
            .build()

        val fuel = Action.Builder()
            .setTitle("Need fuel")
            .setOnClickListener { ConvoySimulator.sendQuickCall("You", "Need fuel at the next stop") }
            .build()

        // Hands turn-by-turn to the driver's default navigation app (Waze or Google Maps)
        // on the car screen. Only one navigation app shows at a time, so the convoy view
        // goes to the background until the driver switches back.
        val openMaps = Action.Builder()
            .setTitle("Maps")
            .setOnClickListener {
                val to = state.route.points.last()
                carContext.startCarApp(
                    Intent(CarContext.ACTION_NAVIGATE, Uri.parse("geo:0,0?q=${to.lat},${to.lng}")),
                )
            }
            .build()

        val info = when (val s = state.status) {
            RegroupStatus.Together -> MessageInfo.Builder("Convoy together")
                .setText("${state.cars.size} cars, no big gaps")
                .build()
            is RegroupStatus.Spread -> MessageInfo.Builder("${s.cutOff.size} car(s) cut off")
                .setText("${s.widest.behind.driver} is ${formatDistance(s.widest.meters)} back")
                .build()
        }

        return NavigationTemplate.Builder()
            .setNavigationInfo(info)
            .setActionStrip(
                ActionStrip.Builder()
                    .addAction(regroup)
                    .addAction(fuel)
                    .addAction(openMaps)
                    .build(),
            )
            .build()
    }

    private fun statusText(s: ConvoyState): String = when (val st = s.status) {
        RegroupStatus.Together -> "together"
        // Rounded to 100 m so the template is not rebuilt every second.
        is RegroupStatus.Spread -> "${st.cutOff.size}:${st.widest.behind.id}:${(st.widest.meters / 100).toInt()}"
    }
}

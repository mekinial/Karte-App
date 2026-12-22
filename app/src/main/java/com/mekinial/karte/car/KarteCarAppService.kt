package com.mekinial.karte.car

import android.content.Intent
import android.content.res.Configuration
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import com.mekinial.karte.WarningVoice
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.MeetStore

/** Entry point Android Auto binds to. Declared in the manifest as a NAVIGATION app. */
class KarteCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            // Debug builds accept any host, including the Desktop Head Unit emulator.
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }

    override fun onCreateSession(): Session = ConvoySession()
}

class ConvoySession : Session() {
    private var screen: ConvoyNavScreen? = null

    override fun onCreateScreen(intent: Intent): Screen {
        MeetStore.startFromCar(System.currentTimeMillis())
        ConvoySession.start()
        WarningVoice.start(carContext) // the app may be open only on the car screen
        return ConvoyNavScreen(carContext).also { screen = it }
    }

    override fun onCarConfigurationChanged(newConfiguration: Configuration) {
        screen?.onCarDarkModeChanged()
    }
}

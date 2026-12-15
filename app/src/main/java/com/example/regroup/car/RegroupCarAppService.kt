package com.example.regroup.car

import android.content.Intent
import android.content.res.Configuration
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import com.example.regroup.core.ConvoySession

/** Entry point Android Auto binds to. Declared in the manifest as a NAVIGATION app. */
class RegroupCarAppService : CarAppService() {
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
        ConvoySession.start()
        return ConvoyNavScreen(carContext).also { screen = it }
    }

    override fun onCarConfigurationChanged(newConfiguration: Configuration) {
        screen?.onCarDarkModeChanged()
    }
}

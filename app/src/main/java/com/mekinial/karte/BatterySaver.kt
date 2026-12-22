package com.mekinial.karte

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Whether the phone may close Karte in the background to save battery, and the way to its settings
 * page to stop that. The driver changes it there; Karte doesn't ask for the permission to do it itself.
 */
object BatterySaver {
    /** What to choose there, as Android names it. */
    val CHOICE = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "choose Unrestricted" else "turn off battery optimisation for Karte"

    fun mayClose(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == false

    /** Karte's own page in the phone's settings, which has Battery on it. */
    fun openSettings(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        } catch (e: ActivityNotFoundException) {
            // A phone without that page: the text still says what to look for.
        }
    }
}

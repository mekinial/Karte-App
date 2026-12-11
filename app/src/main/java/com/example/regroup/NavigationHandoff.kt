package com.example.regroup

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.regroup.core.LatLng

/**
 * Hands turn-by-turn directions to Waze or Google Maps on the phone.
 * If the app isn't installed, the same link opens in the browser instead.
 */
object NavigationHandoff {
    fun openGoogleMaps(context: Context, to: LatLng) {
        val app = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${to.lat},${to.lng}"))
            .setPackage("com.google.android.apps.maps")
        val web = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${to.lat},${to.lng}&travelmode=driving")
        launch(context, app, web)
    }

    fun openWaze(context: Context, to: LatLng) {
        val link = Uri.parse("https://waze.com/ul?ll=${to.lat},${to.lng}&navigate=yes")
        val app = Intent(Intent.ACTION_VIEW, link).setPackage("com.waze")
        launch(context, app, link)
    }

    private fun launch(context: Context, app: Intent, fallback: Uri) {
        app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(app)
        } catch (e: ActivityNotFoundException) {
            context.startActivity(Intent(Intent.ACTION_VIEW, fallback).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

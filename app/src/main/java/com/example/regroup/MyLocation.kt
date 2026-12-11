package com.example.regroup

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.example.regroup.core.ConvoySimulator
import com.example.regroup.core.LatLng

enum class MyLocationStatus { WAITING, TRACKING, DENIED }

/**
 * Asks for location once, then feeds GPS fixes into the convoy while this screen is open.
 * Uses the platform LocationManager so the app needs no Google Play services.
 *
 * Later: move this into a foreground service so sharing keeps going with the screen off
 * or while Waze/Google Maps is in front (needs the FOREGROUND_SERVICE_LOCATION permission).
 */
@Composable
fun rememberMyLocation(enabled: Boolean): MyLocationStatus {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasPermission(context)) }
    var asked by remember { mutableStateOf(false) }
    var gotFix by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = result.values.any { it }
        asked = true
    }

    LaunchedEffect(enabled) {
        if (enabled && !granted && !asked) {
            launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    DisposableEffect(enabled, granted) {
        if (!enabled || !granted) return@DisposableEffect onDispose { }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val listener = LocationListener { location: Location ->
            gotFix = true
            ConvoySimulator.updateMyPosition(LatLng(location.latitude, location.longitude))
        }
        startUpdates(manager, listener)
        onDispose { manager.removeUpdates(listener) }
    }

    return when {
        !granted && asked -> MyLocationStatus.DENIED
        granted && gotFix -> MyLocationStatus.TRACKING
        else -> MyLocationStatus.WAITING
    }
}

private fun hasPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission") // only called once permission is granted
private fun startUpdates(manager: LocationManager, listener: LocationListener) {
    val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
    providers.forEach { provider ->
        manager.requestLocationUpdates(provider, 2_000L, 5f, listener, Looper.getMainLooper())
        manager.getLastKnownLocation(provider)?.let { listener.onLocationChanged(it) }
    }
}

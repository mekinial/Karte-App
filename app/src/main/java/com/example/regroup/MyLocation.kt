package com.example.regroup

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

enum class MyLocationStatus { WAITING, TRACKING, DENIED }

/**
 * Asks for location (and, on Android 13+, notifications) once, then starts [LocationShareService],
 * which feeds GPS fixes into the convoy until it ends, also with the screen off.
 * Uses the platform LocationManager so the app needs no Google Play services.
 */
@Composable
fun rememberMyLocation(enabled: Boolean): MyLocationStatus {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasPermission(context)) }
    var asked by remember { mutableStateOf(false) }
    val gotFix by LocationShareService.gotFix.collectAsStateWithLifecycle()

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = hasPermission(context)
        asked = true
    }

    // Location may be switched on in Settings while the app is in the background.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) granted = hasPermission(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(enabled) {
        if (enabled && !granted && !asked) {
            val wanted = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                // The "sharing your location" notification needs this on Android 13 and later.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            launcher.launch(wanted.toTypedArray())
        }
    }

    // Started, not bound: it keeps sharing after this screen closes, until the convoy ends.
    LaunchedEffect(enabled, granted) {
        if (enabled && granted) LocationShareService.start(context)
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

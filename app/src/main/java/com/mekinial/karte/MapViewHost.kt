package com.mekinial.karte

import android.annotation.SuppressLint
import android.content.Context
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.maps.MapView

/*
 * Don't go back to MapLibre 11: its Vulkan map left part of itself for the garbage collector, which
 * crashed the app a few seconds after the convoy map left the screen (every time, with 11.8.0).
 * 13.3 reworked this, and 13.8.0 was checked. To check another version: open a convoy, go back,
 * then force a collection with
 *   adb shell run-as com.mekinial.karte kill -10 $(adb shell pidof com.mekinial.karte)
 */

/** A frame holding [mapView], so a screen can put things around the map or keep touches from it. */
@SuppressLint("ViewConstructor")
internal open class MapFrame(context: Context, val mapView: MapView) : FrameLayout(context) {
    init {
        addView(mapView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
}

/**
 * Shows [frame]'s map and keeps it in step with the screen: started, resumed, paused and stopped
 * with the screen's lifecycle, and destroyed when it leaves the screen. [onDispose] runs first,
 * for the caller's own clean-up; [update] is AndroidView's update block.
 */
@Composable
internal fun <F : MapFrame> MapViewHost(
    frame: F,
    modifier: Modifier = Modifier,
    onDispose: () -> Unit = {},
    update: (F) -> Unit = {},
) {
    val mapView = frame.mapView
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(mapView, lifecycle) {
        // Adding the observer replays the screen's current state (start, then resume).
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Kept apart from the lifecycle effect, so a new lifecycle owner never destroys a map in use.
    val cleanUp by rememberUpdatedState(onDispose)
    DisposableEffect(frame) {
        onDispose {
            cleanUp()
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }
    AndroidView(factory = { frame }, modifier = modifier, update = update)
}

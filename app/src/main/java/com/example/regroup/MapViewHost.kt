package com.example.regroup

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.view.View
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
import java.lang.reflect.Field
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.renderer.surfaceview.MapLibreSurfaceView
import org.maplibre.android.maps.renderer.surfaceview.SurfaceViewMapRenderer

/*
 * Why maps need more than onDestroy here.
 *
 * MapLibre's Vulkan map draws on a SurfaceView with its own render thread. When the map comes off
 * the window, that thread stops at once, and (in MapLibre 11.8 to 11.13) a surface it was asked to
 * let go of while paused is never actually freed: the Vulkan objects are left for the garbage
 * collector, which frees them later on its own thread. That can crash the app at a random moment
 * (seen on the emulator: a null call in AndroidVulkanRenderableResource on the FinalizerDaemon,
 * after making a meet and moving on). Compose takes an AndroidView off the window before any
 * dispose code runs, so calling onPause/onStop/onDestroy from onDispose comes too late to help.
 *
 * So each map sits in a [MapFrame] whose first child is an empty view. Android tells children
 * they are leaving the window in order, so that view hears it first, while the map's render
 * thread is still running, and frees the map's surface on that thread, the way MapLibre itself
 * does when it gets the chance. Nothing is left for the garbage collector to tear down.
 *
 * When the whole activity finishes (Back out of the app), it goes the other way round: Compose
 * disposes the screen first, while the map is still on the window, and the window goes later. So
 * [MapViewHost] also frees the surface on dispose, before onDestroy. The render thread still runs
 * queued work while paused, so this works after the screen has stopped. Whichever comes first
 * frees the surface; the other does nothing.
 */

private const val TAG = "MapViewHost"

/** A frame holding [mapView] that frees the map's drawing surface just before it leaves the window. */
@SuppressLint("ViewConstructor")
internal open class MapFrame(context: Context, val mapView: MapView) : FrameLayout(context) {
    private var surfaceReleased = false

    init {
        // First child: told it is leaving the window before the map is.
        addView(DetachSignal(context) { releaseSurface() }, LayoutParams(0, 0))
        addView(mapView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Frees the map's surface the first time it is called (on the main thread); later calls do nothing. */
    fun releaseSurface() {
        if (surfaceReleased) return
        surfaceReleased = true
        releaseRenderSurface(mapView)
    }
}

/** An empty view that runs [onDetach] when it comes off the window. */
@SuppressLint("ViewConstructor")
private class DetachSignal(context: Context, private val onDetach: () -> Unit) : View(context) {
    override fun onDetachedFromWindow() {
        onDetach()
        super.onDetachedFromWindow()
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
            // An activity that finishes disposes this before the map leaves the window.
            frame.releaseSurface()
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }
    AndroidView(factory = { frame }, modifier = modifier, update = update)
}

/** MapView keeps its renderer private; it is read once, and the map falls back to MapLibre's own clean-up if it can't be. */
private val mapRendererField: Field? by lazy {
    runCatching { MapView::class.java.getDeclaredField("mapRenderer").apply { isAccessible = true } }
        .onFailure { Log.w(TAG, "Can't reach MapView's renderer; map surfaces are left to MapLibre", it) }
        .getOrNull()
}

/**
 * Stops [mapView] drawing and frees its Vulkan surface on its own render thread, now, rather than
 * leaving it for the garbage collector. Called while the map is still on the window, before onDestroy.
 */
private fun releaseRenderSurface(mapView: MapView) {
    if (mapView.isDestroyed) return
    val surfaceView = mapView.renderView as? MapLibreSurfaceView ?: return
    val renderer = runCatching { mapRendererField?.get(mapView) as? SurfaceViewMapRenderer }.getOrNull() ?: return
    // Pause first (this waits for the render thread), so no frame is drawn once the surface is gone.
    surfaceView.onPause()
    val done = CountDownLatch(1)
    surfaceView.queueEvent {
        try {
            renderer.onSurfaceDestroyed()
        } finally {
            done.countDown()
        }
    }
    if (done.await(1, TimeUnit.SECONDS)) Log.d(TAG, "Freed a map's surface")
    else Log.w(TAG, "Map render thread didn't free its surface in time")
}

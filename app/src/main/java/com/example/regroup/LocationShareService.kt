package com.example.regroup

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.regroup.core.ConvoySession
import com.example.regroup.core.LatLng
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Shares your location with the convoy from Start convoy until End convoy, also with the screen
 * off or while Waze or Google Maps is in front. Android requires a visible notification for this;
 * it names the convoy and has an End convoy button. The service stops itself when the convoy ends.
 */
class LocationShareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var manager: LocationManager? = null
    private var intervalMs = 0L
    private val listener = LocationListener { location: Location ->
        _gotFix.value = true
        ConvoySession.updateMyPosition(LatLng(location.latitude, location.longitude))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            ConvoySession.endConvoy()
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification(ConvoySession.current().title),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
        )
        if (manager == null) {
            startUpdates(2_000L)
            // Stop as soon as the convoy ends, however it ended (this phone, the organiser, or the car screen),
            // or when you switch to a convoy you're not driving in.
            scope.launch {
                ConvoySession.state.map { ConvoySession.wantsLocation() }.distinctUntilChanged().collect { wanted -> if (!wanted) stopSelf() }
            }
            // The notification names the convoy you're sharing with.
            scope.launch {
                ConvoySession.state.map { it.title }.distinctUntilChanged().collect { title ->
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(title))
                }
            }
            // Ask the GPS for fixes less often while gathering or stopped, to save battery.
            scope.launch {
                ConvoySession.state.map { ConvoySession.gpsIntervalMs() }.distinctUntilChanged().collect { ms ->
                    if (ms != intervalMs) startUpdates(ms)
                }
            }
        }
        _running.value = true
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        manager?.removeUpdates(listener)
        manager = null
        scope.cancel()
        _running.value = false
        _gotFix.value = false
        super.onDestroy()
    }

    @SuppressLint("MissingPermission") // started only once permission is granted
    private fun startUpdates(ms: Long) {
        val first = manager == null
        val m = manager ?: getSystemService(Context.LOCATION_SERVICE) as LocationManager
        m.removeUpdates(listener)
        manager = m
        intervalMs = ms
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { m.isProviderEnabled(it) }.getOrDefault(false) }
            .forEach { provider ->
                m.requestLocationUpdates(provider, ms, 5f, listener, Looper.getMainLooper())
                if (first) m.getLastKnownLocation(provider)?.let { listener.onLocationChanged(it) }
            }
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL, "Convoy location sharing", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Shown while your location is shared with a convoy"
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(title: String) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle("Sharing your location")
        .setContentText("With $title until you end the convoy")
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_CONVOY),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .addAction(
            0, "End convoy",
            PendingIntent.getService(
                this, 1, Intent(this, LocationShareService::class.java).setAction(ACTION_END),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .build()

    companion object {
        private const val CHANNEL = "convoy_location"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_END = "com.example.regroup.END_CONVOY"

        private val _running = MutableStateFlow(false)
        private val _gotFix = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running
        val gotFix: StateFlow<Boolean> = _gotFix

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, LocationShareService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationShareService::class.java))
        }
    }
}

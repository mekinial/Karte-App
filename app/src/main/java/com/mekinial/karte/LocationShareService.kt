package com.mekinial.karte

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.LatLng
import com.mekinial.karte.core.EndConvoyText
import com.mekinial.karte.core.GpsFix
import com.mekinial.karte.core.LocationNotice
import com.mekinial.karte.core.LocationUse
import com.mekinial.karte.core.Turn
import com.mekinial.karte.core.ConvoyState
import androidx.car.app.notification.CarAppExtender
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the phone's location going with the screen off or while Waze or Google Maps is in front,
 * for one of two reasons ([LocationUse]):
 *
 * - Sharing: from Start convoy until you end or leave it ([ConvoySession.wantsLocation]), your position is
 *   sent to the convoy. The notification names the convoy and has an End convoy / Leave convoy button
 *   ([EndConvoyText], by role).
 * - Directions only: in-app turn-by-turn is on but you're only watching the convoy. Nothing is sent
 *   to anyone; the service just keeps the app allowed to use the location (Ferrostar's own GPS
 *   listener in [TurnByTurn]) and to speak. The notification says "Directions to …".
 *
 * Android requires a visible notification for this. When both apply, it says sharing. The service
 * stops itself as soon as neither does: the convoy ends, directions are closed, or you leave.
 */
class LocationShareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var manager: LocationManager? = null
    private var intervalMs = 0L
    private var use: LocationUse? = null
    private var watching = false
    /** The newest start: stopping with it (not plain stopSelf) never cancels a start that came after. */
    private var latestStartId = 0
    // When the GPS last gave a fix (elapsed realtime, ms): until then, fixes from mobile masts are used.
    private var lastGpsFixAt = Long.MIN_VALUE / 2

    // An object, not a lambda: before Android 11 the other three methods have no default, and a
    // lambda listener crashes (AbstractMethodError) when location or GPS is switched off mid-drive.
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onFix(location)
        // GPS (or location) switched on mid-drive: listen to it too. Only providers on at the start were asked.
        override fun onProviderEnabled(provider: String) {
            if (use == LocationUse.SHARING && manager != null) startUpdates(intervalMs)
        }
        override fun onProviderDisabled(provider: String) = Unit
        @Deprecated("Called only before Android 10")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
    }

    private fun onFix(location: Location) {
        // Only ever sends while sharing: directions for a watcher never reach the convoy.
        if (!LocationNotice.sendsToConvoy(use)) return
        val now = SystemClock.elapsedRealtime()
        val ageMs = now - location.elapsedRealtimeNanos / 1_000_000
        if (!GpsFix.usable(if (location.hasAccuracy()) location.accuracy.toDouble() else -1.0, ageMs)) return
        if (location.provider == LocationManager.GPS_PROVIDER) {
            lastGpsFixAt = now
        } else if (now - lastGpsFixAt < GpsFix.PREFER_GPS_MS) {
            return // the GPS is working: a mast's rougher fix would only make the car jump
        }
        _gotFix.value = true
        val speedKmh = if (location.hasSpeed()) location.speed * 3.6 else -1.0
        ConvoySession.updateMyFix(LatLng(location.latitude, location.longitude), speedKmh, ageMs)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        when (intent?.action) {
            // No "are you sure?" here, unlike the convoy screen: a notification button can't ask without
            // opening the app, and this is the way to stop sharing your location from anywhere, so it
            // must work in one step. It is already two deliberate moves (pull down, tap), not a stray
            // tap on the map, and it reads "Leave convoy" for anyone who isn't the organiser.
            ACTION_END -> {
                ConvoySession.endConvoy()
                stopSelf(startId)
                return START_NOT_STICKY
            }
            // The service stops by itself below if nothing else needs the location.
            ACTION_STOP_DIRECTIONS -> {
                TurnByTurn.stop()
                if (!watching) stopSelf(startId)
                return START_NOT_STICKY
            }
        }
        createChannel()
        val now = currentNotice()
        // Started with startForegroundService, so Android needs startForeground even if nothing needs the
        // location any more by now. Then it says plain "Directions", never "Sharing", and stops at once.
        if (!enterForeground(now ?: Notice(LocationUse.DIRECTIONS, LocationNotice.text(LocationUse.DIRECTIONS, "", ""))) || now == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!watching) {
            watching = true
            // Why the location is needed now; stop as soon as nothing needs it, however that came about
            // (End on this phone, the organiser, the car screen, directions closed, or another convoy).
            scope.launch {
                uses().collect { now ->
                    use = now
                    when (now) {
                        null -> stopSelf(latestStartId)
                        LocationUse.SHARING -> if (manager == null) startUpdates(ConvoySession.gpsIntervalMs())
                        // Directions get their fixes from their own listener; this one would only send them.
                        LocationUse.DIRECTIONS -> stopUpdates()
                    }
                }
            }
            // The notification names the convoy you're sharing with, or where directions lead.
            scope.launch {
                notices().collect {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(it))
                    delay(NOTICE_EVERY_MS)
                }
            }
            // Ask the GPS for fixes less often while gathering or stopped, to save battery.
            scope.launch {
                ConvoySession.state.map { ConvoySession.gpsIntervalMs() }.distinctUntilChanged().collect { ms ->
                    if (use == LocationUse.SHARING && manager != null && ms != intervalMs) startUpdates(ms)
                }
            }
        }
        _running.value = true
        return START_NOT_STICKY
    }

    /** Only reached as the short service from [enterForeground]'s fallback, which stops at once anyway. */
    override fun onTimeout(startId: Int) {
        stopSelf(startId)
    }

    override fun onDestroy() {
        stopUpdates()
        scope.cancel()
        _running.value = false
        super.onDestroy()
    }

    /**
     * Shows the notification as a location foreground service. If Android refuses (no location
     * permission by now), it still has to be shown once, as a short service that needs no permission,
     * or Android ends the app for not calling startForeground; the caller then stops the service.
     */
    private fun enterForeground(notice: Notice): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(notice), type)
            true
        } catch (e: Exception) {
            runCatching {
                val fallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(notice), fallback)
            }
            false
        }
    }

    private fun uses(): Flow<LocationUse?> =
        combine(ConvoySession.state, TurnByTurn.guidance) { _, guide -> LocationNotice.use(ConvoySession.wantsLocation(), guide.needsLocation) }
            .distinctUntilChanged()

    /** What the notification shows. [turn] is null without directions on. */
    private data class Notice(val use: LocationUse, val words: LocationNotice.Text, val chip: String? = null, val turn: Turn? = null)

    // Conflated: the metres to the next turn change with every fix, and Android drops notifications that change too often.
    private fun notices(): Flow<Notice> =
        combine(ConvoySession.state, TurnByTurn.guidance, ::notice).filterNotNull().distinctUntilChanged().conflate()

    private fun notice(state: ConvoyState, guide: TurnByTurn.Guidance): Notice? {
        val use = LocationNotice.use(ConvoySession.wantsLocation(), guide.needsLocation) ?: return null
        val turn = if (guide.hasTurn) listOf(guide.distanceToTurn, guide.instruction).filter { it.isNotBlank() }.joinToString(" · ") else ""
        val end = EndConvoyText.forState(state, practice = !ConvoySession.isLive).button
        return Notice(
            use,
            LocationNotice.text(use, state.title, guide.to, end, LocationNotice.convoyNow(state), turn),
            // On the way to your next meet there's no convoy yet, only the turn.
            if (ConvoySession.isAnyRunning()) LocationNotice.chip(state, if (guide.hasTurn) guide.distanceToTurn else "")
            else guide.distanceToTurn.takeIf { guide.hasTurn && it.isNotBlank() },
            guide.turn.takeIf { guide.hasTurn },
        )
    }

    private fun currentNotice(): Notice? = notice(ConvoySession.current(), TurnByTurn.guidance.value)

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
                // No least distance: the last metres of braking, and standing still, have to be seen too, or
                // a sudden stop is missed and a car at a long red light seems to have lost its signal.
                // The masts are only a fallback for the GPS, and too rough to be worth every second.
                val every = if (provider == LocationManager.GPS_PROVIDER) ms else maxOf(ms, 4_000L)
                m.requestLocationUpdates(provider, every, 0f, listener, Looper.getMainLooper())
                if (first) m.getLastKnownLocation(provider)?.let { listener.onLocationChanged(it) }
            }
    }

    private fun stopUpdates() {
        manager?.removeUpdates(listener)
        manager = null
        intervalMs = 0L
        _gotFix.value = false
    }

    private fun createChannel() {
        // Not IMPORTANCE_LOW: phones may leave "silent" notifications off the lock screen. This one makes no sound either.
        val channel = NotificationChannel(CHANNEL, "Convoy location and directions", NotificationManager.IMPORTANCE_DEFAULT)
        channel.setSound(null, null)
        channel.enableVibration(false)
        channel.description = "Shown while your location is shared with a convoy, or used for directions with the screen off"
        with(getSystemService(NotificationManager::class.java)) {
            createNotificationChannel(channel)
            deleteNotificationChannel(OLD_CHANNEL) // a channel's importance can't be raised later
        }
    }

    /**
     * Also the lock screen's view of the drive: the next turn and how the convoy is doing. Shown there in
     * full, as it names no other driver. Android 16 and later keep it at the top, and beside the clock.
     */
    private fun notification(notice: Notice) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(notice.turn?.icon ?: R.drawable.ic_stat_karte)
        .setContentTitle(notice.words.title)
        .setContentText(notice.words.text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(notice.words.text))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setRequestPromotedOngoing(true)
        .setShortCriticalText(notice.chip)
        .apply {
            if (notice.turn == null) return@apply
            setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            // In the car, the next turn shows while another app has the screen.
            extend(CarAppExtender.Builder().setImportance(NotificationManager.IMPORTANCE_LOW).setSmallIcon(notice.turn.icon).build())
        }
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_CONVOY),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .addAction(
            0, notice.words.action,
            if (notice.use == LocationUse.SHARING) {
                PendingIntent.getService(
                    this, 1, Intent(this, LocationShareService::class.java).setAction(ACTION_END),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            } else {
                PendingIntent.getService(
                    this, 2, Intent(this, LocationShareService::class.java).setAction(ACTION_STOP_DIRECTIONS),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            },
        )
        .build()

    companion object {
        private const val CHANNEL = "convoy_drive"
        private const val OLD_CHANNEL = "convoy_location"
        private const val NOTIFICATION_ID = 7
        private const val NOTICE_EVERY_MS = 1_500L
        private const val ACTION_END = "com.mekinial.karte.END_CONVOY"
        private const val ACTION_STOP_DIRECTIONS = "com.mekinial.karte.STOP_DIRECTIONS"

        private val _running = MutableStateFlow(false)
        private val _gotFix = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running
        val gotFix: StateFlow<Boolean> = _gotFix

        /**
         * Call while the app is on screen (Android 12+ refuses to start it from the background, and
         * Android 14+ needs the location permission first; background location is never needed).
         * It works out by itself whether to share or only keep directions going, and stops itself.
         */
        fun start(context: Context) {
            val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
            if (!granted) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, LocationShareService::class.java))
            } catch (e: IllegalStateException) {
                // The app wasn't on screen: directions still work while it is, as before.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationShareService::class.java))
        }
    }
}

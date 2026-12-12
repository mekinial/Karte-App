package com.example.regroup

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.regroup.core.MeetStore
import com.example.regroup.core.Reminders

/**
 * Reminders an hour before meets you're going to, set on this phone with AlarmManager (no push
 * service needed). [sync] runs whenever the meet list changes: it sets the current reminders and
 * cancels any it set earlier that no longer apply. Alarms are inexact (within about 10 minutes),
 * so no exact-alarm permission is needed.
 */
object MeetReminders {
    private const val CHANNEL = "meet_reminders"
    private const val PREFS = "meet_reminders"
    private const val KEY_IDS = "ids"
    private const val KEY_SENT = "sent"
    // The alarms set, saved so they can be set again after the phone restarts (alarms don't survive that).
    private const val KEY_ALARMS = "alarms"
    private const val SEP = "\u001F"

    fun sync(context: Context, nowEpochMs: Long = System.currentTimeMillis()) {
        // Offline, the list holds only practice meets; syncing then would cancel shared meets' reminders.
        if (!MeetStore.account.value.online && !MeetStore.account.value.deleted) return
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val sent = prefs.getStringSet(KEY_SENT, emptySet()).orEmpty()
        val due = Reminders.dueNow(nowEpochMs, sent)
        val dueIds = due.map { it.meetId }.toSet()

        prefs.getStringSet(KEY_IDS, emptySet()).orEmpty().filter { it !in dueIds }.forEach { id ->
            alarms.cancel(pending(context, id, null, null))
        }
        due.forEach { r ->
            alarms.setWindow(AlarmManager.RTC_WAKEUP, r.atEpochMs, 10 * 60 * 1000L, pending(context, r.meetId, r.title, r.text))
        }
        prefs.edit()
            .putStringSet(KEY_IDS, dueIds)
            .putStringSet(KEY_SENT, Reminders.sentAfter(due, sent, nowEpochMs))
            .putStringSet(KEY_ALARMS, due.filterNot { it.immediate }.map { listOf(it.meetId, it.atEpochMs, it.title, it.text).joinToString(SEP) }.toSet())
            .apply()
    }

    /** Sets the saved alarms again after a restart, without needing the meet list. */
    fun restore(context: Context, nowEpochMs: Long = System.currentTimeMillis()) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getStringSet(KEY_ALARMS, emptySet()).orEmpty().forEach { saved ->
            val parts = saved.split(SEP)
            val at = parts.getOrNull(1)?.toLongOrNull() ?: return@forEach
            if (parts.size != 4 || at <= nowEpochMs) return@forEach
            alarms.setWindow(AlarmManager.RTC_WAKEUP, at, 10 * 60 * 1000L, pending(context, parts[0], parts[2], parts[3]))
        }
    }

    private fun pending(context: Context, meetId: String, title: String?, text: String?): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java)
            // The data URI makes each meet's alarm distinct, so one can be replaced or cancelled alone.
            .setData(Uri.parse("regroup-reminder://$meetId"))
            .putExtra("meetId", meetId)
            .putExtra("title", title)
            .putExtra("text", text)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    internal fun show(context: Context, meetId: String, title: String, text: String) {
        val channel = NotificationChannel(CHANNEL, "Meet reminders", NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = "An hour before meets you're going to"
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open = PendingIntent.getActivity(
            context, meetId.hashCode(),
            Intent(Intent.ACTION_VIEW, Uri.parse("karte://meet/$meetId"), context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // On Android 13 and later the user may have said no to notifications; then there is nothing to show.
        val allowed = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (allowed) runCatching { NotificationManagerCompat.from(context).notify(meetId.hashCode(), notification) }
    }
}

/** Alarms are cleared when the phone restarts; this sets the meet reminders again. */
class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) MeetReminders.restore(context)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val meetId = intent.getStringExtra("meetId") ?: return
        MeetReminders.show(
            context,
            meetId,
            intent.getStringExtra("title") ?: "Your meet starts soon",
            intent.getStringExtra("text") ?: "Open Karte for the details.",
        )
    }
}

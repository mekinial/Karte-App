package com.mekinial.karte

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.mekinial.karte.core.ConvoySession
import com.mekinial.karte.core.ConvoyTone
import com.mekinial.karte.core.Glance
import com.mekinial.karte.core.MeetStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The widget for the home screen, and the lock screen on phones that take widgets there: how the convoy
 * is doing while one runs, else your next meet ([Glance], which names no other driver). The turn you're
 * about to take is on the notification ([LocationShareService]), which can change every second.
 */
class KarteWidget : AppWidgetProvider() {
    /** Every half hour as well (res/xml/karte_widget.xml), so "tomorrow" becomes "today" with the app closed. */
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val now = System.currentTimeMillis()
        MeetStore.load(now)
        manager.updateAppWidget(ids, views(context, Glance.now(now)))
    }

    companion object {
        private const val AT_MOST_EVERY_MS = 2_000L
        private var watching: Job? = null

        /** Keeps the widget in step while the app runs, on the phone or only in the car. Safe to call again. */
        fun watch(context: Context) {
            if (watching != null) return
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app) ?: return // a phone without widgets
            val widget = ComponentName(app, KarteWidget::class.java)
            watching = MainScope().launch {
                combine(ConvoySession.state, MeetStore.meets) { _, _ -> Glance.now(System.currentTimeMillis()) }
                    .distinctUntilChanged()
                    .conflate()
                    .collect { glance ->
                        runCatching { if (manager.getAppWidgetIds(widget).isNotEmpty()) manager.updateAppWidget(widget, views(app, glance)) }
                        delay(AT_MOST_EVERY_MS)
                    }
            }
        }

        internal fun views(context: Context, glance: Glance) = RemoteViews(context.packageName, R.layout.karte_widget).apply {
            setTextViewText(R.id.widget_title, glance.title)
            setTextViewText(R.id.widget_line, glance.line)
            setInt(R.id.widget_badge, "setBackgroundResource", badge(glance.tone))
            setOnClickPendingIntent(R.id.widget, open(context, glance))
        }

        private fun badge(tone: ConvoyTone): Int = when (tone) {
            ConvoyTone.QUIET -> R.drawable.badge_quiet
            ConvoyTone.WAITING -> R.drawable.badge_waiting
            ConvoyTone.TOGETHER -> R.drawable.badge_together
            ConvoyTone.SPLIT -> R.drawable.badge_split
        }

        private fun open(context: Context, glance: Glance): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
            val meetId = glance.meetId
            when {
                meetId != null -> intent.setAction(Intent.ACTION_VIEW).setData(Uri.parse("karte://meet/$meetId"))
                ConvoySession.isAnyRunning() -> intent.setAction(MainActivity.ACTION_OPEN_CONVOY)
                else -> intent.setAction(Intent.ACTION_MAIN)
            }
            return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}

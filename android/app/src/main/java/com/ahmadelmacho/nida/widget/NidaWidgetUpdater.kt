package com.ahmadelmacho.nida.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.UserManager
import android.view.View
import android.widget.RemoteViews
import com.ahmadelmacho.nida.R
import com.ahmadelmacho.nida.core.OngoingPrayerWindow
import com.ahmadelmacho.nida.core.PrayerEngine
import com.ahmadelmacho.nida.core.PrayerWindow
import com.ahmadelmacho.nida.core.SettingsStore
import com.ahmadelmacho.nida.core.SyncManager
import com.ahmadelmacho.nida.core.TrackerStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.service.AdhanAlarmScheduler
import com.ahmadelmacho.nida.service.NidaNotifications
import com.ahmadelmacho.nida.service.OngoingPrayerNotification

class NextPrayerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        NidaWidgetUpdater.onProviderChanged(context)
    }

    override fun onDisabled(context: Context) {
        NidaWidgetUpdater.onProviderChanged(context)
    }
}

class DailyScheduleWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        NidaWidgetUpdater.onProviderChanged(context)
    }

    override fun onDisabled(context: Context) {
        NidaWidgetUpdater.onProviderChanged(context)
    }
}

class TrackerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        NidaWidgetUpdater.onProviderChanged(context)
    }

    override fun onDisabled(context: Context) {
        NidaWidgetUpdater.onProviderChanged(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_CYCLE_PRAYER) {
            return
        }
        val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked ?: true
        if (!unlocked) {
            return
        }
        val prayer = intent.getStringExtra(EXTRA_PRAYER)?.let { name ->
            PrayerId.obligatory.firstOrNull { it.name == name }
        } ?: return
        val settings = SettingsStore(context).loadSettings()
        val today = PrayerEngine.today(settings)
        val saved = runCatching {
            val expired = TrackerStore.isExpired(today.toString(), prayer, PrayerEngine.buildDaySchedule(settings))
            TrackerStore(context).cycleMark(today.toString(), prayer, today, expired)
        }
        NidaWidgetUpdater.updateAll(context)
        if (saved.isSuccess) {
            val pending = goAsync()
            val appContext = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    SyncManager.getInstance(appContext)
                        .pushWidgetMark(today.toString(), prayer, saved.getOrNull()?.status)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    companion object {
        const val ACTION_CYCLE_PRAYER = "com.ahmadelmacho.nida.action.WIDGET_CYCLE_PRAYER"
        const val EXTRA_PRAYER = "prayer"
    }
}

object NidaWidgetUpdater {
    private const val REQUEST_TRACKER_BASE = 8100

    private data class TrackerSlot(val containerId: Int, val iconId: Int)

    private val TRACKER_SLOTS = mapOf(
        PrayerId.FAJR to TrackerSlot(R.id.widget_track_fajr, R.id.widget_track_icon_fajr),
        PrayerId.DHUHR to TrackerSlot(R.id.widget_track_dhuhr, R.id.widget_track_icon_dhuhr),
        PrayerId.ASR to TrackerSlot(R.id.widget_track_asr, R.id.widget_track_icon_asr),
        PrayerId.MAGHRIB to TrackerSlot(R.id.widget_track_maghrib, R.id.widget_track_icon_maghrib),
        PrayerId.ISHA to TrackerSlot(R.id.widget_track_isha, R.id.widget_track_icon_isha)
    )

    private fun ids(context: Context, provider: Class<*>): IntArray =
        runCatching {
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, provider))
        }.getOrNull() ?: IntArray(0)

    fun hasActiveWidgets(context: Context): Boolean =
        ids(context, NextPrayerWidgetProvider::class.java).isNotEmpty() ||
            ids(context, DailyScheduleWidgetProvider::class.java).isNotEmpty() ||
            ids(context, TrackerWidgetProvider::class.java).isNotEmpty()

    fun headerLabel(city: String, hijri: String): String =
        if (city.isBlank()) hijri else "$city · $hijri"

    fun onProviderChanged(context: Context) {
        AdhanAlarmScheduler.scheduleNext(context)
        updateAll(context)
    }

    fun updateAll(context: Context) {
        val app = context.applicationContext
        val next = ids(app, NextPrayerWidgetProvider::class.java)
        val daily = ids(app, DailyScheduleWidgetProvider::class.java)
        val tracker = ids(app, TrackerWidgetProvider::class.java)
        if (next.isEmpty() && daily.isEmpty() && tracker.isEmpty()) {
            return
        }
        val settings = SettingsStore(app).loadSettings()
        val window = if (settings.onboarded && (next.isNotEmpty() || daily.isNotEmpty())) {
            OngoingPrayerWindow.compute(settings, System.currentTimeMillis())
        } else {
            null
        }
        val city = settings.location.city
        runCatching {
            val manager = AppWidgetManager.getInstance(app)
            if (next.isNotEmpty()) {
                manager.updateAppWidget(next, nextPrayerViews(app, city, window))
            }
            if (daily.isNotEmpty()) {
                manager.updateAppWidget(daily, dailyScheduleViews(app, city, window))
            }
            if (tracker.isNotEmpty()) {
                manager.updateAppWidget(tracker, trackerViews(app, settings))
            }
        }
    }

    private fun base(context: Context, layout: Int, city: String, window: PrayerWindow?): RemoteViews =
        RemoteViews(context.packageName, layout).apply {
            NidaNotifications.openAppIntent(context)?.let { setOnClickPendingIntent(android.R.id.background, it) }
            if (window == null) {
                setTextViewText(R.id.widget_hijri, context.getString(R.string.widget_unavailable))
                setViewVisibility(R.id.widget_chronometer, View.GONE)
                return@apply
            }
            setTextViewText(R.id.widget_hijri, headerLabel(city, window.hijriHeader))
            setViewVisibility(R.id.widget_chronometer, View.VISIBLE)
            setChronometerCountDown(R.id.widget_chronometer, true)
            setChronometer(
                R.id.widget_chronometer,
                SystemClock.elapsedRealtime() + window.remainingSeconds * 1000L,
                null,
                true
            )
        }

    private fun nextPrayerViews(context: Context, city: String, window: PrayerWindow?): RemoteViews =
        base(context, R.layout.widget_next_prayer, city, window).apply {
            if (window == null) {
                setViewVisibility(R.id.widget_progress, View.GONE)
                return@apply
            }
            setTextViewText(R.id.widget_prev_prayer, "${window.prevName} ${window.prevTime}")
            setTextViewText(R.id.widget_next_prayer, "${window.nextName} ${window.nextTime}")
            setViewVisibility(R.id.widget_progress, View.VISIBLE)
            setProgressBar(R.id.widget_progress, 1000, window.progressPermille, false)
        }

    private fun dailyScheduleViews(context: Context, city: String, window: PrayerWindow?): RemoteViews =
        base(context, R.layout.widget_daily_schedule, city, window).apply {
            if (window == null) {
                return@apply
            }
            setTextViewText(R.id.widget_next_prayer, window.nextName)
            for (prayer in window.prayersSummary) {
                val (nameId, timeId) = OngoingPrayerNotification.COLUMNS[prayer.id] ?: continue
                setTextViewText(nameId, prayer.name)
                setTextViewText(timeId, prayer.time)
                if (prayer.id == window.nextPrayerId) {
                    OngoingPrayerNotification.accent(context, this, nameId)
                    OngoingPrayerNotification.accent(context, this, timeId)
                }
            }
        }

    private fun cycleIntent(context: Context, prayer: PrayerId): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_TRACKER_BASE + prayer.ordinal,
            Intent(context, TrackerWidgetProvider::class.java)
                .setAction(TrackerWidgetProvider.ACTION_CYCLE_PRAYER)
                .putExtra(TrackerWidgetProvider.EXTRA_PRAYER, prayer.name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun markDrawable(mark: PrayerMark?): Int = when (mark) {
        null -> R.drawable.ic_widget_mark_empty
        PrayerMark.ON_TIME -> R.drawable.ic_widget_mark_on_time
        PrayerMark.LATE -> R.drawable.ic_widget_mark_late
        PrayerMark.MISSED -> R.drawable.ic_widget_mark_missed
    }

    private fun markLabel(mark: PrayerMark?): String = when (mark) {
        null -> "Tap"
        PrayerMark.ON_TIME -> "On time"
        PrayerMark.LATE -> "Late"
        PrayerMark.MISSED -> "Missed"
    }

    private fun trackerViews(context: Context, settings: AppSettings): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_tracker).apply {
            NidaNotifications.openAppIntent(context)?.let { setOnClickPendingIntent(R.id.widget_tracker_header, it) }
            val unlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked ?: true
            val schedule = PrayerEngine.buildDaySchedule(settings)
            val todayIso = schedule?.dateIso ?: PrayerEngine.today(settings).toString()
            val saved = if (unlocked) {
                runCatching { TrackerStore(context).getRange(todayIso, todayIso) }
                    .getOrNull()
                    ?.associate { it.prayerId to it.status }
            } else {
                null
            }
            val marks = PrayerId.obligatory.associateWith { prayer ->
                saved?.let { TrackerStore.effectiveMark(it[prayer], TrackerStore.isExpired(todayIso, prayer, schedule)) }
            }
            val prayedCount = marks.values.count { it == PrayerMark.ON_TIME || it == PrayerMark.LATE }
            setTextViewText(R.id.widget_tracker_summary, "$prayedCount/5 prayed")
            for (prayer in PrayerId.obligatory) {
                val slot = TRACKER_SLOTS[prayer] ?: continue
                val mark = marks[prayer]
                setImageViewResource(slot.iconId, markDrawable(mark))
                setContentDescription(slot.iconId, "${prayer.displayName}, ${markLabel(mark)}")
                setOnClickPendingIntent(slot.containerId, cycleIntent(context, prayer))
            }
        }
}

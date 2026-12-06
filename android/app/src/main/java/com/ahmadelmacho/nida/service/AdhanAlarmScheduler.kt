package com.ahmadelmacho.nida.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.ahmadelmacho.nida.core.AlarmPlanner
import com.ahmadelmacho.nida.core.OngoingPrayerWindow
import com.ahmadelmacho.nida.core.SettingsStore
import com.ahmadelmacho.nida.model.ActiveSnooze
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.widget.NidaWidgetUpdater
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

object AdhanAlarmScheduler {
    const val ACTION_FIRE = "com.ahmadelmacho.nida.action.ALARM"
    const val ACTION_RECHECK = "com.ahmadelmacho.nida.action.RECHECK"
    const val ACTION_WIDGET_REFRESH = "com.ahmadelmacho.nida.action.WIDGET_REFRESH"
    val ACTIONS = setOf(ACTION_FIRE, ACTION_RECHECK, ACTION_WIDGET_REFRESH)
    const val EXTRA_TRIGGER_AT = "trigger_at"
    const val GRACE_MS = 10 * 60_000L
    private const val REQUEST_ALARM = 1001
    private const val REQUEST_WIDGET_REFRESH = 9002
    private const val WIDGET_RETRY_MS = 60 * 60_000L

    private val changes = MutableStateFlow(0L)
    val revision: StateFlow<Long> = changes.asStateFlow()

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true
        }
        return context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    }

    private fun alarmIntent(
        context: Context,
        action: String,
        triggerAtMs: Long,
        requestCode: Int = REQUEST_ALARM
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, AdhanAlarmReceiver::class.java)
                .setAction(action)
                .putExtra(EXTRA_TRIGGER_AT, triggerAtMs),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun scheduleWidgetRefresh(context: Context, nextBoundaryMs: Long?) {
        val app = context.applicationContext
        val manager = app.getSystemService(AlarmManager::class.java) ?: return
        val refresh = alarmIntent(app, ACTION_WIDGET_REFRESH, nextBoundaryMs ?: 0L, REQUEST_WIDGET_REFRESH)
        if (nextBoundaryMs == null) {
            manager.cancel(refresh)
            return
        }
        val exact = canScheduleExactAlarms(app) && runCatching {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextBoundaryMs, refresh)
        }.isSuccess
        if (!exact) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextBoundaryMs, refresh)
        }
    }

    fun widgetRefreshAt(settings: AppSettings, nowMs: Long): Long =
        OngoingPrayerWindow.compute(settings, nowMs)?.nextBoundaryMs
            ?: (nowMs + WIDGET_RETRY_MS)

    @Synchronized
    fun scheduleNext(context: Context) {
        val app = context.applicationContext
        val manager = app.getSystemService(AlarmManager::class.java) ?: return
        val store = SettingsStore(app)
        val settings = store.loadSettings()
        val now = System.currentTimeMillis()
        val snoozes = store.updateSnoozes { list -> list.filter { it.dueAtMs > now - GRACE_MS } }
        val next = if (settings.onboarded) {
            AlarmPlanner.nextBatch(settings, snoozes, store.loadMutes(), now).firstOrNull()?.atMs
        } else {
            null
        }
        val recheck = if (settings.onboarded && next == null) AlarmPlanner.recheckAt(settings, now) else null
        val fire = alarmIntent(app, ACTION_FIRE, next ?: 0L)
        val wake = alarmIntent(app, ACTION_RECHECK, recheck ?: 0L)
        if (next == null) {
            manager.cancel(fire)
        } else {
            val exact = canScheduleExactAlarms(app) && runCatching {
                manager.setAlarmClock(
                    AlarmManager.AlarmClockInfo(next, NidaNotifications.openAppIntent(app) ?: fire),
                    fire
                )
            }.isSuccess
            if (!exact) {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, fire)
            }
        }
        if (recheck == null) {
            manager.cancel(wake)
        } else {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, recheck, wake)
        }
        scheduleWidgetRefresh(
            app,
            if (
                OngoingPrayerNotification.isEnabled(app, settings) ||
                (settings.onboarded && NidaWidgetUpdater.hasActiveWidgets(app))
            ) {
                widgetRefreshAt(settings, now)
            } else {
                null
            }
        )
        changes.update { it + 1 }
    }

    fun snooze(context: Context, prayerId: PrayerId, minutes: Int, kind: String = "prayer") {
        val dueAtMs = System.currentTimeMillis() + minutes.coerceIn(1, 120) * 60_000L
        val snooze = ActiveSnooze(
            id = UUID.randomUUID().toString(),
            prayerId = prayerId,
            prayerName = prayerId.displayName,
            prayerArabic = prayerId.arabicName,
            kind = kind,
            dueAtMs = dueAtMs
        )
        SettingsStore(context).updateSnoozes { it + snooze }
        scheduleNext(context)
    }

    fun cancelSnooze(context: Context, id: String) {
        SettingsStore(context).updateSnoozes { list -> list.filterNot { it.id == id } }
        scheduleNext(context)
    }
}

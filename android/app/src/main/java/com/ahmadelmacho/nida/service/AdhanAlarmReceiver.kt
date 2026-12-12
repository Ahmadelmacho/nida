package com.ahmadelmacho.nida.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ahmadelmacho.nida.core.AlarmEvent
import com.ahmadelmacho.nida.core.AlarmKind
import com.ahmadelmacho.nida.core.AlarmPlanner
import com.ahmadelmacho.nida.core.SettingsStore
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.PrayerAlertAction
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerNotificationRule
import com.ahmadelmacho.nida.widget.NidaWidgetUpdater

class AdhanAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in AdhanAlarmScheduler.ACTIONS) {
            return
        }
        val app = context.applicationContext
        val store = SettingsStore(app)
        val settings = store.loadSettings()
        val now = System.currentTimeMillis()
        val triggerAt = intent.getLongExtra(AdhanAlarmScheduler.EXTRA_TRIGGER_AT, 0L)
        if (settings.onboarded && intent.action == AdhanAlarmScheduler.ACTION_FIRE) {
            val due = AlarmPlanner.due(
                settings,
                store.loadSnoozes(),
                store.loadMutes(),
                store.loadFired(),
                maxOf(triggerAt, now - AdhanAlarmScheduler.GRACE_MS),
                now
            )
            store.markFired(due.handledKeys)
            due.deliver?.let { fire(app, settings, it) }
        }
        store.updateSnoozes { list -> list.filter { it.dueAtMs > now } }
        AdhanAlarmScheduler.scheduleNext(app)
        OngoingPrayerNotification.sync(app, allowForegroundStart = false)
        NidaWidgetUpdater.updateAll(app)
    }

    private fun fire(context: Context, settings: AppSettings, event: AlarmEvent) {
        val prayer = event.prayerId
        val rule = settings.rules[prayer] ?: PrayerNotificationRule()
        val title = if (settings.showArabicNames) "${prayer.displayName}  ${prayer.arabicName}" else prayer.displayName
        val body = alertMessage(prayer, event.kind, rule.preReminderMinutes)
        if (event.kind != AlarmKind.ADHAN) {
            val preReminder = event.kind == AlarmKind.PRE_REMINDER
            NidaNotifications.showReminderNotification(context, title, body, prayer, preReminder = preReminder)
            return
        }
        NidaNotifications.cancelPreReminder(context, prayer)
        when (rule.action) {
            PrayerAlertAction.OFF -> Unit
            PrayerAlertAction.TOAST_ONLY ->
                NidaNotifications.showReminderNotification(context, title, body, prayer, silent = true)
            PrayerAlertAction.CHIME ->
                NidaNotifications.showReminderNotification(context, title, body, prayer)
            PrayerAlertAction.FULL_ADHAN, PrayerAlertAction.FAJR_ADHAN, PrayerAlertAction.SHORT_TAKBEER -> {
                val systemBody = systemNotificationBody(settings, prayer, event.kind, rule.action)
                val request = if (systemBody != null || prayer == PrayerId.SUNRISE) {
                    null
                } else {
                    AdhanAudioService.adhanRequest(context, settings, prayer, rule.action)
                }
                if (request == null || !AdhanAudioService.play(context, request)) {
                    NidaNotifications.showReminderNotification(context, title, systemBody ?: body, prayer)
                }
            }
        }
    }

    companion object {
        private val ADHAN_ACTIONS = setOf(
            PrayerAlertAction.FULL_ADHAN,
            PrayerAlertAction.FAJR_ADHAN,
            PrayerAlertAction.SHORT_TAKBEER
        )

        fun systemNotificationBody(
            settings: AppSettings,
            prayer: PrayerId,
            kind: AlarmKind,
            action: PrayerAlertAction
        ): String? = when {
            !settings.notificationsOnly || kind != AlarmKind.ADHAN || action !in ADHAN_ACTIONS -> null
            prayer == PrayerId.SUNRISE -> alertMessage(prayer, kind, 0)
            else -> "Time for ${prayer.displayName} prayer."
        }

        fun alertMessage(prayer: PrayerId, kind: AlarmKind, preReminderMinutes: Int): String {
            val name = prayer.displayName
            return when (kind) {
                AlarmKind.ADHAN -> if (prayer == PrayerId.SUNRISE) "The sun is rising" else "It is time for $name"
                AlarmKind.PRE_REMINDER ->
                    if (preReminderMinutes == 1) "$name in 1 minute" else "$name in $preReminderMinutes minutes"
                AlarmKind.IQAMAH -> "Iqamah for $name"
                AlarmKind.SNOOZE -> "Snoozed reminder: $name"
            }
        }
    }
}

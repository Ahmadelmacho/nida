package com.ahmadelmacho.nida.service

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ahmadelmacho.nida.NidaApplication
import com.ahmadelmacho.nida.widget.NidaWidgetUpdater

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in ACTIONS) {
            NidaApplication.attachHijriCache(context)
            AdhanAlarmScheduler.scheduleNext(context)
            OngoingPrayerNotification.sync(context, allowForegroundStart = false)
            NidaWidgetUpdater.updateAll(context)
        }
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
    }
}

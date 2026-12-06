package com.ahmadelmacho.nida

import android.app.Application
import android.content.Context
import com.ahmadelmacho.nida.core.PrayerEngine
import com.ahmadelmacho.nida.core.SettingsStore
import com.ahmadelmacho.nida.service.AdhanAlarmScheduler
import com.ahmadelmacho.nida.service.NidaNotifications
import com.ahmadelmacho.nida.service.OngoingPrayerNotification
import com.ahmadelmacho.nida.widget.NidaWidgetUpdater
import java.io.File

class NidaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        NidaNotifications.createChannels(this)
        attachHijriCache(this)
        AdhanAlarmScheduler.scheduleNext(this)
        OngoingPrayerNotification.sync(this, allowForegroundStart = SettingsStore.isUserUnlocked(this))
        NidaWidgetUpdater.updateAll(this)
    }

    companion object {
        fun attachHijriCache(context: Context) {
            if (SettingsStore.isUserUnlocked(context)) {
                PrayerEngine.attachHijriCache(File(context.applicationContext.filesDir, "hijri_cache.json"))
            }
        }
    }
}

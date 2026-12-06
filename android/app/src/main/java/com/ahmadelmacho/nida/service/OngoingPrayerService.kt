package com.ahmadelmacho.nida.service

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ahmadelmacho.nida.core.SettingsStore

class OngoingPrayerService : Service() {
    private var listening = false

    private val ticker = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!OngoingPrayerNotification.refreshIfEnabled(this@OngoingPrayerService)) {
                shutDown()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val foreground = runCatching {
            ServiceCompat.startForeground(
                this,
                NidaNotifications.ONGOING_NOTIFICATION_ID,
                OngoingPrayerNotification.quickPlaceholder(this),
                FOREGROUND_TYPE
            )
        }.isSuccess
        val settings = SettingsStore(this).loadSettings()
        if (!OngoingPrayerNotification.isEnabled(this, settings)) {
            shutDown()
            return START_NOT_STICKY
        }
        if (!foreground) {
            OngoingPrayerNotification.postDirect(this, settings, liveServiceActive = false)
            stopSelf()
            return START_NOT_STICKY
        }
        listen()
        OngoingPrayerNotification.postDirect(this, settings, liveServiceActive = true)
        return START_STICKY
    }

    override fun onDestroy() {
        if (listening) {
            unregisterReceiver(ticker)
            listening = false
            live = false
        }
        super.onDestroy()
    }

    private fun listen() {
        if (listening) {
            return
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, ticker, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        listening = true
        live = true
    }

    private fun shutDown() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        OngoingPrayerNotification.cancel(this)
        stopSelf()
    }

    companion object {
        const val ACTION_START = "com.ahmadelmacho.nida.action.ONGOING_START"

        @Volatile
        var live = false
            private set

        private val FOREGROUND_TYPE = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
    }
}

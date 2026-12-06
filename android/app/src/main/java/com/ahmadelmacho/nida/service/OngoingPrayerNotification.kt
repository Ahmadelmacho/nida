package com.ahmadelmacho.nida.service

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.SuperscriptSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ahmadelmacho.nida.R
import com.ahmadelmacho.nida.core.OngoingPrayerWindow
import com.ahmadelmacho.nida.core.PrayerWindow
import com.ahmadelmacho.nida.core.SettingsStore
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.PrayerId

object OngoingPrayerNotification {
    private const val UNIT_SCALE = 0.6f

    @Volatile
    private var lastBuilt: Notification? = null

    val COLUMNS = mapOf(
        PrayerId.FAJR to (R.id.widget_name_fajr to R.id.widget_time_fajr),
        PrayerId.DHUHR to (R.id.widget_name_dhuhr to R.id.widget_time_dhuhr),
        PrayerId.ASR to (R.id.widget_name_asr to R.id.widget_time_asr),
        PrayerId.MAGHRIB to (R.id.widget_name_maghrib to R.id.widget_time_maghrib),
        PrayerId.ISHA to (R.id.widget_name_isha to R.id.widget_time_isha)
    )

    fun isEnabled(context: Context, settings: AppSettings): Boolean =
        settings.persistentNotification && settings.onboarded &&
            NidaNotifications.canPostOnChannel(context, NidaNotifications.CHANNEL_ONGOING)

    fun styledCountdown(remainingSeconds: Long): CharSequence {
        val text = OngoingPrayerWindow.formatCountdown(remainingSeconds)
        val styled = SpannableString(text)
        styled.setSpan(UnderlineSpan(), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.forEachIndexed { index, char ->
            if (char.isLetter()) {
                styled.setSpan(SuperscriptSpan(), index, index + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                styled.setSpan(RelativeSizeSpan(UNIT_SCALE), index, index + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        return styled
    }

    private fun header(context: Context, layout: Int, window: PrayerWindow, liveServiceActive: Boolean): RemoteViews =
        RemoteViews(context.packageName, layout).apply {
            setTextViewText(R.id.widget_prev_prayer, "${window.prevName} ${window.prevTime}")
            if (liveServiceActive) {
                setTextViewText(R.id.widget_countdown, styledCountdown(window.remainingSeconds))
                setViewVisibility(R.id.widget_countdown, View.VISIBLE)
                setViewVisibility(R.id.widget_chronometer, View.GONE)
            } else {
                setViewVisibility(R.id.widget_countdown, View.GONE)
                setViewVisibility(R.id.widget_chronometer, View.VISIBLE)
                setChronometerCountDown(R.id.widget_chronometer, true)
                setChronometer(
                    R.id.widget_chronometer,
                    SystemClock.elapsedRealtime() + window.remainingSeconds * 1000L,
                    null,
                    true
                )
            }
            setTextViewText(R.id.widget_next_prayer, "${window.nextName} ${window.nextTime}")
            setProgressBar(R.id.widget_progress, 1000, window.progressPermille, false)
            setTextViewText(R.id.widget_hijri, window.hijriHeader)
        }

    fun accent(context: Context, views: RemoteViews, viewId: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColor(viewId, "setTextColor", R.color.widget_accent)
        } else {
            views.setTextColor(viewId, ContextCompat.getColor(context, R.color.widget_accent))
        }
    }

    private fun expanded(context: Context, window: PrayerWindow, liveServiceActive: Boolean): RemoteViews {
        val views = header(context, R.layout.notification_prayer_expanded, window, liveServiceActive)
        views.setTextViewText(R.id.widget_hijri, window.expandedHeader)
        for (prayer in window.prayersSummary) {
            val (nameId, timeId) = COLUMNS[prayer.id] ?: continue
            views.setTextViewText(nameId, prayer.name)
            views.setTextViewText(timeId, prayer.time)
            if (prayer.id == window.nextPrayerId) {
                accent(context, views, nameId)
                accent(context, views, timeId)
            }
        }
        return views
    }

    private fun builder(context: Context): NotificationCompat.Builder =
        NotificationCompat.Builder(context, NidaNotifications.CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.widget_accent))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(NidaNotifications.openAppIntent(context))

    fun quickPlaceholder(context: Context): Notification =
        lastBuilt ?: builder(context)
            .setContentTitle("Nida")
            .setContentText("Loading prayer times")
            .build()

    fun build(context: Context, settings: AppSettings, liveServiceActive: Boolean): Notification {
        val window = OngoingPrayerWindow.compute(settings, System.currentTimeMillis())
        val notification = if (window == null) {
            builder(context)
                .setContentTitle("Nida")
                .setContentText("Prayer times are not available for this location.")
                .build()
        } else {
            builder(context)
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(
                    header(context, R.layout.notification_prayer_compact, window, liveServiceActive)
                )
                .setCustomBigContentView(expanded(context, window, liveServiceActive))
                .build()
        }
        lastBuilt = notification
        return notification
    }

    private fun post(context: Context, notification: Notification) {
        try {
            NotificationManagerCompat.from(context).notify(NidaNotifications.ONGOING_NOTIFICATION_ID, notification)
        } catch (error: SecurityException) {
            return
        }
    }

    fun postDirect(context: Context, settings: AppSettings, liveServiceActive: Boolean) {
        post(context, build(context, settings, liveServiceActive))
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NidaNotifications.ONGOING_NOTIFICATION_ID)
    }

    fun refreshIfEnabled(context: Context): Boolean {
        val settings = SettingsStore(context).loadSettings()
        if (!isEnabled(context, settings)) {
            return false
        }
        postDirect(context, settings, liveServiceActive = true)
        return true
    }

    fun sync(context: Context, allowForegroundStart: Boolean) {
        val app = context.applicationContext
        val settings = SettingsStore(app).loadSettings()
        if (!isEnabled(app, settings)) {
            app.stopService(Intent(app, OngoingPrayerService::class.java))
            cancel(app)
            return
        }
        val started = allowForegroundStart && runCatching {
            ContextCompat.startForegroundService(
                app,
                Intent(app, OngoingPrayerService::class.java).setAction(OngoingPrayerService.ACTION_START)
            )
        }.isSuccess
        if (!started) {
            postDirect(app, settings, OngoingPrayerService.live)
        }
    }
}

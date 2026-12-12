package com.ahmadelmacho.nida.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ahmadelmacho.nida.R
import com.ahmadelmacho.nida.model.PrayerId

object NidaNotifications {
    const val CHANNEL_ADHAN = "nida_adhan_playback"
    const val CHANNEL_REMINDERS = "nida_reminders"
    const val CHANNEL_ONGOING = "nida_ongoing_prayer_v2"
    private const val LEGACY_CHANNEL_ONGOING = "nida_ongoing_prayer"
    const val ADHAN_NOTIFICATION_ID = 1001
    const val ONGOING_NOTIFICATION_ID = 1002
    private const val REMINDER_NOTIFICATION_BASE = 2000
    private const val TEST_NOTIFICATION_ID = 2999
    private const val PRE_REMINDER_TAG = "pre_reminder"
    private const val REQUEST_OPEN = 10
    private const val REQUEST_STOP = 11
    private const val REQUEST_SNOOZE = 12
    private const val SNOOZE_MINUTES = 5

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val adhan = NotificationChannel(CHANNEL_ADHAN, "Adhan playback", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Shown while the adhan plays. The adhan audio comes from the app."
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val reminders = NotificationChannel(CHANNEL_REMINDERS, "Prayer reminders", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Reminders before a prayer, iqamah, snoozed alerts and test notifications."
            setSound(
                Settings.System.DEFAULT_NOTIFICATION_URI,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.deleteNotificationChannel(LEGACY_CHANNEL_ONGOING)
        val ongoing = NotificationChannel(CHANNEL_ONGOING, "Next prayer widget", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Persistent silent countdown to the next prayer on your lock screen and shade."
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannels(listOf(adhan, reminders, ongoing))
    }

    fun canPost(context: Context): Boolean {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun canPostOnChannel(context: Context, channelId: String): Boolean =
        canPost(context) &&
            context.getSystemService(NotificationManager::class.java)
                ?.getNotificationChannel(channelId)
                ?.importance != NotificationManager.IMPORTANCE_NONE

    fun openAppIntent(context: Context): PendingIntent? {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            REQUEST_OPEN,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceAction(
        context: Context,
        action: String,
        requestCode: Int,
        prayerId: PrayerId? = null
    ): PendingIntent =
        PendingIntent.getService(
            context,
            requestCode,
            Intent(context, AdhanAudioService::class.java)
                .setAction(action)
                .putExtra(AdhanAudioService.EXTRA_MINUTES, SNOOZE_MINUTES)
                .putExtra(AdhanAudioService.EXTRA_PRAYER, prayerId?.name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun adhanNotification(
        context: Context,
        prayerName: String,
        prayerArabic: String,
        voiceName: String,
        snoozePrayer: PrayerId? = null
    ): Notification {
        val title = listOf(prayerName, prayerArabic).filter { it.isNotBlank() }.joinToString("  ")
        val builder = NotificationCompat.Builder(context, CHANNEL_ADHAN)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.widget_accent))
            .setContentTitle(title.ifBlank { "Nida" })
            .setContentText(voiceName)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openAppIntent(context))
            .addAction(0, "Stop Adhan", serviceAction(context, AdhanAudioService.ACTION_STOP, REQUEST_STOP))
        if (snoozePrayer != null) {
            builder.addAction(
                0,
                "Snooze 5m",
                serviceAction(context, AdhanAudioService.ACTION_SNOOZE, REQUEST_SNOOZE, snoozePrayer)
            )
        }
        return builder.build()
    }

    fun showReminderNotification(
        context: Context,
        title: String,
        body: String,
        prayerId: PrayerId? = null,
        silent: Boolean = false,
        preReminder: Boolean = false
    ) {
        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.widget_accent))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setSilent(silent)
            .setContentIntent(openAppIntent(context))
            .build()
        val id = prayerId?.let { REMINDER_NOTIFICATION_BASE + it.ordinal } ?: TEST_NOTIFICATION_ID
        post(context, if (preReminder) PRE_REMINDER_TAG else null, id, notification)
    }

    fun cancelPreReminder(context: Context, prayerId: PrayerId) {
        NotificationManagerCompat.from(context).cancel(PRE_REMINDER_TAG, REMINDER_NOTIFICATION_BASE + prayerId.ordinal)
    }

    fun sendTestNotification(context: Context): Boolean {
        if (!canPost(context)) {
            return false
        }
        showReminderNotification(context, "Nida", "Notifications work. You will get your prayer reminders here.")
        return true
    }

    private fun post(context: Context, tag: String?, id: Int, notification: Notification) {
        if (!canPost(context)) {
            return
        }
        try {
            NotificationManagerCompat.from(context).notify(tag, id, notification)
        } catch (error: SecurityException) {
            return
        }
    }
}

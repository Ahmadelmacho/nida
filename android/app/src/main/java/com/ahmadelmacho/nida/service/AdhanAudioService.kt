package com.ahmadelmacho.nida.service

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ahmadelmacho.nida.core.AlarmKind
import com.ahmadelmacho.nida.core.VoiceRepository
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.AudioPlaybackState
import com.ahmadelmacho.nida.model.PrayerAlertAction
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.VoiceCatalogItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlayRequest(
    val voiceId: String,
    val voiceName: String,
    val asset: String? = null,
    val path: String? = null,
    val prayerId: PrayerId? = null,
    val volume: Int = 75,
    val fadeInSeconds: Int = 3,
    val duaAsset: String? = null,
    val duaPath: String? = null,
    val alarm: Boolean = true,
    val maxSeconds: Int = 0
)

class AdhanAudioService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var player: MediaPlayer? = null
    private var fadeJob: Job? = null
    private var tickJob: Job? = null
    private var focus: AudioFocusRequest? = null
    private var session = 0L
    private var alarmStartedAtMs = 0L
    private var hardwareSilenceRegistered = false

    private val hardwareSilenceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val elapsed = SystemClock.elapsedRealtime() - alarmStartedAtMs
            val shouldStop = when (action) {
                Intent.ACTION_SCREEN_OFF -> elapsed >= HARDWARE_GRACE_MS
                Intent.ACTION_SCREEN_ON -> elapsed >= SCREEN_ON_GRACE_MS
                ACTION_VOLUME_CHANGED -> {
                    val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
                    val handledStream = stream == AudioManager.STREAM_ALARM ||
                        stream == AudioManager.STREAM_MUSIC ||
                        stream == AudioManager.STREAM_RING ||
                        stream == AudioManager.STREAM_NOTIFICATION
                    handledStream && elapsed >= HARDWARE_GRACE_MS
                }
                else -> false
            }
            if (shouldStop) {
                finish()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> play(requestFrom(intent))
            ACTION_SNOOZE -> {
                val prayerId = prayerFrom(intent)
                finish()
                if (prayerId != null) {
                    AdhanAlarmScheduler.snooze(applicationContext, prayerId, intent.getIntExtra(EXTRA_MINUTES, 5))
                }
            }
            else -> finish()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterHardwareSilence()
        releasePlayer()
        scope.cancel()
        playback.value = AudioPlaybackState()
        NotificationManagerCompat.from(this).cancel(NidaNotifications.ADHAN_NOTIFICATION_ID)
        super.onDestroy()
    }

    private fun play(request: PlayRequest) {
        val prayer = request.prayerId
        val notification = NidaNotifications.adhanNotification(
            this,
            prayer?.displayName ?: "Voice preview",
            prayer?.arabicName.orEmpty(),
            request.voiceName,
            snoozePrayer = prayer
        )
        val promoted = runCatching {
            ServiceCompat.startForeground(
                this,
                NidaNotifications.ADHAN_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        }.isSuccess
        releasePlayer()
        if (!promoted) {
            missed(request)
            return
        }
        if (request.alarm) {
            registerHardwareSilence()
        } else {
            unregisterHardwareSilence()
        }
        playAdhan(request, retried = false)
    }

    private fun playAdhan(request: PlayRequest, retried: Boolean) {
        val prayer = request.prayerId
        playback.value = AudioPlaybackState(
            isPlaying = true,
            voiceId = request.voiceId,
            voiceName = request.voiceName,
            prayerId = prayer,
            prayerName = prayer?.displayName
        )
        start(
            request.asset,
            request.path,
            request,
            request.fadeInSeconds,
            request.maxSeconds,
            onDone = { playDua(request) },
            onFailed = {
                val bundled = if (retried) null else bundledFallback(request)
                if (bundled == null) missed(request) else playAdhan(bundled, retried = true)
            }
        )
    }

    private fun playDua(request: PlayRequest) {
        if (request.duaAsset == null && request.duaPath == null) {
            finish()
        } else {
            start(request.duaAsset, request.duaPath, request, 0, 0, onDone = ::finish, onFailed = ::finish)
        }
    }

    private fun bundledFallback(request: PlayRequest): PlayRequest? {
        val prayer = request.prayerId
        if (!request.alarm || prayer == null) {
            return null
        }
        val id = if (prayer == PrayerId.FAJR) VoiceRepository.DEFAULT_FAJR_VOICE else VoiceRepository.DEFAULT_REGULAR_VOICE
        val voice = runCatching { VoiceRepository(applicationContext).resolve(id, AppSettings()) }.getOrNull()
        val asset = voice?.assetName
        if (voice == null || asset == null || asset == request.asset) {
            return null
        }
        return request.copy(voiceId = voice.id, voiceName = voice.name, asset = asset, path = null)
    }

    private fun missed(request: PlayRequest) {
        val prayer = request.prayerId
        if (request.alarm && prayer != null) {
            NidaNotifications.showReminderNotification(
                this,
                prayer.displayName,
                AdhanAlarmReceiver.alertMessage(prayer, AlarmKind.ADHAN, 0),
                prayer
            )
        }
        finish()
    }

    private fun requestFocus(attributes: AudioAttributes) {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .build()
        runCatching { getSystemService(AudioManager::class.java)?.requestAudioFocus(request) }
        focus = request
    }

    private fun abandonFocus() {
        focus?.let { held -> runCatching { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(held) } }
        focus = null
    }

    private fun start(
        asset: String?,
        path: String?,
        request: PlayRequest,
        fadeInSeconds: Int,
        maxSeconds: Int,
        onDone: () -> Unit,
        onFailed: () -> Unit
    ) {
        releasePlayer()
        val id = session
        val target = request.volume.coerceIn(0, 100) / 100f
        val fadeMs = fadeInSeconds.coerceIn(0, 30) * 1000L
        val cutoffMs = if (maxSeconds > 0) maxSeconds * 1000L else null
        val created = MediaPlayer()
        player = created
        var settled = false
        val settle = { next: () -> Unit ->
            if (!settled && id == session) {
                settled = true
                next()
            }
        }
        val attributes = AudioAttributes.Builder()
            .setUsage(if (request.alarm) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        created.setOnCompletionListener { settle(onDone) }
        created.setOnErrorListener { _, _, _ ->
            settle(onFailed)
            true
        }
        created.setOnPreparedListener {
            if (id == session) {
                val begun = runCatching {
                    requestFocus(attributes)
                    val first = target * gainAt(0L, fadeMs, cutoffMs)
                    created.setVolume(first, first)
                    created.start()
                }.isSuccess
                if (begun) {
                    track(created, target, fadeMs, cutoffMs) { settle(onDone) }
                } else {
                    settle(onFailed)
                }
            }
        }
        val queued = runCatching {
            created.setAudioAttributes(attributes)
            created.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            when {
                asset != null -> assets.openFd(asset).use {
                    created.setDataSource(it.fileDescriptor, it.startOffset, it.length)
                }
                path != null -> created.setDataSource(path)
                else -> error("No audio source")
            }
            created.prepareAsync()
        }.isSuccess
        if (!queued) {
            settle(onFailed)
        }
    }

    private fun track(created: MediaPlayer, target: Float, fadeMs: Long, cutoffMs: Long?, onCutoff: () -> Unit) {
        val durationSeconds = runCatching { created.duration / 1000 }.getOrDefault(0)
        playback.update { it.copy(isPlaying = true, elapsedSeconds = 0, durationSeconds = durationSeconds.coerceAtLeast(0)) }
        if (fadeMs > 0 || cutoffMs != null) {
            fadeJob = scope.launch {
                val startedAt = SystemClock.elapsedRealtime()
                while (isActive) {
                    val elapsed = SystemClock.elapsedRealtime() - startedAt
                    if (cutoffMs != null && elapsed >= cutoffMs) {
                        onCutoff()
                        break
                    }
                    val gain = target * gainAt(elapsed, fadeMs, cutoffMs)
                    runCatching { created.setVolume(gain, gain) }
                    if (cutoffMs == null && elapsed >= fadeMs) {
                        break
                    }
                    delay(FADE_STEP_MS)
                }
            }
        }
        tickJob = scope.launch {
            while (isActive) {
                val position = runCatching { created.currentPosition / 1000 }.getOrDefault(0)
                playback.update { it.copy(elapsedSeconds = position) }
                delay(TICK_MS)
            }
        }
    }

    private fun releasePlayer() {
        session += 1
        fadeJob?.cancel()
        tickJob?.cancel()
        fadeJob = null
        tickJob = null
        player?.let { current ->
            current.setOnCompletionListener(null)
            current.setOnErrorListener(null)
            current.setOnPreparedListener(null)
            runCatching { current.stop() }
            current.release()
        }
        player = null
        abandonFocus()
    }

    private fun registerHardwareSilence() {
        alarmStartedAtMs = SystemClock.elapsedRealtime()
        if (hardwareSilenceRegistered) {
            return
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(ACTION_VOLUME_CHANGED)
        }
        runCatching {
            ContextCompat.registerReceiver(this, hardwareSilenceReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            hardwareSilenceRegistered = true
        }
    }

    private fun unregisterHardwareSilence() {
        if (!hardwareSilenceRegistered) {
            return
        }
        hardwareSilenceRegistered = false
        runCatching { unregisterReceiver(hardwareSilenceReceiver) }
    }

    private fun finish() {
        unregisterHardwareSilence()
        releasePlayer()
        playback.value = AudioPlaybackState()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        NotificationManagerCompat.from(this).cancel(NidaNotifications.ADHAN_NOTIFICATION_ID)
        stopSelf()
    }

    companion object {
        const val ACTION_PLAY = "com.ahmadelmacho.nida.action.PLAY"
        const val ACTION_STOP = "com.ahmadelmacho.nida.action.STOP"
        const val ACTION_SNOOZE = "com.ahmadelmacho.nida.action.SNOOZE"
        const val EXTRA_MINUTES = "minutes"
        const val TAKBEER_SECONDS = 12
        private const val TAKBEER_FADE_OUT_MS = 2_000L
        private const val FADE_STEP_MS = 50L
        private const val TICK_MS = 500L
        private const val HARDWARE_GRACE_MS = 350L
        private const val SCREEN_ON_GRACE_MS = 1_000L
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_VOICE_ID = "voice_id"
        private const val EXTRA_VOICE_NAME = "voice_name"
        private const val EXTRA_ASSET = "asset"
        private const val EXTRA_PATH = "path"
        const val EXTRA_PRAYER = "prayer"
        private const val EXTRA_VOLUME = "volume"
        private const val EXTRA_FADE = "fade"
        private const val EXTRA_DUA_ASSET = "dua_asset"
        private const val EXTRA_DUA_PATH = "dua_path"
        private const val EXTRA_ALARM = "alarm"
        private const val EXTRA_MAX_SECONDS = "max_seconds"

        private val playback = MutableStateFlow(AudioPlaybackState())
        val state: StateFlow<AudioPlaybackState> = playback.asStateFlow()

        fun gainAt(elapsedMs: Long, fadeInMs: Long, cutoffMs: Long?): Float {
            val rise = if (fadeInMs <= 0) 1f else (elapsedMs.toFloat() / fadeInMs).coerceIn(0f, 1f)
            val fall = if (cutoffMs == null) {
                1f
            } else {
                ((cutoffMs - elapsedMs).toFloat() / TAKBEER_FADE_OUT_MS).coerceIn(0f, 1f)
            }
            return rise * fall
        }

        fun play(context: Context, request: PlayRequest): Boolean = runCatching {
            val intent = Intent(context, AdhanAudioService::class.java)
                .setAction(ACTION_PLAY)
                .putExtra(EXTRA_VOICE_ID, request.voiceId)
                .putExtra(EXTRA_VOICE_NAME, request.voiceName)
                .putExtra(EXTRA_ASSET, request.asset)
                .putExtra(EXTRA_PATH, request.path)
                .putExtra(EXTRA_PRAYER, request.prayerId?.name)
                .putExtra(EXTRA_VOLUME, request.volume)
                .putExtra(EXTRA_FADE, request.fadeInSeconds)
                .putExtra(EXTRA_DUA_ASSET, request.duaAsset)
                .putExtra(EXTRA_DUA_PATH, request.duaPath)
                .putExtra(EXTRA_ALARM, request.alarm)
                .putExtra(EXTRA_MAX_SECONDS, request.maxSeconds)
            ContextCompat.startForegroundService(context, intent)
        }.isSuccess

        fun stop(context: Context) {
            context.stopService(Intent(context, AdhanAudioService::class.java))
            NotificationManagerCompat.from(context).cancel(NidaNotifications.ADHAN_NOTIFICATION_ID)
        }

        private fun prayerFrom(intent: Intent): PrayerId? =
            intent.getStringExtra(EXTRA_PRAYER)?.let { name -> PrayerId.entries.firstOrNull { it.name == name } }

        private fun requestFrom(intent: Intent): PlayRequest = PlayRequest(
            voiceId = intent.getStringExtra(EXTRA_VOICE_ID).orEmpty(),
            voiceName = intent.getStringExtra(EXTRA_VOICE_NAME).orEmpty(),
            asset = intent.getStringExtra(EXTRA_ASSET),
            path = intent.getStringExtra(EXTRA_PATH),
            prayerId = prayerFrom(intent),
            volume = intent.getIntExtra(EXTRA_VOLUME, 75),
            fadeInSeconds = intent.getIntExtra(EXTRA_FADE, 3),
            duaAsset = intent.getStringExtra(EXTRA_DUA_ASSET),
            duaPath = intent.getStringExtra(EXTRA_DUA_PATH),
            alarm = intent.getBooleanExtra(EXTRA_ALARM, true),
            maxSeconds = intent.getIntExtra(EXTRA_MAX_SECONDS, 0)
        )

        fun previewRequest(voice: VoiceCatalogItem, settings: AppSettings): PlayRequest = PlayRequest(
            voiceId = voice.id,
            voiceName = voice.name,
            asset = voice.assetName,
            path = voice.localPath,
            volume = settings.volume,
            fadeInSeconds = 0,
            alarm = false
        )

        fun adhanRequest(
            context: Context,
            settings: AppSettings,
            prayerId: PrayerId,
            action: PrayerAlertAction
        ): PlayRequest? {
            val voices = VoiceRepository(context)
            val voice = when (action) {
                PrayerAlertAction.FAJR_ADHAN ->
                    voices.resolveOrDefault(settings.fajrVoiceId, VoiceRepository.DEFAULT_FAJR_VOICE, settings)
                PrayerAlertAction.FULL_ADHAN, PrayerAlertAction.SHORT_TAKBEER ->
                    voices.resolveOrDefault(settings.regularVoiceId, VoiceRepository.DEFAULT_REGULAR_VOICE, settings)
                else -> null
            } ?: return null
            val isTakbeer = action == PrayerAlertAction.SHORT_TAKBEER
            val dua = if (!isTakbeer && settings.rules[prayerId]?.playDuaAfter == true) {
                voices.resolveOrDefault(settings.duaVoiceId, VoiceRepository.DEFAULT_DUA_VOICE, settings)
            } else {
                null
            }
            return PlayRequest(
                voiceId = voice.id,
                voiceName = voice.name,
                asset = voice.assetName,
                path = voice.localPath,
                prayerId = prayerId,
                volume = settings.volume,
                fadeInSeconds = settings.fadeInSeconds,
                duaAsset = dua?.assetName,
                duaPath = dua?.localPath,
                alarm = true,
                maxSeconds = if (isTakbeer) TAKBEER_SECONDS else 0
            )
        }
    }
}

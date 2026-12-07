package com.ahmadelmacho.nida.core

import android.content.Context
import android.net.Uri
import android.os.Build
import com.ahmadelmacho.nida.BuildConfig
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.CalculationMethodId
import com.ahmadelmacho.nida.model.HighLatitudeRuleId
import com.ahmadelmacho.nida.model.LocationConfig
import com.ahmadelmacho.nida.model.MadhabId
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.model.PrayerNotificationRule
import com.ahmadelmacho.nida.model.ThemeMode
import com.ahmadelmacho.nida.model.TimeFormat
import com.ahmadelmacho.nida.model.TrackerEntry
import com.ahmadelmacho.nida.service.AdhanAlarmScheduler
import com.ahmadelmacho.nida.service.OngoingPrayerNotification
import com.ahmadelmacho.nida.widget.NidaWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class SyncConnectionStatus {
    SIGNED_OUT,
    CONNECTING,
    LIVE,
    SYNCING,
    OFFLINE,
    ERROR
}

@Serializable
data class SyncAccount(
    val id: String,
    val email: String,
    val name: String? = null,
    val provider: String = "email"
)

@Serializable
data class RememberedAccount(
    val email: String,
    val name: String? = null,
    val provider: String = "email"
)

data class SyncStateUi(
    val signedIn: Boolean = false,
    val user: SyncAccount? = null,
    val rememberedAccount: RememberedAccount? = null,
    val status: SyncConnectionStatus = SyncConnectionStatus.SIGNED_OUT,
    val lastSyncedAtMs: Long? = null,
    val pendingCount: Int = 0,
    val googleAuthPending: Boolean = false,
    val error: String? = null,
    val serverUrl: String = BuildConfig.NIDA_SYNC_URL
)

data class EmailStartResult(
    val ok: Boolean,
    val expiresInSeconds: Long,
    val devCode: String? = null
)

sealed interface RemoteSyncEvent {
    data class SettingsChanged(val settings: AppSettings) : RemoteSyncEvent
    data object TrackerChanged : RemoteSyncEvent
}

@Serializable
data class TrackerSyncItem(
    val dateIso: String,
    val prayerId: PrayerId,
    val status: PrayerMark? = null,
    val updatedAtMs: Long
)

@Serializable
data class PrefSyncItem(
    val value: JsonElement,
    val updatedAtMs: Long
)

@Serializable
internal data class StoredSession(
    val user: SyncAccount,
    val accessToken: String,
    val accessTokenExpiresAtMs: Long,
    val refreshToken: String,
    val sessionId: String,
    val sessionExpiresAtMs: Long
)

@Serializable
internal data class PendingGoogleOAuth(
    val state: String,
    val codeVerifier: String,
    val createdAtMs: Long
)

@Serializable
internal data class SyncStoreFile(
    val clientId: String = SyncProtocol.randomUrlSafe(18),
    val session: StoredSession? = null,
    val accountUserId: String? = null,
    val initialMergeDone: Boolean = false,
    val rememberedAccount: RememberedAccount? = null,
    val pendingGoogleOAuth: PendingGoogleOAuth? = null,
    val lastRev: Long = 0L,
    val lastSyncedAtMs: Long? = null,
    val prefTimestamps: Map<String, Long> = emptyMap(),
    val trackerTimestamps: Map<String, Long> = emptyMap(),
    val pendingTracker: Map<String, TrackerSyncItem> = emptyMap(),
    val pendingPrefs: Map<String, PrefSyncItem> = emptyMap()
)

@Serializable
private data class CalculationSection(
    val method: CalculationMethodId,
    val madhab: MadhabId,
    val highLatitudeRule: HighLatitudeRuleId
)

@Serializable
private data class DisplaySection(
    val theme: ThemeMode,
    val timeFormat: TimeFormat,
    val showArabicNames: Boolean
)

@Serializable
private data class VoicesSection(
    val regularVoiceId: String,
    val fajrVoiceId: String,
    val duaVoiceId: String,
    val playDuaAfterDefault: Boolean
)

@Serializable
private data class EmailStartResponseDto(
    val ok: Boolean = true,
    val expiresInSeconds: Long = 600,
    val devCode: String? = null
)

@Serializable
private data class AuthSessionResponseDto(
    val user: SyncAccount,
    val accessToken: String,
    val accessTokenExpiresAtMs: Long,
    val refreshToken: String,
    val sessionId: String,
    val sessionExpiresAtMs: Long
)

@Serializable
private data class SyncConflictsDto(
    val tracker: List<TrackerSyncItem> = emptyList(),
    val prefs: Map<String, PrefSyncItem> = emptyMap()
)

@Serializable
private data class SnapshotResponseDto(
    val rev: Long = 0L,
    val serverTimeMs: Long = 0L,
    val tracker: List<TrackerSyncItem> = emptyList(),
    val prefs: Map<String, PrefSyncItem> = emptyMap()
)

@Serializable
private data class PushRequestDto(
    val clientId: String,
    val tracker: List<TrackerSyncItem>,
    val prefs: Map<String, PrefSyncItem>
)

@Serializable
private data class PushResponseDto(
    val ok: Boolean = true,
    val rev: Long = 0L,
    val serverTimeMs: Long = 0L,
    val conflicts: SyncConflictsDto = SyncConflictsDto()
)

@Serializable
private data class ErrorResponseDto(
    val error: String? = null
)

@Serializable
private data class WsServerFrameDto(
    val type: String = "",
    val requestId: String? = null,
    val rev: Long? = null,
    val serverTimeMs: Long? = null,
    val tracker: List<TrackerSyncItem> = emptyList(),
    val prefs: Map<String, PrefSyncItem> = emptyMap(),
    val conflicts: SyncConflictsDto? = null,
    val originClientId: String? = null
)

@Serializable
private data class WsHelloDto(
    val type: String = "hello",
    val sinceRev: Long
)

@Serializable
private data class WsPushDto(
    val type: String = "push",
    val requestId: String,
    val tracker: List<TrackerSyncItem>,
    val prefs: Map<String, PrefSyncItem>
)

@Serializable
private data class EmailStartRequestDto(val email: String)

@Serializable
private data class EmailVerifyRequestDto(
    val email: String,
    val code: String,
    val deviceName: String,
    val platform: String = "android"
)

@Serializable
private data class GoogleExchangeRequestDto(
    val code: String,
    val codeVerifier: String
)

@Serializable
private data class RefreshRequestDto(val refreshToken: String)

@Serializable
private data class LogoutRequestDto(val refreshToken: String)

private data class InFlightBatch(
    val tracker: List<TrackerSyncItem>,
    val prefs: Map<String, PrefSyncItem>
)

object SyncProtocol {
    val PREF_SECTIONS = listOf("location", "calculation", "display", "voices", "rules")
    const val PUSH_BATCH_SIZE = 250
    const val OAUTH_PENDING_TTL_MS = 10 * 60 * 1000L

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = true
    }

    private val secureRandom = SecureRandom()

    fun randomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun pkceS256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun nextMonotonicTs(previous: Long?, nowMs: Long = System.currentTimeMillis()): Long =
        if (previous != null && previous >= nowMs) previous + 1L else nowMs

    fun trackerSyncKey(dateIso: String, prayerId: PrayerId): String {
        val name = when (prayerId) {
            PrayerId.FAJR -> "fajr"
            PrayerId.SUNRISE -> "sunrise"
            PrayerId.DHUHR -> "dhuhr"
            PrayerId.ASR -> "asr"
            PrayerId.MAGHRIB -> "maghrib"
            PrayerId.ISHA -> "isha"
        }
        return "$dateIso|$name"
    }

    fun extractSection(settings: AppSettings, section: String): JsonElement? = when (section) {
        "location" -> json.encodeToJsonElement(settings.location)
        "calculation" -> json.encodeToJsonElement(
            CalculationSection(
                method = settings.method,
                madhab = settings.madhab,
                highLatitudeRule = settings.highLatitudeRule
            )
        )
        "display" -> json.encodeToJsonElement(
            DisplaySection(
                theme = settings.theme,
                timeFormat = settings.timeFormat,
                showArabicNames = settings.showArabicNames
            )
        )
        "voices" -> {
            val defaults = AppSettings()
            json.encodeToJsonElement(
                VoicesSection(
                    regularVoiceId = if (settings.regularVoiceId.startsWith("custom_")) defaults.regularVoiceId else settings.regularVoiceId,
                    fajrVoiceId = if (settings.fajrVoiceId.startsWith("custom_")) defaults.fajrVoiceId else settings.fajrVoiceId,
                    duaVoiceId = if (settings.duaVoiceId.startsWith("custom_")) defaults.duaVoiceId else settings.duaVoiceId,
                    playDuaAfterDefault = settings.playDuaAfterDefault
                )
            )
        }
        "rules" -> json.encodeToJsonElement(settings.rules)
        else -> null
    }

    fun diffSharedSections(previous: AppSettings, updated: AppSettings): Map<String, JsonElement> {
        val changed = linkedMapOf<String, JsonElement>()
        for (section in PREF_SECTIONS) {
            val prevVal = extractSection(previous, section)
            val nextVal = extractSection(updated, section)
            if (prevVal != nextVal && nextVal != null) {
                changed[section] = nextVal
            }
        }
        return changed
    }

    fun applySection(current: AppSettings, section: String, value: JsonElement): AppSettings {
        val next = when (section) {
            "location" -> runCatching {
                current.copy(location = json.decodeFromJsonElement<LocationConfig>(value))
            }.getOrDefault(current)

            "calculation" -> runCatching {
                val calc = json.decodeFromJsonElement<CalculationSection>(value)
                current.copy(
                    method = calc.method,
                    madhab = calc.madhab,
                    highLatitudeRule = calc.highLatitudeRule
                )
            }.getOrDefault(current)

            "display" -> runCatching {
                val disp = json.decodeFromJsonElement<DisplaySection>(value)
                current.copy(
                    theme = disp.theme,
                    timeFormat = disp.timeFormat,
                    showArabicNames = disp.showArabicNames
                )
            }.getOrDefault(current)

            "voices" -> runCatching {
                val voices = json.decodeFromJsonElement<VoicesSection>(value)
                current.copy(
                    regularVoiceId = if (voices.regularVoiceId.isNotBlank() && !voices.regularVoiceId.startsWith("custom_")) {
                        voices.regularVoiceId
                    } else current.regularVoiceId,
                    fajrVoiceId = if (voices.fajrVoiceId.isNotBlank() && !voices.fajrVoiceId.startsWith("custom_")) {
                        voices.fajrVoiceId
                    } else current.fajrVoiceId,
                    duaVoiceId = if (voices.duaVoiceId.isNotBlank() && !voices.duaVoiceId.startsWith("custom_")) {
                        voices.duaVoiceId
                    } else current.duaVoiceId,
                    playDuaAfterDefault = voices.playDuaAfterDefault
                )
            }.getOrDefault(current)

            "rules" -> runCatching {
                val incoming = json.decodeFromJsonElement<Map<PrayerId, PrayerNotificationRule>>(value)
                current.copy(rules = current.rules + incoming)
            }.getOrDefault(current)

            else -> current
        }
        return SettingsStore.sanitize(next)
    }

    internal fun resetAccountStateForUser(store: SyncStoreFile, nextUserId: String): SyncStoreFile {
        if (store.accountUserId == nextUserId) {
            return store
        }
        return store.copy(
            accountUserId = nextUserId,
            initialMergeDone = false,
            lastRev = 0L,
            trackerTimestamps = emptyMap(),
            prefTimestamps = emptyMap(),
            pendingTracker = emptyMap(),
            pendingPrefs = emptyMap()
        )
    }

    internal fun collectInitialUploadItems(
        localMarks: List<TrackerEntry>,
        localSettings: AppSettings,
        cloudTrackerKeys: Set<String>,
        cloudPrefSections: Set<String>,
        ts: Long
    ): Pair<List<TrackerSyncItem>, Map<String, PrefSyncItem>> {
        val trackerUploads = mutableListOf<TrackerSyncItem>()
        for (entry in localMarks) {
            if (entry.prayerId == PrayerId.SUNRISE) continue
            val key = trackerSyncKey(entry.dateIso, entry.prayerId)
            if (key !in cloudTrackerKeys) {
                trackerUploads += TrackerSyncItem(entry.dateIso, entry.prayerId, entry.status, ts)
            }
        }
        val prefUploads = linkedMapOf<String, PrefSyncItem>()
        for (section in PREF_SECTIONS) {
            if (section !in cloudPrefSections) {
                val value = extractSection(localSettings, section) ?: continue
                prefUploads[section] = PrefSyncItem(value = value, updatedAtMs = ts)
            }
        }
        return trackerUploads to prefUploads
    }

    internal fun buildUiState(
        store: SyncStoreFile,
        status: SyncConnectionStatus,
        error: String?,
        serverUrl: String,
        nowMs: Long = System.currentTimeMillis()
    ): SyncStateUi {
        val signedIn = store.session != null
        val oauthPending = store.pendingGoogleOAuth?.let {
            nowMs - it.createdAtMs <= OAUTH_PENDING_TTL_MS
        } ?: false
        return SyncStateUi(
            signedIn = signedIn,
            user = store.session?.user,
            rememberedAccount = store.rememberedAccount,
            status = if (signedIn) status else SyncConnectionStatus.SIGNED_OUT,
            lastSyncedAtMs = store.lastSyncedAtMs,
            pendingCount = store.pendingTracker.size + store.pendingPrefs.size,
            googleAuthPending = oauthPending,
            error = error,
            serverUrl = serverUrl
        )
    }

    internal fun decodeStorePayload(
        raw: String,
        decrypt: (String) -> String?
    ): Pair<SyncStoreFile, Boolean> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return SyncStoreFile() to false
        }
        if (trimmed.startsWith(SecretBox.ENVELOPE_PREFIX)) {
            val decrypted = runCatching { decrypt(trimmed) }.getOrNull() ?: return SyncStoreFile() to false
            val parsed = runCatching { json.decodeFromString<SyncStoreFile>(decrypted) }.getOrNull()
                ?: return SyncStoreFile() to false
            return parsed to false
        }
        if (trimmed.startsWith("{")) {
            val parsed = runCatching { json.decodeFromString<SyncStoreFile>(trimmed) }.getOrNull()
                ?: return SyncStoreFile() to false
            return parsed to true
        }
        return SyncStoreFile() to false
    }

    internal fun encodeStorePayload(
        store: SyncStoreFile,
        encrypt: (String) -> String
    ): String {
        val serialized = json.encodeToString(store)
        return runCatching { encrypt(serialized) }.getOrElse { serialized }
    }
}

class SyncManager private constructor(context: Context) {
    private val app = context.applicationContext
    private val settingsStore = SettingsStore(app)
    private val trackerStore = TrackerStore(app)
    private val file = File(app.filesDir, "sync.json")
    private val serverUrl = BuildConfig.NIDA_SYNC_URL.trimEnd('/')
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val storeLock = Any()
    private val refreshMutex = Mutex()
    private val connectMutex = Mutex()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .pingInterval(45, TimeUnit.SECONDS)
        .build()

    private var store: SyncStoreFile = loadStore()
    private var sessionGeneration: Long = 0L
    @Volatile
    private var activeSocket: WebSocket? = null
    @Volatile
    private var socketOpen: Boolean = false
    @Volatile
    private var backgrounded: Boolean = false
    private var reconnectJob: Job? = null
    private var reconnectDelayMs = 2_000L
    private val inFlightBatches = ConcurrentHashMap<String, InFlightBatch>()

    private val _syncState = MutableStateFlow(
        SyncProtocol.buildUiState(
            store = store,
            status = if (store.session != null) SyncConnectionStatus.CONNECTING else SyncConnectionStatus.SIGNED_OUT,
            error = null,
            serverUrl = serverUrl
        )
    )
    val syncState: StateFlow<SyncStateUi> = _syncState.asStateFlow()

    private val _remoteEvents = MutableSharedFlow<RemoteSyncEvent>(extraBufferCapacity = 32)
    val remoteEvents: SharedFlow<RemoteSyncEvent> = _remoteEvents.asSharedFlow()

    init {
        if (store.session != null) {
            ensureConnected()
        }
    }

    private fun loadStore(): SyncStoreFile {
        if (!file.exists()) {
            return SyncStoreFile()
        }
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val (loaded, needsMigration) = SyncProtocol.decodeStorePayload(raw, SecretBox::decrypt)
            if (needsMigration) {
                runCatching {
                    val encrypted = SyncProtocol.encodeStorePayload(loaded, SecretBox::encrypt)
                    if (encrypted.startsWith(SecretBox.ENVELOPE_PREFIX)) {
                        AtomicFile.write(file, encrypted)
                    }
                }
            }
            loaded
        }.getOrElse { SyncStoreFile() }
    }

    private fun persistStoreLocked() {
        runCatching {
            val payload = SyncProtocol.encodeStorePayload(store, SecretBox::encrypt)
            AtomicFile.write(file, payload)
        }
    }

    private fun publishState(
        status: SyncConnectionStatus = _syncState.value.status,
        error: String? = _syncState.value.error
    ) {
        val snapshot = synchronized(storeLock) {
            SyncProtocol.buildUiState(store, status, error, serverUrl)
        }
        _syncState.value = snapshot
    }

    private fun closeActiveSocket(reason: String) {
        val ws = activeSocket
        activeSocket = null
        socketOpen = false
        inFlightBatches.clear()
        ws?.close(1000, reason)
    }

    private fun deviceName(): String {
        val model = Build.MODEL?.trim().orEmpty()
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        return when {
            model.isBlank() -> "Android device"
            manufacturer.isNotBlank() && !model.startsWith(manufacturer, ignoreCase = true) -> "$manufacturer $model"
            else -> model
        }.take(60)
    }

    suspend fun startEmailSignIn(email: String): Result<EmailStartResult> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = email.trim()
            require(trimmed.isNotEmpty()) { "Enter your email address." }
            val body = SyncProtocol.json.encodeToString(EmailStartRequestDto(trimmed))
                .toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url("$serverUrl/auth/email/start")
                .post(body)
                .build()
            client.newCall(req).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseServerError(text, "Could not send sign-in code"))
                }
                val dto = SyncProtocol.json.decodeFromString<EmailStartResponseDto>(text)
                EmailStartResult(dto.ok, dto.expiresInSeconds, dto.devCode)
            }
        }
    }

    suspend fun verifyEmailSignIn(email: String, code: String): Result<SyncStateUi> = withContext(Dispatchers.IO) {
        runCatching {
            val body = SyncProtocol.json.encodeToString(
                EmailVerifyRequestDto(
                    email = email.trim(),
                    code = code.trim(),
                    deviceName = deviceName()
                )
            ).toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url("$serverUrl/auth/email/verify")
                .post(body)
                .build()
            val auth = client.newCall(req).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseServerError(text, "Could not verify code"))
                }
                SyncProtocol.json.decodeFromString<AuthSessionResponseDto>(text)
            }
            finishSignIn(auth)
            _syncState.value
        }
    }

    fun prepareGoogleSignInUri(): Uri {
        val state = SyncProtocol.randomUrlSafe(24)
        val verifier = SyncProtocol.randomUrlSafe(48)
        val challenge = SyncProtocol.pkceS256(verifier)
        synchronized(storeLock) {
            store = store.copy(
                pendingGoogleOAuth = PendingGoogleOAuth(
                    state = state,
                    codeVerifier = verifier,
                    createdAtMs = System.currentTimeMillis()
                )
            )
            persistStoreLocked()
        }
        publishState(error = null)

        val query = listOf(
            "redirect_uri" to "nida://auth/callback",
            "state" to state,
            "code_challenge" to challenge,
            "device_name" to deviceName(),
            "platform" to "android"
        ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }

        return Uri.parse("$serverUrl/auth/google/start?$query")
    }

    fun cancelGoogleSignIn() {
        synchronized(storeLock) {
            store = store.copy(pendingGoogleOAuth = null)
            persistStoreLocked()
        }
        publishState(error = null)
    }

    fun handleAuthCallback(uri: Uri) {
        if (uri.scheme != "nida" || uri.host != "auth") {
            return
        }
        val code = uri.getQueryParameter("code")
        val state = uri.getQueryParameter("state")
        val oauthError = uri.getQueryParameter("error")

        val pending = synchronized(storeLock) {
            val current = store.pendingGoogleOAuth
            store = store.copy(pendingGoogleOAuth = null)
            persistStoreLocked()
            current
        }

        if (pending == null || System.currentTimeMillis() - pending.createdAtMs > SyncProtocol.OAUTH_PENDING_TTL_MS) {
            publishState(error = "Google sign-in expired. Please try again.")
            return
        }
        if (state != pending.state) {
            publishState(error = "Google sign-in could not be verified. Please try again.")
            return
        }
        if (!oauthError.isNullOrBlank()) {
            val message = if (oauthError == "cancelled" || oauthError == "access_denied") {
                "Google sign-in was cancelled."
            } else {
                "Google sign-in failed: $oauthError"
            }
            publishState(error = message)
            return
        }
        if (code.isNullOrBlank()) {
            publishState(error = "Google sign-in did not return a code.")
            return
        }

        scope.launch {
            publishState(status = SyncConnectionStatus.CONNECTING, error = null)
            val result = runCatching {
                val body = SyncProtocol.json.encodeToString(
                    GoogleExchangeRequestDto(code = code, codeVerifier = pending.codeVerifier)
                ).toRequestBody(JSON_MEDIA_TYPE)
                val req = Request.Builder()
                    .url("$serverUrl/auth/google/exchange")
                    .post(body)
                    .build()
                client.newCall(req).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        throw IllegalStateException(parseServerError(text, "Could not complete Google sign-in"))
                    }
                    SyncProtocol.json.decodeFromString<AuthSessionResponseDto>(text)
                }
            }
            result
                .onSuccess { auth -> finishSignIn(auth) }
                .onFailure { err -> publishState(error = err.message ?: "Google sign-in failed.") }
        }
    }

    private suspend fun finishSignIn(auth: AuthSessionResponseDto) {
        reconnectJob?.cancel()
        closeActiveSocket("Switching account")
        synchronized(storeLock) {
            sessionGeneration += 1L
            val scoped = SyncProtocol.resetAccountStateForUser(store, auth.user.id)
            store = scoped.copy(
                session = StoredSession(
                    user = auth.user,
                    accessToken = auth.accessToken,
                    accessTokenExpiresAtMs = auth.accessTokenExpiresAtMs,
                    refreshToken = auth.refreshToken,
                    sessionId = auth.sessionId,
                    sessionExpiresAtMs = auth.sessionExpiresAtMs
                ),
                rememberedAccount = RememberedAccount(
                    email = auth.user.email,
                    name = auth.user.name,
                    provider = auth.user.provider
                ),
                pendingGoogleOAuth = null,
                lastRev = 0L
            )
            persistStoreLocked()
        }
        publishState(status = SyncConnectionStatus.SYNCING, error = null)
        runCatching { pullAndPushHttp(isInitial = true) }
            .onFailure { err -> publishState(status = SyncConnectionStatus.OFFLINE, error = err.message) }
        ensureConnected()
    }

    fun recordLocalSettingsChange(previous: AppSettings, updated: AppSettings) {
        val changed = SyncProtocol.diffSharedSections(previous, updated)
        if (changed.isEmpty()) {
            return
        }
        val signedIn = synchronized(storeLock) {
            if (store.session == null) {
                return
            }
            val nextTs = store.prefTimestamps.toMutableMap()
            val nextPending = store.pendingPrefs.toMutableMap()
            for ((section, value) in changed) {
                val ts = SyncProtocol.nextMonotonicTs(nextTs[section])
                nextTs[section] = ts
                nextPending[section] = PrefSyncItem(value = value, updatedAtMs = ts)
            }
            store = store.copy(prefTimestamps = nextTs, pendingPrefs = nextPending)
            persistStoreLocked()
            true
        }
        if (signedIn) {
            publishState()
            scope.launch { flushPendingNow() }
        }
    }

    fun recordLocalTrackerChange(
        dateIso: String,
        prayerId: PrayerId,
        status: PrayerMark?,
        triggerFlush: Boolean = true
    ) {
        if (prayerId == PrayerId.SUNRISE) {
            return
        }
        val key = SyncProtocol.trackerSyncKey(dateIso, prayerId)
        val signedIn = synchronized(storeLock) {
            if (store.session == null) {
                return
            }
            val nextTs = store.trackerTimestamps.toMutableMap()
            val nextPending = store.pendingTracker.toMutableMap()
            val ts = SyncProtocol.nextMonotonicTs(nextTs[key])
            nextTs[key] = ts
            nextPending[key] = TrackerSyncItem(dateIso, prayerId, status, ts)
            store = store.copy(trackerTimestamps = nextTs, pendingTracker = nextPending)
            persistStoreLocked()
            true
        }
        if (signedIn) {
            publishState()
            if (triggerFlush) {
                scope.launch { flushPendingNow() }
            }
        }
    }

    suspend fun pushWidgetMark(dateIso: String, prayerId: PrayerId, status: PrayerMark?) {
        recordLocalTrackerChange(dateIso, prayerId, status, triggerFlush = false)
        val signedIn = synchronized(storeLock) { store.session != null }
        if (!signedIn) return
        withTimeoutOrNull(WIDGET_PUSH_TIMEOUT_MS) {
            runCatching {
                val token = ensureValidAccessToken() ?: return@runCatching
                flushPendingHttp(token)
            }
        }
    }

    fun ensureConnected() {
        backgrounded = false
        val signedIn = synchronized(storeLock) { store.session != null }
        if (!signedIn) {
            return
        }
        scope.launch {
            connectMutex.withLock {
                if (backgrounded) return@withLock
                val needsInitial = synchronized(storeLock) { store.session != null && !store.initialMergeDone }
                if (needsInitial) {
                    runCatching { pullAndPushHttp(isInitial = true) }
                        .onFailure { err ->
                            publishState(status = SyncConnectionStatus.OFFLINE, error = err.message)
                            scheduleReconnect()
                            return@withLock
                        }
                }
                if (activeSocket != null) {
                    if (socketOpen) {
                        flushPendingNow()
                    }
                    return@withLock
                }
                connectWebSocketLocked()
            }
        }
    }

    fun disconnectForBackground() {
        backgrounded = true
        reconnectJob?.cancel()
        reconnectJob = null
        closeActiveSocket("App backgrounded")
    }

    suspend fun syncNow(): Result<SyncStateUi> = withContext(Dispatchers.IO) {
        val (signedIn, needsInitial) = synchronized(storeLock) {
            (store.session != null) to !store.initialMergeDone
        }
        if (!signedIn) {
            return@withContext Result.success(_syncState.value)
        }
        publishState(status = SyncConnectionStatus.SYNCING, error = null)
        runCatching {
            pullAndPushHttp(isInitial = needsInitial)
            ensureConnected()
            publishState(status = SyncConnectionStatus.LIVE, error = null)
            _syncState.value
        }.onFailure { err ->
            publishState(status = SyncConnectionStatus.OFFLINE, error = err.message)
        }
    }

    suspend fun signOut(): SyncStateUi = withContext(Dispatchers.IO) {
        val hasPending = synchronized(storeLock) {
            store.session != null && (store.pendingTracker.isNotEmpty() || store.pendingPrefs.isNotEmpty())
        }
        if (hasPending) {
            withTimeoutOrNull(3_000L) {
                runCatching {
                    val token = ensureValidAccessToken() ?: return@runCatching
                    flushPendingHttp(token)
                }
            }
        }

        reconnectJob?.cancel()
        closeActiveSocket("Signed out")

        val oldSession = synchronized(storeLock) {
            sessionGeneration += 1L
            val prev = store.session
            store = store.copy(
                session = null,
                accountUserId = null,
                initialMergeDone = false,
                rememberedAccount = prev?.let {
                    RememberedAccount(it.user.email, it.user.name, it.user.provider)
                } ?: store.rememberedAccount,
                pendingTracker = emptyMap(),
                pendingPrefs = emptyMap(),
                trackerTimestamps = emptyMap(),
                prefTimestamps = emptyMap(),
                lastRev = 0L
            )
            persistStoreLocked()
            prev
        }
        publishState(status = SyncConnectionStatus.SIGNED_OUT, error = null)

        if (oldSession != null) {
            runCatching {
                val body = SyncProtocol.json.encodeToString(LogoutRequestDto(oldSession.refreshToken))
                    .toRequestBody(JSON_MEDIA_TYPE)
                val req = Request.Builder()
                    .url("$serverUrl/auth/logout")
                    .header("Authorization", "Bearer ${oldSession.accessToken}")
                    .post(body)
                    .build()
                client.newCall(req).execute().close()
            }
        }
        _syncState.value
    }

    fun forgetRememberedAccount() {
        synchronized(storeLock) {
            store = store.copy(rememberedAccount = null)
            persistStoreLocked()
        }
        publishState()
    }

    suspend fun deleteAccount(): Result<SyncStateUi> = withContext(Dispatchers.IO) {
        runCatching {
            val token = ensureValidAccessToken() ?: throw IllegalStateException("Not signed in.")
            val req = Request.Builder()
                .url("$serverUrl/auth/account")
                .header("Authorization", "Bearer $token")
                .delete()
                .build()
            client.newCall(req).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseServerError(text, "Could not delete account"))
                }
            }
            reconnectJob?.cancel()
            closeActiveSocket("Account deleted")
            synchronized(storeLock) {
                sessionGeneration += 1L
                store = store.copy(
                    session = null,
                    accountUserId = null,
                    initialMergeDone = false,
                    rememberedAccount = null,
                    pendingTracker = emptyMap(),
                    pendingPrefs = emptyMap(),
                    trackerTimestamps = emptyMap(),
                    prefTimestamps = emptyMap(),
                    lastRev = 0L,
                    lastSyncedAtMs = null
                )
                persistStoreLocked()
            }
            publishState(status = SyncConnectionStatus.SIGNED_OUT, error = null)
            _syncState.value
        }
    }

    private suspend fun ensureValidAccessToken(): String? = refreshMutex.withLock {
        val (current, startGen) = synchronized(storeLock) { store.session to sessionGeneration }
        if (current == null) return@withLock null
        val now = System.currentTimeMillis()
        if (current.accessTokenExpiresAtMs - now > ACCESS_TOKEN_MARGIN_MS) {
            return@withLock current.accessToken
        }

        val body = SyncProtocol.json.encodeToString(RefreshRequestDto(current.refreshToken))
            .toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url("$serverUrl/auth/refresh")
            .post(body)
            .build()

        client.newCall(req).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (response.code == 401) {
                val cleared = synchronized(storeLock) {
                    if (sessionGeneration != startGen) {
                        false
                    } else {
                        sessionGeneration += 1L
                        store = store.copy(
                            session = null,
                            accountUserId = null,
                            initialMergeDone = false,
                            pendingTracker = emptyMap(),
                            pendingPrefs = emptyMap(),
                            trackerTimestamps = emptyMap(),
                            prefTimestamps = emptyMap(),
                            lastRev = 0L
                        )
                        persistStoreLocked()
                        true
                    }
                }
                if (cleared) {
                    reconnectJob?.cancel()
                    closeActiveSocket("Session expired")
                    publishState(
                        status = SyncConnectionStatus.SIGNED_OUT,
                        error = "Your session expired. Please sign in again."
                    )
                }
                return@withLock null
            }
            if (!response.isSuccessful) {
                throw IllegalStateException(parseServerError(text, "Could not refresh session"))
            }
            val refreshed = SyncProtocol.json.decodeFromString<AuthSessionResponseDto>(text)
            synchronized(storeLock) {
                if (sessionGeneration != startGen || store.session?.sessionId != current.sessionId) {
                    return@withLock null
                }
                store = store.copy(
                    session = StoredSession(
                        user = refreshed.user,
                        accessToken = refreshed.accessToken,
                        accessTokenExpiresAtMs = refreshed.accessTokenExpiresAtMs,
                        refreshToken = refreshed.refreshToken,
                        sessionId = refreshed.sessionId,
                        sessionExpiresAtMs = refreshed.sessionExpiresAtMs
                    ),
                    rememberedAccount = RememberedAccount(
                        email = refreshed.user.email,
                        name = refreshed.user.name,
                        provider = refreshed.user.provider
                    )
                )
                persistStoreLocked()
            }
            refreshed.accessToken
        }
    }

    private suspend fun pullAndPushHttp(isInitial: Boolean) {
        val token = ensureValidAccessToken() ?: return
        val sinceRev = if (isInitial) 0L else synchronized(storeLock) { store.lastRev }
        val req = Request.Builder()
            .url("$serverUrl/sync/snapshot?sinceRev=$sinceRev")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        val snapshot = client.newCall(req).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException(parseServerError(text, "Could not pull synced data"))
            }
            SyncProtocol.json.decodeFromString<SnapshotResponseDto>(text)
        }

        val cloudTrackerKeys = snapshot.tracker.map { SyncProtocol.trackerSyncKey(it.dateIso, it.prayerId) }.toSet()
        val cloudPrefSections = snapshot.prefs.keys.toSet()

        applyRemoteChanges(
            incomingTracker = snapshot.tracker,
            incomingPrefs = snapshot.prefs,
            incomingRev = snapshot.rev,
            preferCloudPrefs = isInitial
        )

        if (isInitial) {
            enqueueUnmergedLocalData(cloudTrackerKeys, cloudPrefSections)
        }
        flushPendingHttp(token)

        if (isInitial) {
            synchronized(storeLock) {
                store = store.copy(initialMergeDone = true)
                persistStoreLocked()
            }
        }
    }

    private fun enqueueUnmergedLocalData(
        cloudTrackerKeys: Set<String>,
        cloudPrefSections: Set<String>
    ) {
        val localMarks = runCatching { trackerStore.getAll() }.getOrDefault(emptyList())
        val localSettings = settingsStore.loadSettings()
        val ts = System.currentTimeMillis()
        val (trackerUploads, prefUploads) = SyncProtocol.collectInitialUploadItems(
            localMarks = localMarks,
            localSettings = localSettings,
            cloudTrackerKeys = cloudTrackerKeys,
            cloudPrefSections = cloudPrefSections,
            ts = ts
        )

        synchronized(storeLock) {
            val nextTrackerTs = store.trackerTimestamps.toMutableMap()
            val nextPendingTracker = store.pendingTracker.toMutableMap()
            for (item in trackerUploads) {
                val key = SyncProtocol.trackerSyncKey(item.dateIso, item.prayerId)
                nextTrackerTs[key] = item.updatedAtMs
                nextPendingTracker[key] = item
            }
            val nextPrefTs = store.prefTimestamps.toMutableMap()
            val nextPendingPrefs = store.pendingPrefs.toMutableMap()
            for ((section, item) in prefUploads) {
                nextPrefTs[section] = item.updatedAtMs
                nextPendingPrefs[section] = item
            }
            store = store.copy(
                trackerTimestamps = nextTrackerTs,
                pendingTracker = nextPendingTracker,
                prefTimestamps = nextPrefTs,
                pendingPrefs = nextPendingPrefs
            )
            persistStoreLocked()
        }
    }

    private suspend fun flushPendingNow() {
        val ws = activeSocket
        if (ws != null && socketOpen) {
            if (inFlightBatches.isNotEmpty()) {
                return
            }
            sendNextPendingOverWs(ws)
            return
        }
        runCatching {
            val token = ensureValidAccessToken() ?: return
            flushPendingHttp(token)
        }
    }

    private fun sendNextPendingOverWs(ws: WebSocket) {
        if (!socketOpen || activeSocket !== ws || inFlightBatches.isNotEmpty()) {
            return
        }
        val (trackerChunk, prefChunk) = synchronized(storeLock) {
            if (store.pendingTracker.isEmpty() && store.pendingPrefs.isEmpty()) {
                return
            }
            val chunk = store.pendingTracker.values
                .sortedBy { it.dateIso }
                .take(SyncProtocol.PUSH_BATCH_SIZE)
            chunk to store.pendingPrefs.toMap()
        }
        val requestId = SyncProtocol.randomUrlSafe(12)
        inFlightBatches[requestId] = InFlightBatch(trackerChunk, prefChunk)
        val frame = SyncProtocol.json.encodeToString(
            WsPushDto(requestId = requestId, tracker = trackerChunk, prefs = prefChunk)
        )
        if (!ws.send(frame)) {
            inFlightBatches.remove(requestId)
        }
    }

    private fun flushPendingHttp(token: String) {
        while (true) {
            val (clientId, trackerChunk, prefChunk) = synchronized(storeLock) {
                if (store.pendingTracker.isEmpty() && store.pendingPrefs.isEmpty()) {
                    return
                }
                val chunk = store.pendingTracker.values
                    .sortedBy { it.dateIso }
                    .take(SyncProtocol.PUSH_BATCH_SIZE)
                Triple(store.clientId, chunk, store.pendingPrefs.toMap())
            }
            val body = SyncProtocol.json.encodeToString(PushRequestDto(clientId, trackerChunk, prefChunk))
                .toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url("$serverUrl/sync/push")
                .header("Authorization", "Bearer $token")
                .post(body)
                .build()
            client.newCall(req).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseServerError(text, "Could not push changes"))
                }
                val pushed = SyncProtocol.json.decodeFromString<PushResponseDto>(text)
                clearAcknowledgedPending(trackerChunk, prefChunk)
                if (pushed.conflicts.tracker.isNotEmpty() || pushed.conflicts.prefs.isNotEmpty()) {
                    applyRemoteChanges(
                        incomingTracker = pushed.conflicts.tracker,
                        incomingPrefs = pushed.conflicts.prefs,
                        incomingRev = null,
                        preferCloudPrefs = false
                    )
                }
                publishState()
            }
        }
    }

    private fun clearAcknowledgedPending(
        sentTracker: List<TrackerSyncItem>,
        sentPrefs: Map<String, PrefSyncItem>
    ) {
        synchronized(storeLock) {
            val nextPendingTracker = store.pendingTracker.toMutableMap()
            for (item in sentTracker) {
                val key = SyncProtocol.trackerSyncKey(item.dateIso, item.prayerId)
                val pending = nextPendingTracker[key]
                if (pending != null && pending.updatedAtMs <= item.updatedAtMs) {
                    nextPendingTracker.remove(key)
                }
            }
            val nextPendingPrefs = store.pendingPrefs.toMutableMap()
            for ((section, item) in sentPrefs) {
                val pending = nextPendingPrefs[section]
                if (pending != null && pending.updatedAtMs <= item.updatedAtMs) {
                    nextPendingPrefs.remove(section)
                }
            }
            store = store.copy(
                pendingTracker = nextPendingTracker,
                pendingPrefs = nextPendingPrefs,
                lastSyncedAtMs = System.currentTimeMillis()
            )
            persistStoreLocked()
        }
    }

    private fun applyRemoteChanges(
        incomingTracker: List<TrackerSyncItem>,
        incomingPrefs: Map<String, PrefSyncItem>,
        incomingRev: Long?,
        preferCloudPrefs: Boolean
    ) {
        val acceptedTracker = mutableListOf<TrackerSyncItem>()
        val acceptedPrefs = linkedMapOf<String, PrefSyncItem>()

        synchronized(storeLock) {
            for (item in incomingTracker) {
                if (item.prayerId == PrayerId.SUNRISE) continue
                val key = SyncProtocol.trackerSyncKey(item.dateIso, item.prayerId)
                val localTs = store.trackerTimestamps[key] ?: 0L
                if (item.updatedAtMs >= localTs) {
                    acceptedTracker += item
                }
            }
            for ((section, item) in incomingPrefs) {
                if (section !in SyncProtocol.PREF_SECTIONS) continue
                val localTs = store.prefTimestamps[section] ?: 0L
                if (preferCloudPrefs || item.updatedAtMs >= localTs) {
                    acceptedPrefs[section] = item
                }
            }
        }

        if (acceptedTracker.isNotEmpty()) {
            trackerStore.setMarksBulk(
                acceptedTracker.map { Triple(it.dateIso, it.prayerId, it.status) }
            )
            runCatching { NidaWidgetUpdater.updateAll(app) }
            _remoteEvents.tryEmit(RemoteSyncEvent.TrackerChanged)
        }

        if (acceptedPrefs.isNotEmpty()) {
            val current = settingsStore.loadSettings()
            var next = current
            for ((section, item) in acceptedPrefs) {
                next = SyncProtocol.applySection(next, section, item.value)
            }
            if (preferCloudPrefs && !next.onboarded) {
                next = next.copy(onboarded = true)
            }
            if (next != current) {
                settingsStore.saveSettings(next)
                runCatching { AdhanAlarmScheduler.scheduleNext(app) }
                runCatching { OngoingPrayerNotification.sync(app, allowForegroundStart = true) }
                runCatching { NidaWidgetUpdater.updateAll(app) }
                _remoteEvents.tryEmit(RemoteSyncEvent.SettingsChanged(next))
            }
        }

        synchronized(storeLock) {
            val nextTrackerTs = store.trackerTimestamps.toMutableMap()
            val nextPendingTracker = store.pendingTracker.toMutableMap()
            for (item in acceptedTracker) {
                val key = SyncProtocol.trackerSyncKey(item.dateIso, item.prayerId)
                nextTrackerTs[key] = item.updatedAtMs
                val pending = nextPendingTracker[key]
                if (pending != null && pending.updatedAtMs <= item.updatedAtMs) {
                    nextPendingTracker.remove(key)
                }
            }

            val nextPrefTs = store.prefTimestamps.toMutableMap()
            val nextPendingPrefs = store.pendingPrefs.toMutableMap()
            for ((section, item) in acceptedPrefs) {
                nextPrefTs[section] = item.updatedAtMs
                val pending = nextPendingPrefs[section]
                if (pending != null && pending.updatedAtMs <= item.updatedAtMs) {
                    nextPendingPrefs.remove(section)
                }
            }

            store = store.copy(
                trackerTimestamps = nextTrackerTs,
                pendingTracker = nextPendingTracker,
                prefTimestamps = nextPrefTs,
                pendingPrefs = nextPendingPrefs,
                lastRev = if (incomingRev != null) maxOf(store.lastRev, incomingRev) else store.lastRev,
                lastSyncedAtMs = System.currentTimeMillis()
            )
            persistStoreLocked()
        }
        publishState()
    }

    private suspend fun connectWebSocketLocked() {
        val signedIn = synchronized(storeLock) { store.session != null }
        if (!signedIn || backgrounded) return

        closeActiveSocket("Reconnecting")
        publishState(status = SyncConnectionStatus.CONNECTING, error = null)

        val token = runCatching { ensureValidAccessToken() }.getOrNull()
        if (token == null) {
            if (synchronized(storeLock) { store.session != null }) {
                scheduleReconnect()
            }
            return
        }

        val (clientId, sinceRev) = synchronized(storeLock) { store.clientId to store.lastRev }
        val wsBase = when {
            serverUrl.startsWith("https://") -> "wss://${serverUrl.removePrefix("https://")}"
            serverUrl.startsWith("http://") -> "ws://${serverUrl.removePrefix("http://")}"
            else -> "wss://$serverUrl"
        }
        val wsUrl = "$wsBase/sync/ws?clientId=${URLEncoder.encode(clientId, "UTF-8")}"
        val request = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $token")
            .build()

        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (activeSocket !== webSocket) {
                    webSocket.close(1000, "Superseded")
                    return
                }
                socketOpen = true
                reconnectDelayMs = 2_000L
                webSocket.send(SyncProtocol.json.encodeToString(WsHelloDto(sinceRev = sinceRev)))
                publishState(status = SyncConnectionStatus.LIVE, error = null)
                sendNextPendingOverWs(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (activeSocket !== webSocket || synchronized(storeLock) { store.session == null }) {
                    return
                }
                if (text == "pong") return
                val frame = runCatching { SyncProtocol.json.decodeFromString<WsServerFrameDto>(text) }.getOrNull()
                    ?: return
                when (frame.type) {
                    "snapshot", "delta" -> {
                        if (frame.originClientId != clientId) {
                            runCatching {
                                applyRemoteChanges(
                                    incomingTracker = frame.tracker,
                                    incomingPrefs = frame.prefs,
                                    incomingRev = frame.rev,
                                    preferCloudPrefs = false
                                )
                            }
                        }
                    }
                    "ack" -> {
                        val reqId = frame.requestId
                        if (reqId != null) {
                            val batch = inFlightBatches.remove(reqId)
                            if (batch != null) {
                                clearAcknowledgedPending(batch.tracker, batch.prefs)
                            }
                        }
                        val conflicts = frame.conflicts
                        if (conflicts != null && (conflicts.tracker.isNotEmpty() || conflicts.prefs.isNotEmpty())) {
                            runCatching {
                                applyRemoteChanges(
                                    incomingTracker = conflicts.tracker,
                                    incomingPrefs = conflicts.prefs,
                                    incomingRev = null,
                                    preferCloudPrefs = false
                                )
                            }
                        }
                        publishState()
                        sendNextPendingOverWs(webSocket)
                    }
                    "session_revoked", "account_deleted" -> {
                        val isDeleted = frame.type == "account_deleted"
                        synchronized(storeLock) {
                            sessionGeneration += 1L
                            store = store.copy(
                                session = null,
                                accountUserId = null,
                                initialMergeDone = false,
                                rememberedAccount = if (isDeleted) null else store.rememberedAccount,
                                pendingTracker = emptyMap(),
                                pendingPrefs = emptyMap(),
                                lastRev = 0L
                            )
                            persistStoreLocked()
                        }
                        reconnectJob?.cancel()
                        closeActiveSocket(if (isDeleted) "Account deleted" else "Session revoked")
                        publishState(
                            status = SyncConnectionStatus.SIGNED_OUT,
                            error = if (isDeleted) null else "Signed out on this device."
                        )
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (activeSocket !== webSocket) return
                activeSocket = null
                socketOpen = false
                inFlightBatches.clear()
                if (!backgrounded) {
                    scheduleReconnect()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (activeSocket !== webSocket) return
                activeSocket = null
                socketOpen = false
                inFlightBatches.clear()
                val stillSignedIn = synchronized(storeLock) { store.session != null }
                if (stillSignedIn && !backgrounded) {
                    publishState(status = SyncConnectionStatus.OFFLINE, error = null)
                    scheduleReconnect()
                }
            }
        })
        activeSocket = ws
    }

    private fun scheduleReconnect() {
        val signedIn = synchronized(storeLock) { store.session != null }
        if (!signedIn || backgrounded) return
        reconnectJob?.cancel()
        val waitMs = reconnectDelayMs
        reconnectDelayMs = (reconnectDelayMs * 2).coerceAtMost(30_000L)
        reconnectJob = scope.launch {
            delay(waitMs)
            connectMutex.withLock {
                if (!backgrounded && activeSocket == null) {
                    connectWebSocketLocked()
                }
            }
        }
    }

    private fun parseServerError(raw: String, fallback: String): String {
        val parsed = runCatching { SyncProtocol.json.decodeFromString<ErrorResponseDto>(raw) }.getOrNull()
        return parsed?.error?.takeIf { it.isNotBlank() } ?: fallback
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ACCESS_TOKEN_MARGIN_MS = 120_000L
        private const val WIDGET_PUSH_TIMEOUT_MS = 7_500L

        @Volatile
        private var instance: SyncManager? = null

        fun getInstance(context: Context): SyncManager =
            instance ?: synchronized(this) {
                instance ?: SyncManager(context.applicationContext).also { instance = it }
            }
    }
}

package com.ahmadelmacho.nida

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ahmadelmacho.nida.core.EmailStartResult
import com.ahmadelmacho.nida.core.LocationService
import com.ahmadelmacho.nida.core.OccasionsEngine
import com.ahmadelmacho.nida.core.PrayerEngine
import com.ahmadelmacho.nida.core.RemoteSyncEvent
import com.ahmadelmacho.nida.core.SettingsStore
import com.ahmadelmacho.nida.core.SyncManager
import com.ahmadelmacho.nida.core.SyncStateUi
import com.ahmadelmacho.nida.core.TrackerStore
import com.ahmadelmacho.nida.core.UpdateChecker
import com.ahmadelmacho.nida.core.VoiceRepository
import com.ahmadelmacho.nida.core.muteKey
import com.ahmadelmacho.nida.core.trackerKey
import com.ahmadelmacho.nida.model.ActiveSnooze
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.LocationConfig
import com.ahmadelmacho.nida.model.NidaController
import com.ahmadelmacho.nida.model.NidaUiState
import com.ahmadelmacho.nida.model.PrayerAlertAction
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.service.AdhanAlarmScheduler
import com.ahmadelmacho.nida.service.AdhanAudioService
import com.ahmadelmacho.nida.service.NidaNotifications
import com.ahmadelmacho.nida.service.OngoingPrayerNotification
import com.ahmadelmacho.nida.widget.NidaWidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.ceil

private val persistQueue: ExecutorService = Executors.newSingleThreadExecutor()

class NidaViewModel(application: Application) : AndroidViewModel(application), NidaController {
    private val app = application
    private val settingsStore = SettingsStore(application)
    private val trackerStore = TrackerStore(application)
    private val voices = VoiceRepository(application)
    private val syncManager = SyncManager.getInstance(application)
    private val state = MutableStateFlow(NidaUiState())
    private var mutes: Set<String> = emptySet()
    private var searchJob: Job? = null
    private var lastDateIso: String? = null
    private var lastTrackerFromIso: String? = null
    private var lastTrackerToIso: String? = null
    private val trackerMutex = Mutex()

    override val uiState: StateFlow<NidaUiState> = state.asStateFlow()

    init {
        val settings = settingsStore.loadSettings()
        val today = PrayerEngine.today(settings)
        mutes = settingsStore.loadMutes()
        state.value = NidaUiState(
            settings = settings,
            monthYear = today.year,
            monthNumber = today.monthValue,
            voices = voices.listVoices(settings),
            activeSnoozes = liveSnoozes(settingsStore.loadSnoozes()),
            canScheduleExactAlarms = AdhanAlarmScheduler.canScheduleExactAlarms(app),
            notificationsGranted = NidaNotifications.canPost(app),
            syncState = syncManager.syncState.value
        )
        refreshCalculated()
        checkForUpdates(manual = false)
        viewModelScope.launch { tick() }
        viewModelScope.launch {
            AdhanAudioService.state.collect { audio -> state.update { it.copy(audioState = audio) } }
        }
        viewModelScope.launch {
            AdhanAlarmScheduler.revision.collect {
                val snoozes = withContext(Dispatchers.IO) { settingsStore.loadSnoozes() }
                state.update { it.copy(activeSnoozes = liveSnoozes(snoozes)) }
            }
        }
        viewModelScope.launch {
            syncManager.syncState.collect { sync -> state.update { it.copy(syncState = sync) } }
        }
        viewModelScope.launch {
            syncManager.remoteEvents.collect { event ->
                when (event) {
                    is RemoteSyncEvent.SettingsChanged -> {
                        val previous = state.value.settings
                        state.update {
                            it.copy(
                                settings = event.settings,
                                voices = voices.listVoices(event.settings)
                            )
                        }
                        refreshCalculated()
                        if (event.settings.location != previous.location) {
                            refreshHijriOnline()
                        }
                    }
                    RemoteSyncEvent.TrackerChanged -> {
                        val todayIso = PrayerEngine.today(state.value.settings).toString()
                        val fromIso = lastTrackerFromIso ?: todayIso
                        val toIso = lastTrackerToIso ?: todayIso
                        loadTrackerRange(fromIso, toIso)
                    }
                }
            }
        }
        refreshHijriOnline()
    }

    private fun liveSnoozes(snoozes: List<ActiveSnooze>): List<ActiveSnooze> {
        val now = System.currentTimeMillis()
        return snoozes.filter { it.dueAtMs > now }.sortedBy { it.dueAtMs }
    }

    private suspend fun tick() {
        var lastMinute = System.currentTimeMillis() / 60_000L
        while (viewModelScope.isActive) {
            delay(1000L - System.currentTimeMillis() % 1000L)
            val nowMs = System.currentTimeMillis()
            val current = state.value
            val schedule = current.schedule
            val next = schedule?.nextPrayer
            val minute = nowMs / 60_000L
            if (schedule == null || minute != lastMinute || (next != null && next.timestampMs <= nowMs)) {
                lastMinute = minute
                refreshSchedule()
                state.update { it.copy(activeSnoozes = liveSnoozes(it.activeSnoozes)) }
                continue
            }
            val zone = PrayerEngine.zoneOf(current.settings.location)
            val nowMinutes = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalTime().toSecondOfDay() / 60.0
            val seconds = next?.let { ceil((it.timestampMs - nowMs) / 1000.0).toLong() } ?: 0L
            state.update { latest ->
                if (latest.schedule === schedule) {
                    latest.copy(schedule = schedule.copy(secondsToNext = seconds, nowMinutes = nowMinutes))
                } else {
                    latest
                }
            }
        }
    }

    private fun refreshSchedule() {
        val settings = state.value.settings
        val schedule = PrayerEngine.buildDaySchedule(settings, Instant.now(), mutes)
        state.update { it.copy(schedule = schedule) }
        val dateIso = schedule?.dateIso
        if (dateIso != null && dateIso != lastDateIso) {
            val firstRun = lastDateIso == null
            lastDateIso = dateIso
            if (!firstRun) {
                refreshMonthAndOccasions()
                refreshHijriOnline()
                reschedule()
            }
        }
    }

    private fun refreshMonthAndOccasions() {
        val current = state.value
        val today = PrayerEngine.today(current.settings)
        state.update {
            it.copy(
                monthSchedule = PrayerEngine.buildMonthSchedule(it.monthYear, it.monthNumber, current.settings, today),
                occasions = OccasionsEngine.upcomingOccasions(today, PrayerEngine::hijri)
            )
        }
    }

    private fun refreshCalculated() {
        refreshSchedule()
        refreshMonthAndOccasions()
    }

    private fun refreshHijriOnline() {
        val today = PrayerEngine.today(state.value.settings)
        if (!PrayerEngine.hijriNeedsRefresh(today)) {
            return
        }
        viewModelScope.launch {
            val changed = withContext(Dispatchers.IO) { PrayerEngine.refreshHijriOnline(today) }
            if (changed) {
                refreshCalculated()
                reschedule()
            }
        }
    }

    private fun reschedule() {
        persistQueue.execute {
            runCatching { AdhanAlarmScheduler.scheduleNext(app) }
            runCatching { OngoingPrayerNotification.sync(app, allowForegroundStart = true) }
            runCatching { NidaWidgetUpdater.updateAll(app) }
        }
    }

    private fun status(message: String?) {
        state.update { it.copy(statusMessage = message) }
    }

    private fun reason(error: Throwable, fallback: String): String =
        error.message?.takeIf { it.isNotBlank() } ?: fallback

    private fun applySettings(updated: AppSettings) {
        val previous = state.value.settings
        if (updated == previous) {
            return
        }
        state.update { it.copy(settings = updated) }
        persistQueue.execute {
            runCatching { settingsStore.saveSettings(updated) }
                .onFailure { status("Could not save your settings.") }
            runCatching { syncManager.recordLocalSettingsChange(previous, updated) }
            runCatching { AdhanAlarmScheduler.scheduleNext(app) }
            runCatching { OngoingPrayerNotification.sync(app, allowForegroundStart = true) }
            runCatching { NidaWidgetUpdater.updateAll(app) }
        }
        val timesChanged = updated.location != previous.location ||
            updated.method != previous.method ||
            updated.madhab != previous.madhab ||
            updated.highLatitudeRule != previous.highLatitudeRule ||
            updated.timeFormat != previous.timeFormat ||
            updated.rules != previous.rules
        if (timesChanged) {
            refreshCalculated()
        }
        if (updated.customVoices != previous.customVoices) {
            state.update { it.copy(voices = voices.listVoices(updated)) }
        }
        if (updated.location != previous.location) {
            refreshHijriOnline()
        }
    }

    override fun updateSettings(transform: (AppSettings) -> AppSettings) {
        applySettings(SettingsStore.sanitize(transform(state.value.settings)))
    }

    override fun completeOnboarding() {
        updateSettings { it.copy(onboarded = true) }
    }

    override fun toggleMutePrayer(prayerId: PrayerId) {
        val target = PrayerEngine.muteTarget(state.value.settings, prayerId)
        if (target == null) {
            refreshSchedule()
            return
        }
        val key = muteKey(target.toString(), prayerId)
        mutes = if (key in mutes) mutes - key else mutes + key
        val snapshot = mutes
        refreshSchedule()
        persistQueue.execute {
            runCatching { settingsStore.updateMutes { snapshot } }
                .onFailure { status("Could not save the mute.") }
            runCatching { AdhanAlarmScheduler.scheduleNext(app) }
        }
    }

    override fun testAdhan(prayerId: PrayerId?) {
        val settings = state.value.settings
        val prayer = (prayerId ?: state.value.schedule?.nextPrayer?.id ?: PrayerId.DHUHR)
            .let { if (it == PrayerId.SUNRISE) PrayerId.DHUHR else it }
        val configured = settings.rules[prayer]?.action
        val action = when (configured) {
            PrayerAlertAction.FULL_ADHAN, PrayerAlertAction.FAJR_ADHAN, PrayerAlertAction.SHORT_TAKBEER -> configured
            else -> if (prayer == PrayerId.FAJR) PrayerAlertAction.FAJR_ADHAN else PrayerAlertAction.FULL_ADHAN
        }
        val request = AdhanAudioService.adhanRequest(app, settings, prayer, action)
        if (request == null || !AdhanAudioService.play(app, request)) {
            status("Could not play the adhan.")
        }
    }

    override fun previewVoice(voiceId: String) {
        val settings = state.value.settings
        val voice = voices.resolve(voiceId, settings)
        if (voice == null) {
            status("Download this voice first.")
            return
        }
        if (!AdhanAudioService.play(app, AdhanAudioService.previewRequest(voice, settings))) {
            status("Could not play this voice.")
        }
    }

    override fun stopAudio() {
        AdhanAudioService.stop(app)
    }

    override fun snoozeActive(minutes: Int) {
        val prayer = state.value.audioState.prayerId ?: state.value.schedule?.nextPrayer?.id ?: return
        AdhanAudioService.stop(app)
        persistQueue.execute {
            runCatching { AdhanAlarmScheduler.snooze(app, prayer, minutes) }
                .onFailure { status("Could not snooze.") }
        }
    }

    override fun cancelSnooze(id: String) {
        state.update { current -> current.copy(activeSnoozes = current.activeSnoozes.filterNot { it.id == id }) }
        persistQueue.execute { runCatching { AdhanAlarmScheduler.cancelSnooze(app, id) } }
    }

    override fun downloadVoice(voiceId: String) {
        if (voiceId in state.value.downloadProgress) {
            return
        }
        state.update { it.copy(downloadProgress = it.downloadProgress + (voiceId to 0)) }
        viewModelScope.launch {
            try {
                voices.downloadVoice(voiceId) { progress ->
                    state.update { it.copy(downloadProgress = it.downloadProgress + (voiceId to progress)) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                status(reason(error, "The download failed."))
            } finally {
                state.update {
                    it.copy(
                        downloadProgress = it.downloadProgress - voiceId,
                        voices = voices.listVoices(it.settings)
                    )
                }
            }
        }
    }

    override fun deleteVoice(voiceId: String) {
        if (state.value.audioState.voiceId == voiceId) {
            AdhanAudioService.stop(app)
        }
        viewModelScope.launch {
            val current = state.value.settings
            val result = withContext(Dispatchers.IO) { runCatching { voices.deleteVoice(voiceId, current) } }
            result
                .onSuccess { cleaned ->
                    updateSettings { latest ->
                        latest.copy(
                            customVoices = latest.customVoices.filterNot { it.id == voiceId },
                            regularVoiceId = if (latest.regularVoiceId == voiceId) cleaned.regularVoiceId else latest.regularVoiceId,
                            fajrVoiceId = if (latest.fajrVoiceId == voiceId) cleaned.fajrVoiceId else latest.fajrVoiceId,
                            duaVoiceId = if (latest.duaVoiceId == voiceId) cleaned.duaVoiceId else latest.duaVoiceId
                        )
                    }
                }
                .onFailure { status(reason(it, "Could not delete this voice.")) }
            state.update { it.copy(voices = voices.listVoices(it.settings)) }
        }
    }

    override fun importCustomVoice(uri: Uri, name: String, kind: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { voices.importCustomVoice(uri, name, kind) } }
                .onSuccess { voice ->
                    updateSettings { it.copy(customVoices = it.customVoices + voice) }
                    status("Added ${voice.name}.")
                }
                .onFailure { status(reason(it, "Could not import this file.")) }
        }
    }

    override fun loadMonth(year: Int, month: Int) {
        val settings = state.value.settings
        val schedule = PrayerEngine.buildMonthSchedule(year, month, settings, PrayerEngine.today(settings)) ?: return
        state.update { it.copy(monthYear = year, monthNumber = month, monthSchedule = schedule) }
    }

    override fun loadTrackerRange(fromIso: String, toIso: String) {
        lastTrackerFromIso = fromIso
        lastTrackerToIso = toIso
        state.update { it.copy(trackerLoading = true, trackerError = null) }
        viewModelScope.launch {
            trackerMutex.withLock {
                withContext(Dispatchers.IO) { runCatching { trackerStore.getRange(fromIso, toIso) } }
                    .onSuccess { entries ->
                        val loaded = entries.associate { trackerKey(it.dateIso, it.prayerId) to it.status }
                        state.update { current ->
                            val kept = current.trackerMarks.filterKeys { it.substringBefore(':') !in fromIso..toIso }
                            current.copy(trackerMarks = kept + loaded, trackerLoading = false)
                        }
                    }
                    .onFailure { error ->
                        state.update {
                            it.copy(trackerLoading = false, trackerError = reason(error, "Could not read the prayer tracker."))
                        }
                    }
            }
        }
    }

    override fun cyclePrayerMark(dateIso: String, prayerId: PrayerId) {
        val today = PrayerEngine.today(state.value.settings)
        val expired = TrackerStore.isExpired(dateIso, prayerId, state.value.schedule)
        viewModelScope.launch {
            trackerMutex.withLock {
                withContext(Dispatchers.IO) { runCatching { trackerStore.cycleMark(dateIso, prayerId, today, expired) } }
                    .onSuccess { saved ->
                        val key = trackerKey(dateIso, prayerId)
                        state.update { current ->
                            val marks: Map<String, PrayerMark> =
                                if (saved == null) current.trackerMarks - key else current.trackerMarks + (key to saved.status)
                            current.copy(trackerMarks = marks, trackerError = null)
                        }
                        syncManager.recordLocalTrackerChange(dateIso, prayerId, saved?.status)
                        NidaWidgetUpdater.updateAll(app)
                    }
                    .onFailure { error ->
                        state.update { it.copy(trackerError = reason(error, "Could not save the mark.")) }
                    }
            }
        }
    }

    override fun searchCities(query: String) {
        searchJob?.cancel()
        if (query.trim().length < 2) {
            state.update { it.copy(cityResults = emptyList(), searchingCities = false) }
            return
        }
        state.update { it.copy(searchingCities = true) }
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            try {
                val results = LocationService.searchCities(query)
                state.update { it.copy(cityResults = results, searchingCities = false) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                state.update {
                    it.copy(
                        cityResults = emptyList(),
                        searchingCities = false,
                        statusMessage = "City search failed. Check your connection."
                    )
                }
            }
        }
    }

    override fun clearCityResults() {
        searchJob?.cancel()
        state.update { it.copy(cityResults = emptyList(), searchingCities = false) }
    }

    private fun detect(failure: String, find: suspend () -> LocationConfig) {
        if (state.value.detectingLocation) {
            return
        }
        state.update { it.copy(detectingLocation = true) }
        viewModelScope.launch {
            try {
                val location = find()
                updateSettings { it.copy(location = location) }
                val place = listOf(location.city, location.country).filter { it.isNotBlank() }.joinToString(", ")
                status(if (place.isBlank()) "Location updated." else "Location set to $place.")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                status(failure)
            } finally {
                state.update { it.copy(detectingLocation = false) }
            }
        }
    }

    override fun detectLocationByIp() {
        detect("Could not find your location. Search for your city.") { LocationService.detectLocationByIp() }
    }

    override fun detectLocationByDevice() {
        detect("Could not read the device location. Search for your city.") {
            LocationService.detectLocationByDevice(app)
        }
    }

    override fun sendTestNotification() {
        if (!NidaNotifications.sendTestNotification(app)) {
            status("Notifications are turned off for Nida.")
        }
        refreshPermissions()
    }

    override fun refreshPermissions() {
        val exact = AdhanAlarmScheduler.canScheduleExactAlarms(app)
        val notifications = NidaNotifications.canPost(app)
        val previous = state.value
        state.update { it.copy(canScheduleExactAlarms = exact, notificationsGranted = notifications) }
        if (exact != previous.canScheduleExactAlarms || notifications != previous.notificationsGranted) {
            reschedule()
        }
        val todayIso = PrayerEngine.today(previous.settings).toString()
        loadTrackerRange(todayIso, todayIso)
        syncManager.ensureConnected()
    }

    override fun onAppBackgrounded() {
        syncManager.disconnectForBackground()
    }

    override fun clearStatusMessage() {
        status(null)
    }

    override fun startEmailSignIn(email: String, onResult: (Result<EmailStartResult>) -> Unit) {
        viewModelScope.launch {
            onResult(syncManager.startEmailSignIn(email))
        }
    }

    override fun verifyEmailSignIn(email: String, code: String, onResult: (Result<SyncStateUi>) -> Unit) {
        viewModelScope.launch {
            val result = syncManager.verifyEmailSignIn(email, code)
            result.onSuccess { status("Signed in and syncing across devices.") }
            onResult(result)
        }
    }

    override fun prepareGoogleSignInUri(): Uri = syncManager.prepareGoogleSignInUri()

    override fun cancelGoogleSignIn() {
        syncManager.cancelGoogleSignIn()
    }

    override fun syncNow() {
        viewModelScope.launch {
            syncManager.syncNow()
                .onSuccess { status("Synced.") }
                .onFailure { status(reason(it, "Could not sync right now.")) }
        }
    }

    override fun signOut() {
        viewModelScope.launch {
            syncManager.signOut()
            status("Signed out. Your email is remembered here.")
        }
    }

    override fun forgetRememberedAccount() {
        syncManager.forgetRememberedAccount()
    }

    override fun deleteSyncAccount() {
        viewModelScope.launch {
            syncManager.deleteAccount()
                .onSuccess { status("Cloud account and synced data deleted.") }
                .onFailure { status(reason(it, "Could not delete cloud account.")) }
        }
    }

    override fun checkForUpdates(manual: Boolean) {
        val current = state.value.updateState
        if (current.checking || current.downloading) {
            return
        }
        state.update {
            it.copy(updateState = it.updateState.copy(checking = true, error = null))
        }
        viewModelScope.launch {
            val result = UpdateChecker.checkForUpdate(BuildConfig.VERSION_NAME)
            result
                .onSuccess { info ->
                    state.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                checking = false,
                                info = info,
                                error = null
                            )
                        )
                    }
                    if (manual) {
                        val message = if (info.available) {
                            "Nida v${info.latestVersion ?: "new"} is available."
                        } else {
                            "Nida v${info.currentVersion} is up to date."
                        }
                        status(message)
                    }
                }
                .onFailure { err ->
                    val message = if (manual) {
                        reason(err, "Could not check for updates. Check your connection.")
                    } else {
                        null
                    }
                    state.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                checking = false,
                                error = message
                            )
                        )
                    }
                }
        }
    }

    override fun downloadAndInstallUpdate() {
        val update = state.value.updateState
        if (update.downloading) {
            return
        }
        val info = update.info
        if (info == null || !info.available) {
            checkForUpdates(manual = true)
            return
        }
        val apkUrl = info.apkDownloadUrl
        if (apkUrl.isNullOrBlank()) {
            runCatching {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(info.releaseUrl))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(intent)
            }
            return
        }
        if (!UpdateChecker.canRequestPackageInstalls(app)) {
            status("Allow installing updates for Nida, then tap Download & install again.")
            runCatching { app.startActivity(UpdateChecker.unknownSourcesSettingsIntent(app)) }
            return
        }
        state.update {
            it.copy(
                updateState = it.updateState.copy(
                    downloading = true,
                    downloadPercent = 0,
                    downloadedBytes = 0L,
                    totalBytes = info.apkSizeBytes,
                    error = null
                )
            )
        }
        viewModelScope.launch {
            val result = UpdateChecker.downloadApk(
                context = app,
                downloadUrl = apkUrl,
                version = info.latestVersion ?: "latest",
                currentVersion = BuildConfig.VERSION_NAME,
                apkAssetName = info.apkAssetName,
                checksumsUrl = info.checksumsUrl
            ) { downloaded, total, pct ->
                state.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            downloading = true,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            downloadPercent = pct
                        )
                    )
                }
            }
            result
                .onSuccess { file ->
                    state.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                downloading = false,
                                downloadPercent = 100,
                                error = null
                            )
                        )
                    }
                    runCatching {
                        app.startActivity(UpdateChecker.installApkIntent(app, file))
                    }.onFailure {
                        status("Could not open the Android installer.")
                    }
                }
                .onFailure { err ->
                    val message = reason(err, "Update download failed. Try again.")
                    state.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                downloading = false,
                                error = message
                            )
                        )
                    }
                    status(message)
                }
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 250L
    }
}

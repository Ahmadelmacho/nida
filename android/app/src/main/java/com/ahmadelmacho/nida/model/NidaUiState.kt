package com.ahmadelmacho.nida.model

import android.net.Uri
import kotlinx.coroutines.flow.StateFlow

data class NidaUiState(
    val settings: AppSettings = AppSettings(),
    val schedule: DaySchedule? = null,
    val monthSchedule: MonthSchedule? = null,
    val monthYear: Int = 2026,
    val monthNumber: Int = 12,
    val occasions: List<IslamicOccasion> = emptyList(),
    val voices: List<VoiceCatalogItem> = emptyList(),
    val downloadProgress: Map<String, Int> = emptyMap(),
    val audioState: AudioPlaybackState = AudioPlaybackState(),
    val activeSnoozes: List<ActiveSnooze> = emptyList(),
    val trackerMarks: Map<String, PrayerMark> = emptyMap(),
    val trackerLoading: Boolean = false,
    val trackerError: String? = null,
    val cityResults: List<CitySearchResult> = emptyList(),
    val searchingCities: Boolean = false,
    val detectingLocation: Boolean = false,
    val statusMessage: String? = null,
    val canScheduleExactAlarms: Boolean = true,
    val notificationsGranted: Boolean = true
)

interface NidaController {
    val uiState: StateFlow<NidaUiState>
    fun updateSettings(transform: (AppSettings) -> AppSettings)
    fun completeOnboarding()
    fun toggleMutePrayer(prayerId: PrayerId)
    fun testAdhan(prayerId: PrayerId? = null)
    fun previewVoice(voiceId: String)
    fun stopAudio()
    fun snoozeActive(minutes: Int = 5)
    fun cancelSnooze(id: String)
    fun downloadVoice(voiceId: String)
    fun deleteVoice(voiceId: String)
    fun importCustomVoice(uri: Uri, name: String, kind: String)
    fun loadMonth(year: Int, month: Int)
    fun loadTrackerRange(fromIso: String, toIso: String)
    fun cyclePrayerMark(dateIso: String, prayerId: PrayerId)
    fun searchCities(query: String)
    fun clearCityResults()
    fun detectLocationByIp()
    fun detectLocationByDevice()
    fun sendTestNotification()
    fun refreshPermissions()
    fun clearStatusMessage()
}

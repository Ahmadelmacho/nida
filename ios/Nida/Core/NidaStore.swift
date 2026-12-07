import Combine
import Foundation
import UserNotifications
import WidgetKit

@MainActor
final class NidaStore: ObservableObject {
    @Published private(set) var settings: AppSettings
    @Published private(set) var schedule: DaySchedule = .empty
    @Published private(set) var monthRows: [MonthDayRow] = []
    @Published private(set) var displayedYear: Int
    @Published private(set) var displayedMonth: Int
    @Published private(set) var occasions: [IslamicOccasion] = []
    @Published private(set) var voices: [VoiceCatalogItem] = []
    @Published private(set) var downloadedVoiceIds: Set<String> = []
    @Published private(set) var downloadingVoiceId: String?
    @Published private(set) var trackerMarks: [String: [PrayerId: PrayerMark]] = [:]
    @Published private(set) var trackerStats: TrackerStats = .empty
    @Published private(set) var playback = AudioPlaybackState()
    @Published private(set) var notificationStatus: UNAuthorizationStatus = .notDetermined
    @Published private(set) var headingDegrees: Double?
    @Published var statusMessage: String?
    @Published private(set) var isLocating = false

    private let sharedStore: SharedStore
    private let voiceRepository: VoiceRepository
    private let scheduler: NotificationScheduler
    private let audio: AdhanAudioPlayer
    private let location: LocationService
    private var rescheduleTask: Task<Void, Never>?

    init(
        sharedStore: SharedStore = .shared,
        voiceRepository: VoiceRepository = VoiceRepository(),
        scheduler: NotificationScheduler = NotificationScheduler(),
        audio: AdhanAudioPlayer? = nil,
        location: LocationService? = nil
    ) {
        self.sharedStore = sharedStore
        self.voiceRepository = voiceRepository
        self.scheduler = scheduler
        self.audio = audio ?? AdhanAudioPlayer()
        self.location = location ?? LocationService()
        let loaded = sharedStore.loadSettings()
        settings = loaded
        let zone = PrayerEngine.timeZone(of: loaded.location)
        let parts = PrayerEngine.gregorian(in: zone).dateComponents([.year, .month], from: Date())
        displayedYear = parts.year ?? 2026
        displayedMonth = parts.month ?? 1
        self.audio.$state.assign(to: &$playback)
        self.location.$headingDegrees.assign(to: &$headingDegrees)
        refreshVoices()
        recompute(now: Date())
        reschedule()
        refreshNotificationStatus()
    }

    var timeZone: TimeZone { PrayerEngine.timeZone(of: settings.location) }

    var todayIso: String { schedule.dateIso }

    var todayMarks: [PrayerId: PrayerMark] { trackerMarks[schedule.dateIso] ?? [:] }

    func mark(dateIso: String, prayer: PrayerId) -> PrayerMark? {
        trackerMarks[dateIso]?[prayer]
    }

    func refreshNow() {
        let now = Date()
        let previousDay = schedule.dateIso
        schedule = PrayerEngine.schedule(for: now, settings: settings, now: now)
        if schedule.dateIso != previousDay {
            recompute(now: now)
            reschedule()
            WidgetCenter.shared.reloadAllTimelines()
        }
    }

    func handleAppBecameActive() {
        recompute(now: Date())
        reschedule()
        refreshNotificationStatus()
    }

    func completeOnboarding() {
        updateSettings { $0.onboarded = true }
    }

    func updateSettings(_ transform: (inout AppSettings) -> Void) {
        var next = settings
        transform(&next)
        guard next != settings else { return }
        settings = next
        sharedStore.saveSettings(next)
        recompute(now: Date())
        reschedule()
        WidgetCenter.shared.reloadAllTimelines()
    }

    func selectCity(_ city: CitySearchResult) {
        updateSettings {
            $0.location = LocationConfig(
                city: city.name,
                country: city.country,
                latitude: city.latitude,
                longitude: city.longitude,
                timezone: city.timezone
            )
        }
        resetDisplayedMonth()
    }

    func searchCities(query: String) async -> [CitySearchResult] {
        (try? await location.searchCities(query: query)) ?? []
    }

    func detectLocation() {
        guard !isLocating else { return }
        isLocating = true
        Task {
            do {
                let found = try await location.detectLocation()
                updateSettings { $0.location = found }
                resetDisplayedMonth()
                statusMessage = "Location set to \(found.city)."
            } catch {
                statusMessage = error.localizedDescription
            }
            isLocating = false
        }
    }

    func toggleTheme() {
        updateSettings { $0.theme = $0.theme == .dark ? .light : .dark }
    }

    func toggleMuteNextPrayer() {
        guard let next = schedule.nextPrayer else { return }
        toggleMute(dateIso: next.dateIso, prayer: next.id)
    }

    func toggleMute(prayer: PrayerId) {
        if let next = schedule.nextPrayer, next.id == prayer {
            toggleMute(dateIso: next.dateIso, prayer: prayer)
        } else if let entry = schedule.prayers.first(where: { $0.id == prayer }), !entry.isPast {
            toggleMute(dateIso: entry.dateIso, prayer: prayer)
        } else {
            statusMessage = "\(prayer.displayName) has already passed today."
        }
    }

    func cyclePrayerMark(dateIso: String, prayer: PrayerId) {
        sharedStore.cycleMark(dateIso: dateIso, prayer: prayer)
        trackerChanged()
    }

    func setPrayerMark(dateIso: String, prayer: PrayerId, mark: PrayerMark?) {
        sharedStore.setMark(dateIso: dateIso, prayer: prayer, mark: mark)
        trackerChanged()
    }

    func stepMonth(by delta: Int) {
        let index = displayedYear * 12 + displayedMonth - 1 + delta
        displayedYear = index / 12
        displayedMonth = index % 12 + 1
        refreshMonth(now: Date())
    }

    func previewVoice(_ voice: VoiceCatalogItem) {
        if playback.isPlaying && playback.voiceId == voice.id {
            audio.stop()
            return
        }
        guard let url = voiceRepository.localURL(for: voice.id) else {
            statusMessage = "Download \(voice.name) first."
            return
        }
        let started = audio.play(
            url: url,
            voiceId: voice.id,
            voiceName: voice.name,
            volume: settings.volume,
            fadeInSeconds: 0
        )
        if !started {
            statusMessage = "\(voice.name) could not be played."
        }
    }

    func downloadVoice(_ voice: VoiceCatalogItem) {
        guard downloadingVoiceId == nil, !voice.isAvailable else { return }
        downloadingVoiceId = voice.id
        Task {
            do {
                try await voiceRepository.download(voice.id)
            } catch {
                statusMessage = error.localizedDescription
            }
            downloadingVoiceId = nil
            refreshVoices()
        }
    }

    func deleteVoice(_ voice: VoiceCatalogItem) {
        if playback.voiceId == voice.id {
            audio.stop()
        }
        do {
            try voiceRepository.delete(voice.id)
        } catch {
            statusMessage = error.localizedDescription
        }
        refreshVoices()
        updateSettings {
            if $0.regularVoiceId == voice.id { $0.regularVoiceId = VoiceRepository.defaultRegularVoice }
            if $0.fajrVoiceId == voice.id { $0.fajrVoiceId = VoiceRepository.defaultFajrVoice }
            if $0.duaVoiceId == voice.id { $0.duaVoiceId = VoiceRepository.defaultDuaVoice }
        }
    }

    func stopAudio() {
        audio.stop()
    }

    func testAdhan() {
        playAdhan(for: schedule.nextPrayer?.id ?? .dhuhr)
    }

    func testNotification() {
        Task {
            guard await ensureNotificationsAllowed() else { return }
            await scheduler.sendTestNotification(settings: settings, voiceRepository: voiceRepository)
            statusMessage = "A test notification arrives in 5 seconds."
        }
    }

    func requestNotifications() {
        Task {
            if await ensureNotificationsAllowed() {
                reschedule()
            }
        }
    }

    func snooze(prayer: PrayerId, minutes: Int) {
        audio.stop()
        Task {
            await scheduler.scheduleSnooze(
                prayer: prayer,
                minutes: minutes,
                settings: settings,
                voiceRepository: voiceRepository
            )
        }
    }

    func startCompass() {
        location.startHeadingUpdates()
    }

    func stopCompass() {
        location.stopHeadingUpdates()
    }

    func handleNotificationTap(prayerRaw: String?, kindRaw: String? = nil) {
        handleAppBecameActive()
        if let kindRaw,
           kindRaw != PlannedKind.adhan.rawValue,
           kindRaw != PlannedKind.snooze.rawValue {
            return
        }
        guard let prayerRaw, let prayer = PrayerId(rawValue: prayerRaw), !settings.notificationsOnly else { return }
        switch settings.rules[prayer]?.action {
        case .fullAdhan, .fajrAdhan, .shortTakbeer:
            playAdhan(for: prayer)
        default:
            break
        }
    }

    private func playAdhan(for prayer: PrayerId) {
        let rule = settings.rules[prayer] ?? PrayerNotificationRule()
        let wantsFajr = rule.action == .fajrAdhan
        let resolved = voiceRepository.resolvedVoice(
            wantsFajr ? settings.fajrVoiceId : settings.regularVoiceId,
            fallback: wantsFajr ? VoiceRepository.defaultFajrVoice : VoiceRepository.defaultRegularVoice
        )
        guard let resolved else {
            statusMessage = "No adhan voice is installed."
            return
        }
        let dua = rule.playDuaAfter
            ? voiceRepository.resolvedVoice(settings.duaVoiceId, fallback: VoiceRepository.defaultDuaVoice)
            : nil
        let started = audio.play(
            url: resolved.url,
            voiceId: resolved.id,
            voiceName: voiceRepository.voiceName(for: resolved.id) ?? resolved.id,
            prayer: prayer,
            volume: settings.volume,
            fadeInSeconds: settings.fadeInSeconds,
            duaURL: dua?.url,
            duaVoiceId: dua?.id ?? VoiceRepository.defaultDuaVoice,
            duaVoiceName: voiceRepository.voiceName(for: dua?.id ?? "") ?? "Dua After Adhan"
        )
        if !started {
            statusMessage = "The adhan could not be played."
        }
    }

    private func toggleMute(dateIso: String, prayer: PrayerId) {
        let key = AppSettings.muteKey(dateIso: dateIso, prayer: prayer)
        let today = schedule.dateIso
        updateSettings {
            if $0.mutedPrayerKeys.remove(key) == nil {
                $0.mutedPrayerKeys.insert(key)
            }
            $0.mutedPrayerKeys = $0.mutedPrayerKeys.filter { $0 >= today }
        }
    }

    private func trackerChanged() {
        refreshTracker(now: Date())
        WidgetCenter.shared.reloadAllTimelines()
    }

    private func recompute(now: Date) {
        schedule = PrayerEngine.schedule(for: now, settings: settings, now: now)
        occasions = OccasionsEngine.upcoming(from: now, settings: settings)
        refreshMonth(now: now)
        refreshTracker(now: now)
    }

    private func refreshMonth(now: Date) {
        monthRows = PrayerEngine.monthSchedule(
            year: displayedYear,
            month: displayedMonth,
            settings: settings,
            now: now
        )
    }

    private func resetDisplayedMonth() {
        let parts = PrayerEngine.gregorian(in: timeZone).dateComponents([.year, .month], from: Date())
        displayedYear = parts.year ?? displayedYear
        displayedMonth = parts.month ?? displayedMonth
        refreshMonth(now: Date())
    }

    private func refreshTracker(now: Date) {
        trackerMarks = sharedStore.loadTrackerMarks()
        trackerStats = sharedStore.stats(todayIso: schedule.dateIso, now: now, timeZone: timeZone)
    }

    private func refreshVoices() {
        voices = voiceRepository.catalog()
        downloadedVoiceIds = voiceRepository.downloadedVoiceIds()
    }

    private func refreshNotificationStatus() {
        Task {
            notificationStatus = await scheduler.authorizationStatus()
        }
    }

    private func ensureNotificationsAllowed() async -> Bool {
        let granted = await scheduler.requestAuthorization()
        notificationStatus = await scheduler.authorizationStatus()
        if !granted {
            statusMessage = "Notifications are off. Turn them on in Settings."
        }
        return granted
    }

    private func reschedule() {
        let previous = rescheduleTask
        rescheduleTask = Task {
            await previous?.value
            await scheduler.rescheduleAll(settings: settings, voiceRepository: voiceRepository, now: Date())
        }
    }
}

import Foundation

enum PrayerId: String, Codable, CaseIterable, Hashable, Identifiable, CodingKeyRepresentable {
    case fajr
    case sunrise
    case dhuhr
    case asr
    case maghrib
    case isha

    static let obligatory: [PrayerId] = [.fajr, .dhuhr, .asr, .maghrib, .isha]

    var id: String { rawValue }

    var isObligatory: Bool { self != .sunrise }

    var displayName: String {
        switch self {
        case .fajr: return "Fajr"
        case .sunrise: return "Sunrise"
        case .dhuhr: return "Dhuhr"
        case .asr: return "Asr"
        case .maghrib: return "Maghrib"
        case .isha: return "Isha"
        }
    }

    var arabicName: String {
        switch self {
        case .fajr: return "الفجر"
        case .sunrise: return "الشروق"
        case .dhuhr: return "الظهر"
        case .asr: return "العصر"
        case .maghrib: return "المغرب"
        case .isha: return "العشاء"
        }
    }
}

enum CalculationMethodId: String, Codable, CaseIterable, Hashable, Identifiable {
    case ummAlQura = "umm_al_qura"
    case muslimWorldLeague = "muslim_world_league"
    case northAmerica = "north_america"
    case egyptian
    case karachi
    case dubai
    case qatar
    case kuwait
    case singapore
    case turkey
    case tehran
    case moonsighting

    var id: String { rawValue }

    var label: String {
        switch self {
        case .ummAlQura: return "Umm al-Qura, Makkah"
        case .muslimWorldLeague: return "Muslim World League"
        case .northAmerica: return "ISNA, North America"
        case .egyptian: return "Egyptian General Authority"
        case .karachi: return "University of Islamic Sciences, Karachi"
        case .dubai: return "Dubai"
        case .qatar: return "Qatar"
        case .kuwait: return "Kuwait"
        case .singapore: return "Singapore"
        case .turkey: return "Turkey, Diyanet"
        case .tehran: return "Institute of Geophysics, Tehran"
        case .moonsighting: return "Moonsighting Committee"
        }
    }
}

enum MadhabId: String, Codable, CaseIterable, Hashable, Identifiable {
    case shafi
    case hanafi

    var id: String { rawValue }

    var label: String {
        switch self {
        case .shafi: return "Shafi'i"
        case .hanafi: return "Hanafi"
        }
    }
}

enum HighLatitudeRuleId: String, Codable, CaseIterable, Hashable, Identifiable {
    case middleOfTheNight = "middle_of_the_night"
    case seventhOfTheNight = "seventh_of_the_night"
    case twilightAngle = "twilight_angle"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .middleOfTheNight: return "Middle of the night"
        case .seventhOfTheNight: return "Seventh of the night"
        case .twilightAngle: return "Twilight angle"
        }
    }
}

enum PrayerAlertAction: String, Codable, CaseIterable, Hashable, Identifiable {
    case fullAdhan = "full_adhan"
    case fajrAdhan = "fajr_adhan"
    case shortTakbeer = "short_takbeer"
    case chime
    case toastOnly = "toast_only"
    case off

    var id: String { rawValue }

    var label: String {
        switch self {
        case .fullAdhan: return "Full adhan"
        case .fajrAdhan: return "Fajr adhan"
        case .shortTakbeer: return "Short takbeer"
        case .chime: return "Notification sound"
        case .toastOnly: return "Notification only"
        case .off: return "Off"
        }
    }
}

enum ThemeMode: String, Codable, CaseIterable, Hashable, Identifiable {
    case dark
    case light
    case system

    var id: String { rawValue }

    var label: String {
        switch self {
        case .dark: return "Dark"
        case .light: return "Light"
        case .system: return "System"
        }
    }
}

enum TimeFormat: String, Codable, CaseIterable, Hashable, Identifiable {
    case h12 = "12h"
    case h24 = "24h"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .h12: return "12-hour"
        case .h24: return "24-hour"
        }
    }
}

enum PrayerMark: String, Codable, CaseIterable, Hashable, Identifiable {
    case onTime = "on_time"
    case late
    case missed

    var id: String { rawValue }

    var label: String {
        switch self {
        case .onTime: return "On time"
        case .late: return "Late"
        case .missed: return "Missed"
        }
    }

    var nextCycle: PrayerMark? {
        switch self {
        case .onTime: return .late
        case .late: return .missed
        case .missed: return nil
        }
    }

    static func nextCycle(after current: PrayerMark?) -> PrayerMark? {
        guard let current else { return .onTime }
        return current.nextCycle
    }
}

struct LocationConfig: Codable, Hashable {
    var city = "Dubai"
    var country = "United Arab Emirates"
    var latitude = 25.2048
    var longitude = 55.2708
    var timezone = "Asia/Dubai"
}

struct PrayerNotificationRule: Codable, Hashable {
    var action: PrayerAlertAction = .fullAdhan
    var preReminderMinutes = 10
    var iqamahMinutes = 0
    var offsetMinutes = 0
    var playDuaAfter = false

    enum CodingKeys: String, CodingKey {
        case action, preReminderMinutes, iqamahMinutes, offsetMinutes, playDuaAfter
    }
}

extension PrayerNotificationRule {
    init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        action = try values.decodeIfPresent(PrayerAlertAction.self, forKey: .action) ?? action
        preReminderMinutes = try values.decodeIfPresent(Int.self, forKey: .preReminderMinutes) ?? preReminderMinutes
        iqamahMinutes = try values.decodeIfPresent(Int.self, forKey: .iqamahMinutes) ?? iqamahMinutes
        offsetMinutes = try values.decodeIfPresent(Int.self, forKey: .offsetMinutes) ?? offsetMinutes
        playDuaAfter = try values.decodeIfPresent(Bool.self, forKey: .playDuaAfter) ?? playDuaAfter
    }
}

struct CustomVoice: Codable, Hashable, Identifiable {
    var id: String
    var name: String
    var kind: String
    var filePath: String
}

struct AppSettings: Codable, Equatable {
    var onboarded = false
    var location = LocationConfig()
    var method: CalculationMethodId = .ummAlQura
    var madhab: MadhabId = .shafi
    var highLatitudeRule: HighLatitudeRuleId = .middleOfTheNight
    var theme: ThemeMode = .dark
    var timeFormat: TimeFormat = .h12
    var regularVoiceId = "abdul_basit"
    var fajrVoiceId = "kuwait_fajr"
    var duaVoiceId = "dua_after_adhan"
    var playDuaAfterDefault = true
    var volume = 75
    var fadeInSeconds = 3
    var showArabicNames = true
    var persistentNotification = true
    var notificationsOnly = false
    var hijriOffsetDays = 0
    var mutedPrayerKeys: Set<String> = []
    var rules: [PrayerId: PrayerNotificationRule] = AppSettings.defaultRules()
    var customVoices: [CustomVoice] = []

    enum CodingKeys: String, CodingKey {
        case onboarded, location, method, madhab, highLatitudeRule, theme, timeFormat
        case regularVoiceId, fajrVoiceId, duaVoiceId, playDuaAfterDefault, volume, fadeInSeconds
        case showArabicNames, persistentNotification, notificationsOnly, hijriOffsetDays
        case mutedPrayerKeys, rules, customVoices
    }

    static func defaultRules() -> [PrayerId: PrayerNotificationRule] {
        [
            .fajr: PrayerNotificationRule(action: .fajrAdhan, preReminderMinutes: 15, iqamahMinutes: 20),
            .sunrise: PrayerNotificationRule(action: .off, preReminderMinutes: 0),
            .dhuhr: PrayerNotificationRule(),
            .asr: PrayerNotificationRule(),
            .maghrib: PrayerNotificationRule(playDuaAfter: true),
            .isha: PrayerNotificationRule()
        ]
    }

    static func muteKey(dateIso: String, prayer: PrayerId) -> String {
        "\(dateIso):\(prayer.rawValue)"
    }
}

extension AppSettings {
    init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        onboarded = try values.decodeIfPresent(Bool.self, forKey: .onboarded) ?? onboarded
        location = try values.decodeIfPresent(LocationConfig.self, forKey: .location) ?? location
        method = try values.decodeIfPresent(CalculationMethodId.self, forKey: .method) ?? method
        madhab = try values.decodeIfPresent(MadhabId.self, forKey: .madhab) ?? madhab
        highLatitudeRule = try values.decodeIfPresent(HighLatitudeRuleId.self, forKey: .highLatitudeRule) ?? highLatitudeRule
        theme = try values.decodeIfPresent(ThemeMode.self, forKey: .theme) ?? theme
        timeFormat = try values.decodeIfPresent(TimeFormat.self, forKey: .timeFormat) ?? timeFormat
        regularVoiceId = try values.decodeIfPresent(String.self, forKey: .regularVoiceId) ?? regularVoiceId
        fajrVoiceId = try values.decodeIfPresent(String.self, forKey: .fajrVoiceId) ?? fajrVoiceId
        duaVoiceId = try values.decodeIfPresent(String.self, forKey: .duaVoiceId) ?? duaVoiceId
        playDuaAfterDefault = try values.decodeIfPresent(Bool.self, forKey: .playDuaAfterDefault) ?? playDuaAfterDefault
        volume = try values.decodeIfPresent(Int.self, forKey: .volume) ?? volume
        fadeInSeconds = try values.decodeIfPresent(Int.self, forKey: .fadeInSeconds) ?? fadeInSeconds
        showArabicNames = try values.decodeIfPresent(Bool.self, forKey: .showArabicNames) ?? showArabicNames
        persistentNotification = try values.decodeIfPresent(Bool.self, forKey: .persistentNotification) ?? persistentNotification
        notificationsOnly = try values.decodeIfPresent(Bool.self, forKey: .notificationsOnly) ?? notificationsOnly
        hijriOffsetDays = try values.decodeIfPresent(Int.self, forKey: .hijriOffsetDays) ?? hijriOffsetDays
        mutedPrayerKeys = try values.decodeIfPresent(Set<String>.self, forKey: .mutedPrayerKeys) ?? mutedPrayerKeys
        customVoices = try values.decodeIfPresent([CustomVoice].self, forKey: .customVoices) ?? customVoices
        let saved = try values.decodeIfPresent([PrayerId: PrayerNotificationRule].self, forKey: .rules) ?? [:]
        rules.merge(saved) { _, new in new }
    }
}

struct PrayerEntry: Codable, Hashable, Identifiable {
    let id: PrayerId
    let name: String
    let arabicName: String
    let dateIso: String
    let date: Date
    let timestampMs: Int64
    let minutesFromMidnight: Double
    let formattedTime: String
    let isPast: Bool
    let isNext: Bool
    let isMuted: Bool
}

struct SolarPoint: Codable, Hashable {
    let minutes: Int
    let altitudeDeg: Double
}

struct DaySchedule: Codable, Hashable {
    var dateIso = ""
    var gregorianLabel = ""
    var hijriLabel = ""
    var hijriArabic = ""
    var qiblaDegrees = 0.0
    var qiblaCompass = "N"
    var nowMinutes = 0.0
    var prayers: [PrayerEntry] = []
    var nextPrayer: PrayerEntry?
    var secondsToNext = 0
    var solarCurve: [SolarPoint] = []
    var previousPrayerDate: Date?
    var nextPrayerDate: Date?

    static let empty = DaySchedule()
}

struct MonthDayRow: Codable, Hashable, Identifiable {
    let dateIso: String
    let dayNumber: Int
    let weekdayShort: String
    let hijriShort: String
    let fajr: String
    let sunrise: String
    let dhuhr: String
    let asr: String
    let maghrib: String
    let isha: String
    let isToday: Bool
    let occasion: String?

    var id: String { dateIso }
}

struct IslamicOccasion: Codable, Hashable, Identifiable {
    let id: String
    let name: String
    let arabicName: String
    let hijriMonth: Int
    let hijriDay: Int
    let hijriLabel: String
    let gregorianIso: String
    let gregorianLabel: String
    let daysUntil: Int
    let isToday: Bool
    let note: String
}

struct VoiceCatalogItem: Codable, Hashable, Identifiable {
    let id: String
    let name: String
    let origin: String
    let kind: String
    let bundled: Bool
    let downloaded: Bool
    let custom: Bool
    let sizeKb: Int
    let assetName: String?
    let localPath: String?

    var isAvailable: Bool { bundled || downloaded }
}

struct AudioPlaybackState: Codable, Hashable {
    var isPlaying = false
    var voiceId: String?
    var voiceName: String?
    var prayerId: PrayerId?
    var prayerName: String?
    var elapsedSeconds = 0
    var durationSeconds = 0
}

struct CitySearchResult: Codable, Hashable, Identifiable {
    let id: Int
    let name: String
    let admin1: String?
    let country: String
    let latitude: Double
    let longitude: Double
    let timezone: String

    var subtitle: String {
        [admin1, country].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: ", ")
    }
}

struct TrackerDaySummary: Codable, Hashable, Identifiable {
    let dateIso: String
    let dayNumber: Int
    let weekdayShort: String
    let marks: [PrayerId: PrayerMark]
    let onTime: Int
    let late: Int
    let missed: Int
    let isToday: Bool

    var id: String { dateIso }

    var prayed: Int { onTime + late }

    var isComplete: Bool { prayed == PrayerId.obligatory.count }
}

struct TrackerStats: Codable, Hashable {
    var currentStreak = 0
    var bestStreak = 0
    var onTimeCount = 0
    var lateCount = 0
    var missedCount = 0
    var onTimePercent = 0
    var prayedToday = 0
    var week: [TrackerDaySummary] = []

    static let empty = TrackerStats()
}

struct WidgetSnapshot: Codable, Hashable {
    let generatedAt: Date
    let city: String
    let theme: ThemeMode
    let timeFormat: TimeFormat
    let showArabicNames: Bool
    let schedule: DaySchedule
    let marks: [PrayerId: PrayerMark]

    var nextPrayer: PrayerEntry? { schedule.nextPrayer }

    var previousPrayerDate: Date? { schedule.previousPrayerDate }

    var nextPrayerDate: Date? { schedule.nextPrayerDate }

    var prayedCount: Int {
        marks.values.filter { $0 != .missed }.count
    }
}

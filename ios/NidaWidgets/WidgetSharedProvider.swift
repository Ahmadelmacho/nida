import SwiftUI
import WidgetKit

struct NidaTimelineEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot
}

struct NidaTimelineProvider: TimelineProvider {
    func placeholder(in context: Context) -> NidaTimelineEntry {
        let now = Date()
        return NidaTimelineEntry(date: now, snapshot: SharedStore.shared.buildWidgetSnapshot(now: now))
    }

    func getSnapshot(in context: Context, completion: @escaping (NidaTimelineEntry) -> Void) {
        let now = Date()
        completion(NidaTimelineEntry(date: now, snapshot: SharedStore.shared.buildWidgetSnapshot(now: now)))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<NidaTimelineEntry>) -> Void) {
        let now = Date()
        let store = SharedStore.shared
        let settings = store.loadSettings()
        let zone = PrayerEngine.timeZone(of: settings.location)
        let calendar = PrayerEngine.gregorian(in: zone)

        let currentSnapshot = store.buildWidgetSnapshot(now: now)
        var triggerDates: [Date] = [now]

        for entry in currentSnapshot.schedule.prayers where entry.date > now {
            triggerDates.append(entry.date)
        }

        if let nextDate = currentSnapshot.nextPrayerDate, nextDate > now {
            triggerDates.append(nextDate)
        }

        let todayStart = calendar.startOfDay(for: now)
        if let tomorrowStart = calendar.date(byAdding: .day, value: 1, to: todayStart) {
            let rollover = tomorrowStart.addingTimeInterval(2)
            if rollover > now {
                triggerDates.append(rollover)
            }
        }

        var seenSeconds: Set<Int> = []
        var uniqueSorted: [Date] = []
        for candidate in triggerDates.sorted() {
            let sec = Int(candidate.timeIntervalSince1970)
            if seenSeconds.insert(sec).inserted {
                uniqueSorted.append(candidate)
            }
        }

        let entries = uniqueSorted.prefix(12).map { moment in
            NidaTimelineEntry(date: moment, snapshot: store.buildWidgetSnapshot(now: moment))
        }

        let refreshDate = uniqueSorted.last?.addingTimeInterval(60) ?? now.addingTimeInterval(3600)
        completion(Timeline(entries: entries, policy: .after(refreshDate)))
    }
}

enum WidgetPalette {
    static let bg = Color(widgetHex: 0x161513)
    static let surface = Color(widgetHex: 0x1E1C19)
    static let surfaceRaised = Color(widgetHex: 0x262420)
    static let ink = Color(widgetHex: 0xF3F0E8)
    static let ink2 = Color(widgetHex: 0xA8A296)
    static let ink3 = Color(widgetHex: 0x969085)
    static let accent = Color(widgetHex: 0xDE9F48)
    static let accentSoft = Color(widgetHex: 0x261F15)
    static let onTime = Color(widgetHex: 0x6FB387)
    static let missed = Color(widgetHex: 0xCF6E64)
    static let border = Color(widgetHex: 0x3A3630)
    static let fieldBorder = Color(widgetHex: 0x6D665A)

    static func markColor(for mark: PrayerMark?) -> Color {
        switch mark {
        case .onTime: return onTime
        case .late: return accent
        case .missed: return missed
        case nil: return fieldBorder
        }
    }
}

extension Color {
    init(widgetHex: UInt32, opacity: Double = 1.0) {
        let red = Double((widgetHex >> 16) & 0xFF) / 255.0
        let green = Double((widgetHex >> 8) & 0xFF) / 255.0
        let blue = Double(widgetHex & 0xFF) / 255.0
        self.init(.sRGB, red: red, green: green, blue: blue, opacity: opacity)
    }
}

enum WidgetHelpers {
    static func shortCode(for prayer: PrayerId) -> String {
        switch prayer {
        case .fajr: return "FJR"
        case .sunrise: return "SUN"
        case .dhuhr: return "DHR"
        case .asr: return "ASR"
        case .maghrib: return "MGH"
        case .isha: return "ISH"
        }
    }

    static func previousObligatoryLabel(in snapshot: WidgetSnapshot) -> String? {
        let obligatory = snapshot.schedule.prayers.filter { $0.id.isObligatory }
        if let past = obligatory.last(where: { $0.isPast }) {
            return "\(past.name) \(past.formattedTime)"
        }
        if let prevDate = snapshot.previousPrayerDate {
            let zone = PrayerEngine.timeZone(of: SharedStore.shared.loadSettings().location)
            let formatted = PrayerEngine.formatTime(prevDate, timeFormat: snapshot.timeFormat, timeZone: zone)
            return "\(PrayerId.isha.displayName) \(formatted)"
        }
        return obligatory.last.map { "\($0.name) \($0.formattedTime)" }
    }

    static func timerRange(previous: Date?, next: Date?, now: Date) -> ClosedRange<Date>? {
        guard let next, next > now else { return nil }
        let start = min(previous ?? now, now)
        guard start < next else { return nil }
        return start...next
    }

    static func progress(now: Date, previous: Date?, next: Date?) -> Double {
        guard let previous, let next, next > previous else { return 0 }
        let elapsed = now.timeIntervalSince(previous)
        let total = next.timeIntervalSince(previous)
        return min(max(elapsed / total, 0), 1)
    }

    static func shortCountdown(_ totalSeconds: Int) -> String {
        let clamped = max(totalSeconds, 0)
        let hours = clamped / 3600
        let minutes = (clamped % 3600) / 60
        if hours > 0 {
            return String(format: "%dh %02dm", hours, minutes)
        }
        return "\(max(minutes, 1))m"
    }
}

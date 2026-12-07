import Foundation

final class SharedStore {
    static let appGroupId = "group.com.ahmadelmacho.nida"
    static let shared = SharedStore()

    let directory: URL

    private struct TrackerEntry: Codable {
        let dateIso: String
        let prayerId: PrayerId
        let status: PrayerMark
    }

    private static let settingsKey = "settings"
    private static let streakScanDays = 400
    private static let weekDays = 7

    private let defaults: UserDefaults?
    private let lock = NSRecursiveLock()
    private let settingsFile: URL
    private let trackerFile: URL

    init(directory: URL? = nil) {
        let manager = FileManager.default
        if let directory {
            self.directory = directory
            defaults = nil
        } else if let container = manager.containerURL(forSecurityApplicationGroupIdentifier: Self.appGroupId) {
            self.directory = container.appendingPathComponent("Nida", isDirectory: true)
            defaults = UserDefaults(suiteName: Self.appGroupId)
        } else {
            let support = manager.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
                ?? manager.temporaryDirectory
            self.directory = support.appendingPathComponent("Nida", isDirectory: true)
            defaults = .standard
        }
        settingsFile = self.directory.appendingPathComponent("settings.json")
        trackerFile = self.directory.appendingPathComponent("tracker.json")
        try? manager.createDirectory(at: self.directory, withIntermediateDirectories: true)
    }

    private func coordinateWrite<T>(at url: URL, body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        var coordinatorError: NSError?
        var result: T?
        let coordinator = NSFileCoordinator(filePresenter: nil)
        coordinator.coordinate(writingItemAt: url, options: .forReplacing, error: &coordinatorError) { _ in
            result = body()
        }
        if let result {
            return result
        }
        return body()
    }

    private func coordinateRead<T>(at url: URL, body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        var coordinatorError: NSError?
        var result: T?
        let coordinator = NSFileCoordinator(filePresenter: nil)
        coordinator.coordinate(readingItemAt: url, options: [], error: &coordinatorError) { _ in
            result = body()
        }
        if let result {
            return result
        }
        return body()
    }

    func loadSettings() -> AppSettings {
        coordinateRead(at: settingsFile) {
            let decoder = JSONDecoder()
            if let data = try? Data(contentsOf: settingsFile), let settings = try? decoder.decode(AppSettings.self, from: data) {
                return settings
            }
            if let data = defaults?.data(forKey: Self.settingsKey), let settings = try? decoder.decode(AppSettings.self, from: data) {
                return settings
            }
            return AppSettings()
        }
    }

    func saveSettings(_ settings: AppSettings) {
        coordinateWrite(at: settingsFile) {
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
            guard let data = try? encoder.encode(settings) else { return }
            try? data.write(to: settingsFile, options: .atomic)
            defaults?.set(data, forKey: Self.settingsKey)
        }
    }

    private func readTrackerMarksUnlocked() -> [String: [PrayerId: PrayerMark]] {
        guard let data = try? Data(contentsOf: trackerFile),
              let entries = try? JSONDecoder().decode([TrackerEntry].self, from: data) else { return [:] }
        var marks: [String: [PrayerId: PrayerMark]] = [:]
        for entry in entries where entry.prayerId != .sunrise && Self.isDateIso(entry.dateIso) {
            marks[entry.dateIso, default: [:]][entry.prayerId] = entry.status
        }
        return marks
    }

    private func writeTrackerMarksUnlocked(_ marks: [String: [PrayerId: PrayerMark]]) {
        var entries: [TrackerEntry] = []
        for dateIso in marks.keys.sorted() {
            for prayer in PrayerId.obligatory {
                if let status = marks[dateIso]?[prayer] {
                    entries.append(TrackerEntry(dateIso: dateIso, prayerId: prayer, status: status))
                }
            }
        }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        guard let data = try? encoder.encode(entries) else { return }
        try? data.write(to: trackerFile, options: .atomic)
    }

    func loadTrackerMarks() -> [String: [PrayerId: PrayerMark]] {
        coordinateRead(at: trackerFile) {
            readTrackerMarksUnlocked()
        }
    }

    func saveTrackerMarks(_ marks: [String: [PrayerId: PrayerMark]]) {
        coordinateWrite(at: trackerFile) {
            writeTrackerMarksUnlocked(marks)
        }
    }

    func todayIso(now: Date = Date()) -> String {
        PrayerEngine.dateIso(now, timeZone: PrayerEngine.timeZone(of: loadSettings().location))
    }

    func setMark(dateIso: String, prayer: PrayerId, mark: PrayerMark?, now: Date = Date()) {
        let today = todayIso(now: now)
        coordinateWrite(at: trackerFile) {
            guard prayer != .sunrise, Self.isDateIso(dateIso), dateIso <= today else { return }
            var marks = readTrackerMarksUnlocked()
            var day = marks[dateIso] ?? [:]
            day[prayer] = mark
            marks[dateIso] = day.isEmpty ? nil : day
            writeTrackerMarksUnlocked(marks)
        }
    }

    @discardableResult
    func cycleMark(dateIso: String, prayer: PrayerId, now: Date = Date()) -> PrayerMark? {
        let today = todayIso(now: now)
        return coordinateWrite(at: trackerFile) {
            guard prayer != .sunrise, Self.isDateIso(dateIso), dateIso <= today else {
                return readTrackerMarksUnlocked()[dateIso]?[prayer]
            }
            var marks = readTrackerMarksUnlocked()
            let current = marks[dateIso]?[prayer]
            let next = PrayerMark.nextCycle(after: current)
            var day = marks[dateIso] ?? [:]
            day[prayer] = next
            marks[dateIso] = day.isEmpty ? nil : day
            writeTrackerMarksUnlocked(marks)
            return next
        }
    }

    func stats(todayIso: String, now: Date, timeZone: TimeZone) -> TrackerStats {
        let marks = loadTrackerMarks()
        let calendar = PrayerEngine.gregorian(in: timeZone)
        let today = PrayerEngine.date(fromIso: todayIso, timeZone: timeZone) ?? calendar.startOfDay(for: now)
        let weekday = PrayerEngine.makeFormatter("EEE", timeZone: timeZone)

        func summary(daysBack: Int) -> TrackerDaySummary? {
            guard let day = calendar.date(byAdding: .day, value: -daysBack, to: today) else { return nil }
            let iso = PrayerEngine.dateIso(day, timeZone: timeZone)
            let dayMarks = marks[iso] ?? [:]
            return TrackerDaySummary(
                dateIso: iso,
                dayNumber: calendar.component(.day, from: day),
                weekdayShort: weekday.string(from: day),
                marks: dayMarks,
                onTime: dayMarks.values.filter { $0 == .onTime }.count,
                late: dayMarks.values.filter { $0 == .late }.count,
                missed: dayMarks.values.filter { $0 == .missed }.count,
                isToday: daysBack == 0
            )
        }

        var stats = TrackerStats()
        for dayMarks in marks.values {
            for mark in dayMarks.values {
                switch mark {
                case .onTime: stats.onTimeCount += 1
                case .late: stats.lateCount += 1
                case .missed: stats.missedCount += 1
                }
            }
        }
        let total = stats.onTimeCount + stats.lateCount + stats.missedCount
        stats.onTimePercent = total == 0 ? 0 : Int((Double(stats.onTimeCount) / Double(total) * 100).rounded())

        var run = 0
        var currentOpen = true
        for daysBack in 0...Self.streakScanDays {
            let complete = summary(daysBack: daysBack)?.isComplete ?? false
            if complete {
                run += 1
                stats.bestStreak = max(stats.bestStreak, run)
                if currentOpen {
                    stats.currentStreak = run
                }
            } else {
                run = 0
                if daysBack > 0 {
                    currentOpen = false
                }
            }
        }

        stats.week = (0..<Self.weekDays).reversed().compactMap { summary(daysBack: $0) }
        stats.prayedToday = stats.week.last?.prayed ?? 0
        return stats
    }

    func buildWidgetSnapshot(now: Date) -> WidgetSnapshot {
        let settings = loadSettings()
        let schedule = PrayerEngine.schedule(for: now, settings: settings, now: now)
        return WidgetSnapshot(
            generatedAt: now,
            city: settings.location.city,
            theme: settings.theme,
            timeFormat: settings.timeFormat,
            showArabicNames: settings.showArabicNames,
            schedule: schedule,
            marks: loadTrackerMarks()[schedule.dateIso] ?? [:]
        )
    }

    private static func isDateIso(_ value: String) -> Bool {
        PrayerEngine.date(fromIso: value, timeZone: TimeZone(secondsFromGMT: 0) ?? .current) != nil
    }
}

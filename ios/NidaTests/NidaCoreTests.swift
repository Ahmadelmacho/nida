import Adhan
import XCTest
@testable import Nida

final class NidaCoreTests: XCTestCase {
    private var directory: URL!

    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("NidaTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: directory)
    }

    private func settings(
        _ city: String,
        _ latitude: Double,
        _ longitude: Double,
        _ timezone: String,
        method: CalculationMethodId
    ) -> AppSettings {
        var settings = AppSettings()
        settings.location = LocationConfig(
            city: city,
            country: "",
            latitude: latitude,
            longitude: longitude,
            timezone: timezone
        )
        settings.method = method
        return settings
    }

    private var dubai: AppSettings {
        settings("Dubai", 25.2048, 55.2708, "Asia/Dubai", method: .dubai)
    }

    private func date(
        _ year: Int,
        _ month: Int,
        _ day: Int,
        _ hour: Int = 12,
        _ minute: Int = 0,
        zone: String = "Asia/Dubai"
    ) -> Date {
        let timeZone = TimeZone(identifier: zone)!
        let components = DateComponents(year: year, month: month, day: day, hour: hour, minute: minute)
        return PrayerEngine.gregorian(in: timeZone).date(from: components)!
    }

    private func hour(_ date: Date, zone: String) -> Int {
        PrayerEngine.gregorian(in: TimeZone(identifier: zone)!).component(.hour, from: date)
    }

    func testPrayerTimesAreOrderedAndSaneInFourCities() throws {
        let cities = [
            dubai,
            settings("Makkah", 21.4225, 39.8262, "Asia/Riyadh", method: .ummAlQura),
            settings("London", 51.5074, -0.1278, "Europe/London", method: .muslimWorldLeague),
            settings("Tehran", 35.6892, 51.3890, "Asia/Tehran", method: .tehran)
        ]
        for city in cities {
            let zone = city.location.timezone
            let day = date(2026, 5, 20, zone: zone)
            let times = try XCTUnwrap(PrayerEngine.prayerTimes(on: day, settings: city), city.location.city)
            XCTAssertEqual(times.count, 6, city.location.city)
            for (earlier, later) in zip(times, times.dropFirst()) {
                XCTAssertLessThan(earlier, later, city.location.city)
            }
            XCTAssertTrue((1...6).contains(hour(times[0], zone: zone)), city.location.city)
            XCTAssertTrue((11...13).contains(hour(times[2], zone: zone)), city.location.city)
            XCTAssertTrue((17...21).contains(hour(times[4], zone: zone)), city.location.city)
            XCTAssertEqual(PrayerEngine.dateIso(times[2], timeZone: TimeZone(identifier: zone)!), "2026-05-20")

            let schedule = PrayerEngine.schedule(for: day, settings: city, now: day)
            XCTAssertEqual(schedule.dateIso, "2026-05-20")
            XCTAssertEqual(schedule.prayers.map(\.id), PrayerId.allCases)
            XCTAssertEqual(schedule.prayers.filter(\.isNext).count, 1)
            XCTAssertFalse(schedule.hijriLabel.isEmpty)
        }
    }

    func testEngineMatchesAdhanLibraryForMakkah() throws {
        let makkah = settings("Makkah", 21.4225, 39.8262, "Asia/Riyadh", method: .ummAlQura)
        let day = date(2026, 5, 20, zone: "Asia/Riyadh")
        let times = try XCTUnwrap(PrayerEngine.prayerTimes(on: day, settings: makkah))
        let reference = try XCTUnwrap(PrayerTimes(
            coordinates: Coordinates(latitude: 21.4225, longitude: 39.8262),
            date: DateComponents(year: 2026, month: 5, day: 20),
            calculationParameters: CalculationMethod.ummAlQura.params
        ))
        XCTAssertEqual(times[0], reference.fajr)
        XCTAssertEqual(times[2], reference.dhuhr)
        XCTAssertEqual(times[4], reference.maghrib)
    }

    func testHanafiAsrIsLaterThanShafiAsr() throws {
        let day = date(2026, 5, 20)
        var hanafi = dubai
        hanafi.madhab = .hanafi
        let shafiTimes = try XCTUnwrap(PrayerEngine.prayerTimes(on: day, settings: dubai))
        let hanafiTimes = try XCTUnwrap(PrayerEngine.prayerTimes(on: day, settings: hanafi))
        XCTAssertGreaterThan(hanafiTimes[3], shafiTimes[3])
        XCTAssertEqual(hanafiTimes[2], shafiTimes[2])
    }

    func testMinuteOffsetShiftsOnlyTheTargetPrayer() throws {
        let day = date(2026, 5, 20)
        var shifted = dubai
        shifted.rules[.dhuhr]?.offsetMinutes = 7
        let base = try XCTUnwrap(PrayerEngine.prayerTimes(on: day, settings: dubai))
        let moved = try XCTUnwrap(PrayerEngine.prayerTimes(on: day, settings: shifted))
        for (index, prayer) in PrayerId.allCases.enumerated() {
            let expected: TimeInterval = prayer == .dhuhr ? 420 : 0
            XCTAssertEqual(moved[index].timeIntervalSince(base[index]), expected, accuracy: 0.5, prayer.rawValue)
        }
    }

    func testNextPrayerWrapsToTomorrowFajrAfterIsha() throws {
        let now = date(2026, 5, 20, 23, 30)
        let schedule = PrayerEngine.schedule(for: now, settings: dubai, now: now)
        let next = try XCTUnwrap(schedule.nextPrayer)
        XCTAssertEqual(next.id, .fajr)
        XCTAssertEqual(next.dateIso, "2026-05-21")
        XCTAssertTrue(next.isNext)
        XCTAssertFalse(schedule.prayers.contains { $0.isNext })
        XCTAssertTrue(schedule.prayers.allSatisfy(\.isPast))
        XCTAssertEqual(schedule.nextPrayerDate, next.date)
        XCTAssertEqual(schedule.previousPrayerDate, schedule.prayers.last?.date)
        XCTAssertGreaterThan(schedule.secondsToNext, 0)
        XCTAssertLessThan(schedule.secondsToNext, 8 * 3600)
    }

    func testPreviousAndNextPrayerSurroundNow() throws {
        let now = date(2026, 5, 20, 14, 0)
        let schedule = PrayerEngine.schedule(for: now, settings: dubai, now: now)
        XCTAssertEqual(schedule.nextPrayer?.id, .asr)
        let previous = try XCTUnwrap(schedule.previousPrayerDate)
        let next = try XCTUnwrap(schedule.nextPrayerDate)
        XCTAssertLessThanOrEqual(previous, now)
        XCTAssertGreaterThan(next, now)
        XCTAssertEqual(previous, schedule.prayers[2].date)
    }

    func testQiblaBearings() {
        XCTAssertEqual(PrayerEngine.qiblaBearing(latitude: 25.2048, longitude: 55.2708), 258, accuracy: 1.5)
        XCTAssertEqual(PrayerEngine.qiblaBearing(latitude: 51.5074, longitude: -0.1278), 119, accuracy: 1.5)
        XCTAssertEqual(PrayerEngine.qiblaBearing(latitude: 40.7128, longitude: -74.0060), 58, accuracy: 1.5)
        XCTAssertEqual(PrayerEngine.compassLabel(degrees: 258), "W")
        XCTAssertEqual(PrayerEngine.compassLabel(degrees: 119), "SE")
        XCTAssertEqual(PrayerEngine.compassLabel(degrees: 359), "N")
    }

    func testSolarCurveIsPositiveAtNoonAndNegativeAtMidnight() throws {
        let zone = TimeZone(identifier: "Asia/Dubai")!
        let curve = PrayerEngine.solarCurve(
            for: date(2026, 5, 20),
            latitude: 25.2048,
            longitude: 55.2708,
            timeZone: zone
        )
        XCTAssertEqual(curve.count, 49)
        XCTAssertEqual(curve.first?.minutes, 0)
        XCTAssertEqual(curve.last?.minutes, 1440)
        let noon = try XCTUnwrap(curve.first { $0.minutes == 720 })
        XCTAssertGreaterThan(noon.altitudeDeg, 60)
        XCTAssertLessThan(curve[0].altitudeDeg, 0)
        XCTAssertLessThan(curve[48].altitudeDeg, 0)
    }

    func testAllTenOccasionsResolveWithinAYear() {
        let zone = TimeZone(identifier: "Asia/Dubai")!
        for start in [date(2026, 1, 1), date(2026, 6, 17), date(2026, 12, 7)] {
            let occasions = OccasionsEngine.upcoming(from: start, timeZone: zone, hijriOffsetDays: 0)
            XCTAssertEqual(occasions.count, 10)
            XCTAssertEqual(Set(occasions.map(\.id)).count, 10)
            XCTAssertTrue(occasions.allSatisfy { (0...365).contains($0.daysUntil) })
            XCTAssertEqual(occasions.map(\.daysUntil), occasions.map(\.daysUntil).sorted())
        }
        XCTAssertFalse(OccasionsEngine.moonSightingNote.isEmpty)
        XCTAssertEqual(OccasionsEngine.occasionName(hijriMonth: 12, hijriDay: 13), "Days of Tashriq")
        XCTAssertNil(OccasionsEngine.occasionName(hijriMonth: 2, hijriDay: 2))
    }

    func testHijriOffsetShiftsTheDate() {
        let zone = TimeZone(identifier: "Asia/Dubai")!
        let day = date(2026, 5, 20)
        let base = PrayerEngine.hijriInfo(for: day, offsetDays: 0, timeZone: zone)
        let shifted = PrayerEngine.hijriInfo(for: day, offsetDays: 1, timeZone: zone)
        let tomorrow = PrayerEngine.hijriInfo(for: date(2026, 5, 21), offsetDays: 0, timeZone: zone)
        XCTAssertEqual(base.year, 1447)
        XCTAssertEqual(base.month, 12)
        XCTAssertTrue(base.label.hasSuffix("1447 AH"))
        XCTAssertEqual(shifted.label, tomorrow.label)
        XCTAssertNotEqual(shifted.label, base.label)
    }

    func testTimeAndDateFormatting() {
        let zone = TimeZone(identifier: "Asia/Dubai")!
        let moment = date(2026, 5, 20, 13, 5)
        XCTAssertEqual(PrayerEngine.formatTime(moment, timeFormat: .h24, timeZone: zone), "13:05")
        XCTAssertEqual(PrayerEngine.formatTime(moment, timeFormat: .h12, timeZone: zone), "1:05 PM")
        XCTAssertEqual(PrayerEngine.dateIso(moment, timeZone: zone), "2026-05-20")
        XCTAssertEqual(PrayerEngine.dateIso(date(2026, 5, 20, 23, 30), timeZone: TimeZone(identifier: "Asia/Tokyo")!), "2026-05-21")
        XCTAssertNil(PrayerEngine.date(fromIso: "2026-02-30", timeZone: zone))
    }

    func testTrackerMarkCyclesAndPersists() {
        let now = date(2026, 5, 20)
        let store = SharedStore(directory: directory)
        store.saveSettings(dubai)
        XCTAssertNil(store.loadTrackerMarks()["2026-05-20"])
        XCTAssertEqual(store.cycleMark(dateIso: "2026-05-20", prayer: .asr, now: now), .onTime)
        XCTAssertEqual(store.cycleMark(dateIso: "2026-05-20", prayer: .asr, now: now), .late)
        XCTAssertEqual(store.cycleMark(dateIso: "2026-05-20", prayer: .asr, now: now), .missed)
        XCTAssertNil(store.cycleMark(dateIso: "2026-05-20", prayer: .asr, now: now))
        XCTAssertNil(store.loadTrackerMarks()["2026-05-20"])

        store.setMark(dateIso: "2026-05-19", prayer: .fajr, mark: .late, now: now)
        store.setMark(dateIso: "2026-05-20", prayer: .isha, mark: .onTime, now: now)
        store.setMark(dateIso: "2026-05-20", prayer: .sunrise, mark: .onTime, now: now)
        store.setMark(dateIso: "2026-05-21", prayer: .fajr, mark: .onTime, now: now)
        store.setMark(dateIso: "not-a-date", prayer: .fajr, mark: .onTime, now: now)

        let reopened = SharedStore(directory: directory).loadTrackerMarks()
        XCTAssertEqual(reopened, ["2026-05-19": [.fajr: .late], "2026-05-20": [.isha: .onTime]])
    }

    func testSettingsRoundTrip() {
        let store = SharedStore(directory: directory)
        XCTAssertEqual(store.loadSettings(), AppSettings())
        var changed = dubai
        changed.onboarded = true
        changed.notificationsOnly = true
        changed.hijriOffsetDays = -1
        changed.mutedPrayerKeys = ["2026-05-20:asr"]
        changed.rules[.isha]?.action = .chime
        store.saveSettings(changed)
        XCTAssertEqual(SharedStore(directory: directory).loadSettings(), changed)
    }

    func testSettingsDecodeFillsMissingFields() throws {
        let partial = Data(#"{"onboarded":true,"rules":{"asr":{"action":"off"}}}"#.utf8)
        let decoded = try JSONDecoder().decode(AppSettings.self, from: partial)
        XCTAssertTrue(decoded.onboarded)
        XCTAssertEqual(decoded.location, LocationConfig())
        XCTAssertEqual(decoded.rules[.asr]?.action, .off)
        XCTAssertEqual(decoded.rules[.fajr]?.action, .fajrAdhan)
        XCTAssertEqual(decoded.rules.count, 6)
    }

    func testTrackerStatsAndWidgetSnapshot() {
        let now = date(2026, 5, 20, 22, 0)
        let zone = TimeZone(identifier: "Asia/Dubai")!
        let store = SharedStore(directory: directory)
        store.saveSettings(dubai)
        for prayer in PrayerId.obligatory {
            store.setMark(dateIso: "2026-05-19", prayer: prayer, mark: .onTime, now: now)
            store.setMark(dateIso: "2026-05-20", prayer: prayer, mark: prayer == .isha ? .late : .onTime, now: now)
        }
        store.setMark(dateIso: "2026-05-17", prayer: .fajr, mark: .missed, now: now)

        let stats = store.stats(todayIso: "2026-05-20", now: now, timeZone: zone)
        XCTAssertEqual(stats.currentStreak, 2)
        XCTAssertEqual(stats.bestStreak, 2)
        XCTAssertEqual(stats.onTimeCount, 9)
        XCTAssertEqual(stats.lateCount, 1)
        XCTAssertEqual(stats.missedCount, 1)
        XCTAssertEqual(stats.onTimePercent, 82)
        XCTAssertEqual(stats.prayedToday, 5)
        XCTAssertEqual(stats.week.count, 7)
        XCTAssertEqual(stats.week.last?.dateIso, "2026-05-20")
        XCTAssertEqual(stats.week.first?.dateIso, "2026-05-14")

        let snapshot = store.buildWidgetSnapshot(now: now)
        XCTAssertEqual(snapshot.city, "Dubai")
        XCTAssertEqual(snapshot.schedule.prayers.count, 6)
        XCTAssertEqual(snapshot.marks[.isha], .late)
        XCTAssertEqual(snapshot.prayedCount, 5)
        XCTAssertNotNil(snapshot.nextPrayerDate)
        XCTAssertNotNil(snapshot.previousPrayerDate)
    }

    func testPlannerUsesAdhanSoundsByDefault() throws {
        let now = date(2026, 5, 20, 0, 30)
        let plan = NotificationScheduler.planNotifications(settings: dubai, now: now)
        XCTAssertFalse(plan.isEmpty)
        XCTAssertLessThanOrEqual(plan.count, 60)
        XCTAssertTrue(plan.allSatisfy { $0.fireDate > now })
        XCTAssertEqual(plan.map(\.fireDate), plan.map(\.fireDate).sorted())
        XCTAssertEqual(Set(plan.map(\.id)).count, plan.count)

        let fajr = try XCTUnwrap(plan.first { $0.kind == .adhan && $0.prayer == .fajr })
        XCTAssertEqual(fajr.sound, .adhan(voiceId: "kuwait_fajr"))
        let dhuhr = try XCTUnwrap(plan.first { $0.kind == .adhan && $0.prayer == .dhuhr })
        XCTAssertEqual(dhuhr.sound, .adhan(voiceId: "abdul_basit"))
        let reminder = try XCTUnwrap(plan.first { $0.kind == .preReminder && $0.prayer == .dhuhr })
        XCTAssertEqual(reminder.sound, .system)
        XCTAssertEqual(dhuhr.fireDate.timeIntervalSince(reminder.fireDate), 600, accuracy: 0.5)
        XCTAssertTrue(plan.contains { $0.kind == .iqamah && $0.prayer == .fajr })
        XCTAssertFalse(plan.contains { $0.prayer == .sunrise })
    }

    func testPlannerNotificationsOnlyUsesDefaultSound() {
        var quiet = dubai
        quiet.notificationsOnly = true
        let plan = NotificationScheduler.planNotifications(settings: quiet, now: date(2026, 5, 20, 0, 30))
        let adhans = plan.filter { $0.kind == .adhan }
        XCTAssertFalse(adhans.isEmpty)
        XCTAssertTrue(adhans.allSatisfy { $0.sound == .system })
    }

    func testPlannerRespectsMutedKeysOffRulesAndActions() {
        let now = date(2026, 5, 20, 0, 30)
        var custom = dubai
        custom.mutedPrayerKeys = ["2026-05-20:asr"]
        custom.rules[.maghrib]?.action = .off
        custom.rules[.isha]?.action = .toastOnly
        custom.rules[.dhuhr]?.action = .chime
        let plan = NotificationScheduler.planNotifications(settings: custom, now: now)

        XCTAssertFalse(plan.contains { $0.prayer == .asr && $0.dateIso == "2026-05-20" })
        XCTAssertTrue(plan.contains { $0.prayer == .asr && $0.dateIso == "2026-05-21" })
        XCTAssertFalse(plan.contains { $0.prayer == .maghrib })
        XCTAssertTrue(plan.filter { $0.prayer == .isha }.allSatisfy { $0.sound == .silent })
        XCTAssertTrue(plan.filter { $0.prayer == .dhuhr }.allSatisfy { $0.sound == .system })
    }

    func testPlannerNeverExceedsSixtyNotifications() {
        var busy = dubai
        for prayer in PrayerId.allCases {
            busy.rules[prayer] = PrayerNotificationRule(action: .fullAdhan, preReminderMinutes: 15, iqamahMinutes: 20)
        }
        let now = date(2026, 5, 20, 0, 30)
        let plan = NotificationScheduler.planNotifications(settings: busy, now: now, daysAhead: 30)
        XCTAssertEqual(plan.count, 60)
        XCTAssertLessThanOrEqual(NotificationScheduler.planNotifications(settings: busy, now: now).count, 60)
    }
}

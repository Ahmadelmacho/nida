import Foundation
import UserNotifications

enum PlannedKind: String, Codable, Hashable {
    case preReminder = "pre_reminder"
    case adhan
    case iqamah
    case snooze
    case test
}

enum PlannedSound: Hashable {
    case silent
    case system
    case adhan(voiceId: String)
}

struct PlannedNotification: Hashable, Identifiable {
    let id: String
    let kind: PlannedKind
    let prayer: PrayerId
    let dateIso: String
    let fireDate: Date
    let title: String
    let body: String
    let sound: PlannedSound
}

final class NotificationScheduler {
    static let maxPlanned = 60
    static let prayerUserInfoKey = "prayer"
    static let kindUserInfoKey = "kind"
    static let dateUserInfoKey = "dateIso"

    private static let prayerPrefix = "nida.prayer."
    private static let snoozePrefix = "nida.snooze."
    private static let testIdentifier = "nida.test"
    private static let testDelaySeconds: TimeInterval = 5

    private var center: UNUserNotificationCenter { .current() }

    func requestAuthorization() async -> Bool {
        (try? await center.requestAuthorization(options: [.alert, .sound, .badge])) ?? false
    }

    func authorizationStatus() async -> UNAuthorizationStatus {
        await center.notificationSettings().authorizationStatus
    }

    func rescheduleAll(settings: AppSettings, voiceRepository: VoiceRepository, now: Date) async {
        let pending = await center.pendingNotificationRequests()
        let stale = pending.map(\.identifier).filter { $0.hasPrefix(Self.prayerPrefix) }
        center.removePendingNotificationRequests(withIdentifiers: stale)
        let retained = pending.filter { !$0.identifier.hasPrefix(Self.prayerPrefix) }
        let zone = PrayerEngine.timeZone(of: settings.location)
        for request in retained where request.identifier.hasPrefix(Self.snoozePrefix) {
            if let prayerRaw = request.content.userInfo[Self.prayerUserInfoKey] as? String,
               let prayer = PrayerId(rawValue: prayerRaw),
               let trigger = request.trigger as? UNCalendarNotificationTrigger,
               let nextFire = trigger.nextTriggerDate(),
               nextFire > now {
                let rule = settings.rules[prayer] ?? PrayerNotificationRule()
                let updated = PlannedNotification(
                    id: request.identifier,
                    kind: .snooze,
                    prayer: prayer,
                    dateIso: PrayerEngine.dateIso(nextFire, timeZone: zone),
                    fireDate: nextFire,
                    title: request.content.title,
                    body: request.content.body,
                    sound: Self.adhanSound(for: rule.action, settings: settings)
                )
                await add(updated, timeZone: zone, voiceRepository: voiceRepository)
            }
        }
        let budget = min(Self.maxPlanned, max(0, 64 - retained.count))
        for planned in Self.planNotifications(settings: settings, now: now).prefix(budget) {
            await add(planned, timeZone: zone, voiceRepository: voiceRepository)
        }
    }

    func scheduleSnooze(prayer: PrayerId, minutes: Int, settings: AppSettings, voiceRepository: VoiceRepository) async {
        let now = Date()
        let zone = PrayerEngine.timeZone(of: settings.location)
        let rule = settings.rules[prayer] ?? PrayerNotificationRule()
        let planned = PlannedNotification(
            id: "\(Self.snoozePrefix)\(prayer.rawValue)",
            kind: .snooze,
            prayer: prayer,
            dateIso: PrayerEngine.dateIso(now, timeZone: zone),
            fireDate: now.addingTimeInterval(TimeInterval(max(minutes, 1)) * 60),
            title: "\(prayer.displayName) reminder",
            body: "You asked for a reminder for \(prayer.displayName).",
            sound: Self.adhanSound(for: rule.action, settings: settings)
        )
        await add(planned, timeZone: zone, voiceRepository: voiceRepository)
    }

    func sendTestNotification(settings: AppSettings, voiceRepository: VoiceRepository) async {
        let now = Date()
        let zone = PrayerEngine.timeZone(of: settings.location)
        let planned = PlannedNotification(
            id: Self.testIdentifier,
            kind: .test,
            prayer: .dhuhr,
            dateIso: PrayerEngine.dateIso(now, timeZone: zone),
            fireDate: now.addingTimeInterval(Self.testDelaySeconds),
            title: "Nida test",
            body: "Prayer notifications work on this device.",
            sound: Self.adhanSound(for: .fullAdhan, settings: settings)
        )
        await add(planned, timeZone: zone, voiceRepository: voiceRepository)
    }

    private func add(_ planned: PlannedNotification, timeZone: TimeZone, voiceRepository: VoiceRepository) async {
        let content = UNMutableNotificationContent()
        content.title = planned.title
        content.body = planned.body
        content.threadIdentifier = planned.prayer.rawValue
        content.userInfo = [
            Self.prayerUserInfoKey: planned.prayer.rawValue,
            Self.kindUserInfoKey: planned.kind.rawValue,
            Self.dateUserInfoKey: planned.dateIso
        ]
        switch planned.sound {
        case .silent:
            content.sound = nil
        case .system:
            content.sound = .default
        case .adhan(let voiceId):
            if let name = voiceRepository.notificationSoundName(for: voiceId) {
                content.sound = UNNotificationSound(named: UNNotificationSoundName(name))
            } else {
                content.sound = .default
            }
        }
        var components = PrayerEngine.gregorian(in: timeZone).dateComponents(
            [.year, .month, .day, .hour, .minute, .second],
            from: planned.fireDate
        )
        components.timeZone = timeZone
        let trigger = UNCalendarNotificationTrigger(dateMatching: components, repeats: false)
        try? await center.add(UNNotificationRequest(identifier: planned.id, content: content, trigger: trigger))
    }
}

extension NotificationScheduler {
    static func adhanSound(for action: PrayerAlertAction, settings: AppSettings) -> PlannedSound {
        switch action {
        case .off, .toastOnly:
            return .silent
        case .chime:
            return .system
        case .fajrAdhan:
            return settings.notificationsOnly ? .system : .adhan(voiceId: settings.fajrVoiceId)
        case .fullAdhan, .shortTakbeer:
            return settings.notificationsOnly ? .system : .adhan(voiceId: settings.regularVoiceId)
        }
    }

    static func planNotifications(settings: AppSettings, now: Date, daysAhead: Int = 8) -> [PlannedNotification] {
        let zone = PrayerEngine.timeZone(of: settings.location)
        let calendar = PrayerEngine.gregorian(in: zone)
        let today = calendar.startOfDay(for: now)
        var planned: [PlannedNotification] = []
        for offset in 0..<max(daysAhead, 1) {
            guard let day = calendar.date(byAdding: .day, value: offset, to: today),
                  let times = PrayerEngine.prayerTimes(on: day, settings: settings) else { continue }
            let dateIso = PrayerEngine.dateIso(day, timeZone: zone)
            for (index, prayer) in PrayerId.allCases.enumerated() {
                guard let rule = settings.rules[prayer], rule.action != .off,
                      !settings.mutedPrayerKeys.contains(AppSettings.muteKey(dateIso: dateIso, prayer: prayer)) else {
                    continue
                }
                let time = times[index]
                let clock = PrayerEngine.formatTime(time, timeFormat: settings.timeFormat, timeZone: zone)
                let quiet: PlannedSound = rule.action == .toastOnly ? .silent : .system
                let suffix = "\(dateIso).\(prayer.rawValue)"
                if rule.preReminderMinutes > 0 {
                    planned.append(PlannedNotification(
                        id: "\(prayerPrefix)pre.\(suffix)",
                        kind: .preReminder,
                        prayer: prayer,
                        dateIso: dateIso,
                        fireDate: time.addingTimeInterval(-Double(rule.preReminderMinutes) * 60),
                        title: "\(prayer.displayName) in \(rule.preReminderMinutes) min",
                        body: "\(prayer.displayName) is at \(clock) in \(settings.location.city).",
                        sound: quiet
                    ))
                }
                planned.append(PlannedNotification(
                    id: "\(prayerPrefix)adhan.\(suffix)",
                    kind: .adhan,
                    prayer: prayer,
                    dateIso: dateIso,
                    fireDate: time,
                    title: prayer == .sunrise ? "Sunrise" : "Time for \(prayer.displayName)",
                    body: "\(prayer.arabicName) \(clock), \(settings.location.city)",
                    sound: adhanSound(for: rule.action, settings: settings)
                ))
                if rule.iqamahMinutes > 0 && prayer != .sunrise {
                    planned.append(PlannedNotification(
                        id: "\(prayerPrefix)iqamah.\(suffix)",
                        kind: .iqamah,
                        prayer: prayer,
                        dateIso: dateIso,
                        fireDate: time.addingTimeInterval(Double(rule.iqamahMinutes) * 60),
                        title: "\(prayer.displayName) iqamah",
                        body: "Iqamah for \(prayer.displayName) is now.",
                        sound: quiet
                    ))
                }
            }
        }
        let upcoming = planned.filter { $0.fireDate > now }.sorted { $0.fireDate < $1.fireDate }
        return Array(upcoming.prefix(maxPlanned))
    }
}

import Adhan
import Foundation

typealias HijriInfo = (label: String, arabic: String, short: String, month: Int, day: Int, year: Int)

enum PrayerEngine {
    static let hijriMonths = [
        "Muharram", "Safar", "Rabi al-Awwal", "Rabi al-Thani", "Jumada al-Awwal", "Jumada al-Thani",
        "Rajab", "Shaban", "Ramadan", "Shawwal", "Dhu al-Qadah", "Dhu al-Hijjah"
    ]

    static let hijriMonthsShort = [
        "Muh", "Saf", "Rab I", "Rab II", "Jum I", "Jum II", "Raj", "Sha", "Ram", "Shw", "Qad", "Hij"
    ]

    static let hijriMonthsArabic = [
        "محرم", "صفر", "ربيع الأول", "ربيع الآخر", "جمادى الأولى", "جمادى الآخرة",
        "رجب", "شعبان", "رمضان", "شوال", "ذو القعدة", "ذو الحجة"
    ]

    private static let compass = ["N", "NE", "E", "SE", "S", "SW", "W", "NW"]
    private static let ramadanMonth = 9
    private static let ramadanIshaInterval = 120
    private static let solarStepMinutes = 30

    private struct Moment {
        let id: PrayerId
        let time: Date
        let day: Date
    }

    static func timeZone(of location: LocationConfig) -> TimeZone {
        TimeZone(identifier: location.timezone) ?? .current
    }

    static func gregorian(in timeZone: TimeZone) -> Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        calendar.locale = Locale(identifier: "en_US_POSIX")
        return calendar
    }

    static func makeFormatter(_ pattern: String, timeZone: TimeZone) -> DateFormatter {
        let formatter = DateFormatter()
        formatter.calendar = gregorian(in: timeZone)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = timeZone
        formatter.dateFormat = pattern
        return formatter
    }

    static func timeFormatter(_ timeFormat: TimeFormat, timeZone: TimeZone) -> DateFormatter {
        makeFormatter(timeFormat == .h24 ? "HH:mm" : "h:mm a", timeZone: timeZone)
    }

    static func formatTime(_ date: Date, timeFormat: TimeFormat, timeZone: TimeZone) -> String {
        timeFormatter(timeFormat, timeZone: timeZone).string(from: date)
    }

    static func dateIso(_ date: Date, timeZone: TimeZone) -> String {
        let parts = gregorian(in: timeZone).dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }

    static func date(fromIso iso: String, timeZone: TimeZone) -> Date? {
        let parts = iso.split(separator: "-").compactMap { Int($0) }
        guard iso.count == 10, parts.count == 3 else { return nil }
        let components = DateComponents(year: parts[0], month: parts[1], day: parts[2])
        guard let date = gregorian(in: timeZone).date(from: components), dateIso(date, timeZone: timeZone) == iso else {
            return nil
        }
        return date
    }

    static func hijriInfo(for date: Date, offsetDays: Int, timeZone: TimeZone = .current) -> HijriInfo {
        var calendar = Calendar(identifier: .islamicUmmAlQura)
        calendar.timeZone = timeZone
        let shifted = calendar.date(byAdding: .day, value: offsetDays, to: date) ?? date
        let parts = calendar.dateComponents([.year, .month, .day], from: shifted)
        let year = parts.year ?? 0
        let month = min(max(parts.month ?? 1, 1), 12)
        let day = parts.day ?? 1
        let index = month - 1
        return (
            label: "\(day) \(hijriMonths[index]) \(year) AH",
            arabic: "\(arabicDigits(day)) \(hijriMonthsArabic[index]) \(arabicDigits(year)) هـ",
            short: "\(day) \(hijriMonthsShort[index])",
            month: month,
            day: day,
            year: year
        )
    }

    private static func arabicDigits(_ value: Int) -> String {
        String(String(value).map { character -> Character in
            guard let digit = character.wholeNumberValue, let scalar = Unicode.Scalar(UInt32(0x0660 + digit)) else {
                return character
            }
            return Character(scalar)
        })
    }

    private static func baseParameters(_ method: CalculationMethodId) -> CalculationParameters {
        switch method {
        case .ummAlQura: return CalculationMethod.ummAlQura.params
        case .muslimWorldLeague: return CalculationMethod.muslimWorldLeague.params
        case .northAmerica: return CalculationMethod.northAmerica.params
        case .egyptian: return CalculationMethod.egyptian.params
        case .karachi: return CalculationMethod.karachi.params
        case .dubai: return CalculationMethod.dubai.params
        case .qatar: return CalculationMethod.qatar.params
        case .kuwait: return CalculationMethod.kuwait.params
        case .singapore: return CalculationMethod.singapore.params
        case .turkey: return CalculationMethod.turkey.params
        case .tehran: return CalculationMethod.tehran.params
        case .moonsighting: return CalculationMethod.moonsightingCommittee.params
        }
    }

    private static func highLatitudeRule(_ rule: HighLatitudeRuleId) -> HighLatitudeRule {
        switch rule {
        case .middleOfTheNight: return .middleOfTheNight
        case .seventhOfTheNight: return .seventhOfTheNight
        case .twilightAngle: return .twilightAngle
        }
    }

    private static func calculate(_ day: DateComponents, ramadan: Bool, settings: AppSettings) -> [Date]? {
        var params = baseParameters(settings.method)
        if ramadan && settings.method == .ummAlQura {
            params.ishaInterval = ramadanIshaInterval
        }
        params.madhab = settings.madhab == .hanafi ? .hanafi : .shafi
        params.highLatitudeRule = highLatitudeRule(settings.highLatitudeRule)
        params.adjustments = PrayerAdjustments(
            fajr: settings.rules[.fajr]?.offsetMinutes ?? 0,
            sunrise: settings.rules[.sunrise]?.offsetMinutes ?? 0,
            dhuhr: settings.rules[.dhuhr]?.offsetMinutes ?? 0,
            asr: settings.rules[.asr]?.offsetMinutes ?? 0,
            maghrib: settings.rules[.maghrib]?.offsetMinutes ?? 0,
            isha: settings.rules[.isha]?.offsetMinutes ?? 0
        )
        let coordinates = Coordinates(latitude: settings.location.latitude, longitude: settings.location.longitude)
        guard let times = PrayerTimes(coordinates: coordinates, date: day, calculationParameters: params) else {
            return nil
        }
        return [times.fajr, times.sunrise, times.dhuhr, times.asr, times.maghrib, times.isha]
    }

    static func prayerTimes(on day: Date, settings: AppSettings) -> [Date]? {
        let zone = timeZone(of: settings.location)
        let calendar = gregorian(in: zone)
        let wanted = calendar.startOfDay(for: day)
        let ramadan = hijriInfo(for: wanted, offsetDays: settings.hijriOffsetDays, timeZone: zone).month == ramadanMonth
        let components = calendar.dateComponents([.year, .month, .day], from: wanted)
        guard let first = calculate(components, ramadan: ramadan, settings: settings) else { return nil }
        let landed = calendar.startOfDay(for: first[2])
        let shift = calendar.dateComponents([.day], from: landed, to: wanted).day ?? 0
        guard abs(shift) == 1, let moved = calendar.date(byAdding: .day, value: shift, to: wanted) else {
            return first
        }
        let movedComponents = calendar.dateComponents([.year, .month, .day], from: moved)
        return calculate(movedComponents, ramadan: ramadan, settings: settings)
    }

    private static func entry(
        _ id: PrayerId,
        time: Date,
        dayIso: String,
        calendar: Calendar,
        formatter: DateFormatter,
        now: Date,
        muted: Set<String>,
        isNext: Bool
    ) -> PrayerEntry {
        PrayerEntry(
            id: id,
            name: id.displayName,
            arabicName: id.arabicName,
            dateIso: dayIso,
            date: time,
            timestampMs: Int64((time.timeIntervalSince1970 * 1000).rounded()),
            minutesFromMidnight: minutesFromMidnight(time, calendar: calendar),
            formattedTime: formatter.string(from: time),
            isPast: time <= now,
            isNext: isNext,
            isMuted: muted.contains(AppSettings.muteKey(dateIso: dayIso, prayer: id))
        )
    }

    private static func minutesFromMidnight(_ time: Date, calendar: Calendar) -> Double {
        let parts = calendar.dateComponents([.hour, .minute, .second], from: time)
        let seconds = (parts.hour ?? 0) * 3600 + (parts.minute ?? 0) * 60 + (parts.second ?? 0)
        return Double(seconds) / 60
    }

    static func schedule(for date: Date, settings: AppSettings, now: Date) -> DaySchedule {
        let zone = timeZone(of: settings.location)
        let calendar = gregorian(in: zone)
        let today = calendar.startOfDay(for: date)
        let todayIso = dateIso(today, timeZone: zone)
        let formatter = timeFormatter(settings.timeFormat, timeZone: zone)
        let muted = settings.mutedPrayerKeys

        var todayTimes: [Date]?
        var moments: [Moment] = []
        for offset in -1...1 {
            guard let day = calendar.date(byAdding: .day, value: offset, to: today),
                  let times = prayerTimes(on: day, settings: settings) else { continue }
            if offset == 0 {
                todayTimes = times
            }
            for (index, id) in PrayerId.allCases.enumerated() where id != .sunrise {
                moments.append(Moment(id: id, time: times[index], day: day))
            }
        }

        let next = moments.filter { $0.time > now }.min { $0.time < $1.time }
        let previous = moments.filter { $0.time <= now }.max { $0.time < $1.time }

        var prayers: [PrayerEntry] = []
        if let todayTimes {
            for (index, id) in PrayerId.allCases.enumerated() {
                let isNext = next?.id == id && next?.day == today
                prayers.append(entry(
                    id,
                    time: todayTimes[index],
                    dayIso: todayIso,
                    calendar: calendar,
                    formatter: formatter,
                    now: now,
                    muted: muted,
                    isNext: isNext
                ))
            }
        }

        var nextPrayer: PrayerEntry?
        var secondsToNext = 0
        if let next {
            nextPrayer = entry(
                next.id,
                time: next.time,
                dayIso: dateIso(next.day, timeZone: zone),
                calendar: calendar,
                formatter: formatter,
                now: now,
                muted: muted,
                isNext: true
            )
            secondsToNext = Int(next.time.timeIntervalSince(now).rounded(.up))
        }

        let hijri = hijriInfo(for: today, offsetDays: settings.hijriOffsetDays, timeZone: zone)
        let qibla = qiblaBearing(latitude: settings.location.latitude, longitude: settings.location.longitude)

        return DaySchedule(
            dateIso: todayIso,
            gregorianLabel: makeFormatter("EEEE, MMMM d, yyyy", timeZone: zone).string(from: today),
            hijriLabel: hijri.label,
            hijriArabic: hijri.arabic,
            qiblaDegrees: (qibla * 10).rounded() / 10,
            qiblaCompass: compassLabel(degrees: qibla),
            nowMinutes: minutesFromMidnight(now, calendar: calendar),
            prayers: prayers,
            nextPrayer: nextPrayer,
            secondsToNext: secondsToNext,
            solarCurve: solarCurve(
                for: today,
                latitude: settings.location.latitude,
                longitude: settings.location.longitude,
                timeZone: zone
            ),
            previousPrayerDate: previous?.time,
            nextPrayerDate: next?.time
        )
    }

    static func monthSchedule(year: Int, month: Int, settings: AppSettings, now: Date = Date()) -> [MonthDayRow] {
        let zone = timeZone(of: settings.location)
        let calendar = gregorian(in: zone)
        guard (1...12).contains(month),
              let first = calendar.date(from: DateComponents(year: year, month: month, day: 1)),
              let range = calendar.range(of: .day, in: .month, for: first) else { return [] }
        let todayIso = dateIso(now, timeZone: zone)
        let times = timeFormatter(settings.timeFormat, timeZone: zone)
        let weekday = makeFormatter("EEE", timeZone: zone)
        var rows: [MonthDayRow] = []
        for dayNumber in range {
            guard let day = calendar.date(byAdding: .day, value: dayNumber - 1, to: first) else { continue }
            let labels = prayerTimes(on: day, settings: settings)?.map { times.string(from: $0) }
                ?? Array(repeating: "-", count: PrayerId.allCases.count)
            let hijri = hijriInfo(for: day, offsetDays: settings.hijriOffsetDays, timeZone: zone)
            let iso = dateIso(day, timeZone: zone)
            rows.append(MonthDayRow(
                dateIso: iso,
                dayNumber: dayNumber,
                weekdayShort: weekday.string(from: day),
                hijriShort: hijri.short,
                fajr: labels[0],
                sunrise: labels[1],
                dhuhr: labels[2],
                asr: labels[3],
                maghrib: labels[4],
                isha: labels[5],
                isToday: iso == todayIso,
                occasion: OccasionsEngine.occasionName(hijriMonth: hijri.month, hijriDay: hijri.day)
            ))
        }
        return rows
    }

    static func solarAltitude(at time: Date, latitude: Double, longitude: Double) -> Double {
        let calendar = gregorian(in: TimeZone(secondsFromGMT: 0) ?? .current)
        let parts = calendar.dateComponents([.hour, .minute, .second], from: time)
        let hours = Double(parts.hour ?? 0) + Double(parts.minute ?? 0) / 60 + Double(parts.second ?? 0) / 3600
        let dayOfYear = Double(calendar.ordinality(of: .day, in: .year, for: time) ?? 1)
        let gamma = 2 * Double.pi / 365 * (dayOfYear - 1 + (hours - 12) / 24)

        var equation = 0.000075
        equation += 0.001868 * cos(gamma)
        equation -= 0.032077 * sin(gamma)
        equation -= 0.014615 * cos(2 * gamma)
        equation -= 0.040849 * sin(2 * gamma)
        let equationOfTime = 229.18 * equation

        var declination = 0.006918
        declination -= 0.399912 * cos(gamma)
        declination += 0.070257 * sin(gamma)
        declination -= 0.006758 * cos(2 * gamma)
        declination += 0.000907 * sin(2 * gamma)
        declination -= 0.002697 * cos(3 * gamma)
        declination += 0.00148 * sin(3 * gamma)

        let trueSolarMinutes = hours * 60 + equationOfTime + 4 * longitude
        let hourAngle = (trueSolarMinutes / 4 - 180) * Double.pi / 180
        let phi = latitude * Double.pi / 180
        let sine = sin(phi) * sin(declination) + cos(phi) * cos(declination) * cos(hourAngle)
        return asin(min(max(sine, -1), 1)) * 180 / Double.pi
    }

    static func solarCurve(for date: Date, latitude: Double, longitude: Double, timeZone: TimeZone) -> [SolarPoint] {
        let midnight = gregorian(in: timeZone).startOfDay(for: date)
        return stride(from: 0, through: 1440, by: solarStepMinutes).map { minutes in
            let instant = midnight.addingTimeInterval(Double(minutes) * 60)
            let altitude = solarAltitude(at: instant, latitude: latitude, longitude: longitude)
            return SolarPoint(minutes: minutes, altitudeDeg: (altitude * 100).rounded() / 100)
        }
    }

    static func qiblaBearing(latitude: Double, longitude: Double) -> Double {
        let direction = Qibla(coordinates: Coordinates(latitude: latitude, longitude: longitude)).direction
        return normalized(direction)
    }

    static func compassLabel(degrees: Double) -> String {
        compass[Int(((normalized(degrees) + 22.5) / 45).rounded(.down)) % compass.count]
    }

    private static func normalized(_ degrees: Double) -> Double {
        guard degrees.isFinite else { return 0 }
        let remainder = degrees.truncatingRemainder(dividingBy: 360)
        return remainder < 0 ? remainder + 360 : remainder
    }
}

import Foundation

enum OccasionsEngine {
    static let moonSightingNote = "Dates are estimated via Umm al-Qura and may shift by 1 day on local moon sighting."

    private static let scanDays = 365
    private static let tashriqMonth = 12
    private static let tashriqFirstDay = 11
    private static let tashriqLastDay = 13

    private struct Occasion {
        let id: String
        let month: Int
        let day: Int
        let name: String
        let arabicName: String
        let note: String
    }

    private static let occasions: [Occasion] = [
        Occasion(
            id: "islamic_new_year", month: 1, day: 1, name: "Islamic New Year", arabicName: "رأس السنة الهجرية",
            note: "The first day of Muharram and of the Hijri year."
        ),
        Occasion(
            id: "ashura", month: 1, day: 10, name: "Day of Ashura", arabicName: "يوم عاشوراء",
            note: "Fasting this day is a sunnah. Many also fast the 9th of Muharram. The real date depends on the moon sighting."
        ),
        Occasion(
            id: "isra_miraj", month: 7, day: 27, name: "Isra and Mi'raj", arabicName: "الإسراء والمعراج",
            note: "The Night Journey. This is the commonly observed date. The exact date is not established."
        ),
        Occasion(
            id: "mid_shaban", month: 8, day: 15, name: "Mid-Sha'ban", arabicName: "ليلة النصف من شعبان",
            note: "The night of 15 Sha'ban. The night begins at sunset on the evening before this date."
        ),
        Occasion(
            id: "ramadan_start", month: 9, day: 1, name: "First of Ramadan", arabicName: "بداية شهر رمضان",
            note: "The start of the month of fasting. The real start depends on the moon sighting."
        ),
        Occasion(
            id: "laylat_al_qadr", month: 9, day: 27, name: "Laylat al-Qadr", arabicName: "ليلة القدر",
            note: "Sought in the odd nights of the last ten nights of Ramadan. The 27th is the most widely observed. The night begins at sunset on the evening before this date."
        ),
        Occasion(
            id: "eid_al_fitr", month: 10, day: 1, name: "Eid al-Fitr", arabicName: "عيد الفطر",
            note: "The end of Ramadan. The Eid prayer is in the morning. The real date depends on the moon sighting."
        ),
        Occasion(
            id: "arafah", month: 12, day: 9, name: "Day of Arafah", arabicName: "يوم عرفة",
            note: "Fasting this day is a sunnah for those who are not on Hajj. The real date depends on the moon sighting."
        ),
        Occasion(
            id: "eid_al_adha", month: 12, day: 10, name: "Eid al-Adha", arabicName: "عيد الأضحى",
            note: "The Festival of Sacrifice. The Eid prayer is in the morning. The real date depends on the moon sighting."
        ),
        Occasion(
            id: "tashriq", month: tashriqMonth, day: tashriqFirstDay, name: "Days of Tashriq", arabicName: "أيام التشريق",
            note: "The 11th to the 13th of Dhu al-Hijjah. Fasting is not allowed on these days."
        )
    ]

    static var occasionCount: Int { occasions.count }

    private static func find(month: Int, day: Int) -> Occasion? {
        let isTashriq = month == tashriqMonth && (tashriqFirstDay...tashriqLastDay).contains(day)
        let lookupDay = isTashriq ? tashriqFirstDay : day
        return occasions.first { $0.month == month && $0.day == lookupDay }
    }

    static func occasionName(hijriMonth: Int, hijriDay: Int) -> String? {
        find(month: hijriMonth, day: hijriDay)?.name
    }

    static func upcoming(from now: Date, settings: AppSettings) -> [IslamicOccasion] {
        upcoming(
            from: now,
            timeZone: PrayerEngine.timeZone(of: settings.location),
            hijriOffsetDays: settings.hijriOffsetDays
        )
    }

    static func upcoming(from now: Date, timeZone: TimeZone, hijriOffsetDays: Int) -> [IslamicOccasion] {
        let calendar = PrayerEngine.gregorian(in: timeZone)
        let today = calendar.startOfDay(for: now)
        let labels = PrayerEngine.makeFormatter("MMM d, yyyy", timeZone: timeZone)
        var found: [IslamicOccasion] = []
        var seen: Set<String> = []
        for daysUntil in 0...scanDays where found.count < occasions.count {
            guard let day = calendar.date(byAdding: .day, value: daysUntil, to: today) else { continue }
            let hijri = PrayerEngine.hijriInfo(for: day, offsetDays: hijriOffsetDays, timeZone: timeZone)
            guard let occasion = find(month: hijri.month, day: hijri.day), seen.insert(occasion.id).inserted else {
                continue
            }
            found.append(IslamicOccasion(
                id: occasion.id,
                name: occasion.name,
                arabicName: occasion.arabicName,
                hijriMonth: hijri.month,
                hijriDay: hijri.day,
                hijriLabel: hijri.label,
                gregorianIso: PrayerEngine.dateIso(day, timeZone: timeZone),
                gregorianLabel: labels.string(from: day),
                daysUntil: daysUntil,
                isToday: daysUntil == 0,
                note: occasion.note
            ))
        }
        return found.sorted { $0.daysUntil < $1.daysUntil }
    }
}

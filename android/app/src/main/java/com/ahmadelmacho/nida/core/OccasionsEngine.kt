package com.ahmadelmacho.nida.core

import com.ahmadelmacho.nida.model.IslamicOccasion
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object OccasionsEngine {
    private const val SCAN_DAYS = 370L
    private const val TASHRIQ_MONTH = 12
    private const val TASHRIQ_FIRST_DAY = 11
    private const val TASHRIQ_LAST_DAY = 13

    private val GREGORIAN_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

    private data class Occasion(
        val id: String,
        val month: Int,
        val day: Int,
        val name: String,
        val arabicName: String,
        val note: String
    )

    private val OCCASIONS = listOf(
        Occasion(
            "islamic_new_year", 1, 1, "Islamic New Year", "رأس السنة الهجرية",
            "The first day of Muharram and of the Hijri year."
        ),
        Occasion(
            "ashura", 1, 10, "Day of Ashura", "يوم عاشوراء",
            "Fasting this day is a sunnah. Many also fast the 9th of Muharram. The real date depends on the moon sighting."
        ),
        Occasion(
            "isra_miraj", 7, 27, "Isra and Mi'raj", "الإسراء والمعراج",
            "The Night Journey. This is the commonly observed date. The exact date is not established."
        ),
        Occasion(
            "mid_shaban", 8, 15, "Mid-Sha'ban", "ليلة النصف من شعبان",
            "The night of 15 Sha'ban. The night begins at sunset on the evening before this date."
        ),
        Occasion(
            "ramadan_start", 9, 1, "First of Ramadan", "بداية شهر رمضان",
            "The start of the month of fasting. The real start depends on the moon sighting."
        ),
        Occasion(
            "laylat_al_qadr", 9, 27, "Laylat al-Qadr", "ليلة القدر",
            "Sought in the odd nights of the last ten nights of Ramadan. The 27th is the most widely observed. The night begins at sunset on the evening before this date."
        ),
        Occasion(
            "eid_al_fitr", 10, 1, "Eid al-Fitr", "عيد الفطر",
            "The end of Ramadan. The Eid prayer is in the morning. The real date depends on the moon sighting."
        ),
        Occasion(
            "arafah", 12, 9, "Day of Arafah", "يوم عرفة",
            "Fasting this day is a sunnah for those who are not on Hajj. The real date depends on the moon sighting."
        ),
        Occasion(
            "eid_al_adha", 12, 10, "Eid al-Adha", "عيد الأضحى",
            "The Festival of Sacrifice. The Eid prayer is in the morning. The real date depends on the moon sighting."
        ),
        Occasion(
            "tashriq", TASHRIQ_MONTH, TASHRIQ_FIRST_DAY, "Days of Tashriq", "أيام التشريق",
            "The 11th to the 13th of Dhu al-Hijjah. Fasting is not allowed on these days."
        )
    )

    private fun find(month: Int, day: Int): Occasion? {
        val isTashriq = month == TASHRIQ_MONTH && day in TASHRIQ_FIRST_DAY..TASHRIQ_LAST_DAY
        val lookupDay = if (isTashriq) TASHRIQ_FIRST_DAY else day
        return OCCASIONS.firstOrNull { it.month == month && it.day == lookupDay }
    }

    fun occasionForHijri(month: Int, day: Int): String? = find(month, day)?.name

    fun upcomingOccasions(
        today: LocalDate,
        hijriLookup: (LocalDate) -> HijriDate = PrayerEngine::hijri,
        limit: Int = OCCASIONS.size
    ): List<IslamicOccasion> {
        val wanted = limit.coerceIn(0, OCCASIONS.size)
        val found = mutableListOf<IslamicOccasion>()
        var daysUntil = 0L
        while (daysUntil <= SCAN_DAYS && found.size < wanted) {
            val date = today.plusDays(daysUntil)
            val hijri = hijriLookup(date)
            val occasion = find(hijri.month, hijri.day)
            if (occasion != null && found.none { it.id == occasion.id }) {
                found += IslamicOccasion(
                    id = occasion.id,
                    name = occasion.name,
                    arabicName = occasion.arabicName,
                    hijriMonth = hijri.month,
                    hijriDay = hijri.day,
                    hijriLabel = hijri.label(),
                    gregorianIso = date.toString(),
                    gregorianLabel = GREGORIAN_LABEL.format(date),
                    daysUntil = daysUntil,
                    isToday = daysUntil == 0L,
                    note = occasion.note
                )
            }
            daysUntil++
        }
        return found
    }
}

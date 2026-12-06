package com.ahmadelmacho.nida.core

import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.CalculationMethodId
import com.ahmadelmacho.nida.model.DaySchedule
import com.ahmadelmacho.nida.model.HighLatitudeRuleId
import com.ahmadelmacho.nida.model.LocationConfig
import com.ahmadelmacho.nida.model.MadhabId
import com.ahmadelmacho.nida.model.MonthDayRow
import com.ahmadelmacho.nida.model.MonthSchedule
import com.ahmadelmacho.nida.model.PrayerEntry
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.SolarPoint
import com.ahmadelmacho.nida.model.TimeFormat
import com.batoulapps.adhan2.CalculationMethod
import com.batoulapps.adhan2.CalculationParameters
import com.batoulapps.adhan2.Coordinates
import com.batoulapps.adhan2.HighLatitudeRule
import com.batoulapps.adhan2.Madhab
import com.batoulapps.adhan2.PrayerAdjustments
import com.batoulapps.adhan2.PrayerTimes
import com.batoulapps.adhan2.Qibla
import com.batoulapps.adhan2.data.DateComponents
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin

private val HIJRI_MONTHS = listOf(
    "Muharram", "Safar", "Rabi al-Awwal", "Rabi al-Thani", "Jumada al-Awwal", "Jumada al-Thani",
    "Rajab", "Shaban", "Ramadan", "Shawwal", "Dhu al-Qadah", "Dhu al-Hijjah"
)

private val HIJRI_MONTHS_SHORT = listOf(
    "Muh", "Saf", "Rab I", "Rab II", "Jum I", "Jum II", "Raj", "Sha", "Ram", "Shw", "Qad", "Hij"
)

private val HIJRI_MONTHS_ARABIC = listOf(
    "محرم", "صفر", "ربيع الأول", "ربيع الآخر", "جمادى الأولى", "جمادى الآخرة",
    "رجب", "شعبان", "رمضان", "شوال", "ذو القعدة", "ذو الحجة"
)

private fun arabicDigits(value: Int): String =
    value.toString().map { if (it.isDigit()) (0x0660 + (it - '0')).toChar() else it }.joinToString("")

@Serializable
data class HijriDate(val year: Int, val month: Int, val day: Int) {
    private val index: Int get() = month.coerceIn(1, 12) - 1
    val monthName: String get() = HIJRI_MONTHS[index]
    fun label(): String = "$day $monthName $year AH"
    fun shortLabel(): String = "$day ${HIJRI_MONTHS_SHORT[index]}"
    fun arabicLabel(): String = "${arabicDigits(day)} ${HIJRI_MONTHS_ARABIC[index]} ${arabicDigits(year)} هـ"
}

data class SalahMoment(val date: LocalDate, val id: PrayerId, val time: Instant)

object PrayerEngine {
    private const val TEHRAN_FAJR_ANGLE = 17.7
    private const val TEHRAN_ISHA_ANGLE = 14.0
    private const val TEHRAN_MAGHRIB_ANGLE = 4.5
    private const val HIJRI_MONTHS_AHEAD = 12
    private const val HIJRI_MAX_DRIFT_DAYS = 4.0
    private const val LUNAR_MONTH_DAYS = 29.530588
    private const val RAMADAN = 9
    private const val RAMADAN_ISHA_INTERVAL = 120
    private const val JULIAN_DAY_OF_EPOCH = 2_440_588L
    private const val HIJRI_URL = "https://api.aladhan.com/v1/gToHCalendar"

    private val COMPASS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    private val H12: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val H24: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val DAY_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.US)
    private val MONTH_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
    private val WEEKDAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", Locale.US)
    private val API_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.US)
    private val json = Json { ignoreUnknownKeys = true }

    private val hijriCache = ConcurrentHashMap<LocalDate, HijriDate>()

    @Volatile
    private var hijriCacheFile: File? = null

    private fun baseParameters(method: CalculationMethodId): CalculationParameters = when (method) {
        CalculationMethodId.UMM_AL_QURA -> CalculationMethod.UMM_AL_QURA.parameters
        CalculationMethodId.MUSLIM_WORLD_LEAGUE -> CalculationMethod.MUSLIM_WORLD_LEAGUE.parameters
        CalculationMethodId.NORTH_AMERICA -> CalculationMethod.NORTH_AMERICA.parameters
        CalculationMethodId.EGYPTIAN -> CalculationMethod.EGYPTIAN.parameters
        CalculationMethodId.KARACHI -> CalculationMethod.KARACHI.parameters
        CalculationMethodId.DUBAI -> CalculationMethod.DUBAI.parameters
        CalculationMethodId.QATAR -> CalculationMethod.QATAR.parameters
        CalculationMethodId.KUWAIT -> CalculationMethod.KUWAIT.parameters
        CalculationMethodId.SINGAPORE -> CalculationMethod.SINGAPORE.parameters
        CalculationMethodId.TURKEY -> CalculationMethod.TURKEY.parameters
        CalculationMethodId.TEHRAN -> CalculationParameters(
            fajrAngle = TEHRAN_FAJR_ANGLE,
            ishaAngle = TEHRAN_ISHA_ANGLE
        )
        CalculationMethodId.MOONSIGHTING -> CalculationMethod.MOON_SIGHTING_COMMITTEE.parameters
    }

    private fun highLatitudeRule(rule: HighLatitudeRuleId): HighLatitudeRule = when (rule) {
        HighLatitudeRuleId.MIDDLE_OF_THE_NIGHT -> HighLatitudeRule.MIDDLE_OF_THE_NIGHT
        HighLatitudeRuleId.SEVENTH_OF_THE_NIGHT -> HighLatitudeRule.SEVENTH_OF_THE_NIGHT
        HighLatitudeRuleId.TWILIGHT_ANGLE -> HighLatitudeRule.TWILIGHT_ANGLE
    }

    private fun javaInstant(time: kotlinx.datetime.Instant): Instant =
        Instant.ofEpochMilli(time.toEpochMilliseconds())

    private fun calculate(date: LocalDate, ramadan: Boolean, settings: AppSettings): List<Instant> {
        val offsets = PrayerId.entries.map { settings.rules[it]?.offsetMinutes ?: 0 }
        val coordinates = Coordinates(settings.location.latitude, settings.location.longitude)
        val components = DateComponents(date.year, date.monthValue, date.dayOfMonth)
        val rule = highLatitudeRule(settings.highLatitudeRule)
        val base = baseParameters(settings.method)
        val method = if (ramadan && settings.method == CalculationMethodId.UMM_AL_QURA) {
            base.copy(ishaInterval = RAMADAN_ISHA_INTERVAL)
        } else {
            base
        }
        val parameters = method.copy(
            madhab = if (settings.madhab == MadhabId.HANAFI) Madhab.HANAFI else Madhab.SHAFI,
            highLatitudeRule = rule,
            prayerAdjustments = PrayerAdjustments(
                fajr = offsets[0],
                sunrise = offsets[1],
                dhuhr = offsets[2],
                asr = offsets[3],
                maghrib = offsets[4],
                isha = offsets[5]
            )
        )
        val day = PrayerTimes(coordinates, components, parameters)
        val times = mutableListOf(day.fajr, day.sunrise, day.dhuhr, day.asr, day.maghrib, day.isha)
            .map(::javaInstant)
            .toMutableList()
        if (settings.method == CalculationMethodId.TEHRAN) {
            val twilight = PrayerTimes(
                coordinates,
                components,
                CalculationParameters(
                    ishaAngle = TEHRAN_MAGHRIB_ANGLE,
                    highLatitudeRule = rule,
                    prayerAdjustments = PrayerAdjustments(isha = offsets[4])
                )
            )
            times[4] = minOf(javaInstant(twilight.isha), times[5])
        }
        return times.toList()
    }

    fun prayerTimes(date: LocalDate, settings: AppSettings): List<Instant>? = runCatching {
        val ramadan = hijri(date).month == RAMADAN
        val first = calculate(date, ramadan, settings)
        val landed = first[2].atZone(zoneOf(settings.location)).toLocalDate()
        val shift = date.toEpochDay() - landed.toEpochDay()
        if (shift == 1L || shift == -1L) calculate(date.plusDays(shift), ramadan, settings) else first
    }.getOrNull()

    fun zoneOf(location: LocationConfig): ZoneId =
        runCatching { ZoneId.of(location.timezone) }.getOrElse { ZoneId.systemDefault() }

    fun today(settings: AppSettings, now: Instant = Instant.now()): LocalDate =
        now.atZone(zoneOf(settings.location)).toLocalDate()

    fun formatTime(time: Instant, zone: ZoneId, format: TimeFormat): String =
        (if (format == TimeFormat.H24) H24 else H12).format(time.atZone(zone))

    fun qiblaBearing(latitude: Double, longitude: Double): Double =
        runCatching { Qibla(Coordinates(latitude, longitude)).direction }
            .getOrDefault(0.0)
            .mod(360.0)

    fun qiblaCompass(degrees: Double): String =
        COMPASS[floor((degrees.mod(360.0) + 22.5) / 45.0).toInt() % 8]

    fun solarAltitude(time: Instant, latitude: Double, longitude: Double): Double {
        val utc = time.atZone(ZoneOffset.UTC)
        val hours = utc.hour + utc.minute / 60.0 + utc.second / 3600.0
        val gamma = 2.0 * PI / 365.0 * (utc.dayOfYear - 1.0 + (hours - 12.0) / 24.0)
        val equationOfTime = 229.18 * (
            0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) -
                0.014615 * cos(2.0 * gamma) - 0.040849 * sin(2.0 * gamma)
            )
        val declination = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) -
            0.006758 * cos(2.0 * gamma) + 0.000907 * sin(2.0 * gamma) -
            0.002697 * cos(3.0 * gamma) + 0.00148 * sin(3.0 * gamma)
        val trueSolarMinutes = hours * 60.0 + equationOfTime + 4.0 * longitude
        val hourAngle = Math.toRadians(trueSolarMinutes / 4.0 - 180.0)
        val phi = Math.toRadians(latitude)
        val sine = sin(phi) * sin(declination) + cos(phi) * cos(declination) * cos(hourAngle)
        return Math.toDegrees(asin(sine.coerceIn(-1.0, 1.0)))
    }

    fun solarCurve(date: LocalDate, zone: ZoneId, latitude: Double, longitude: Double): List<SolarPoint> {
        val midnight = date.atStartOfDay()
        return (0..1440 step 15).map { minutes ->
            val instant = midnight.plusMinutes(minutes.toLong()).atZone(zone).toInstant()
            val altitude = solarAltitude(instant, latitude, longitude)
            SolarPoint(minutes, (altitude * 100.0).roundToLong() / 100.0)
        }
    }

    fun hijriTabular(date: LocalDate): HijriDate {
        val julianDay = date.toEpochDay() + JULIAN_DAY_OF_EPOCH
        var l = julianDay - 1_948_440 + 10_632
        val n = (l - 1) / 10_631
        l = l - 10_631 * n + 354
        val j = ((10_985 - l) / 5_316) * ((50 * l) / 17_719) + (l / 5_670) * ((43 * l) / 15_238)
        l = l - ((30 - j) / 15) * ((17_719 * j) / 50) - (j / 16) * ((15_238 * j) / 43) + 29
        val month = (24 * l) / 709
        val day = l - (709 * month) / 24
        val year = 30 * n + j - 30
        return HijriDate(year.toInt(), month.toInt(), day.toInt())
    }

    fun hijri(date: LocalDate): HijriDate = hijriCache[date] ?: hijriTabular(date)

    private fun hijriOrdinal(hijri: HijriDate): Double =
        (hijri.year * 12 + hijri.month - 1) * LUNAR_MONTH_DAYS + hijri.day

    internal fun isPlausibleHijri(date: LocalDate, hijri: HijriDate): Boolean =
        hijri.day in 1..30 && hijri.month in 1..12 &&
            abs(hijriOrdinal(hijri) - hijriOrdinal(hijriTabular(date))) <= HIJRI_MAX_DRIFT_DAYS

    private fun follows(previous: HijriDate, current: HijriDate): Boolean {
        if (current.year == previous.year && current.month == previous.month) {
            return current.day == previous.day + 1
        }
        val rolled = if (previous.month == 12) {
            HijriDate(previous.year + 1, 1, 1)
        } else {
            HijriDate(previous.year, previous.month + 1, 1)
        }
        return previous.day in 29..30 && current == rolled
    }

    fun attachHijriCache(file: File) {
        hijriCacheFile = file
        val stored = runCatching {
            json.decodeFromString<Map<String, HijriDate>>(file.readText())
        }.getOrDefault(emptyMap())
        for ((key, value) in stored) {
            val date = runCatching { LocalDate.parse(key) }.getOrNull() ?: continue
            if (isPlausibleHijri(date, value)) {
                hijriCache[date] = value
            }
        }
    }

    internal fun clearHijriCache() {
        hijriCacheFile = null
        hijriCache.clear()
    }

    private fun missingHijriMonths(today: LocalDate): List<YearMonth> =
        (0..HIJRI_MONTHS_AHEAD)
            .map { YearMonth.from(today).plusMonths(it.toLong()) }
            .filter { !hijriCache.containsKey(it.atDay(1)) }

    fun hijriNeedsRefresh(today: LocalDate): Boolean = missingHijriMonths(today).isNotEmpty()

    private fun parseHijriDay(entry: JsonElement): Pair<LocalDate, HijriDate>? = runCatching {
        val root = entry.jsonObject
        val gregorian = root.getValue("gregorian").jsonObject.getValue("date").jsonPrimitive.content
        val hijri = root.getValue("hijri").jsonObject
        val date = LocalDate.parse(gregorian, API_DATE)
        val official = HijriDate(
            year = hijri.getValue("year").jsonPrimitive.content.toInt(),
            month = hijri.getValue("month").jsonObject.getValue("number").jsonPrimitive.int,
            day = hijri.getValue("day").jsonPrimitive.content.toInt()
        )
        if (isPlausibleHijri(date, official)) date to official else null
    }.getOrNull()

    internal fun parseHijriMonth(body: String, month: YearMonth): List<Pair<LocalDate, HijriDate>>? {
        val entries = runCatching {
            json.parseToJsonElement(body).jsonObject.getValue("data").jsonArray
        }.getOrNull() ?: return null
        val days = entries.map { parseHijriDay(it) ?: return null }
        val expected = (1..month.lengthOfMonth()).map { month.atDay(it) }
        val continuous = days.zipWithNext().all { (previous, current) -> follows(previous.second, current.second) }
        return if (days.map { it.first } == expected && continuous) days else null
    }

    fun refreshHijriOnline(today: LocalDate): Boolean {
        var changed = false
        for (month in missingHijriMonths(today)) {
            val url = "$HIJRI_URL/${month.monthValue}/${month.year}?calendarMethod=UAQ"
            val days = runCatching { parseHijriMonth(Http.getText(url), month) }.getOrNull() ?: continue
            hijriCache.putAll(days)
            changed = true
        }
        val file = hijriCacheFile
        if (changed && file != null) {
            val snapshot = hijriCache.entries.associate { it.key.toString() to it.value }.toSortedMap()
            runCatching {
                AtomicFile.write(file, json.encodeToString<Map<String, HijriDate>>(snapshot))
            }
        }
        return changed
    }

    private fun entry(
        id: PrayerId,
        time: Instant,
        date: LocalDate,
        zone: ZoneId,
        format: TimeFormat,
        now: Instant,
        muted: Set<String>,
        isNext: Boolean
    ): PrayerEntry = PrayerEntry(
        id = id,
        name = id.displayName,
        arabicName = id.arabicName,
        timestampMs = time.toEpochMilli(),
        minutesFromMidnight = time.atZone(zone).toLocalTime().toSecondOfDay() / 60.0,
        formattedTime = formatTime(time, zone, format),
        isPast = !time.isAfter(now),
        isNext = isNext,
        isMuted = muteKey(date.toString(), id) in muted
    )

    private fun nearbyDays(settings: AppSettings, today: LocalDate): List<Pair<LocalDate, List<Instant>>> =
        listOf(today.minusDays(1), today, today.plusDays(1)).mapNotNull { date ->
            prayerTimes(date, settings)?.let { date to it }
        }

    private fun earliestSalah(days: List<Pair<LocalDate, List<Instant>>>, now: Instant): SalahMoment? =
        days.flatMap { (date, times) ->
            PrayerId.entries.mapIndexed { index, id -> SalahMoment(date, id, times[index]) }
        }
            .filter { it.id != PrayerId.SUNRISE && it.time.isAfter(now) }
            .minByOrNull { it.time }

    fun nextSalah(settings: AppSettings, now: Instant = Instant.now()): SalahMoment? =
        earliestSalah(nearbyDays(settings, today(settings, now)), now)

    fun muteTarget(settings: AppSettings, prayer: PrayerId, now: Instant = Instant.now()): LocalDate? {
        val next = nextSalah(settings, now)
        if (next != null && next.id == prayer) {
            return next.date
        }
        val today = today(settings, now)
        val time = prayerTimes(today, settings)?.get(prayer.ordinal) ?: return null
        return if (time.isAfter(now)) today else null
    }

    fun buildDaySchedule(
        settings: AppSettings,
        now: Instant = Instant.now(),
        muted: Set<String> = emptySet()
    ): DaySchedule? {
        val zone = zoneOf(settings.location)
        val localNow = now.atZone(zone)
        val today = localNow.toLocalDate()
        val days = nearbyDays(settings, today)
        val times = days.firstOrNull { it.first == today }?.second ?: return null
        val next = earliestSalah(days, now)
        val prayers = PrayerId.entries.mapIndexed { index, id ->
            val isNext = next != null && next.date == today && next.id == id
            entry(id, times[index], today, zone, settings.timeFormat, now, muted, isNext)
        }
        val nextPrayer = next?.let {
            entry(it.id, it.time, it.date, zone, settings.timeFormat, now, muted, true)
        }
        val secondsToNext = nextPrayer
            ?.let { ceil((it.timestampMs - now.toEpochMilli()) / 1000.0).toLong() }
            ?: 0L
        val hijriDate = hijri(today)
        val qibla = qiblaBearing(settings.location.latitude, settings.location.longitude)
        return DaySchedule(
            dateIso = today.toString(),
            gregorianLabel = DAY_LABEL.format(today),
            hijriLabel = hijriDate.label(),
            hijriArabic = hijriDate.arabicLabel(),
            qiblaDegrees = (qibla * 10.0).roundToLong() / 10.0,
            qiblaCompass = qiblaCompass(qibla),
            nowMinutes = localNow.toLocalTime().toSecondOfDay() / 60.0,
            prayers = prayers,
            nextPrayer = nextPrayer,
            secondsToNext = secondsToNext,
            solarCurve = solarCurve(today, zone, settings.location.latitude, settings.location.longitude)
        )
    }

    fun buildMonthSchedule(
        year: Int,
        month: Int,
        settings: AppSettings,
        today: LocalDate = today(settings)
    ): MonthSchedule? {
        val yearMonth = runCatching { YearMonth.of(year, month) }.getOrNull() ?: return null
        val zone = zoneOf(settings.location)
        val days = (1..yearMonth.lengthOfMonth()).map { dayNumber ->
            val date = yearMonth.atDay(dayNumber)
            val labels = prayerTimes(date, settings)
                ?.map { formatTime(it, zone, settings.timeFormat) }
                ?: List(6) { "-" }
            val hijriDate = hijri(date)
            MonthDayRow(
                dateIso = date.toString(),
                dayNumber = dayNumber,
                weekdayShort = WEEKDAY.format(date),
                hijriShort = hijriDate.shortLabel(),
                fajr = labels[0],
                sunrise = labels[1],
                dhuhr = labels[2],
                asr = labels[3],
                maghrib = labels[4],
                isha = labels[5],
                isToday = date == today,
                occasion = OccasionsEngine.occasionForHijri(hijriDate.month, hijriDate.day)
            )
        }
        val start = hijri(yearMonth.atDay(1))
        val end = hijri(yearMonth.atEndOfMonth())
        val hijriSpan = when {
            start.year != end.year -> "${start.monthName} ${start.year} - ${end.monthName} ${end.year}"
            start.month != end.month -> "${start.monthName} - ${end.monthName} ${end.year}"
            else -> "${start.monthName} ${end.year}"
        }
        return MonthSchedule(
            year = year,
            month = month,
            monthLabel = MONTH_LABEL.format(yearMonth),
            hijriSpan = hijriSpan,
            days = days
        )
    }
}

package com.ahmadelmacho.nida.core

import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.TimeFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

data class PrayerSummary(val id: PrayerId, val name: String, val time: String)

data class PrayerWindow(
    val prevName: String,
    val prevTime: String,
    val nextPrayerId: PrayerId,
    val nextName: String,
    val nextTime: String,
    val remainingSeconds: Long,
    val progressPermille: Int,
    val hijriHeader: String,
    val expandedHeader: String,
    val nextBoundaryMs: Long,
    val prayersSummary: List<PrayerSummary>
)

object OngoingPrayerWindow {
    private val H12: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm", Locale.US)
    private val H24: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val WEEKDAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", Locale.US)

    fun compute(
        settings: AppSettings,
        nowMs: Long,
        zone: ZoneId = PrayerEngine.zoneOf(settings.location),
        timesFor: (LocalDate) -> List<Instant>? = { PrayerEngine.prayerTimes(it, settings) }
    ): PrayerWindow? {
        val now = Instant.ofEpochMilli(nowMs)
        val today = now.atZone(zone).toLocalDate()
        val todayTimes = timesFor(today) ?: return null
        val adjacent = when {
            now.isBefore(todayTimes[PrayerId.FAJR.ordinal]) -> today.minusDays(1)
            !now.isBefore(todayTimes[PrayerId.ISHA.ordinal]) -> today.plusDays(1)
            else -> null
        }
        val days = listOfNotNull(
            today to todayTimes,
            adjacent?.let { it to (timesFor(it) ?: return null) }
        )
        val moments = days
            .flatMap { (date, times) -> PrayerId.obligatory.map { SalahMoment(date, it, times[it.ordinal]) } }
            .sortedBy { it.time }
        val prev = moments.lastOrNull { !it.time.isAfter(now) } ?: return null
        val next = moments.firstOrNull { it.time.isAfter(now) } ?: return null
        val format = if (settings.timeFormat == TimeFormat.H24) H24 else H12
        val prevMs = prev.time.toEpochMilli()
        val nextMs = next.time.toEpochMilli()
        val shown = days.first { it.first == next.date }.second
        val hijriHeader = hijriLabel(today)
        return PrayerWindow(
            prevName = prev.id.displayName,
            prevTime = format.format(prev.time.atZone(zone)),
            nextPrayerId = next.id,
            nextName = next.id.displayName,
            nextTime = format.format(next.time.atZone(zone)),
            remainingSeconds = ceil((nextMs - nowMs) / 1000.0).toLong(),
            progressPermille = ((nowMs - prevMs).toDouble() / (nextMs - prevMs).coerceAtLeast(1L) * 1000.0)
                .roundToInt()
                .coerceIn(0, 1000),
            hijriHeader = hijriHeader,
            expandedHeader = if (next.date.isAfter(today)) "Tomorrow · ${hijriLabel(next.date)}" else hijriHeader,
            nextBoundaryMs = nextMs,
            prayersSummary = PrayerId.obligatory.map {
                PrayerSummary(it, it.displayName, format.format(shown[it.ordinal].atZone(zone)))
            }
        )
    }

    private fun hijriLabel(date: LocalDate): String {
        val hijri = PrayerEngine.hijri(date)
        return "${WEEKDAY.format(date)} ${hijri.day} ${hijri.monthName} ${hijri.year}"
    }

    fun formatCountdown(remainingSeconds: Long): String {
        if (remainingSeconds < 60) {
            return "<1M"
        }
        val minutes = remainingSeconds / 60
        return if (minutes < 60) "${minutes}M" else "%dH %02dM".format(Locale.US, minutes / 60, minutes % 60)
    }
}

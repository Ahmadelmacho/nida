package com.ahmadelmacho.nida

import com.ahmadelmacho.nida.core.OngoingPrayerWindow
import com.ahmadelmacho.nida.core.PrayerEngine
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.CalculationMethodId
import com.ahmadelmacho.nida.model.LocationConfig
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.TimeFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class OngoingPrayerWindowTest {
    private val dubai = LocationConfig("Dubai", "United Arab Emirates", 25.2048, 55.2708, "Asia/Dubai")
    private val zone = ZoneId.of(dubai.timezone)
    private val config = AppSettings(location = dubai, method = CalculationMethodId.MUSLIM_WORLD_LEAGUE)
    private val date = LocalDate.of(2026, 12, 6)
    private val today = PrayerEngine.prayerTimes(date, config)!!
    private val clock = DateTimeFormatter.ofPattern("h:mm", Locale.US)

    private fun label(time: Instant): String = clock.format(time.atZone(zone))

    private fun window(now: Instant) = OngoingPrayerWindow.compute(config, now.toEpochMilli(), zone)!!

    @Test
    fun midDayWindowRunsFromDhuhrToAsr() {
        val dhuhr = today[PrayerId.DHUHR.ordinal]
        val asr = today[PrayerId.ASR.ordinal]
        val half = Duration.between(dhuhr, asr).dividedBy(2)
        val result = window(dhuhr.plus(half))
        assertEquals("Dhuhr", result.prevName)
        assertEquals(label(dhuhr), result.prevTime)
        assertEquals(PrayerId.ASR, result.nextPrayerId)
        assertEquals("Asr", result.nextName)
        assertEquals(label(asr), result.nextTime)
        assertEquals(500, result.progressPermille)
        assertEquals(half.seconds, result.remainingSeconds)
        assertEquals(PrayerId.obligatory, result.prayersSummary.map { it.id })
        assertEquals(today[PrayerId.MAGHRIB.ordinal].let(::label), result.prayersSummary[3].time)
    }

    @Test
    fun sunriseIsNeverAnEndOfTheWindow() {
        val result = window(today[PrayerId.SUNRISE.ordinal].plusSeconds(60))
        assertEquals("Fajr", result.prevName)
        assertEquals(PrayerId.DHUHR, result.nextPrayerId)
    }

    @Test
    fun beforeFajrTheWindowRunsFromYesterdaysIsha() {
        val yesterday = PrayerEngine.prayerTimes(date.minusDays(1), config)!!
        val now = date.atTime(0, 30).atZone(zone).toInstant()
        val result = window(now)
        assertEquals("Isha", result.prevName)
        assertEquals(label(yesterday[PrayerId.ISHA.ordinal]), result.prevTime)
        assertEquals(PrayerId.FAJR, result.nextPrayerId)
        assertEquals(label(today[PrayerId.FAJR.ordinal]), result.nextTime)
        assertEquals(Duration.between(now, today[PrayerId.FAJR.ordinal]).seconds, result.remainingSeconds)
        assertTrue(result.progressPermille in 1..999)
        assertEquals(label(today[PrayerId.ISHA.ordinal]), result.prayersSummary.last().time)
    }

    @Test
    fun afterIshaTheWindowRunsToTomorrowsFajr() {
        val tomorrow = PrayerEngine.prayerTimes(date.plusDays(1), config)!!
        val now = today[PrayerId.ISHA.ordinal].plusSeconds(60)
        val result = window(now)
        assertEquals("Isha", result.prevName)
        assertEquals(label(today[PrayerId.ISHA.ordinal]), result.prevTime)
        assertEquals(PrayerId.FAJR, result.nextPrayerId)
        assertEquals(label(tomorrow[PrayerId.FAJR.ordinal]), result.nextTime)
        assertEquals(Duration.between(now, tomorrow[PrayerId.FAJR.ordinal]).seconds, result.remainingSeconds)
        assertEquals(label(tomorrow[PrayerId.FAJR.ordinal]), result.prayersSummary.first().time)
    }

    @Test
    fun progressStaysInsideItsBounds() {
        var now = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        while (now.isBefore(end)) {
            val result = OngoingPrayerWindow.compute(config, now.toEpochMilli(), zone)
            assertNotNull(now.toString(), result)
            assertTrue(now.toString(), result!!.progressPermille in 0..1000)
            assertTrue(now.toString(), result.remainingSeconds > 0)
            now = now.plus(Duration.ofMinutes(7))
        }
        val asr = today[PrayerId.ASR.ordinal]
        val atStart = window(asr)
        assertEquals("Asr", atStart.prevName)
        assertEquals(0, atStart.progressPermille)
        val atEnd = window(asr.minusMillis(1))
        assertEquals(PrayerId.ASR, atEnd.nextPrayerId)
        assertEquals(1000, atEnd.progressPermille)
        assertEquals(1L, atEnd.remainingSeconds)
    }

    @Test
    fun countdownIsFormattedInHoursAndMinutes() {
        assertEquals("1H 01M", OngoingPrayerWindow.formatCountdown(3660))
        assertEquals("1H 01M", OngoingPrayerWindow.formatCountdown(3719))
        assertEquals("2H 00M", OngoingPrayerWindow.formatCountdown(7200))
        assertEquals("12H 05M", OngoingPrayerWindow.formatCountdown(43_500))
        assertEquals("45M", OngoingPrayerWindow.formatCountdown(2700))
        assertEquals("59M", OngoingPrayerWindow.formatCountdown(3599))
        assertEquals("1M", OngoingPrayerWindow.formatCountdown(60))
        assertEquals("<1M", OngoingPrayerWindow.formatCountdown(59))
        assertEquals("<1M", OngoingPrayerWindow.formatCountdown(0))
    }

    @Test
    fun hijriHeaderHasTheWeekdayAndNoEraSuffix() {
        val hijri = PrayerEngine.hijri(date)
        val result = window(today[PrayerId.DHUHR.ordinal].plusSeconds(60))
        assertEquals("Sun ${hijri.day} ${hijri.monthName} ${hijri.year}", result.hijriHeader)
        assertFalse(result.hijriHeader.endsWith("AH"))
    }

    @Test
    fun twentyFourHourClockIsUsedWhenSelected() {
        val result = OngoingPrayerWindow.compute(
            config.copy(timeFormat = TimeFormat.H24),
            today[PrayerId.MAGHRIB.ordinal].plusSeconds(60).toEpochMilli(),
            zone
        )!!
        val expected = DateTimeFormatter.ofPattern("HH:mm", Locale.US).format(today[PrayerId.ISHA.ordinal].atZone(zone))
        assertEquals(expected, result.nextTime)
        assertTrue(result.prevTime.startsWith("1"))
    }

    @Test
    fun missingAdjacentPolarDayGivesNoWindow() {
        val withoutDay = { missing: LocalDate ->
            { day: LocalDate -> if (day == missing) null else PrayerEngine.prayerTimes(day, config) }
        }
        val beforeFajr = date.atTime(0, 30).atZone(zone).toInstant().toEpochMilli()
        val afterIsha = today[PrayerId.ISHA.ordinal].plusSeconds(60).toEpochMilli()
        val midDay = today[PrayerId.DHUHR.ordinal].plusSeconds(60).toEpochMilli()
        assertNull(OngoingPrayerWindow.compute(config, beforeFajr, zone, withoutDay(date.minusDays(1))))
        assertNull(OngoingPrayerWindow.compute(config, afterIsha, zone, withoutDay(date.plusDays(1))))
        assertNull(OngoingPrayerWindow.compute(config, midDay, zone, withoutDay(date)))
        assertNotNull(OngoingPrayerWindow.compute(config, midDay, zone, withoutDay(date.plusDays(1))))
        assertNotNull(OngoingPrayerWindow.compute(config, beforeFajr, zone, withoutDay(date.plusDays(1))))
    }

    @Test
    fun afterIshaTheExpandedHeaderSaysTomorrow() {
        val hijri = PrayerEngine.hijri(date)
        val next = PrayerEngine.hijri(date.plusDays(1))
        val compact = "Sun ${hijri.day} ${hijri.monthName} ${hijri.year}"
        val late = window(today[PrayerId.ISHA.ordinal].plusSeconds(60))
        assertEquals(compact, late.hijriHeader)
        assertEquals("Tomorrow · Mon ${next.day} ${next.monthName} ${next.year}", late.expandedHeader)
        val early = window(today[PrayerId.DHUHR.ordinal].plusSeconds(60))
        assertEquals(compact, early.expandedHeader)
        val beforeFajr = window(date.atTime(0, 30).atZone(zone).toInstant())
        assertEquals(compact, beforeFajr.expandedHeader)
    }

    @Test
    fun widgetRefreshBoundaryIsTheNextPrayerTime() {
        val tomorrow = PrayerEngine.prayerTimes(date.plusDays(1), config)!!
        val asr = today[PrayerId.ASR.ordinal]
        assertEquals(asr.toEpochMilli(), window(asr.minusSeconds(90)).nextBoundaryMs)
        assertEquals(today[PrayerId.MAGHRIB.ordinal].toEpochMilli(), window(asr).nextBoundaryMs)
        assertEquals(
            today[PrayerId.DHUHR.ordinal].toEpochMilli(),
            window(today[PrayerId.SUNRISE.ordinal].plusSeconds(60)).nextBoundaryMs
        )
        assertEquals(
            tomorrow[PrayerId.FAJR.ordinal].toEpochMilli(),
            window(today[PrayerId.ISHA.ordinal].plusSeconds(60)).nextBoundaryMs
        )
    }
}

package com.ahmadelmacho.nida

import com.ahmadelmacho.nida.core.HijriDate
import com.ahmadelmacho.nida.core.PrayerEngine
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.CalculationMethodId
import com.ahmadelmacho.nida.model.HighLatitudeRuleId
import com.ahmadelmacho.nida.model.LocationConfig
import com.ahmadelmacho.nida.model.MadhabId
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
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

class PrayerEngineTest {
    private val dubai = LocationConfig("Dubai", "United Arab Emirates", 25.2048, 55.2708, "Asia/Dubai")
    private val london = LocationConfig("London", "United Kingdom", 51.5074, -0.1278, "Europe/London")
    private val newYork = LocationConfig("New York", "United States", 40.7128, -74.0060, "America/New_York")
    private val tokyo = LocationConfig("Tokyo", "Japan", 35.6762, 139.6503, "Asia/Tokyo")
    private val cities = listOf(dubai, london, newYork, tokyo)
    private val dates = listOf(
        LocalDate.of(2026, 12, 6),
        LocalDate.of(2026, 3, 29),
        LocalDate.of(2026, 6, 21),
        LocalDate.of(2026, 9, 23),
        LocalDate.of(2027, 1, 1)
    )

    private fun settings(
        location: LocationConfig,
        method: CalculationMethodId = CalculationMethodId.MUSLIM_WORLD_LEAGUE,
        madhab: MadhabId = MadhabId.SHAFI
    ) = AppSettings(location = location, method = method, madhab = madhab)

    private fun at(location: LocationConfig, date: LocalDate, hour: Int, minute: Int = 0): Instant =
        date.atTime(hour, minute).atZone(ZoneId.of(location.timezone)).toInstant()

    @Test
    fun timesAreInOrderInFourCitiesForEveryMethod() {
        for (city in cities) {
            for (method in CalculationMethodId.entries) {
                for (date in dates) {
                    val label = "${city.city} $method $date"
                    val times = PrayerEngine.prayerTimes(date, settings(city, method))
                    assertNotNull(label, times)
                    assertEquals(label, 6, times!!.size)
                    for (index in 1 until times.size) {
                        assertTrue("$label ${PrayerId.entries[index]}", times[index].isAfter(times[index - 1]))
                    }
                    val zone = ZoneId.of(city.timezone)
                    assertEquals(label, date, times[2].atZone(zone).toLocalDate())
                }
            }
        }
    }

    @Test
    fun everyHighLatitudeRuleGivesOrderedTimesInLondonSummer() {
        for (rule in HighLatitudeRuleId.entries) {
            val times = PrayerEngine.prayerTimes(
                LocalDate.of(2026, 6, 21),
                settings(london).copy(highLatitudeRule = rule)
            )
            assertNotNull(rule.name, times)
            for (index in 1 until times!!.size) {
                assertTrue(rule.name, times[index].isAfter(times[index - 1]))
            }
        }
    }

    @Test
    fun sunriseIsNeverTheNextPrayer() {
        for (city in cities) {
            val config = settings(city)
            val date = LocalDate.of(2026, 12, 6)
            var now = at(city, date, 0)
            val end = at(city, date.plusDays(1), 0)
            while (now.isBefore(end)) {
                val next = PrayerEngine.nextSalah(config, now)
                assertNotNull(city.city, next)
                assertFalse(city.city, next!!.id == PrayerId.SUNRISE)
                assertTrue(city.city, next.time.isAfter(now))
                assertTrue(city.city, Duration.between(now, next.time) < Duration.ofHours(12))
                val schedule = PrayerEngine.buildDaySchedule(config, now)!!
                assertEquals(PrayerId.entries.toList(), schedule.prayers.map { it.id })
                assertEquals(next.id, schedule.nextPrayer!!.id)
                assertEquals(next.time.toEpochMilli(), schedule.nextPrayer!!.timestampMs)
                assertTrue(schedule.nextPrayer!!.isNext)
                assertTrue(schedule.secondsToNext > 0)
                assertTrue(schedule.prayers.count { it.isNext } <= 1)
                assertFalse(schedule.prayers.first { it.id == PrayerId.SUNRISE }.isNext)
                now = now.plus(Duration.ofMinutes(7))
            }
        }
    }

    @Test
    fun afterFajrTheNextPrayerIsDhuhrAndAfterIshaItIsTomorrowsFajr() {
        val config = settings(dubai)
        val date = LocalDate.of(2026, 12, 6)
        val times = PrayerEngine.prayerTimes(date, config)!!
        val afterFajr = PrayerEngine.buildDaySchedule(config, times[0].plusSeconds(60))!!
        assertEquals(PrayerId.DHUHR, afterFajr.nextPrayer!!.id)
        assertTrue(afterFajr.prayers.first { it.id == PrayerId.DHUHR }.isNext)
        assertTrue(afterFajr.prayers.first { it.id == PrayerId.FAJR }.isPast)

        val afterIsha = PrayerEngine.buildDaySchedule(config, times[5].plusSeconds(60))!!
        val tomorrow = PrayerEngine.prayerTimes(date.plusDays(1), config)!!
        assertEquals(PrayerId.FAJR, afterIsha.nextPrayer!!.id)
        assertEquals(tomorrow[0].toEpochMilli(), afterIsha.nextPrayer!!.timestampMs)
        assertEquals(date.toString(), afterIsha.dateIso)
        assertTrue(afterIsha.prayers.none { it.isNext })

        val beforeFajr = PrayerEngine.buildDaySchedule(config, at(dubai, date, 0, 30))!!
        assertEquals(times[0].toEpochMilli(), beforeFajr.nextPrayer!!.timestampMs)
        assertTrue(beforeFajr.prayers.first { it.id == PrayerId.FAJR }.isNext)
    }

    private fun greatCircleBearing(location: LocationConfig): Double {
        val kaabaLatitude = Math.toRadians(21.4225)
        val phi = Math.toRadians(location.latitude)
        val delta = Math.toRadians(39.8262 - location.longitude)
        val bearing = Math.toDegrees(atan2(sin(delta), cos(phi) * tan(kaabaLatitude) - sin(phi) * cos(delta)))
        return (bearing + 360.0) % 360.0
    }

    @Test
    fun qiblaBearingIsAccurate() {
        for (city in cities) {
            val bearing = PrayerEngine.qiblaBearing(city.latitude, city.longitude)
            assertEquals(city.city, greatCircleBearing(city), bearing, 0.05)
        }
        assertEquals(58.48, PrayerEngine.qiblaBearing(newYork.latitude, newYork.longitude), 0.3)
        assertEquals(118.99, PrayerEngine.qiblaBearing(london.latitude, london.longitude), 0.3)
        assertEquals(293.0, PrayerEngine.qiblaBearing(tokyo.latitude, tokyo.longitude), 0.5)
        assertEquals(258.2, PrayerEngine.qiblaBearing(dubai.latitude, dubai.longitude), 0.5)
    }

    @Test
    fun qiblaCompassHasEightCleanPoints() {
        val expected = mapOf(
            0.0 to "N", 22.4 to "N", 22.5 to "NE", 45.0 to "NE", 90.0 to "E", 135.0 to "SE",
            180.0 to "S", 225.0 to "SW", 270.0 to "W", 315.0 to "NW", 337.4 to "NW", 337.5 to "N",
            359.9 to "N", 360.0 to "N", 58.48 to "NE", 118.99 to "SE", 293.0 to "NW", 258.2 to "W"
        )
        for ((degrees, point) in expected) {
            assertEquals(degrees.toString(), point, PrayerEngine.qiblaCompass(degrees))
        }
        val schedule = PrayerEngine.buildDaySchedule(settings(dubai), at(dubai, dates[0], 10))!!
        assertEquals("W", schedule.qiblaCompass)
        assertTrue(schedule.qiblaCompass.none { it.isDigit() })
        assertEquals(258.2, schedule.qiblaDegrees, 0.5)
    }

    @Test
    fun hanafiAsrIsLaterThanShafiAsr() {
        for (city in cities) {
            for (date in dates) {
                val shafi = PrayerEngine.prayerTimes(date, settings(city, madhab = MadhabId.SHAFI))!!
                val hanafi = PrayerEngine.prayerTimes(date, settings(city, madhab = MadhabId.HANAFI))!!
                assertTrue("${city.city} $date", hanafi[3].isAfter(shafi[3]))
                assertTrue("${city.city} $date", hanafi[3].isBefore(hanafi[4]))
                assertEquals(shafi[2], hanafi[2])
            }
        }
    }

    @Test
    fun solarCurveIsUpAtNoonAndDownAtMidnight() {
        val days = dates + listOf(LocalDate.of(2026, 3, 8), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 10, 25))
        for (city in cities) {
            for (date in days) {
                val label = "${city.city} $date"
                val curve = PrayerEngine.solarCurve(date, ZoneId.of(city.timezone), city.latitude, city.longitude)
                assertEquals(label, 97, curve.size)
                assertEquals(label, (0..1440 step 15).toList(), curve.map { it.minutes })
                assertTrue(label, curve.all { it.altitudeDeg.isFinite() && abs(it.altitudeDeg) <= 90.0 })
                assertTrue(label, curve.first { it.minutes == 720 }.altitudeDeg > 0.0)
                assertTrue(label, curve.first { it.minutes == 0 }.altitudeDeg < 0.0)
                assertTrue(label, curve.last().altitudeDeg < 0.0)
                val peak = curve.maxByOrNull { it.altitudeDeg }!!
                assertTrue(label, peak.minutes in 600..840)
            }
        }
    }

    @Test
    fun solarCurveFollowsTheLocalClockAcrossDaylightSaving() {
        val date = LocalDate.of(2026, 3, 29)
        val zone = ZoneId.of(london.timezone)
        val curve = PrayerEngine.solarCurve(date, zone, london.latitude, london.longitude)
        val noon = date.atTime(12, 0).atZone(zone).toInstant()
        val expected = PrayerEngine.solarAltitude(noon, london.latitude, london.longitude)
        assertEquals(expected, curve.first { it.minutes == 720 }.altitudeDeg, 0.01)
        val schedule = PrayerEngine.buildDaySchedule(settings(london), noon)!!
        assertEquals(720.0, schedule.nowMinutes, 0.001)
        assertEquals(97, schedule.solarCurve.size)
    }

    @Test
    fun offsetsMoveOnlyTheirOwnPrayer() {
        val date = LocalDate.of(2026, 12, 6)
        val base = settings(dubai)
        val plain = PrayerEngine.prayerTimes(date, base)!!
        val rules = base.rules.toMutableMap()
        rules[PrayerId.DHUHR] = rules.getValue(PrayerId.DHUHR).copy(offsetMinutes = 10)
        rules[PrayerId.FAJR] = rules.getValue(PrayerId.FAJR).copy(offsetMinutes = -7)
        val shifted = PrayerEngine.prayerTimes(date, base.copy(rules = rules))!!
        assertEquals(plain[2].plus(Duration.ofMinutes(10)), shifted[2])
        assertEquals(plain[0].minus(Duration.ofMinutes(7)), shifted[0])
        for (index in listOf(1, 3, 4, 5)) {
            assertEquals(plain[index], shifted[index])
        }
        val schedule = PrayerEngine.buildDaySchedule(base.copy(rules = rules), at(dubai, date, 9))!!
        assertEquals(shifted[2].toEpochMilli(), schedule.prayers[2].timestampMs)
    }

    @Test
    fun tehranMaghribIsAfterSunsetAndBeforeIsha() {
        val date = LocalDate.of(2026, 12, 6)
        val tehran = PrayerEngine.prayerTimes(date, settings(dubai, CalculationMethodId.TEHRAN))!!
        val karachi = PrayerEngine.prayerTimes(date, settings(dubai, CalculationMethodId.KARACHI))!!
        assertTrue(tehran[4].isAfter(karachi[4]))
        assertTrue(Duration.between(karachi[4], tehran[4]) < Duration.ofMinutes(40))
        assertTrue(tehran[4].isBefore(tehran[5]))
    }

    @Test
    fun timesAreFormattedInBothClockStyles() {
        val time = at(dubai, LocalDate.of(2026, 12, 6), 17, 5)
        val zone = ZoneId.of(dubai.timezone)
        assertEquals("5:05 PM", PrayerEngine.formatTime(time, zone, TimeFormat.H12))
        assertEquals("17:05", PrayerEngine.formatTime(time, zone, TimeFormat.H24))
    }

    @Test
    fun tabularHijriDatesAreCorrect() {
        assertEquals(HijriDate(1, 1, 1), PrayerEngine.hijriTabular(LocalDate.of(622, 7, 19)))
        assertEquals(HijriDate(1420, 9, 24), PrayerEngine.hijriTabular(LocalDate.of(2000, 1, 1)))
        var previous = PrayerEngine.hijriTabular(LocalDate.of(2026, 1, 1))
        for (offset in 1L..800L) {
            val current = PrayerEngine.hijriTabular(LocalDate.of(2026, 1, 1).plusDays(offset))
            val sameMonth = current == previous.copy(day = previous.day + 1)
            val newMonth = current.day == 1 && previous.day in 29..30 &&
                (current.month == previous.month + 1 || (current.month == 1 && previous.month == 12))
            assertTrue("$previous then $current", sameMonth || newMonth)
            previous = current
        }
        val date = PrayerEngine.hijriTabular(LocalDate.of(2026, 12, 6))
        assertEquals(1448, date.year)
        assertTrue(date.label().endsWith("1448 AH"))
        assertTrue(date.arabicLabel().endsWith("هـ"))
        assertFalse(date.shortLabel().isBlank())
    }

    private fun hijriBody(
        month: YearMonth,
        skipDay: Int? = null,
        shiftDays: Long = 0,
        official: (LocalDate) -> HijriDate = { PrayerEngine.hijriTabular(it.plusDays(shiftDays)) }
    ): String {
        val days = (1..month.lengthOfMonth()).filter { it != skipDay }.joinToString(",") { day ->
            val date = month.atDay(day)
            val hijri = official(date)
            val gregorian = "%02d-%02d-%04d".format(day, month.monthValue, month.year)
            """{"hijri":{"date":"x","day":"${hijri.day}","month":{"number":${hijri.month},"en":"x"},"year":"${hijri.year}"},"gregorian":{"date":"$gregorian"}}"""
        }
        return """{"code":200,"status":"OK","data":[$days]}"""
    }

    @Test
    fun officialHijriMonthsAreParsedAndChecked() {
        val month = YearMonth.of(2027, 2)
        val parsed = PrayerEngine.parseHijriMonth(hijriBody(month, shiftDays = 1), month)
        assertNotNull(parsed)
        assertEquals(28, parsed!!.size)
        assertEquals(month.atDay(1), parsed.first().first)
        assertEquals(PrayerEngine.hijriTabular(month.atDay(2)), parsed.first().second)
        assertNull(PrayerEngine.parseHijriMonth(hijriBody(month, skipDay = 14), month))
        assertNull(PrayerEngine.parseHijriMonth(hijriBody(month, shiftDays = 40), month))
        assertNull(PrayerEngine.parseHijriMonth(hijriBody(month), YearMonth.of(2027, 3)))
        assertNull(PrayerEngine.parseHijriMonth("not json", month))
        assertNull(PrayerEngine.parseHijriMonth("""{"data":"none"}""", month))
    }

    @Test
    fun aThirtyDayShabanFromTheOfficialCalendarIsAccepted() {
        val month = YearMonth.of(2027, 2)
        val official = { date: LocalDate ->
            if (date.dayOfMonth <= 7) HijriDate(1448, 8, 23 + date.dayOfMonth) else HijriDate(1448, 9, date.dayOfMonth - 7)
        }
        val parsed = PrayerEngine.parseHijriMonth(hijriBody(month, official = official), month)
        assertNotNull(parsed)
        assertEquals(LocalDate.of(2027, 2, 7) to HijriDate(1448, 8, 30), parsed!![6])
        assertEquals(LocalDate.of(2027, 2, 8) to HijriDate(1448, 9, 1), parsed[7])

        val jump = { date: LocalDate ->
            if (date.dayOfMonth <= 7) HijriDate(1448, 8, 23 + date.dayOfMonth) else HijriDate(1448, 9, date.dayOfMonth - 6)
        }
        assertNull(PrayerEngine.parseHijriMonth(hijriBody(month, official = jump), month))
        val badDay = { date: LocalDate -> HijriDate(1448, 8, 23 + date.dayOfMonth) }
        assertNull(PrayerEngine.parseHijriMonth(hijriBody(month, official = badDay), month))
        val badMonth = { date: LocalDate -> HijriDate(1448, 13, date.dayOfMonth) }
        assertNull(PrayerEngine.parseHijriMonth(hijriBody(month, official = badMonth), month))
    }

    @Test
    fun ummAlQuraIshaIsTwoHoursAfterMaghribInRamadanOnly() {
        val config = settings(dubai, CalculationMethodId.UMM_AL_QURA)
        val ramadan = LocalDate.of(2027, 2, 15)
        assertEquals(9, PrayerEngine.hijri(ramadan).month)
        val fasting = PrayerEngine.prayerTimes(ramadan, config)!!
        assertEquals(Duration.ofMinutes(120), Duration.between(fasting[4], fasting[5]))
        val normal = PrayerEngine.prayerTimes(LocalDate.of(2026, 12, 6), config)!!
        assertEquals(Duration.ofMinutes(90), Duration.between(normal[4], normal[5]))

        val rules = config.rules + (PrayerId.ISHA to config.rules.getValue(PrayerId.ISHA).copy(offsetMinutes = 5))
        val shifted = PrayerEngine.prayerTimes(ramadan, config.copy(rules = rules))!!
        assertEquals(Duration.ofMinutes(125), Duration.between(shifted[4], shifted[5]))

        val league = PrayerEngine.prayerTimes(ramadan, settings(dubai))!!
        assertTrue(Duration.between(league[4], league[5]) < Duration.ofMinutes(100))
    }

    @Test
    fun kiritimatiTimesLandOnTheRequestedCivilDate() {
        val kiritimati = LocationConfig("Kiritimati", "Kiribati", 1.8721, -157.4278, "Pacific/Kiritimati")
        val zone = ZoneId.of(kiritimati.timezone)
        for (date in dates) {
            val times = PrayerEngine.prayerTimes(date, settings(kiritimati))!!
            assertEquals(date.toString(), date, times[2].atZone(zone).toLocalDate())
            assertEquals(date.toString(), date, times[0].atZone(zone).toLocalDate())
            for (index in 1 until times.size) {
                assertTrue(date.toString(), times[index].isAfter(times[index - 1]))
            }
        }
        val schedule = PrayerEngine.buildDaySchedule(settings(kiritimati), at(kiritimati, LocalDate.of(2026, 6, 21), 9))!!
        assertEquals("2026-06-21", schedule.dateIso)
        assertEquals(PrayerId.DHUHR, schedule.nextPrayer!!.id)
    }

    @Test
    fun monthScheduleHasEveryDayWithTimesAndOccasions() {
        val config = settings(dubai)
        val today = LocalDate.of(2027, 2, 10)
        val month = PrayerEngine.buildMonthSchedule(2027, 2, config, today)!!
        assertEquals(28, month.days.size)
        assertEquals("February 2027", month.monthLabel)
        assertEquals(listOf("2027-02-10"), month.days.filter { it.isToday }.map { it.dateIso })
        assertTrue(month.days.all { it.fajr.contains(":") && it.isha.contains(":") && it.weekdayShort.length == 3 })
        assertTrue(month.days.any { it.occasion == "First of Ramadan" })
        assertTrue(month.hijriSpan.contains("1448"))
        assertNull(PrayerEngine.buildMonthSchedule(2027, 13, config, today))

        val june = PrayerEngine.buildMonthSchedule(2026, 5, config, today)!!
        val tashriq = june.days.filter { it.occasion == "Days of Tashriq" }
        assertEquals(3, tashriq.size)
    }

    @Test
    fun mutedPrayersAreFlaggedForTheirDateOnly() {
        val config = settings(dubai)
        val date = LocalDate.of(2026, 12, 6)
        val now = at(dubai, date, 9)
        assertEquals(date, PrayerEngine.muteTarget(config, PrayerId.DHUHR, now))
        assertEquals(date, PrayerEngine.muteTarget(config, PrayerId.ISHA, now))
        assertNull(PrayerEngine.muteTarget(config, PrayerId.FAJR, now))
        assertEquals(date.plusDays(1), PrayerEngine.muteTarget(config, PrayerId.FAJR, at(dubai, date, 23)))
        val muted = setOf(com.ahmadelmacho.nida.core.muteKey(date.toString(), PrayerId.DHUHR))
        val schedule = PrayerEngine.buildDaySchedule(config, now, muted)!!
        assertEquals(listOf(PrayerId.DHUHR), schedule.prayers.filter { it.isMuted }.map { it.id })
        assertTrue(schedule.nextPrayer!!.isMuted)
        val nextDay = PrayerEngine.buildDaySchedule(config, at(dubai, date.plusDays(1), 9), muted)!!
        assertTrue(nextDay.prayers.none { it.isMuted })
    }
}

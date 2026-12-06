package com.ahmadelmacho.nida

import com.ahmadelmacho.nida.core.OccasionsEngine
import com.ahmadelmacho.nida.core.PrayerEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OccasionsEngineTest {
    private val start: LocalDate = LocalDate.of(2026, 12, 6)
    private val tabular = PrayerEngine::hijriTabular

    @Test
    fun namesResolveFromTheHijriMonthAndDay() {
        assertEquals("First of Ramadan", OccasionsEngine.occasionForHijri(9, 1))
        assertEquals("Day of Ashura", OccasionsEngine.occasionForHijri(1, 10))
        assertEquals("Islamic New Year", OccasionsEngine.occasionForHijri(1, 1))
        assertEquals("Isra and Mi'raj", OccasionsEngine.occasionForHijri(7, 27))
        assertEquals("Mid-Sha'ban", OccasionsEngine.occasionForHijri(8, 15))
        assertEquals("Laylat al-Qadr", OccasionsEngine.occasionForHijri(9, 27))
        assertEquals("Eid al-Fitr", OccasionsEngine.occasionForHijri(10, 1))
        assertEquals("Day of Arafah", OccasionsEngine.occasionForHijri(12, 9))
        assertEquals("Eid al-Adha", OccasionsEngine.occasionForHijri(12, 10))
        assertEquals("Days of Tashriq", OccasionsEngine.occasionForHijri(12, 11))
        assertEquals("Days of Tashriq", OccasionsEngine.occasionForHijri(12, 12))
        assertEquals("Days of Tashriq", OccasionsEngine.occasionForHijri(12, 13))
        assertNull(OccasionsEngine.occasionForHijri(12, 14))
        assertNull(OccasionsEngine.occasionForHijri(11, 12))
        assertNull(OccasionsEngine.occasionForHijri(6, 26))
        assertNull(OccasionsEngine.occasionForHijri(0, 0))
        assertNull(OccasionsEngine.occasionForHijri(13, 1))
    }

    @Test
    fun allTenOccasionsResolveWithinAYearFromAnyStartDay() {
        for (offset in 0L until 400L) {
            val today = start.plusDays(offset)
            val list = OccasionsEngine.upcomingOccasions(today, tabular, 10)
            assertEquals(today.toString(), 10, list.size)
            assertEquals(today.toString(), 10, list.map { it.id }.toSet().size)
            assertEquals(today.toString(), list.map { it.daysUntil }.sorted(), list.map { it.daysUntil })
            for (item in list) {
                assertTrue("$today ${item.id}", item.daysUntil in 0L..366L)
                assertEquals(item.daysUntil == 0L, item.isToday)
                val gregorian = LocalDate.parse(item.gregorianIso)
                assertEquals(today.plusDays(item.daysUntil), gregorian)
                val hijri = PrayerEngine.hijriTabular(gregorian)
                assertEquals(hijri.month, item.hijriMonth)
                assertEquals(hijri.day, item.hijriDay)
                assertEquals(hijri.label(), item.hijriLabel)
                assertEquals(item.name, OccasionsEngine.occasionForHijri(item.hijriMonth, item.hijriDay))
                assertTrue(item.arabicName.isNotEmpty() && item.note.isNotEmpty())
                assertFalse(item.note.contains('\u2014'))
            }
        }
    }

    @Test
    fun ramadanAshuraAndTashriqAreFound() {
        val list = OccasionsEngine.upcomingOccasions(start, tabular, 10)
        assertEquals("isra_miraj", list.first().id)

        val ramadan = list.first { it.id == "ramadan_start" }
        val ramadanDay = LocalDate.parse(ramadan.gregorianIso)
        assertEquals("First of Ramadan", ramadan.name)
        assertEquals("بداية شهر رمضان", ramadan.arabicName)
        assertEquals("1 Ramadan 1448 AH", ramadan.hijriLabel)
        assertTrue(ramadanDay in LocalDate.of(2027, 2, 6)..LocalDate.of(2027, 2, 9))
        assertEquals("Feb ${ramadanDay.dayOfMonth}, 2027", ramadan.gregorianLabel)

        val ashura = list.first { it.id == "ashura" }
        assertEquals("Day of Ashura", ashura.name)
        assertEquals(1, ashura.hijriMonth)
        assertEquals(10, ashura.hijriDay)
        assertEquals("10 Muharram 1449 AH", ashura.hijriLabel)

        val eid = LocalDate.parse(list.first { it.id == "eid_al_adha" }.gregorianIso)
        val tashriq = list.first { it.id == "tashriq" }
        assertEquals(eid.plusDays(1).toString(), tashriq.gregorianIso)
        assertEquals("أيام التشريق", tashriq.arabicName)
        for (daysAfter in 1L..3L) {
            val first = OccasionsEngine.upcomingOccasions(eid.plusDays(daysAfter), tabular, 1).first()
            assertEquals("tashriq", first.id)
            assertTrue(first.isToday)
            assertEquals(10 + daysAfter.toInt(), first.hijriDay)
        }
        assertNotEquals("tashriq", OccasionsEngine.upcomingOccasions(eid.plusDays(4), tabular, 1).first().id)

        for (id in listOf("ashura", "arafah", "eid_al_adha", "eid_al_fitr", "ramadan_start")) {
            assertTrue(id, list.first { it.id == id }.note.contains("moon sighting"))
        }
    }

    @Test
    fun anOccasionOnTheStartDayIsToday() {
        val ramadan = OccasionsEngine.upcomingOccasions(start, tabular, 10).first { it.id == "ramadan_start" }
        val day = LocalDate.parse(ramadan.gregorianIso)
        val onTheDay = OccasionsEngine.upcomingOccasions(day, tabular, 10)
        assertEquals("ramadan_start", onTheDay.first().id)
        assertEquals(0L, onTheDay.first().daysUntil)
        assertEquals(1, onTheDay.count { it.isToday })
        val dayAfter = OccasionsEngine.upcomingOccasions(day.plusDays(1), tabular, 10)
        val nextRamadan = dayAfter.first { it.id == "ramadan_start" }
        assertTrue(nextRamadan.daysUntil > 350)
        assertEquals("1 Ramadan 1449 AH", nextRamadan.hijriLabel)
    }

    @Test
    fun occasionsFollowTheHijriLookupAndTheLimit() {
        val official = { day: LocalDate -> PrayerEngine.hijriTabular(day.plusDays(1)) }
        val plain = OccasionsEngine.upcomingOccasions(start, tabular, 10)
        val shifted = OccasionsEngine.upcomingOccasions(start, official, 10)
        assertEquals(10, shifted.size)
        for (item in shifted) {
            val before = plain.first { it.id == item.id }
            assertEquals(item.id, before.daysUntil, item.daysUntil + 1)
            assertEquals(official(LocalDate.parse(item.gregorianIso)).label(), item.hijriLabel)
        }
        val three = OccasionsEngine.upcomingOccasions(start, tabular, 3)
        assertEquals(plain.take(3).map { it.id }, three.map { it.id })
        assertTrue(OccasionsEngine.upcomingOccasions(start, tabular, 0).isEmpty())
        assertEquals(10, OccasionsEngine.upcomingOccasions(start, tabular, 50).size)
        assertEquals(10, OccasionsEngine.upcomingOccasions(start).size)
    }
}

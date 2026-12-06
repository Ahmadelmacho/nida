package com.ahmadelmacho.nida

import com.ahmadelmacho.nida.core.TrackerStore
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.model.TrackerEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class TrackerStoreTest {
    private val dir: File = Files.createTempDirectory("nida-tracker-test").toFile()
    private val file = File(dir, "tracker.json")
    private val store = TrackerStore(dir)
    private val today: LocalDate = LocalDate.of(2026, 12, 8)

    @After
    fun cleanup() {
        dir.deleteRecursively()
    }

    private fun marks(from: String, to: String): List<Triple<String, PrayerId, PrayerMark>> =
        store.getRange(from, to).map { Triple(it.dateIso, it.prayerId, it.status) }

    private fun backups(): List<File> =
        dir.listFiles().orEmpty().filter { it.name.startsWith("tracker.damaged.") && it.name.endsWith(".json") }

    @Test
    fun aMarkCyclesThroughEveryStatusAndThenClears() {
        val day = "2026-12-06"
        assertTrue(marks(day, day).isEmpty())
        for (status in listOf(PrayerMark.ON_TIME, PrayerMark.LATE, PrayerMark.MISSED)) {
            val saved = store.cycleMark(day, PrayerId.FAJR, today)
            assertEquals(TrackerEntry(day, PrayerId.FAJR, status), saved)
            assertEquals(listOf(Triple(day, PrayerId.FAJR, status)), marks(day, day))
        }
        assertNull(store.cycleMark(day, PrayerId.FAJR, today))
        assertTrue(marks(day, day).isEmpty())
        assertEquals(PrayerMark.ON_TIME, store.cycleMark(day, PrayerId.FAJR, today)!!.status)
        assertNull(store.setMark(day, PrayerId.FAJR, null, today))
        assertNull(store.setMark(day, PrayerId.FAJR, null, today))
        assertTrue(marks(day, day).isEmpty())
    }

    @Test
    fun theRangeKeepsOnlyItsDatesInSortedOrder() {
        val later = LocalDate.of(2027, 1, 2)
        val taps = listOf(
            Triple("2026-12-07", PrayerId.ISHA, PrayerMark.LATE),
            Triple("2026-12-05", PrayerId.ASR, PrayerMark.ON_TIME),
            Triple("2026-12-06", PrayerId.MAGHRIB, PrayerMark.MISSED),
            Triple("2026-12-06", PrayerId.FAJR, PrayerMark.ON_TIME),
            Triple("2026-12-08", PrayerId.DHUHR, PrayerMark.ON_TIME),
            Triple("2027-01-01", PrayerId.FAJR, PrayerMark.LATE),
            Triple("2026-12-06", PrayerId.DHUHR, PrayerMark.LATE)
        )
        for ((day, prayer, status) in taps) {
            store.setMark(day, prayer, status, later)
        }
        assertEquals(
            listOf(
                Triple("2026-12-06", PrayerId.FAJR, PrayerMark.ON_TIME),
                Triple("2026-12-06", PrayerId.DHUHR, PrayerMark.LATE),
                Triple("2026-12-06", PrayerId.MAGHRIB, PrayerMark.MISSED),
                Triple("2026-12-07", PrayerId.ISHA, PrayerMark.LATE)
            ),
            marks("2026-12-06", "2026-12-07")
        )
        assertEquals(1, marks("2026-12-05", "2026-12-05").size)
        assertEquals(7, marks("2026-01-01", "2027-12-31").size)
        assertTrue(marks("2026-12-09", "2026-12-31").isEmpty())
        assertTrue(marks("2026-12-07", "2026-12-06").isEmpty())

        val text = file.readText()
        assertTrue(text.contains("\"dateIso\": \"2026-12-05\""))
        assertTrue(text.contains("\"prayerId\": \"asr\""))
        assertTrue(text.contains("\"status\": \"on_time\""))
        assertEquals(listOf("tracker.json"), dir.list()!!.toList())
    }

    @Test
    fun sunriseAndFutureDatesAreRejectedAndNothingIsSaved() {
        val sunrise = assertThrows(IllegalArgumentException::class.java) {
            store.setMark("2026-12-06", PrayerId.SUNRISE, PrayerMark.ON_TIME, today)
        }
        assertTrue(sunrise.message!!.contains("Sunrise"))
        assertThrows(IllegalArgumentException::class.java) {
            store.setMark("2026-12-06", PrayerId.SUNRISE, null, today)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.cycleMark("2026-12-06", PrayerId.SUNRISE, today)
        }

        for (future in listOf("2026-12-09", "2027-01-01", "2030-06-15")) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                store.setMark(future, PrayerId.FAJR, PrayerMark.ON_TIME, today)
            }
            assertTrue(future, error.message!!.contains("future"))
            assertThrows(IllegalArgumentException::class.java) { store.cycleMark(future, PrayerId.ISHA, today) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.setMark(LocalDate.now().plusDays(1).toString(), PrayerId.FAJR, PrayerMark.ON_TIME)
        }

        val bad = listOf(
            "", "today", "2026-13-01", "2026-02-30", "2026-1-5", "06-12-2026", "2026/12/06",
            "2026-12-06T10:00", " 2026-12-06", "+12026-12-06"
        )
        for (date in bad) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                store.setMark(date, PrayerId.FAJR, PrayerMark.ON_TIME, today)
            }
            assertTrue(date, error.message!!.contains("YYYY-MM-DD"))
            assertThrows(IllegalArgumentException::class.java) { store.getRange(date, "2026-12-31") }
            assertThrows(IllegalArgumentException::class.java) { store.getRange("2026-01-01", date) }
        }
        assertFalse(file.exists())

        assertEquals(PrayerMark.ON_TIME, store.setMark("2026-12-08", PrayerId.FAJR, PrayerMark.ON_TIME, today)!!.status)
        assertEquals(1, marks("2026-12-08", "2026-12-08").size)
    }

    @Test
    fun aDamagedFileIsSetAsideAndTheTrackerStartsAgain() {
        val damaged = listOf(
            "[{\"dateIso\": \"2026-12".toByteArray(),
            byteArrayOf(0xff.toByte(), 0xfe.toByte(), '['.code.toByte(), ']'.code.toByte()),
            "{\"dateIso\": \"2026-12-06\"}".toByteArray()
        )
        damaged.forEachIndexed { index, bytes ->
            file.writeBytes(bytes)
            assertTrue(marks("2026-01-01", "2026-12-31").isEmpty())
            assertFalse(file.exists())
            val kept = backups()
            assertEquals(index + 1, kept.size)
            assertTrue(kept.any { it.readBytes().contentEquals(bytes) })
        }
        store.setMark("2026-12-06", PrayerId.FAJR, PrayerMark.ON_TIME, today)
        assertEquals(1, marks("2026-12-06", "2026-12-06").size)
        assertEquals(3, backups().size)
    }

    @Test
    fun oneMalformedEntryDoesNotCostTheValidMarks() {
        file.writeText(
            """[
                {"dateIso": "2026-12-05", "prayerId": "fajr", "status": "late"},
                {"dateIso": "2026-12-05", "prayerId": "asr", "status": "sometimes"},
                {"dateIso": 20261205, "prayerId": "isha"},
                {"dateIso": "2026-12-05", "prayerId": "sunrise", "status": "late"},
                {"dateIso": "05-12-2026", "prayerId": "dhuhr", "status": "late"},
                "note",
                {"dateIso": "2026-12-06", "prayerId": "isha", "status": "missed", "extra": 1}
            ]"""
        )
        val kept = listOf(
            Triple("2026-12-05", PrayerId.FAJR, PrayerMark.LATE),
            Triple("2026-12-06", PrayerId.ISHA, PrayerMark.MISSED)
        )
        assertEquals(kept, marks("2026-12-01", "2026-12-31"))
        assertTrue(backups().isEmpty())

        store.setMark("2026-12-06", PrayerId.ASR, PrayerMark.ON_TIME, today)
        assertEquals(3, marks("2026-12-01", "2026-12-31").size)
        assertEquals(kept.take(1), marks("2026-12-05", "2026-12-05"))
        assertTrue(backups().isEmpty())
    }

    @Test
    fun tapsAtTheSameTimeAllReachTheFile() {
        val pool = Executors.newFixedThreadPool(8)
        val jobs = (1..8).flatMap { day -> PrayerId.obligatory.map { day to it } }.map { (day, prayer) ->
            pool.submit {
                store.setMark("2026-12-%02d".format(day), prayer, PrayerMark.ON_TIME, today)
            }
        }
        jobs.forEach { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals(40, marks("2026-12-01", "2026-12-31").size)
        assertEquals(listOf("tracker.json"), dir.list()!!.toList())
    }
}

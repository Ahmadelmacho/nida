package com.ahmadelmacho.nida

import com.ahmadelmacho.nida.core.AlarmKind
import com.ahmadelmacho.nida.core.AlarmPlanner
import com.ahmadelmacho.nida.core.PrayerEngine
import com.ahmadelmacho.nida.core.SettingsStore
import com.ahmadelmacho.nida.core.muteKey
import com.ahmadelmacho.nida.model.ActiveSnooze
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.CustomVoice
import com.ahmadelmacho.nida.model.LocationConfig
import com.ahmadelmacho.nida.model.PrayerAlertAction
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerNotificationRule
import com.ahmadelmacho.nida.service.AdhanAlarmReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId

class AlarmPlannerTest {
    private val settings = AppSettings(onboarded = true)
    private val date: LocalDate = LocalDate.of(2026, 12, 6)
    private val minute = 60_000L

    @Test
    fun eachPrayerGetsItsReminderAdhanAndIqamah() {
        val times = PrayerEngine.prayerTimes(date, settings)!!.map { it.toEpochMilli() }
        val events = AlarmPlanner.eventsFor(settings, date)
        assertTrue(events.none { it.prayerId == PrayerId.SUNRISE })
        val fajr = events.filter { it.prayerId == PrayerId.FAJR }
        assertEquals(listOf(AlarmKind.PRE_REMINDER, AlarmKind.ADHAN, AlarmKind.IQAMAH), fajr.map { it.kind })
        assertEquals(listOf(times[0] - 15 * minute, times[0], times[0] + 20 * minute), fajr.map { it.atMs })
        val dhuhr = events.filter { it.prayerId == PrayerId.DHUHR }
        assertEquals(listOf(AlarmKind.PRE_REMINDER, AlarmKind.ADHAN), dhuhr.map { it.kind })
        assertEquals(listOf(times[2] - 10 * minute, times[2]), dhuhr.map { it.atMs })
        assertEquals(5, events.count { it.kind == AlarmKind.ADHAN })
        assertTrue(events.all { it.dateIso == "2026-12-06" })
    }

    @Test
    fun theNextAlarmIsTheEarliestOneAfterNow() {
        val times = PrayerEngine.prayerTimes(date, settings)!!.map { it.toEpochMilli() }
        val tomorrow = PrayerEngine.prayerTimes(date.plusDays(1), settings)!!.map { it.toEpochMilli() }
        val none = emptyList<ActiveSnooze>()

        val beforeFajr = AlarmPlanner.nextBatch(settings, none, emptySet(), times[0] - 60 * minute)
        assertEquals(listOf(AlarmKind.PRE_REMINDER), beforeFajr.map { it.kind })
        assertEquals(times[0] - 15 * minute, beforeFajr.first().atMs)

        val atReminder = AlarmPlanner.nextBatch(settings, none, emptySet(), times[0] - 15 * minute)
        assertEquals(AlarmKind.ADHAN to times[0], atReminder.first().let { it.kind to it.atMs })

        val afterSunrise = AlarmPlanner.nextBatch(settings, none, emptySet(), times[1] + minute)
        assertEquals(PrayerId.DHUHR, afterSunrise.first().prayerId)

        val afterIsha = AlarmPlanner.nextBatch(settings, none, emptySet(), times[5])
        assertEquals(PrayerId.FAJR, afterIsha.first().prayerId)
        assertEquals(tomorrow[0] - 15 * minute, afterIsha.first().atMs)

        val muted = setOf(muteKey("2026-12-06", PrayerId.DHUHR))
        val skipsMuted = AlarmPlanner.nextBatch(settings, none, muted, times[1] + minute)
        assertEquals(PrayerId.ASR, skipsMuted.first().prayerId)
        assertNull(AlarmPlanner.due(settings, none, muted, emptySet(), times[2], times[2]).deliver)
        assertEquals(AlarmKind.ADHAN, AlarmPlanner.due(settings, none, emptySet(), emptySet(), times[2], times[2]).deliver!!.kind)

        val snooze = ActiveSnooze("s1", PrayerId.FAJR, "Fajr", "الفجر", "prayer", times[1] + 3 * minute)
        val withSnooze = AlarmPlanner.nextBatch(settings, listOf(snooze), emptySet(), times[1] + minute)
        assertEquals(listOf(AlarmKind.SNOOZE), withSnooze.map { it.kind })
        assertEquals("s1", withSnooze.first().snoozeId)
        val dueSnooze = AlarmPlanner.due(settings, listOf(snooze), emptySet(), emptySet(), snooze.dueAtMs, snooze.dueAtMs)
        assertEquals("s1", dueSnooze.deliver!!.snoozeId)
    }

    private fun withRule(prayer: PrayerId, change: (PrayerNotificationRule) -> PrayerNotificationRule): AppSettings =
        settings.copy(rules = settings.rules + (prayer to change(settings.rules.getValue(prayer))))

    @Test
    fun aLateReminderGivesWayToTheAdhanThatIsAlreadyDue() {
        val config = withRule(PrayerId.DHUHR) { it.copy(preReminderMinutes = 5) }
        val dhuhr = PrayerEngine.prayerTimes(date, config)!![2].toEpochMilli()
        val armed = dhuhr - 5 * minute
        val now = dhuhr + minute
        val none = emptyList<ActiveSnooze>()

        val onTime = AlarmPlanner.due(config, none, emptySet(), emptySet(), armed, armed)
        assertEquals(AlarmKind.PRE_REMINDER, onTime.deliver!!.kind)

        val late = AlarmPlanner.due(config, none, emptySet(), emptySet(), armed, now)
        assertEquals(AlarmKind.ADHAN to PrayerId.DHUHR, late.deliver!!.let { it.kind to it.prayerId })
        assertEquals(dhuhr, late.deliver!!.atMs)
        assertEquals(2, late.handledKeys.size)

        val again = AlarmPlanner.due(config, none, emptySet(), late.handledKeys.toSet(), armed, now)
        assertNull(again.deliver)
        assertTrue(again.handledKeys.isEmpty())

        val next = AlarmPlanner.nextBatch(config, none, emptySet(), now).first()
        assertTrue(next.atMs > now)
        assertEquals(PrayerId.ASR, next.prayerId)

        val snooze = ActiveSnooze("s1", PrayerId.FAJR, "Fajr", "x", "prayer", dhuhr)
        val both = AlarmPlanner.due(config, listOf(snooze), emptySet(), emptySet(), armed, now)
        assertEquals(AlarmKind.ADHAN, both.deliver!!.kind)
        assertEquals(3, both.handledKeys.size)
    }

    @Test
    fun snoozesFollowTheRuleAndTheMuteAndSunriseHasNoIqamah() {
        val times = PrayerEngine.prayerTimes(date, settings)!!.map { it.toEpochMilli() }
        val at = times[3] + 5 * minute
        val snooze = ActiveSnooze("s1", PrayerId.ASR, "Asr", "x", "prayer", at)
        val live = AlarmPlanner.due(settings, listOf(snooze), emptySet(), emptySet(), at, at)
        assertEquals(AlarmKind.SNOOZE to PrayerId.ASR, live.deliver!!.let { it.kind to it.prayerId })

        val off = withRule(PrayerId.ASR) { it.copy(action = PrayerAlertAction.OFF) }
        assertNull(AlarmPlanner.due(off, listOf(snooze), emptySet(), emptySet(), at, at).deliver)

        val muted = setOf(muteKey("2026-12-06", PrayerId.ASR))
        assertNull(AlarmPlanner.due(settings, listOf(snooze), muted, emptySet(), at, at).deliver)

        val sunrise = withRule(PrayerId.SUNRISE) { it.copy(action = PrayerAlertAction.FULL_ADHAN, iqamahMinutes = 10) }
        val events = AlarmPlanner.eventsFor(sunrise, date).filter { it.prayerId == PrayerId.SUNRISE }
        assertEquals(listOf(AlarmKind.ADHAN), events.map { it.kind })
    }

    @Test
    fun aPlaceWithNoTimesGetsADailyRecheck() {
        val zone = ZoneId.of("Europe/Oslo")
        val tromso = settings.copy(location = LocationConfig("Tromso", "Norway", 69.6492, 18.9553, "Europe/Oslo"))
        val now = LocalDate.of(2026, 6, 21).atTime(13, 0).atZone(zone).toInstant().toEpochMilli()
        assertNull(PrayerEngine.prayerTimes(LocalDate.of(2026, 6, 21), tromso))
        assertTrue(AlarmPlanner.nextBatch(tromso, emptyList(), emptySet(), now).isEmpty())
        val expected = LocalDate.of(2026, 6, 22).atTime(0, 5).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, AlarmPlanner.recheckAt(tromso, now))
        val off = tromso.copy(rules = tromso.rules.mapValues { it.value.copy(action = PrayerAlertAction.OFF) })
        assertNull(AlarmPlanner.recheckAt(off, now))
        val winter = LocalDate.of(2026, 12, 6).atTime(13, 0).atZone(zone).toInstant().toEpochMilli()
        assertTrue(AlarmPlanner.nextBatch(settings, emptyList(), emptySet(), winter).isNotEmpty())
    }

    @Test
    fun rulesThatAreOffMakeNoAlarms() {
        val off = settings.copy(rules = settings.rules.mapValues { it.value.copy(action = PrayerAlertAction.OFF) })
        assertTrue(AlarmPlanner.eventsFor(off, date).isEmpty())
        assertTrue(AlarmPlanner.nextBatch(off, emptyList(), emptySet(), 0L).isEmpty())
    }

    @Test
    fun notificationsOnlySwapsTheAdhanForASystemNotification() {
        val body = { config: AppSettings, prayer: PrayerId, kind: AlarmKind ->
            AdhanAlarmReceiver.systemNotificationBody(config, prayer, kind, config.rules.getValue(prayer).action)
        }
        assertFalse(settings.notificationsOnly)
        assertNull(body(settings, PrayerId.DHUHR, AlarmKind.ADHAN))

        val only = settings.copy(notificationsOnly = true)
        assertEquals("Time for Dhuhr prayer.", body(only, PrayerId.DHUHR, AlarmKind.ADHAN))
        assertEquals("Time for Fajr prayer.", body(only, PrayerId.FAJR, AlarmKind.ADHAN))
        assertNull(body(only, PrayerId.FAJR, AlarmKind.PRE_REMINDER))
        assertNull(body(only, PrayerId.FAJR, AlarmKind.IQAMAH))
        assertNull(body(only, PrayerId.FAJR, AlarmKind.SNOOZE))

        val withAction = { action: PrayerAlertAction ->
            only.copy(rules = only.rules + (PrayerId.ASR to only.rules.getValue(PrayerId.ASR).copy(action = action)))
        }
        assertEquals(
            "Time for Asr prayer.",
            body(withAction(PrayerAlertAction.SHORT_TAKBEER), PrayerId.ASR, AlarmKind.ADHAN)
        )
        assertNull(body(withAction(PrayerAlertAction.CHIME), PrayerId.ASR, AlarmKind.ADHAN))
        assertNull(body(withAction(PrayerAlertAction.TOAST_ONLY), PrayerId.ASR, AlarmKind.ADHAN))
        assertNull(body(withAction(PrayerAlertAction.OFF), PrayerId.ASR, AlarmKind.ADHAN))
        val sunrise = only.copy(
            rules = only.rules + (PrayerId.SUNRISE to PrayerNotificationRule(action = PrayerAlertAction.FULL_ADHAN))
        )
        assertEquals("The sun is rising", body(sunrise, PrayerId.SUNRISE, AlarmKind.ADHAN))

        val times = PrayerEngine.prayerTimes(date, only)!!.map { it.toEpochMilli() }
        val none = emptyList<ActiveSnooze>()
        assertEquals(AlarmPlanner.eventsFor(settings, date), AlarmPlanner.eventsFor(only, date))
        assertTrue(AlarmPlanner.eventsFor(withAction(PrayerAlertAction.OFF), date).none { it.prayerId == PrayerId.ASR })
        val muted = setOf(muteKey("2026-12-06", PrayerId.DHUHR))
        assertNull(AlarmPlanner.due(only, none, muted, emptySet(), times[2], times[2]).deliver)
        assertEquals(
            AlarmKind.ADHAN,
            AlarmPlanner.due(only, none, emptySet(), emptySet(), times[2], times[2]).deliver!!.kind
        )

        val back = only.copy(notificationsOnly = false)
        assertEquals(settings.rules, back.rules)
        assertTrue(SettingsStore.sanitize(only).notificationsOnly)
    }

    @Test
    fun alertMessagesAreInPlainWords() {
        assertEquals("It is time for Dhuhr", AdhanAlarmReceiver.alertMessage(PrayerId.DHUHR, AlarmKind.ADHAN, 10))
        assertEquals("The sun is rising", AdhanAlarmReceiver.alertMessage(PrayerId.SUNRISE, AlarmKind.ADHAN, 0))
        assertEquals("Asr in 10 minutes", AdhanAlarmReceiver.alertMessage(PrayerId.ASR, AlarmKind.PRE_REMINDER, 10))
        assertEquals("Asr in 1 minute", AdhanAlarmReceiver.alertMessage(PrayerId.ASR, AlarmKind.PRE_REMINDER, 1))
        assertEquals("Iqamah for Fajr", AdhanAlarmReceiver.alertMessage(PrayerId.FAJR, AlarmKind.IQAMAH, 0))
        assertEquals("Snoozed reminder: Isha", AdhanAlarmReceiver.alertMessage(PrayerId.ISHA, AlarmKind.SNOOZE, 0))
    }

    @Test
    fun settingsMutesAndSnoozesRoundTripThroughTheFiles() {
        val dir = Files.createTempDirectory("nida-settings-test").toFile()
        try {
            val store = SettingsStore(dir)
            assertEquals(AppSettings(), store.loadSettings())
            val rules = settings.rules.toMutableMap()
            rules[PrayerId.ASR] = rules.getValue(PrayerId.ASR).copy(offsetMinutes = 500, preReminderMinutes = -4)
            rules.remove(PrayerId.ISHA)
            val changed = settings.copy(
                volume = 140,
                rules = rules,
                customVoices = listOf(CustomVoice("custom_1", "Mine", "regular", "/x/custom_1.mp3"))
            )
            store.saveSettings(changed)
            val loaded = store.loadSettings()
            assertTrue(loaded.onboarded)
            assertEquals(100, loaded.volume)
            assertEquals(120, loaded.rules.getValue(PrayerId.ASR).offsetMinutes)
            assertEquals(0, loaded.rules.getValue(PrayerId.ASR).preReminderMinutes)
            assertEquals(AppSettings.defaultRules().getValue(PrayerId.ISHA), loaded.rules.getValue(PrayerId.ISHA))
            assertEquals(changed.customVoices, loaded.customVoices)
            assertEquals(loaded, SettingsStore(dir).loadSettings())

            val today = LocalDate.now().toString()
            val key = muteKey(today, PrayerId.FAJR)
            assertEquals(setOf(key), store.updateMutes { it + key + muteKey("2020-01-01", PrayerId.ASR) })
            assertEquals(setOf(key), store.loadMutes())
            assertTrue(store.updateMutes { it - key }.isEmpty())

            val first = ActiveSnooze("a", PrayerId.ASR, "Asr", "العصر", "prayer", 2_000L)
            val second = ActiveSnooze("b", PrayerId.FAJR, "Fajr", "الفجر", "prayer", 1_000L)
            store.updateSnoozes { it + first + second }
            assertEquals(listOf("b", "a"), store.loadSnoozes().map { it.id })
            assertEquals(listOf(first), store.updateSnoozes { list -> list.filterNot { it.id == "b" } })

            java.io.File(dir, "settings.json").writeText("{broken")
            assertEquals(loaded, store.loadSettings())
            assertTrue(java.io.File(dir, "settings.corrupt.json").exists())
            assertFalse(java.io.File(dir, "settings.json").exists())
            java.io.File(dir, "settings.json").writeText("{broken")
            java.io.File(dir, "settings.bak.json").writeText("{broken")
            assertFalse(store.loadSettings().onboarded)

            store.markFired((1..100).map { "k$it" })
            assertEquals(64, store.loadFired().size)
            assertTrue("k100" in store.loadFired())
            assertFalse("k1" in store.loadFired())
            assertTrue(dir.list()!!.none { it.endsWith(".tmp") })
        } finally {
            dir.deleteRecursively()
        }
    }
}

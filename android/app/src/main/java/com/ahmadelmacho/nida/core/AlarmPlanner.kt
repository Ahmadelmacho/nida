package com.ahmadelmacho.nida.core

import com.ahmadelmacho.nida.model.ActiveSnooze
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.PrayerAlertAction
import com.ahmadelmacho.nida.model.PrayerId
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs

enum class AlarmKind { PRE_REMINDER, ADHAN, IQAMAH, SNOOZE }

data class AlarmEvent(
    val kind: AlarmKind,
    val prayerId: PrayerId,
    val dateIso: String,
    val atMs: Long,
    val snoozeId: String? = null
) {
    val key: String get() = "${kind.name}:$dateIso:${prayerId.name}:${snoozeId.orEmpty()}"
}

data class DueAlarms(val deliver: AlarmEvent?, val handledKeys: List<String>)

object AlarmPlanner {
    private const val MINUTE_MS = 60_000L
    private val PRIORITY = listOf(AlarmKind.PRE_REMINDER, AlarmKind.IQAMAH, AlarmKind.SNOOZE, AlarmKind.ADHAN)

    private fun isOn(settings: AppSettings, prayer: PrayerId): Boolean {
        val rule = settings.rules[prayer]
        return rule != null && rule.action != PrayerAlertAction.OFF
    }

    fun eventsFor(settings: AppSettings, date: LocalDate): List<AlarmEvent> {
        val times = PrayerEngine.prayerTimes(date, settings) ?: return emptyList()
        val dateIso = date.toString()
        return PrayerId.entries.flatMap { prayer ->
            val rule = settings.rules[prayer]
            if (rule == null || rule.action == PrayerAlertAction.OFF) {
                return@flatMap emptyList()
            }
            val prayerMs = times[prayer.ordinal].toEpochMilli()
            listOfNotNull(
                AlarmEvent(AlarmKind.PRE_REMINDER, prayer, dateIso, prayerMs - rule.preReminderMinutes * MINUTE_MS)
                    .takeIf { rule.preReminderMinutes > 0 },
                AlarmEvent(AlarmKind.ADHAN, prayer, dateIso, prayerMs),
                AlarmEvent(AlarmKind.IQAMAH, prayer, dateIso, prayerMs + rule.iqamahMinutes * MINUTE_MS)
                    .takeIf { rule.iqamahMinutes > 0 && prayer != PrayerId.SUNRISE }
            )
        }
    }

    fun allEvents(
        settings: AppSettings,
        snoozes: List<ActiveSnooze>,
        muted: Set<String>,
        aroundMs: Long
    ): List<AlarmEvent> {
        val today = PrayerEngine.today(settings, Instant.ofEpochMilli(aroundMs))
        val planned = (-1L..2L).flatMap { eventsFor(settings, today.plusDays(it)) }
        val snoozed = snoozes.filter { isOn(settings, it.prayerId) }.map { snooze ->
            val origin = planned
                .filter { it.kind == AlarmKind.ADHAN && it.prayerId == snooze.prayerId }
                .minByOrNull { abs(it.atMs - snooze.dueAtMs) }
            val dateIso = origin?.dateIso
                ?: PrayerEngine.today(settings, Instant.ofEpochMilli(snooze.dueAtMs)).toString()
            AlarmEvent(AlarmKind.SNOOZE, snooze.prayerId, dateIso, snooze.dueAtMs, snooze.id)
        }
        return (planned + snoozed)
            .filter { muteKey(it.dateIso, it.prayerId) !in muted }
            .sortedWith(compareBy({ it.atMs }, { it.kind.ordinal }))
    }

    fun nextBatch(
        settings: AppSettings,
        snoozes: List<ActiveSnooze>,
        muted: Set<String>,
        afterMs: Long
    ): List<AlarmEvent> {
        val upcoming = allEvents(settings, snoozes, muted, afterMs).filter { it.atMs > afterMs }
        val first = upcoming.firstOrNull() ?: return emptyList()
        return upcoming.takeWhile { it.atMs == first.atMs }
    }

    fun due(
        settings: AppSettings,
        snoozes: List<ActiveSnooze>,
        muted: Set<String>,
        fired: Set<String>,
        fromMs: Long,
        nowMs: Long
    ): DueAlarms {
        val events = allEvents(settings, snoozes, muted, nowMs)
        val due = events.filter { it.atMs in fromMs..nowMs && it.key !in fired }
        val live = due.filterNot { reminder ->
            reminder.kind == AlarmKind.PRE_REMINDER && events.any {
                it.kind == AlarmKind.ADHAN && it.prayerId == reminder.prayerId &&
                    it.dateIso == reminder.dateIso && it.atMs <= nowMs
            }
        }
        val deliver = live.maxWithOrNull(compareBy({ PRIORITY.indexOf(it.kind) }, { it.atMs }))
        return DueAlarms(deliver, due.map { it.key })
    }

    fun recheckAt(settings: AppSettings, nowMs: Long): Long? {
        if (PrayerId.entries.none { isOn(settings, it) }) {
            return null
        }
        return PrayerEngine.today(settings, Instant.ofEpochMilli(nowMs))
            .plusDays(1)
            .atTime(0, 5)
            .atZone(PrayerEngine.zoneOf(settings.location))
            .toInstant()
            .toEpochMilli()
    }
}

package com.ahmadelmacho.nida.core

import android.content.Context
import com.ahmadelmacho.nida.model.DaySchedule
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.model.TrackerEntry
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import java.io.File
import java.io.IOException
import java.time.LocalDate

class TrackerStore(private val dir: File) {
    constructor(context: Context) : this(context.applicationContext.filesDir)

    private val file = File(dir, "tracker.json")

    fun getRange(fromIso: String, toIso: String): List<TrackerEntry> {
        checkDate(fromIso)
        checkDate(toIso)
        return synchronized(lock) {
            sorted(load().filter { it.dateIso in fromIso..toIso })
        }
    }

    fun getAll(): List<TrackerEntry> = synchronized(lock) { sorted(load()) }

    fun setMarksBulk(updates: List<Triple<String, PrayerId, PrayerMark?>>) {
        if (updates.isEmpty()) return
        for ((dateIso, prayerId, _) in updates) {
            checkDate(dateIso)
            require(prayerId != PrayerId.SUNRISE) {
                "Sunrise is not a prayer. You can mark only Fajr, Dhuhr, Asr, Maghrib and Isha."
            }
        }
        synchronized(lock) {
            val map = load().associateBy { "${it.dateIso}|${it.prayerId.name}" }.toMutableMap()
            for ((dateIso, prayerId, status) in updates) {
                val key = "$dateIso|${prayerId.name}"
                if (status == null) {
                    map.remove(key)
                } else {
                    map[key] = TrackerEntry(dateIso, prayerId, status)
                }
            }
            AtomicFile.write(file, SettingsStore.json.encodeToString(sorted(map.values.toList())))
        }
    }

    fun setMark(
        dateIso: String,
        prayerId: PrayerId,
        status: PrayerMark?,
        today: LocalDate = LocalDate.now()
    ): TrackerEntry? {
        checkDate(dateIso)
        require(prayerId != PrayerId.SUNRISE) {
            "Sunrise is not a prayer. You can mark only Fajr, Dhuhr, Asr, Maghrib and Isha."
        }
        require(dateIso <= today.toString()) { "A prayer on a future date cannot be marked." }
        return synchronized(lock) {
            val saved = status?.let { TrackerEntry(dateIso, prayerId, it) }
            val kept = load().filterNot { it.dateIso == dateIso && it.prayerId == prayerId }
            AtomicFile.write(file, SettingsStore.json.encodeToString(sorted(kept + listOfNotNull(saved))))
            saved
        }
    }

    fun cycleMark(dateIso: String, prayerId: PrayerId, today: LocalDate, expired: Boolean): TrackerEntry? {
        checkDate(dateIso)
        return synchronized(lock) {
            val current = load().firstOrNull { it.dateIso == dateIso && it.prayerId == prayerId }?.status
            setMark(dateIso, prayerId, nextMark(current, expired), today)
        }
    }

    private fun load(): List<TrackerEntry> {
        if (!file.exists()) {
            return emptyList()
        }
        val bytes = file.readBytes()
        val values = runCatching {
            SettingsStore.json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonArray
        }.getOrNull()
        if (values == null) {
            val backup = File(dir, "tracker.damaged.${AtomicFile.uniqueTag()}.json")
            if (!file.renameTo(backup)) {
                throw IOException("The prayer tracker file is damaged and could not be set aside.")
            }
            return emptyList()
        }
        return values.mapNotNull { value ->
            runCatching { SettingsStore.json.decodeFromJsonElement<TrackerEntry>(value) }
                .getOrNull()
                ?.takeIf { isDate(it.dateIso) && it.prayerId != PrayerId.SUNRISE }
        }
    }

    companion object {
        private val lock = Any()

        fun nextMark(current: PrayerMark?, expired: Boolean): PrayerMark? = when (current) {
            null, PrayerMark.MISSED -> PrayerMark.ON_TIME
            PrayerMark.ON_TIME -> PrayerMark.LATE
            PrayerMark.LATE -> if (expired) PrayerMark.MISSED else null
        }

        fun effectiveMark(saved: PrayerMark?, expired: Boolean): PrayerMark? =
            saved ?: if (expired) PrayerMark.MISSED else null

        fun isExpired(dateIso: String, prayerId: PrayerId, schedule: DaySchedule?): Boolean {
            if (schedule == null || prayerId == PrayerId.SUNRISE || dateIso > schedule.dateIso) return false
            if (dateIso == schedule.dateIso) {
                val next = PrayerId.obligatory.getOrNull(PrayerId.obligatory.indexOf(prayerId) + 1) ?: return false
                return schedule.prayers.any { it.id == next && it.isPast }
            }
            if (prayerId != PrayerId.ISHA && prayerId != PrayerId.MAGHRIB) return true
            if (dateIso != LocalDate.parse(schedule.dateIso).minusDays(1).toString()) return true
            return when (prayerId) {
                PrayerId.ISHA -> schedule.prayers.any { it.id == PrayerId.FAJR && it.isPast }
                else -> schedule.nextPrayer?.id != PrayerId.ISHA || schedule.prayers.any { it.isNext }
            }
        }

        private fun sorted(entries: List<TrackerEntry>): List<TrackerEntry> =
            entries.sortedWith(compareBy({ it.dateIso }, { it.prayerId.ordinal }))

        private fun isDate(dateIso: String): Boolean =
            dateIso.length == 10 && runCatching { LocalDate.parse(dateIso).toString() == dateIso }.getOrDefault(false)

        private fun checkDate(dateIso: String) {
            require(isDate(dateIso)) { "The date \"$dateIso\" is not valid. Use the format YYYY-MM-DD." }
        }
    }
}

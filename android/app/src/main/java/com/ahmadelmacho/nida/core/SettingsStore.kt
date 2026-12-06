package com.ahmadelmacho.nida.core

import android.content.Context
import android.os.UserManager
import com.ahmadelmacho.nida.model.ActiveSnooze
import com.ahmadelmacho.nida.model.AppSettings
import com.ahmadelmacho.nida.model.PrayerId
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicLong

fun muteKey(dateIso: String, prayerId: PrayerId): String = "$dateIso:${prayerId.name}"

fun trackerKey(dateIso: String, prayerId: PrayerId): String = "$dateIso:${prayerId.name.lowercase()}"

internal object AtomicFile {
    private val sequence = AtomicLong()

    fun uniqueTag(): String = "${System.currentTimeMillis()}.${sequence.incrementAndGet()}"

    fun write(file: File, text: String) {
        val parent = file.absoluteFile.parentFile ?: throw IOException("No folder for ${file.name}")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Could not create ${parent.path}")
        }
        val temp = File(parent, "${file.name}.${uniqueTag()}.tmp")
        try {
            FileOutputStream(temp).use { stream ->
                stream.write(text.toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            if (!temp.renameTo(file)) {
                Files.move(
                    temp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            }
        } finally {
            temp.delete()
        }
    }
}

class SettingsStore(
    private val dir: File,
    private val directBootFile: File? = null,
    private val locked: Boolean = false
) {
    constructor(context: Context) : this(
        storageDir(context),
        File(deviceProtectedDir(context), DIRECT_BOOT_FILE),
        !isUserUnlocked(context)
    )

    private val settingsFile = File(dir, "settings.json")
    private val mutesFile = File(dir, "mutes.json")
    private val snoozesFile = File(dir, "snoozes.json")
    private val firedFile = File(dir, "fired.json")
    private val backupFile = File(dir, "settings.bak.json")
    private val corruptFile = File(dir, "settings.corrupt.json")

    private fun readSettings(file: File): AppSettings? =
        runCatching { sanitize(json.decodeFromString<AppSettings>(file.readText())) }.getOrNull()

    private fun mirror(text: String) {
        directBootFile?.let { file -> runCatching { AtomicFile.write(file, text) } }
    }

    fun loadSettings(): AppSettings = synchronized(lock) {
        if (locked) {
            return@synchronized directBootFile?.let(::readSettings) ?: AppSettings()
        }
        if (directBootFile != null && !directBootFile.exists()) {
            readSettings(settingsFile)?.let { mirror(json.encodeToString(it)) }
        }
        if (!settingsFile.exists()) {
            return@synchronized readSettings(backupFile) ?: AppSettings()
        }
        readSettings(settingsFile) ?: run {
            runCatching {
                Files.move(settingsFile.toPath(), corruptFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            readSettings(backupFile) ?: AppSettings()
        }
    }

    fun saveSettings(settings: AppSettings) = synchronized(lock) {
        if (locked) {
            return@synchronized
        }
        val text = json.encodeToString(sanitize(settings))
        AtomicFile.write(settingsFile, text)
        AtomicFile.write(backupFile, text)
        mirror(text)
    }

    fun loadFired(): Set<String> = synchronized(lock) { readFired().toSet() }

    fun markFired(keys: List<String>) = synchronized(lock) {
        if (keys.isNotEmpty()) {
            val updated = (readFired() + keys).distinct().takeLast(FIRED_MEMORY)
            AtomicFile.write(firedFile, json.encodeToString(updated))
        }
    }

    private fun readFired(): List<String> =
        runCatching { json.decodeFromString<List<String>>(firedFile.readText()) }
            .getOrDefault(emptyList())

    fun loadMutes(): Set<String> = synchronized(lock) { readMutes() }

    fun updateMutes(transform: (Set<String>) -> Set<String>): Set<String> = synchronized(lock) {
        val current = readMutes()
        val oldest = LocalDate.now().minusDays(MUTE_MEMORY_DAYS).toString()
        val updated = transform(current).filter { it.substringBefore(':') >= oldest }.toSet()
        if (updated != current) {
            AtomicFile.write(mutesFile, json.encodeToString(updated.sorted()))
        }
        updated
    }

    fun loadSnoozes(): List<ActiveSnooze> = synchronized(lock) { readSnoozes() }

    fun updateSnoozes(transform: (List<ActiveSnooze>) -> List<ActiveSnooze>): List<ActiveSnooze> =
        synchronized(lock) {
            val current = readSnoozes()
            val updated = transform(current).sortedBy { it.dueAtMs }
            if (updated != current) {
                AtomicFile.write(snoozesFile, json.encodeToString(updated))
            }
            updated
        }

    private fun readMutes(): Set<String> =
        runCatching { json.decodeFromString<List<String>>(mutesFile.readText()).toSet() }
            .getOrDefault(emptySet())

    private fun readSnoozes(): List<ActiveSnooze> =
        runCatching { json.decodeFromString<List<ActiveSnooze>>(snoozesFile.readText()) }
            .getOrDefault(emptyList())
            .sortedBy { it.dueAtMs }

    companion object {
        private const val MUTE_MEMORY_DAYS = 2L
        private const val FIRED_MEMORY = 64
        private const val DIRECT_BOOT_FILE = "nida_direct_boot_settings.json"

        fun isUserUnlocked(context: Context): Boolean =
            context.getSystemService(UserManager::class.java)?.isUserUnlocked != false

        private fun deviceProtectedDir(context: Context): File =
            context.applicationContext.createDeviceProtectedStorageContext().filesDir

        private fun storageDir(context: Context): File =
            if (isUserUnlocked(context)) context.applicationContext.filesDir else deviceProtectedDir(context)
        private val lock = Any()

        internal val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            coerceInputValues = true
            prettyPrint = true
        }

        fun sanitize(settings: AppSettings): AppSettings {
            val rules = AppSettings.defaultRules().mapValues { (prayer, fallback) ->
                val rule = settings.rules[prayer] ?: fallback
                rule.copy(
                    offsetMinutes = rule.offsetMinutes.coerceIn(-120, 120),
                    preReminderMinutes = rule.preReminderMinutes.coerceIn(0, 120),
                    iqamahMinutes = rule.iqamahMinutes.coerceIn(0, 120)
                )
            }
            val latitude = settings.location.latitude
            val longitude = settings.location.longitude
            return settings.copy(
                volume = settings.volume.coerceIn(0, 100),
                fadeInSeconds = settings.fadeInSeconds.coerceIn(0, 30),
                location = settings.location.copy(
                    latitude = if (latitude.isNaN()) 0.0 else latitude.coerceIn(-90.0, 90.0),
                    longitude = if (longitude.isNaN()) 0.0 else longitude.coerceIn(-180.0, 180.0)
                ),
                rules = rules
            )
        }
    }
}

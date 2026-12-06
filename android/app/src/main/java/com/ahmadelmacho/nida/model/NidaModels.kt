package com.ahmadelmacho.nida.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class PrayerId(val displayName: String, val arabicName: String) {
    @SerialName("fajr")
    FAJR("Fajr", "الفجر"),
    @SerialName("sunrise")
    SUNRISE("Sunrise", "الشروق"),
    @SerialName("dhuhr")
    DHUHR("Dhuhr", "الظهر"),
    @SerialName("asr")
    ASR("Asr", "العصر"),
    @SerialName("maghrib")
    MAGHRIB("Maghrib", "المغرب"),
    @SerialName("isha")
    ISHA("Isha", "العشاء");

    companion object {
        val obligatory = listOf(FAJR, DHUHR, ASR, MAGHRIB, ISHA)
    }
}

@Serializable
enum class CalculationMethodId(val label: String) {
    @SerialName("umm_al_qura")
    UMM_AL_QURA("Umm al-Qura, Makkah"),
    @SerialName("muslim_world_league")
    MUSLIM_WORLD_LEAGUE("Muslim World League"),
    @SerialName("north_america")
    NORTH_AMERICA("ISNA, North America"),
    @SerialName("egyptian")
    EGYPTIAN("Egyptian General Authority"),
    @SerialName("karachi")
    KARACHI("University of Islamic Sciences, Karachi"),
    @SerialName("dubai")
    DUBAI("Dubai"),
    @SerialName("qatar")
    QATAR("Qatar"),
    @SerialName("kuwait")
    KUWAIT("Kuwait"),
    @SerialName("singapore")
    SINGAPORE("Singapore"),
    @SerialName("turkey")
    TURKEY("Turkey, Diyanet"),
    @SerialName("tehran")
    TEHRAN("Institute of Geophysics, Tehran"),
    @SerialName("moonsighting")
    MOONSIGHTING("Moonsighting Committee")
}

@Serializable
enum class MadhabId(val label: String) {
    @SerialName("shafi")
    SHAFI("Shafi'i"),
    @SerialName("hanafi")
    HANAFI("Hanafi")
}

@Serializable
enum class HighLatitudeRuleId(val label: String) {
    @SerialName("middle_of_the_night")
    MIDDLE_OF_THE_NIGHT("Middle of the night"),
    @SerialName("seventh_of_the_night")
    SEVENTH_OF_THE_NIGHT("Seventh of the night"),
    @SerialName("twilight_angle")
    TWILIGHT_ANGLE("Twilight angle")
}

@Serializable
enum class PrayerAlertAction(val label: String) {
    @SerialName("full_adhan")
    FULL_ADHAN("Full adhan"),
    @SerialName("fajr_adhan")
    FAJR_ADHAN("Fajr adhan"),
    @SerialName("short_takbeer")
    SHORT_TAKBEER("Short takbeer"),
    @SerialName("chime")
    CHIME("Notification sound"),
    @SerialName("toast_only")
    TOAST_ONLY("Notification only"),
    @SerialName("off")
    OFF("Off")
}

@Serializable
enum class ThemeMode(val label: String) {
    @SerialName("dark")
    DARK("Dark"),
    @SerialName("light")
    LIGHT("Light"),
    @SerialName("system")
    SYSTEM("System")
}

@Serializable
enum class TimeFormat(val label: String) {
    @SerialName("12h")
    H12("12-hour"),
    @SerialName("24h")
    H24("24-hour")
}

@Serializable
enum class PrayerMark(val label: String) {
    @SerialName("on_time")
    ON_TIME("On time"),
    @SerialName("late")
    LATE("Late"),
    @SerialName("missed")
    MISSED("Missed")
}

@Serializable
data class LocationConfig(
    val city: String = "Dubai",
    val country: String = "United Arab Emirates",
    val latitude: Double = 25.2048,
    val longitude: Double = 55.2708,
    val timezone: String = "Asia/Dubai"
)

@Serializable
data class PrayerNotificationRule(
    val action: PrayerAlertAction = PrayerAlertAction.FULL_ADHAN,
    val preReminderMinutes: Int = 10,
    val iqamahMinutes: Int = 0,
    val offsetMinutes: Int = 0,
    val playDuaAfter: Boolean = false
)

@Serializable
data class CustomVoice(
    val id: String,
    val name: String,
    val kind: String,
    val filePath: String
)

@Serializable
data class AppSettings(
    val onboarded: Boolean = false,
    val location: LocationConfig = LocationConfig(),
    val method: CalculationMethodId = CalculationMethodId.UMM_AL_QURA,
    val madhab: MadhabId = MadhabId.SHAFI,
    val highLatitudeRule: HighLatitudeRuleId = HighLatitudeRuleId.MIDDLE_OF_THE_NIGHT,
    val theme: ThemeMode = ThemeMode.DARK,
    val timeFormat: TimeFormat = TimeFormat.H12,
    val regularVoiceId: String = "abdul_basit",
    val fajrVoiceId: String = "kuwait_fajr",
    val duaVoiceId: String = "dua_after_adhan",
    val playDuaAfterDefault: Boolean = true,
    val volume: Int = 75,
    val fadeInSeconds: Int = 3,
    val showArabicNames: Boolean = true,
    val persistentNotification: Boolean = true,
    val notificationsOnly: Boolean = false,
    val rules: Map<PrayerId, PrayerNotificationRule> = defaultRules(),
    val customVoices: List<CustomVoice> = emptyList()
) {
    companion object {
        fun defaultRules(): Map<PrayerId, PrayerNotificationRule> = mapOf(
            PrayerId.FAJR to PrayerNotificationRule(
                action = PrayerAlertAction.FAJR_ADHAN,
                preReminderMinutes = 15,
                iqamahMinutes = 20,
                offsetMinutes = 0,
                playDuaAfter = false
            ),
            PrayerId.SUNRISE to PrayerNotificationRule(
                action = PrayerAlertAction.OFF,
                preReminderMinutes = 0,
                iqamahMinutes = 0,
                offsetMinutes = 0,
                playDuaAfter = false
            ),
            PrayerId.DHUHR to PrayerNotificationRule(
                action = PrayerAlertAction.FULL_ADHAN,
                preReminderMinutes = 10,
                iqamahMinutes = 0,
                offsetMinutes = 0,
                playDuaAfter = false
            ),
            PrayerId.ASR to PrayerNotificationRule(
                action = PrayerAlertAction.FULL_ADHAN,
                preReminderMinutes = 10,
                iqamahMinutes = 0,
                offsetMinutes = 0,
                playDuaAfter = false
            ),
            PrayerId.MAGHRIB to PrayerNotificationRule(
                action = PrayerAlertAction.FULL_ADHAN,
                preReminderMinutes = 10,
                iqamahMinutes = 0,
                offsetMinutes = 0,
                playDuaAfter = true
            ),
            PrayerId.ISHA to PrayerNotificationRule(
                action = PrayerAlertAction.FULL_ADHAN,
                preReminderMinutes = 10,
                iqamahMinutes = 0,
                offsetMinutes = 0,
                playDuaAfter = false
            )
        )
    }
}

data class PrayerEntry(
    val id: PrayerId,
    val name: String,
    val arabicName: String,
    val timestampMs: Long,
    val minutesFromMidnight: Double,
    val formattedTime: String,
    val isPast: Boolean,
    val isNext: Boolean,
    val isMuted: Boolean
)

data class SolarPoint(
    val minutes: Int,
    val altitudeDeg: Double
)

data class DaySchedule(
    val dateIso: String,
    val gregorianLabel: String,
    val hijriLabel: String,
    val hijriArabic: String,
    val qiblaDegrees: Double,
    val qiblaCompass: String,
    val nowMinutes: Double,
    val prayers: List<PrayerEntry>,
    val nextPrayer: PrayerEntry?,
    val secondsToNext: Long,
    val solarCurve: List<SolarPoint>
)

data class MonthDayRow(
    val dateIso: String,
    val dayNumber: Int,
    val weekdayShort: String,
    val hijriShort: String,
    val fajr: String,
    val sunrise: String,
    val dhuhr: String,
    val asr: String,
    val maghrib: String,
    val isha: String,
    val isToday: Boolean,
    val occasion: String?
)

data class MonthSchedule(
    val year: Int,
    val month: Int,
    val monthLabel: String,
    val hijriSpan: String,
    val days: List<MonthDayRow>
)

@Serializable
data class VoiceCatalogEntryRaw(
    val id: String,
    val name: String,
    val origin: String,
    val kind: String,
    val bundled: Boolean,
    val filename: String,
    val url: String? = null,
    @SerialName("size_kb")
    val sizeKb: Int = 0
)

data class VoiceCatalogItem(
    val id: String,
    val name: String,
    val origin: String,
    val kind: String,
    val bundled: Boolean,
    val downloaded: Boolean,
    val custom: Boolean,
    val sizeKb: Int,
    val assetName: String?,
    val localPath: String?
)

data class AudioPlaybackState(
    val isPlaying: Boolean = false,
    val voiceId: String? = null,
    val voiceName: String? = null,
    val prayerId: PrayerId? = null,
    val prayerName: String? = null,
    val elapsedSeconds: Int = 0,
    val durationSeconds: Int = 0
)

@Serializable
data class ActiveSnooze(
    val id: String,
    val prayerId: PrayerId,
    val prayerName: String,
    val prayerArabic: String,
    val kind: String,
    val dueAtMs: Long
)

@Serializable
data class TrackerEntry(
    val dateIso: String,
    val prayerId: PrayerId,
    val status: PrayerMark
)

data class IslamicOccasion(
    val id: String,
    val name: String,
    val arabicName: String,
    val hijriMonth: Int,
    val hijriDay: Int,
    val hijriLabel: String,
    val gregorianIso: String,
    val gregorianLabel: String,
    val daysUntil: Long,
    val isToday: Boolean,
    val note: String
)

data class CitySearchResult(
    val id: Long,
    val name: String,
    val admin1: String?,
    val country: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String
)

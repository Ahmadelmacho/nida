use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PrayerId {
    Fajr,
    Sunrise,
    Dhuhr,
    Asr,
    Maghrib,
    Isha,
}

impl PrayerId {
    pub fn all() -> [PrayerId; 6] {
        [
            PrayerId::Fajr,
            PrayerId::Sunrise,
            PrayerId::Dhuhr,
            PrayerId::Asr,
            PrayerId::Maghrib,
            PrayerId::Isha,
        ]
    }

    pub fn display_name(self) -> &'static str {
        match self {
            PrayerId::Fajr => "Fajr",
            PrayerId::Sunrise => "Sunrise",
            PrayerId::Dhuhr => "Dhuhr",
            PrayerId::Asr => "Asr",
            PrayerId::Maghrib => "Maghrib",
            PrayerId::Isha => "Isha",
        }
    }

    pub fn arabic_name(self) -> &'static str {
        match self {
            PrayerId::Fajr => "الفجر",
            PrayerId::Sunrise => "الشروق",
            PrayerId::Dhuhr => "الظهر",
            PrayerId::Asr => "العصر",
            PrayerId::Maghrib => "المغرب",
            PrayerId::Isha => "العشاء",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum CalculationMethodId {
    UmmAlQura,
    MuslimWorldLeague,
    NorthAmerica,
    Egyptian,
    Karachi,
    Dubai,
    Qatar,
    Kuwait,
    Singapore,
    Turkey,
    Tehran,
    Moonsighting,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MadhabId {
    Shafi,
    Hanafi,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum HighLatitudeRuleId {
    MiddleOfTheNight,
    SeventhOfTheNight,
    TwilightAngle,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PrayerAlertAction {
    FullAdhan,
    FajrAdhan,
    ShortTakbeer,
    Chime,
    ToastOnly,
    Off,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ThemeMode {
    Dark,
    Light,
    System,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TimeFormat {
    #[serde(rename = "12h")]
    H12,
    #[serde(rename = "24h")]
    H24,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LocationConfig {
    pub city: String,
    pub country: String,
    pub latitude: f64,
    pub longitude: f64,
    pub timezone: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PrayerNotificationRule {
    pub action: PrayerAlertAction,
    pub pre_reminder_minutes: u32,
    pub iqamah_minutes: u32,
    pub offset_minutes: i32,
    pub play_dua_after: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomVoice {
    pub id: String,
    pub name: String,
    pub kind: String,
    pub file_path: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppSettings {
    pub onboarded: bool,
    pub location: LocationConfig,
    pub method: CalculationMethodId,
    pub madhab: MadhabId,
    pub high_latitude_rule: HighLatitudeRuleId,
    pub theme: ThemeMode,
    pub time_format: TimeFormat,
    pub regular_voice_id: String,
    pub fajr_voice_id: String,
    pub dua_voice_id: String,
    pub play_dua_after_default: bool,
    pub volume: u8,
    pub fade_in_seconds: u8,
    pub launch_at_login: bool,
    pub start_minimized: bool,
    pub quiet_during_fullscreen: bool,
    pub auto_check_updates: bool,
    pub show_arabic_names: bool,
    #[serde(default)]
    pub notifications_only: bool,
    pub rules: HashMap<PrayerId, PrayerNotificationRule>,
    pub custom_voices: Vec<CustomVoice>,
}

impl Default for AppSettings {
    fn default() -> Self {
        let mut rules = HashMap::new();
        rules.insert(
            PrayerId::Fajr,
            PrayerNotificationRule {
                action: PrayerAlertAction::FajrAdhan,
                pre_reminder_minutes: 15,
                iqamah_minutes: 20,
                offset_minutes: 0,
                play_dua_after: false,
            },
        );
        rules.insert(
            PrayerId::Sunrise,
            PrayerNotificationRule {
                action: PrayerAlertAction::Off,
                pre_reminder_minutes: 0,
                iqamah_minutes: 0,
                offset_minutes: 0,
                play_dua_after: false,
            },
        );
        for prayer in [PrayerId::Dhuhr, PrayerId::Asr, PrayerId::Maghrib, PrayerId::Isha] {
            rules.insert(
                prayer,
                PrayerNotificationRule {
                    action: PrayerAlertAction::FullAdhan,
                    pre_reminder_minutes: 10,
                    iqamah_minutes: 0,
                    offset_minutes: 0,
                    play_dua_after: prayer == PrayerId::Maghrib,
                },
            );
        }

        Self {
            onboarded: false,
            location: LocationConfig {
                city: "Dubai".to_string(),
                country: "United Arab Emirates".to_string(),
                latitude: 25.2048,
                longitude: 55.2708,
                timezone: "Asia/Dubai".to_string(),
            },
            method: CalculationMethodId::UmmAlQura,
            madhab: MadhabId::Shafi,
            high_latitude_rule: HighLatitudeRuleId::MiddleOfTheNight,
            theme: ThemeMode::Dark,
            time_format: TimeFormat::H12,
            regular_voice_id: "abdul_basit".to_string(),
            fajr_voice_id: "kuwait_fajr".to_string(),
            dua_voice_id: "dua_after_adhan".to_string(),
            play_dua_after_default: true,
            volume: 75,
            fade_in_seconds: 3,
            launch_at_login: true,
            start_minimized: true,
            quiet_during_fullscreen: true,
            auto_check_updates: true,
            show_arabic_names: true,
            notifications_only: false,
            rules,
            custom_voices: Vec::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PrayerEntry {
    pub id: PrayerId,
    pub name: String,
    pub arabic_name: String,
    pub timestamp_ms: i64,
    pub minutes_from_midnight: f64,
    pub formatted_time: String,
    pub is_past: bool,
    pub is_next: bool,
    pub is_muted: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SolarPoint {
    pub minutes: u32,
    pub altitude_deg: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DaySchedule {
    pub date_iso: String,
    pub gregorian_label: String,
    pub hijri_label: String,
    pub hijri_arabic: String,
    pub qibla_degrees: f64,
    pub qibla_compass: String,
    pub now_minutes: f64,
    pub prayers: Vec<PrayerEntry>,
    pub next_prayer: Option<PrayerEntry>,
    pub seconds_to_next: i64,
    pub solar_curve: Vec<SolarPoint>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MonthDayRow {
    pub date_iso: String,
    pub day_number: u32,
    pub weekday_short: String,
    pub hijri_short: String,
    pub fajr: String,
    pub sunrise: String,
    pub dhuhr: String,
    pub asr: String,
    pub maghrib: String,
    pub isha: String,
    pub is_today: bool,
    pub occasion: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MonthSchedule {
    pub year: i32,
    pub month: u32,
    pub month_label: String,
    pub hijri_span: String,
    pub days: Vec<MonthDayRow>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VoiceCatalogEntryRaw {
    pub id: String,
    pub name: String,
    pub origin: String,
    pub kind: String,
    pub bundled: bool,
    pub filename: String,
    pub url: Option<String>,
    #[serde(alias = "size_kb")]
    pub size_kb: u32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VoiceCatalogItem {
    pub id: String,
    pub name: String,
    pub origin: String,
    pub kind: String,
    pub bundled: bool,
    pub downloaded: bool,
    pub custom: bool,
    pub size_kb: u32,
    pub local_path: Option<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AudioPlaybackState {
    pub is_playing: bool,
    pub voice_id: Option<String>,
    pub voice_name: Option<String>,
    pub prayer_id: Option<PrayerId>,
    pub prayer_name: Option<String>,
    pub prayer_arabic: Option<String>,
    pub elapsed_seconds: u32,
    pub duration_seconds: u32,
    pub is_test: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ActiveAlertPayload {
    pub kind: String,
    pub prayer_id: PrayerId,
    pub prayer_name: String,
    pub prayer_arabic: String,
    pub time_label: String,
    pub voice_name: Option<String>,
    pub message: String,
    pub is_playing_audio: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CitySearchResult {
    pub id: i64,
    pub name: String,
    pub admin1: Option<String>,
    pub country: String,
    pub latitude: f64,
    pub longitude: f64,
    pub timezone: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateStatus {
    pub available: bool,
    pub current_version: String,
    pub latest_version: Option<String>,
    pub notes: Option<String>,
    #[serde(default)]
    pub release_url: Option<String>,
    #[serde(default)]
    pub download_url: Option<String>,
    #[serde(default)]
    pub published_at: Option<String>,
    #[serde(default)]
    pub asset_size_bytes: Option<u64>,
    #[serde(default)]
    pub can_auto_install: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateProgress {
    pub phase: String,
    pub downloaded_bytes: u64,
    pub total_bytes: Option<u64>,
    pub percent: Option<u8>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstallOutcome {
    pub mode: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ActiveSnooze {
    pub id: String,
    pub prayer_id: PrayerId,
    pub prayer_name: String,
    pub prayer_arabic: String,
    pub kind: String,
    pub due_at_ms: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PrayerMark {
    OnTime,
    Late,
    Missed,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackerEntry {
    pub date_iso: String,
    pub prayer_id: PrayerId,
    pub status: PrayerMark,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackerRange {
    pub from: String,
    pub to: String,
    pub entries: Vec<TrackerEntry>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IslamicOccasion {
    pub id: String,
    pub name: String,
    pub arabic_name: String,
    pub hijri_month: u32,
    pub hijri_day: u32,
    pub hijri_label: String,
    pub gregorian_iso: String,
    pub gregorian_label: String,
    pub days_until: i64,
    pub is_today: bool,
    pub note: String,
}

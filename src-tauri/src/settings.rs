use crate::models::AppSettings;
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

static SEQUENCE: AtomicU64 = AtomicU64::new(0);

pub fn next_sequence() -> u64 {
    SEQUENCE.fetch_add(1, Ordering::Relaxed)
}

pub fn unique_tag() -> String {
    format!("{}.{}", std::process::id(), next_sequence())
}

pub fn app_dir() -> PathBuf {
    dirs::config_dir()
        .unwrap_or_else(std::env::temp_dir)
        .join("Nida")
}

pub fn settings_path() -> PathBuf {
    app_dir().join("settings.json")
}

pub fn load() -> AppSettings {
    load_from(&settings_path())
}

pub fn save(settings: &AppSettings) -> Result<(), String> {
    save_to(&settings_path(), settings)
}

pub fn sanitize(mut settings: AppSettings) -> AppSettings {
    settings.volume = settings.volume.min(100);
    settings.fade_in_seconds = settings.fade_in_seconds.min(30);
    settings.location.latitude = settings.location.latitude.clamp(-90.0, 90.0);
    settings.location.longitude = settings.location.longitude.clamp(-180.0, 180.0);
    for (prayer, rule) in AppSettings::default().rules {
        let rule = settings.rules.entry(prayer).or_insert(rule);
        rule.offset_minutes = rule.offset_minutes.clamp(-120, 120);
        rule.pre_reminder_minutes = rule.pre_reminder_minutes.min(120);
        rule.iqamah_minutes = rule.iqamah_minutes.min(120);
    }
    settings
}

pub fn merge_incoming(current: &AppSettings, incoming: AppSettings) -> AppSettings {
    let mut merged = sanitize(incoming);
    merged.custom_voices = current.custom_voices.clone();
    merged
}

pub fn load_from(path: &Path) -> AppSettings {
    fs::read_to_string(path)
        .ok()
        .and_then(|text| serde_json::from_str(&text).ok())
        .map(sanitize)
        .unwrap_or_default()
}

pub fn save_to(path: &Path, settings: &AppSettings) -> Result<(), String> {
    let json = serde_json::to_vec_pretty(settings).map_err(|e| e.to_string())?;
    write_atomic(path, &json)
}

pub fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let stem = path
        .file_stem()
        .map(|stem| stem.to_string_lossy().into_owned())
        .unwrap_or_default();
    let temp = path.with_file_name(format!("{stem}.{}.tmp", unique_tag()));
    let written = fs::File::create(&temp)
        .and_then(|mut file| {
            file.write_all(bytes)?;
            file.sync_all()
        })
        .and_then(|_| fs::rename(&temp, path))
        .map_err(|e| e.to_string());
    if written.is_err() {
        let _ = fs::remove_file(&temp);
    }
    written
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::{CustomVoice, MadhabId, PrayerId, TimeFormat};

    fn temp_file(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("nida-test-{}-{}", std::process::id(), name));
        let _ = fs::remove_dir_all(&dir);
        dir.join("settings.json")
    }

    #[test]
    fn settings_round_trip_through_json() {
        let mut settings = AppSettings::default();
        settings.onboarded = true;
        settings.madhab = MadhabId::Hanafi;
        settings.time_format = TimeFormat::H24;
        settings.volume = 40;
        settings.location.city = "London".to_string();
        settings
            .rules
            .get_mut(&PrayerId::Asr)
            .unwrap()
            .offset_minutes = -3;

        let json = serde_json::to_string(&settings).unwrap();
        let restored: AppSettings = serde_json::from_str(&json).unwrap();

        assert_eq!(
            serde_json::to_value(&settings).unwrap(),
            serde_json::to_value(&restored).unwrap()
        );
        assert!(json.contains("\"timeFormat\":\"24h\""));
        assert!(json.contains("\"highLatitudeRule\":\"middle_of_the_night\""));
        assert!(json.contains("\"asr\":{"));
        assert!(json.contains("\"offsetMinutes\":-3"));
    }

    #[test]
    fn settings_round_trip_through_disk() {
        let path = temp_file("disk");
        let mut settings = AppSettings::default();
        settings.volume = 12;
        settings.location.city = "Tokyo".to_string();

        save_to(&path, &settings).unwrap();
        save_to(&path, &settings).unwrap();
        let restored = load_from(&path);

        assert_eq!(restored.volume, 12);
        assert_eq!(restored.location.city, "Tokyo");
        let names: Vec<String> = fs::read_dir(path.parent().unwrap())
            .unwrap()
            .map(|entry| entry.unwrap().file_name().to_string_lossy().into_owned())
            .collect();
        assert_eq!(names, vec!["settings.json".to_string()]);
        let _ = fs::remove_dir_all(path.parent().unwrap());
    }

    #[test]
    fn every_save_uses_its_own_temp_name() {
        let first = unique_tag();
        let second = unique_tag();
        assert_ne!(first, second);
        assert!(first.starts_with(&format!("{}.", std::process::id())));
    }

    #[test]
    fn incoming_settings_never_replace_the_stored_custom_voices() {
        let mut current = AppSettings::default();
        current.custom_voices.push(CustomVoice {
            id: "custom_1".to_string(),
            name: "Mine".to_string(),
            kind: "regular".to_string(),
            file_path: "C:/voices/custom/custom_1.mp3".to_string(),
        });
        let mut incoming = AppSettings {
            volume: 250,
            ..AppSettings::default()
        };
        incoming.custom_voices.push(CustomVoice {
            id: "injected".to_string(),
            name: "Injected".to_string(),
            kind: "regular".to_string(),
            file_path: r"\\server\share\file.mp3".to_string(),
        });

        let merged = merge_incoming(&current, incoming);

        assert_eq!(merged.volume, 100);
        assert_eq!(merged.custom_voices.len(), 1);
        assert_eq!(merged.custom_voices[0].id, "custom_1");

        let emptied = merge_incoming(&current, AppSettings::default());
        assert_eq!(emptied.custom_voices.len(), 1);
    }

    #[test]
    fn out_of_range_values_are_pulled_back() {
        let mut settings = AppSettings::default();
        settings.volume = 250;
        settings.fade_in_seconds = 200;
        settings.location.latitude = 400.0;
        settings.rules.remove(&PrayerId::Isha);
        settings
            .rules
            .get_mut(&PrayerId::Fajr)
            .unwrap()
            .offset_minutes = 9000;

        let clean = sanitize(settings);

        assert_eq!(clean.volume, 100);
        assert_eq!(clean.fade_in_seconds, 30);
        assert_eq!(clean.location.latitude, 90.0);
        assert_eq!(clean.rules.len(), 6);
        assert_eq!(clean.rules[&PrayerId::Fajr].offset_minutes, 120);
    }

    #[test]
    fn missing_or_corrupted_file_falls_back_to_default() {
        let path = temp_file("corrupt");
        assert_eq!(load_from(&path).volume, AppSettings::default().volume);

        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(&path, "{\"onboarded\": tr").unwrap();
        let restored = load_from(&path);

        assert!(!restored.onboarded);
        assert_eq!(restored.rules.len(), 6);
        let _ = fs::remove_dir_all(path.parent().unwrap());
    }
}

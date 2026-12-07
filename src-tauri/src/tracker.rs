use crate::models::{PrayerId, PrayerMark, TrackerEntry, TrackerRange};
use chrono::{NaiveDate, Utc};
use std::fs;
use std::io::ErrorKind;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

static FILE_LOCK: Mutex<()> = Mutex::new(());

pub fn tracker_path() -> PathBuf {
    crate::settings::app_dir().join("tracker.json")
}

pub fn get_range(from: &str, to: &str) -> Result<TrackerRange, String> {
    get_range_in(&tracker_path(), from, to)
}

pub fn get_all() -> Result<Vec<TrackerEntry>, String> {
    get_all_in(&tracker_path())
}

pub fn get_all_in(path: &Path) -> Result<Vec<TrackerEntry>, String> {
    let _guard = crate::lock(&FILE_LOCK);
    let mut entries = load(path)?;
    sort(&mut entries);
    Ok(entries)
}

pub fn set_mark(
    date_iso: &str,
    prayer_id: PrayerId,
    status: Option<PrayerMark>,
) -> Result<Option<TrackerEntry>, String> {
    set_mark_in(&tracker_path(), date_iso, prayer_id, status)
}

pub fn set_marks_bulk(updates: &[(String, PrayerId, Option<PrayerMark>)]) -> Result<(), String> {
    set_marks_bulk_in(&tracker_path(), updates)
}

pub fn set_marks_bulk_in(
    path: &Path,
    updates: &[(String, PrayerId, Option<PrayerMark>)],
) -> Result<(), String> {
    if updates.is_empty() {
        return Ok(());
    }
    for (date_iso, prayer_id, _) in updates {
        check_date(date_iso)?;
        if *prayer_id == PrayerId::Sunrise {
            return Err(
                "Sunrise is not a prayer. You can mark only Fajr, Dhuhr, Asr, Maghrib and Isha."
                    .to_string(),
            );
        }
    }
    let _guard = crate::lock(&FILE_LOCK);
    let mut entries = load(path)?;
    for (date_iso, prayer_id, status) in updates {
        entries.retain(|entry| !(entry.date_iso == *date_iso && entry.prayer_id == *prayer_id));
        if let Some(mark) = status {
            entries.push(TrackerEntry {
                date_iso: date_iso.clone(),
                prayer_id: *prayer_id,
                status: *mark,
            });
        }
    }
    sort(&mut entries);
    let json = serde_json::to_vec_pretty(&entries).map_err(|error| error.to_string())?;
    crate::settings::write_atomic(path, &json)
}

fn check_date(date_iso: &str) -> Result<(), String> {
    match NaiveDate::parse_from_str(date_iso, "%Y-%m-%d") {
        Ok(date) if date_iso.len() == 10 && date.to_string() == date_iso => Ok(()),
        _ => Err(format!(
            "The date \"{date_iso}\" is not valid. Use the format YYYY-MM-DD."
        )),
    }
}

fn sort(entries: &mut [TrackerEntry]) {
    entries.sort_by(|a, b| {
        (a.date_iso.as_str(), a.prayer_id as u8).cmp(&(b.date_iso.as_str(), b.prayer_id as u8))
    });
}

fn damaged_path(path: &Path) -> PathBuf {
    path.with_extension(format!(
        "damaged.{}.{}.json",
        Utc::now().format("%Y%m%dT%H%M%S"),
        crate::settings::unique_tag()
    ))
}

fn load(path: &Path) -> Result<Vec<TrackerEntry>, String> {
    let bytes = match fs::read(path) {
        Ok(bytes) => bytes,
        Err(error) if error.kind() == ErrorKind::NotFound => return Ok(Vec::new()),
        Err(error) => return Err(format!("Could not read the prayer tracker: {error}")),
    };
    match serde_json::from_slice::<Vec<serde_json::Value>>(&bytes) {
        Ok(values) => Ok(values
            .into_iter()
            .filter_map(|value| serde_json::from_value(value).ok())
            .collect()),
        Err(_) => fs::rename(path, damaged_path(path))
            .map(|_| Vec::new())
            .map_err(|error| format!("The prayer tracker file is damaged: {error}")),
    }
}

pub fn get_range_in(path: &Path, from: &str, to: &str) -> Result<TrackerRange, String> {
    check_date(from)?;
    check_date(to)?;
    let _guard = crate::lock(&FILE_LOCK);
    let mut entries = load(path)?;
    entries.retain(|entry| from <= entry.date_iso.as_str() && entry.date_iso.as_str() <= to);
    sort(&mut entries);
    Ok(TrackerRange {
        from: from.to_string(),
        to: to.to_string(),
        entries,
    })
}

pub fn set_mark_in(
    path: &Path,
    date_iso: &str,
    prayer_id: PrayerId,
    status: Option<PrayerMark>,
) -> Result<Option<TrackerEntry>, String> {
    check_date(date_iso)?;
    if prayer_id == PrayerId::Sunrise {
        return Err(
            "Sunrise is not a prayer. You can mark only Fajr, Dhuhr, Asr, Maghrib and Isha."
                .to_string(),
        );
    }
    let _guard = crate::lock(&FILE_LOCK);
    let mut entries = load(path)?;
    entries.retain(|entry| !(entry.date_iso == date_iso && entry.prayer_id == prayer_id));
    let saved = status.map(|status| TrackerEntry {
        date_iso: date_iso.to_string(),
        prayer_id,
        status,
    });
    entries.extend(saved.clone());
    sort(&mut entries);
    let json = serde_json::to_vec_pretty(&entries).map_err(|error| error.to_string())?;
    crate::settings::write_atomic(path, &json)?;
    Ok(saved)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_file(name: &str) -> PathBuf {
        let dir =
            std::env::temp_dir().join(format!("nida-tracker-test-{}-{}", std::process::id(), name));
        let _ = fs::remove_dir_all(&dir);
        dir.join("tracker.json")
    }

    fn cleanup(path: &Path) {
        let _ = fs::remove_dir_all(path.parent().unwrap());
    }

    fn marks(path: &Path, from: &str, to: &str) -> Vec<(String, PrayerId, PrayerMark)> {
        get_range_in(path, from, to)
            .unwrap()
            .entries
            .into_iter()
            .map(|entry| (entry.date_iso, entry.prayer_id, entry.status))
            .collect()
    }

    #[test]
    fn a_mark_moves_through_every_status_and_then_clears() {
        let path = temp_file("statuses");
        let day = "2026-12-06";
        assert!(marks(&path, day, day).is_empty());

        for status in [PrayerMark::OnTime, PrayerMark::Late, PrayerMark::Missed] {
            let saved = set_mark_in(&path, day, PrayerId::Fajr, Some(status))
                .unwrap()
                .unwrap();
            assert_eq!(saved.date_iso, day);
            assert_eq!(saved.prayer_id, PrayerId::Fajr);
            assert_eq!(saved.status, status);
            assert_eq!(
                marks(&path, day, day),
                vec![(day.to_string(), PrayerId::Fajr, status)]
            );
        }

        assert!(
            set_mark_in(&path, day, PrayerId::Fajr, None)
                .unwrap()
                .is_none()
        );
        assert!(marks(&path, day, day).is_empty());
        assert!(
            set_mark_in(&path, day, PrayerId::Fajr, None)
                .unwrap()
                .is_none()
        );
        cleanup(&path);
    }

    #[test]
    fn the_range_keeps_only_its_dates_in_sorted_order() {
        let path = temp_file("range");
        let taps = [
            ("2026-12-07", PrayerId::Isha, PrayerMark::Late),
            ("2026-12-05", PrayerId::Asr, PrayerMark::OnTime),
            ("2026-12-06", PrayerId::Maghrib, PrayerMark::Missed),
            ("2026-12-06", PrayerId::Fajr, PrayerMark::OnTime),
            ("2026-12-08", PrayerId::Dhuhr, PrayerMark::OnTime),
            ("2027-01-01", PrayerId::Fajr, PrayerMark::Late),
            ("2026-12-06", PrayerId::Dhuhr, PrayerMark::Late),
        ];
        for (day, prayer, status) in taps {
            set_mark_in(&path, day, prayer, Some(status)).unwrap();
        }

        let range = get_range_in(&path, "2026-12-06", "2026-12-07").unwrap();
        assert_eq!(range.from, "2026-12-06");
        assert_eq!(range.to, "2026-12-07");
        assert_eq!(
            marks(&path, "2026-12-06", "2026-12-07"),
            vec![
                ("2026-12-06".to_string(), PrayerId::Fajr, PrayerMark::OnTime),
                ("2026-12-06".to_string(), PrayerId::Dhuhr, PrayerMark::Late),
                (
                    "2026-12-06".to_string(),
                    PrayerId::Maghrib,
                    PrayerMark::Missed
                ),
                ("2026-12-07".to_string(), PrayerId::Isha, PrayerMark::Late),
            ]
        );
        assert_eq!(marks(&path, "2026-12-05", "2026-12-05").len(), 1);
        assert_eq!(marks(&path, "2026-01-01", "2027-12-31").len(), 7);
        assert!(marks(&path, "2026-12-09", "2026-12-31").is_empty());
        assert!(marks(&path, "2026-12-07", "2026-12-06").is_empty());
        cleanup(&path);
    }

    #[test]
    fn sunrise_and_invalid_dates_are_rejected_and_nothing_is_saved() {
        let path = temp_file("reject");
        let error = set_mark_in(
            &path,
            "2026-12-06",
            PrayerId::Sunrise,
            Some(PrayerMark::OnTime),
        )
        .unwrap_err();
        assert!(error.contains("Sunrise"), "{error}");
        assert!(set_mark_in(&path, "2026-12-06", PrayerId::Sunrise, None).is_err());

        for bad in [
            "",
            "today",
            "2026-13-01",
            "2026-02-30",
            "2026-1-5",
            "06-12-2026",
            "2026/12/06",
            "2026-12-06T10:00",
            " 2026-12-06",
            "+12026-12-06",
        ] {
            let error =
                set_mark_in(&path, bad, PrayerId::Fajr, Some(PrayerMark::OnTime)).unwrap_err();
            assert!(error.contains("YYYY-MM-DD"), "{bad}: {error}");
            assert!(get_range_in(&path, bad, "2026-12-31").is_err(), "{bad}");
            assert!(get_range_in(&path, "2026-01-01", bad).is_err(), "{bad}");
        }
        assert!(!path.exists());
        cleanup(&path);
    }

    #[test]
    fn marks_round_trip_through_the_file_on_disk() {
        let path = temp_file("disk");
        set_mark_in(&path, "2026-12-06", PrayerId::Asr, Some(PrayerMark::OnTime)).unwrap();
        set_mark_in(
            &path,
            "2026-12-06",
            PrayerId::Isha,
            Some(PrayerMark::Missed),
        )
        .unwrap();
        set_mark_in(&path, "2026-12-05", PrayerId::Fajr, Some(PrayerMark::Late)).unwrap();

        let text = fs::read_to_string(&path).unwrap();
        let stored: Vec<TrackerEntry> = serde_json::from_str(&text).unwrap();
        assert_eq!(stored.len(), 3);
        assert!(text.contains("\"dateIso\": \"2026-12-05\""));
        assert!(text.contains("\"prayerId\": \"asr\""));
        assert!(text.contains("\"status\": \"on_time\""));
        assert_eq!(
            marks(&path, "2026-12-01", "2026-12-31"),
            vec![
                ("2026-12-05".to_string(), PrayerId::Fajr, PrayerMark::Late),
                ("2026-12-06".to_string(), PrayerId::Asr, PrayerMark::OnTime),
                ("2026-12-06".to_string(), PrayerId::Isha, PrayerMark::Missed),
            ]
        );
        let names: Vec<String> = fs::read_dir(path.parent().unwrap())
            .unwrap()
            .map(|entry| entry.unwrap().file_name().to_string_lossy().into_owned())
            .collect();
        assert_eq!(names, vec!["tracker.json".to_string()]);
        cleanup(&path);
    }

    #[test]
    fn taps_at_the_same_time_all_reach_the_file() {
        let path = temp_file("threads");
        let prayers = [
            PrayerId::Fajr,
            PrayerId::Dhuhr,
            PrayerId::Asr,
            PrayerId::Maghrib,
            PrayerId::Isha,
        ];
        let handles: Vec<_> = (1..=8u32)
            .flat_map(|day| prayers.map(|prayer| (day, prayer)))
            .map(|(day, prayer)| {
                let path = path.clone();
                std::thread::spawn(move || {
                    set_mark_in(
                        &path,
                        &format!("2026-12-{day:02}"),
                        prayer,
                        Some(PrayerMark::OnTime),
                    )
                    .unwrap();
                })
            })
            .collect();
        for handle in handles {
            handle.join().unwrap();
        }
        assert_eq!(marks(&path, "2026-12-01", "2026-12-31").len(), 40);
        cleanup(&path);
    }

    fn backups(path: &Path) -> Vec<PathBuf> {
        let mut found: Vec<PathBuf> = fs::read_dir(path.parent().unwrap())
            .unwrap()
            .map(|entry| entry.unwrap().path())
            .filter(|file| {
                let name = file.file_name().unwrap().to_string_lossy().into_owned();
                name.starts_with("tracker.damaged.") && name.ends_with(".json")
            })
            .collect();
        found.sort();
        found
    }

    #[test]
    fn a_damaged_file_is_kept_aside_and_the_tracker_starts_again() {
        let path = temp_file("damaged");
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        let damaged: [&[u8]; 3] = [
            b"[{\"dateIso\": \"2026-12",
            &[0xff, 0xfe, b'[', b']'],
            b"{\"dateIso\": \"2026-12-06\"}",
        ];

        for (index, bytes) in damaged.iter().enumerate() {
            fs::write(&path, bytes).unwrap();
            assert!(marks(&path, "2026-01-01", "2026-12-31").is_empty());
            assert!(!path.exists());
            let kept = backups(&path);
            assert_eq!(kept.len(), index + 1);
            assert!(kept.iter().any(|file| fs::read(file).unwrap() == *bytes));
        }

        set_mark_in(
            &path,
            "2026-12-06",
            PrayerId::Fajr,
            Some(PrayerMark::OnTime),
        )
        .unwrap();
        assert_eq!(marks(&path, "2026-12-06", "2026-12-06").len(), 1);
        assert_eq!(backups(&path).len(), 3);
        cleanup(&path);
    }

    #[test]
    fn one_malformed_entry_does_not_cost_the_valid_marks() {
        let path = temp_file("partial");
        fs::create_dir_all(path.parent().unwrap()).unwrap();
        fs::write(
            &path,
            r#"[
                {"dateIso": "2026-12-05", "prayerId": "fajr", "status": "late"},
                {"dateIso": "2026-12-05", "prayerId": "asr", "status": "sometimes"},
                {"dateIso": 20261205, "prayerId": "isha"},
                "note",
                {"dateIso": "2026-12-06", "prayerId": "isha", "status": "missed"}
            ]"#,
        )
        .unwrap();

        let kept = vec![
            ("2026-12-05".to_string(), PrayerId::Fajr, PrayerMark::Late),
            ("2026-12-06".to_string(), PrayerId::Isha, PrayerMark::Missed),
        ];
        assert_eq!(marks(&path, "2026-12-01", "2026-12-31"), kept);
        assert!(backups(&path).is_empty());

        set_mark_in(&path, "2026-12-06", PrayerId::Asr, Some(PrayerMark::OnTime)).unwrap();
        assert_eq!(marks(&path, "2026-12-01", "2026-12-31").len(), 3);
        assert_eq!(marks(&path, "2026-12-05", "2026-12-05"), kept[..1]);
        assert!(backups(&path).is_empty());
        cleanup(&path);
    }
}

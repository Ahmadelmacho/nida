use crate::models::{
    ActiveAlertPayload, ActiveSnooze, AppSettings, AudioPlaybackState, CitySearchResult,
    DaySchedule, InstallOutcome, IslamicOccasion, LocationConfig, MonthSchedule, PrayerId,
    PrayerMark, TrackerEntry, TrackerRange, UpdateStatus, VoiceCatalogItem,
};
use crate::scheduler::AlertKind;
use crate::sync::{EmailStartResponse, SyncStatePayload};
use crate::{
    AppState, audio, location, lock, occasions, prayer, scheduler, settings, tracker, tray,
    updater, windows_platform,
};
use chrono::{NaiveDate, Utc};
use std::path::{Path, PathBuf};
use tauri::{AppHandle, Emitter, Manager, State};
use tauri_plugin_autostart::ManagerExt;
use tauri_plugin_notification::NotificationExt;

type CommandResult<T> = Result<T, String>;

const NO_TIMES: &str = "Prayer times cannot be calculated for this location and date";
const MAX_CSV_BYTES: usize = 2 * 1024 * 1024;
const TRACKER_EVENT: &str = "nida://tracker-updated";
const UNSAFE_URL_CHARS: &str = "\"'`<>|^;$(){}\\";
const FUTURE_MARK: &str = "A prayer on a future date cannot be marked.";

fn current_settings(app: &AppHandle) -> AppSettings {
    lock(&app.state::<AppState>().settings).clone()
}

fn update_settings<T>(
    app: &AppHandle,
    change: impl FnOnce(&mut AppSettings) -> CommandResult<T>,
) -> CommandResult<(AppSettings, T)> {
    let state = app.state::<AppState>();
    let outcome = {
        let _writer = lock(&state.settings_write);
        let mut draft = lock(&state.settings).clone();
        let value = change(&mut draft)?;
        settings::save(&draft)?;
        *lock(&state.settings) = draft.clone();
        let _ = app.emit(scheduler::SETTINGS_EVENT, &draft);
        (draft, value)
    };
    scheduler::mark_changed(app);
    Ok(outcome)
}

fn voice_item(app: &AppHandle, voice_id: &str) -> CommandResult<VoiceCatalogItem> {
    all_voices(app)
        .into_iter()
        .find(|voice| voice.id == voice_id)
        .ok_or_else(|| "Unknown voice".to_string())
}

fn apply_autostart(app: &AppHandle, wanted: bool) -> bool {
    if cfg!(debug_assertions) {
        return wanted;
    }
    let manager = app.autolaunch();
    let changed = if wanted {
        manager.enable()
    } else {
        manager.disable()
    };
    match changed {
        Ok(()) => wanted,
        Err(_) => manager.is_enabled().unwrap_or(false),
    }
}

fn csv_target(path: &str, content: &str) -> CommandResult<PathBuf> {
    if content.len() > MAX_CSV_BYTES {
        return Err("The CSV file is larger than 2 MB".to_string());
    }
    let target = PathBuf::from(path);
    let is_csv = target
        .extension()
        .is_some_and(|extension| extension.eq_ignore_ascii_case("csv"));
    if !target.is_absolute() || !is_csv {
        return Err("Choose a full path that ends in .csv".to_string());
    }
    Ok(target)
}

fn checked_url(url: &str) -> CommandResult<&str> {
    let clean = url.starts_with("https://")
        && !url.chars().any(|character| {
            character.is_whitespace()
                || character.is_control()
                || UNSAFE_URL_CHARS.contains(character)
        });
    let safe = clean
        && reqwest::Url::parse(url).is_ok_and(|parsed| {
            parsed.scheme() == "https" && parsed.host_str().is_some_and(|host| !host.is_empty())
        });
    if safe {
        Ok(url)
    } else {
        Err("Only plain https links can be opened".to_string())
    }
}

fn is_future_mark(date_iso: &str, today: NaiveDate) -> bool {
    date_iso
        .parse::<NaiveDate>()
        .is_ok_and(|date| date > today)
}

fn zoom_factor(factor: f64) -> CommandResult<f64> {
    if factor.is_finite() {
        Ok(factor.clamp(0.75, 1.5))
    } else {
        Err("The zoom level is not a number".to_string())
    }
}

#[tauri::command]
pub fn get_settings(state: State<AppState>) -> AppSettings {
    lock(&state.settings).clone()
}

#[tauri::command]
pub fn save_settings(app: AppHandle, settings: AppSettings) -> CommandResult<AppSettings> {
    let previous = current_settings(&app);
    let (updated, ()) = update_settings(&app, |draft| {
        *draft = settings::merge_incoming(draft, settings);
        draft.launch_at_login = apply_autostart(&app, draft.launch_at_login);
        Ok(())
    })?;
    app.state::<AppState>()
        .sync
        .record_local_settings_change(&app, &previous, &updated);
    Ok(updated)
}

#[tauri::command]
pub fn get_today_schedule(state: State<AppState>) -> CommandResult<DaySchedule> {
    let settings = lock(&state.settings).clone();
    let muted = lock(&state.muted).clone();
    prayer::build_day_schedule(&settings, Utc::now(), &muted).ok_or_else(|| NO_TIMES.to_string())
}

#[tauri::command]
pub fn get_month_schedule(
    state: State<AppState>,
    year: i32,
    month: u32,
) -> CommandResult<MonthSchedule> {
    let settings = lock(&state.settings).clone();
    let today = Utc::now()
        .with_timezone(&prayer::tz_of(&settings.location))
        .date_naive();
    prayer::build_month_schedule(&settings, year, month, today)
        .ok_or_else(|| "The month is not valid".to_string())
}

#[tauri::command]
pub async fn search_cities(query: String) -> CommandResult<Vec<CitySearchResult>> {
    location::search_cities(&query).await
}

#[tauri::command]
pub async fn detect_location() -> CommandResult<LocationConfig> {
    location::detect_location().await
}

fn all_voices(app: &AppHandle) -> Vec<VoiceCatalogItem> {
    let resource_dir = app.path().resource_dir().ok();
    audio::list_voices(resource_dir.as_deref(), &current_settings(app))
}

#[tauri::command]
pub fn list_voices(app: AppHandle) -> Vec<VoiceCatalogItem> {
    all_voices(&app)
}

#[tauri::command]
pub async fn download_voice(app: AppHandle, voice_id: String) -> CommandResult<VoiceCatalogItem> {
    audio::download_voice(&app, &voice_id).await?;
    voice_item(&app, &voice_id)
}

#[tauri::command(async)]
pub fn import_custom_voice(
    app: AppHandle,
    name: String,
    kind: String,
    source_path: String,
) -> CommandResult<VoiceCatalogItem> {
    let voice = audio::import_custom_voice(Path::new(&source_path), &name, &kind)?;
    let stored = update_settings(&app, |draft| {
        draft.custom_voices.push(voice.clone());
        Ok(())
    });
    if let Err(error) = stored {
        let _ = std::fs::remove_file(&voice.file_path);
        return Err(error);
    }
    voice_item(&app, &voice.id)
}

#[tauri::command(async)]
pub fn delete_voice(app: AppHandle, voice_id: String) -> CommandResult<Vec<VoiceCatalogItem>> {
    update_settings(&app, |draft| audio::delete_voice(draft, &voice_id))?;
    Ok(all_voices(&app))
}

#[tauri::command]
pub fn play_voice_preview(app: AppHandle, voice_id: String) -> CommandResult<AudioPlaybackState> {
    let settings = current_settings(&app);
    let resource_dir = app.path().resource_dir().ok();
    let (voice, path) = audio::resolve_voice(resource_dir.as_deref(), &settings, &voice_id)
        .ok_or_else(|| "This voice is not downloaded".to_string())?;
    let state = app.state::<AppState>();
    if let Some(active) = lock(&state.active_alert).as_mut() {
        active.alert_owns_audio = false;
    }
    state.audio.play_file(
        path,
        settings.volume,
        settings.fade_in_seconds,
        None,
        AudioPlaybackState {
            voice_id: Some(voice.id),
            voice_name: Some(voice.name),
            is_test: true,
            ..AudioPlaybackState::default()
        },
    );
    Ok(state.audio.state())
}

#[tauri::command]
pub fn test_adhan(app: AppHandle, prayer_id: Option<PrayerId>) -> AudioPlaybackState {
    let settings = current_settings(&app);
    let schedule = prayer::build_day_schedule(&settings, Utc::now(), &prayer::MutedSet::new());
    let prayer = prayer_id
        .or_else(|| {
            schedule
                .as_ref()
                .and_then(|schedule| schedule.next_prayer.as_ref())
                .map(|next| next.id)
        })
        .unwrap_or(PrayerId::Dhuhr);
    let label = schedule
        .and_then(|schedule| {
            schedule
                .prayers
                .into_iter()
                .find(|entry| entry.id == prayer)
                .map(|entry| entry.formatted_time)
        })
        .unwrap_or_default();
    scheduler::trigger_alert(
        &app,
        &settings,
        prayer,
        AlertKind::Prayer,
        &label,
        false,
        None,
    );
    app.state::<AppState>().audio.state()
}

#[tauri::command]
pub fn stop_audio(state: State<AppState>) -> AudioPlaybackState {
    state.audio.stop();
    state.audio.state()
}

#[tauri::command]
pub fn get_audio_state(state: State<AppState>) -> AudioPlaybackState {
    state.audio.state()
}

#[tauri::command]
pub fn toggle_mute_prayer(app: AppHandle, prayer_id: PrayerId) -> CommandResult<DaySchedule> {
    scheduler::toggle_mute(&app, prayer_id)?.ok_or_else(|| NO_TIMES.to_string())
}

#[tauri::command]
pub fn snooze_alert(app: AppHandle, minutes: u32) {
    scheduler::snooze(&app, minutes);
}

#[tauri::command]
pub fn dismiss_alert(app: AppHandle) {
    scheduler::dismiss(&app);
}

#[tauri::command]
pub fn list_snoozes(app: AppHandle) -> Vec<ActiveSnooze> {
    scheduler::list_snoozes(&app)
}

#[tauri::command]
pub fn cancel_snooze(app: AppHandle, id: String) -> Vec<ActiveSnooze> {
    scheduler::cancel_snooze(&app, &id)
}

#[tauri::command]
pub fn send_test_notification(app: AppHandle) -> CommandResult<()> {
    app.notification()
        .builder()
        .title("Nida")
        .body("Notifications are working on this PC.")
        .show()
        .map_err(|e| e.to_string())?;
    windows_platform::play_system_notification_sound();
    Ok(())
}

#[tauri::command]
pub fn open_external_url(url: String) -> CommandResult<()> {
    windows_platform::open_url(checked_url(&url)?)
}

#[tauri::command]
pub fn set_window_zoom(
    app: AppHandle,
    window: tauri::WebviewWindow,
    factor: f64,
) -> CommandResult<()> {
    let clamped = zoom_factor(factor)?;
    window.set_zoom(clamped).map_err(|e| e.to_string())?;
    if window.label() == "tray" {
        tray::resize_tray_window(&app, clamped);
    }
    Ok(())
}

#[tauri::command(async)]
pub fn get_tracker_range(from: String, to: String) -> CommandResult<TrackerRange> {
    tracker::get_range(&from, &to)
}

#[tauri::command(async)]
pub fn set_prayer_mark(
    app: AppHandle,
    date_iso: String,
    prayer_id: PrayerId,
    status: Option<PrayerMark>,
) -> CommandResult<Option<TrackerEntry>> {
    let today = Utc::now()
        .with_timezone(&prayer::tz_of(&current_settings(&app).location))
        .date_naive();
    if status.is_some() && is_future_mark(&date_iso, today) {
        return Err(FUTURE_MARK.to_string());
    }
    let entry = tracker::set_mark(&date_iso, prayer_id, status)?;
    app.state::<AppState>()
        .sync
        .record_local_tracker_change(&app, &date_iso, prayer_id, status);
    let _ = app.emit(
        TRACKER_EVENT,
        serde_json::json!({ "dateIso": date_iso, "prayerId": prayer_id, "status": status }),
    );
    Ok(entry)
}

#[tauri::command]
pub fn get_upcoming_occasions(
    app: AppHandle,
    limit: Option<u32>,
) -> CommandResult<Vec<IslamicOccasion>> {
    let settings = current_settings(&app);
    let today = Utc::now()
        .with_timezone(&prayer::tz_of(&settings.location))
        .date_naive();
    Ok(occasions::upcoming_occasions(
        today,
        limit.unwrap_or(10) as usize,
    ))
}

#[tauri::command]
pub fn resize_alert_window(window: tauri::WebviewWindow, height: u32) -> tauri::Result<()> {
    if window.label() == "alert" && height > 0 {
        tray::resize_alert_window(&window, height)?;
    }
    Ok(())
}

#[tauri::command]
pub fn get_active_alert(state: State<AppState>) -> Option<ActiveAlertPayload> {
    lock(&state.active_alert)
        .as_ref()
        .map(|active| active.payload.clone())
}

#[tauri::command]
pub fn open_main_window(app: AppHandle) {
    tray::hide_popover(&app);
    tray::focus_main_window(&app);
}

#[tauri::command]
pub fn hide_tray_window(app: AppHandle) {
    tray::hide_popover(&app);
}

#[tauri::command]
pub async fn check_for_updates(app: AppHandle) -> CommandResult<UpdateStatus> {
    updater::check(&app).await
}

#[tauri::command]
pub async fn install_update(app: AppHandle) -> CommandResult<InstallOutcome> {
    updater::install(&app).await
}

#[tauri::command]
pub fn restart_app(app: AppHandle) {
    updater::restart_app(&app);
}

#[tauri::command(async)]
pub fn save_csv_file(path: String, content: String) -> CommandResult<()> {
    let target = csv_target(&path, &content)?;
    std::fs::write(target, content).map_err(|e| e.to_string())
}

#[tauri::command]
pub fn get_sync_state(state: State<AppState>) -> SyncStatePayload {
    state.sync.snapshot_state()
}

#[tauri::command]
pub async fn start_email_sign_in(
    state: State<'_, AppState>,
    email: String,
) -> CommandResult<EmailStartResponse> {
    state.sync.start_email_sign_in(&email).await
}

#[tauri::command]
pub async fn verify_email_sign_in(
    app: AppHandle,
    state: State<'_, AppState>,
    email: String,
    code: String,
) -> CommandResult<SyncStatePayload> {
    state.sync.verify_email_sign_in(&app, &email, &code).await
}

#[tauri::command]
pub async fn start_google_sign_in(
    app: AppHandle,
    state: State<'_, AppState>,
) -> CommandResult<SyncStatePayload> {
    state.sync.start_google_sign_in(&app).await
}

#[tauri::command]
pub fn cancel_google_sign_in(app: AppHandle, state: State<AppState>) -> SyncStatePayload {
    state.sync.cancel_google_sign_in(&app)
}

#[tauri::command]
pub async fn sync_now(
    app: AppHandle,
    state: State<'_, AppState>,
) -> CommandResult<SyncStatePayload> {
    state.sync.sync_now(&app).await
}

#[tauri::command]
pub async fn sign_out(app: AppHandle, state: State<'_, AppState>) -> CommandResult<SyncStatePayload> {
    Ok(state.sync.sign_out(&app).await)
}

#[tauri::command]
pub fn forget_remembered_account(app: AppHandle, state: State<AppState>) -> SyncStatePayload {
    state.sync.forget_remembered_account(&app)
}

#[tauri::command]
pub async fn delete_sync_account(
    app: AppHandle,
    state: State<'_, AppState>,
) -> CommandResult<SyncStatePayload> {
    state.sync.delete_account(&app).await
}

#[tauri::command]
pub fn quit_app(app: AppHandle) {
    tray::quit(&app);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn csv_export_needs_a_full_csv_path_and_a_small_body() {
        let folder = std::env::temp_dir();
        let good = folder.join("nida-times.CSV");
        assert_eq!(
            csv_target(&good.to_string_lossy(), "a,b\n"),
            Ok(good.clone())
        );
        assert!(csv_target("times.csv", "a,b\n").is_err());
        assert!(csv_target(&folder.join("run.bat").to_string_lossy(), "a").is_err());
        assert!(csv_target(&folder.join("csv").to_string_lossy(), "a").is_err());
        let limit = "x".repeat(MAX_CSV_BYTES);
        assert!(csv_target(&good.to_string_lossy(), &limit).is_ok());
        assert!(csv_target(&good.to_string_lossy(), &format!("{limit}x")).is_err());
    }

    #[test]
    fn only_plain_https_links_open() {
        let repo = "https://github.com/Ahmadelmacho/nida";
        assert_eq!(checked_url(repo), Ok(repo));
        assert!(checked_url("https://example.com/a?b=1#c").is_ok());
        assert!(checked_url("https://example.com/a?b=1&c=2").is_ok());
        for bad in [
            "https://",
            "https:///",
            "https://?b=1",
            "https://:443/a",
            "HTTPS://example.com",
            "http://example.com",
            "file:///C:/Windows/System32/calc.exe",
            "calc.exe",
            " https://example.com",
            "https://example.com/a b",
            "https://example.com/a\nb",
            "https://example.com/\"",
            "https://example.com/a|b",
            "https://example.com/$(calc)",
            "https://example.com/`calc`",
            "https://example.com\\a",
        ] {
            assert!(checked_url(bad).is_err(), "{bad} was accepted");
        }
    }

    #[test]
    fn only_today_and_earlier_days_can_be_marked() {
        let today = NaiveDate::from_ymd_opt(2026, 12, 6).unwrap();
        assert!(is_future_mark("2026-12-07", today));
        assert!(is_future_mark("2027-01-01", today));
        assert!(!is_future_mark("2026-12-06", today));
        assert!(!is_future_mark("2026-12-05", today));
        assert!(!is_future_mark("tomorrow", today));
    }

    #[test]
    fn zoom_stays_between_75_and_150_percent() {
        assert_eq!(zoom_factor(1.0), Ok(1.0));
        assert_eq!(zoom_factor(0.1), Ok(0.75));
        assert_eq!(zoom_factor(9.0), Ok(1.5));
        assert!(zoom_factor(f64::NAN).is_err());
        assert!(zoom_factor(f64::INFINITY).is_err());
    }
}

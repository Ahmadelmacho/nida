use crate::audio::{AudioSource, PlayRequest};
use crate::models::{
    ActiveAlertPayload, ActiveSnooze, AppSettings, AudioPlaybackState, DaySchedule,
    PrayerAlertAction, PrayerId,
};
use crate::prayer::{self, CalcInput, MutedSet};
use crate::{AppState, audio, lock, settings, tray, windows_platform};
use chrono::{DateTime, Duration, NaiveDate, Utc};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::Ordering;
use tauri::{AppHandle, Emitter, Manager};
use tauri_plugin_notification::NotificationExt;

pub const SCHEDULE_EVENT: &str = "nida://schedule-updated";
pub const ALERT_EVENT: &str = "nida://alert-triggered";
pub const SETTINGS_EVENT: &str = "nida://settings-updated";
pub const SNOOZES_EVENT: &str = "nida://snoozes-updated";
const GRACE_SECONDS: i64 = 60;
const SNOOZE_EXPIRY_MS: i64 = 10 * 60_000;
const MEMORY_HOURS: i64 = 48;
const HIJRI_RETRY_MINUTES: i64 = 10;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AlertKind {
    Prayer,
    PreReminder,
    Iqamah,
}

impl AlertKind {
    pub fn as_str(self) -> &'static str {
        match self {
            AlertKind::Prayer => "prayer",
            AlertKind::PreReminder => "pre_reminder",
            AlertKind::Iqamah => "iqamah",
        }
    }
}

pub type FiredSet = HashMap<(String, PrayerId, AlertKind), i64>;
pub type OccurrenceKey = (String, PrayerId);

#[derive(Debug, Clone)]
pub struct ActiveAlert {
    pub payload: ActiveAlertPayload,
    pub alert_owns_audio: bool,
    pub occurrence_key: Option<OccurrenceKey>,
}

#[derive(Debug, Clone)]
pub struct Snoozed {
    pub id: String,
    pub due_at: i64,
    pub expires_at: i64,
    pub occurrence_key: Option<OccurrenceKey>,
    pub alert: ActiveAlertPayload,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct FiredRecord {
    date_iso: String,
    prayer: PrayerId,
    kind: AlertKind,
    due_ms: i64,
}

#[derive(Debug, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
struct StateFile {
    fired: Vec<FiredRecord>,
    muted: Vec<OccurrenceKey>,
}

pub fn state_path() -> PathBuf {
    settings::app_dir().join("scheduler_state.json")
}

pub fn prune_memory(fired: &mut FiredSet, muted: &mut MutedSet, now: DateTime<Utc>) {
    let window_ms = MEMORY_HOURS * 3_600_000;
    fired.retain(|_, due_ms| (now.timestamp_millis() - *due_ms).abs() <= window_ms);
    muted.retain(|(date, _)| {
        date.parse::<NaiveDate>()
            .is_ok_and(|date| (date - now.date_naive()).num_hours().abs() <= MEMORY_HOURS)
    });
}

pub fn load_memory_from(path: &Path, now: DateTime<Utc>) -> (FiredSet, MutedSet) {
    let file: StateFile = std::fs::read(path)
        .ok()
        .and_then(|bytes| serde_json::from_slice(&bytes).ok())
        .unwrap_or_default();
    let mut fired: FiredSet = file
        .fired
        .into_iter()
        .map(|record| ((record.date_iso, record.prayer, record.kind), record.due_ms))
        .collect();
    let mut muted: MutedSet = file.muted.into_iter().collect();
    prune_memory(&mut fired, &mut muted, now);
    (fired, muted)
}

pub fn load_memory() -> (FiredSet, MutedSet) {
    load_memory_from(&state_path(), Utc::now())
}

pub fn save_memory_to(path: &Path, fired: &FiredSet, muted: &MutedSet) -> Result<(), String> {
    let file = StateFile {
        fired: fired
            .iter()
            .map(|((date_iso, prayer, kind), due_ms)| FiredRecord {
                date_iso: date_iso.clone(),
                prayer: *prayer,
                kind: *kind,
                due_ms: *due_ms,
            })
            .collect(),
        muted: muted.iter().cloned().collect(),
    };
    let json = serde_json::to_vec(&file).map_err(|e| e.to_string())?;
    settings::write_atomic(path, &json)
}

fn save_memory_checked(state: &AppState) -> Result<(), String> {
    let fired = lock(&state.fired);
    let muted = lock(&state.muted).clone();
    save_memory_to(&state_path(), &fired, &muted)
}

fn save_memory(state: &AppState) {
    let _ = save_memory_checked(state);
}

#[derive(Debug, Clone, PartialEq)]
pub struct ScheduledEvent {
    pub date_iso: String,
    pub prayer: PrayerId,
    pub kind: AlertKind,
    pub due: DateTime<Utc>,
    pub prayer_time: DateTime<Utc>,
}

pub fn events_for(settings: &AppSettings, date: NaiveDate) -> Vec<ScheduledEvent> {
    let Some(times) = prayer::prayer_times(date, &CalcInput::from_settings(settings)) else {
        return Vec::new();
    };
    let mut events = Vec::new();
    for (prayer, prayer_time) in PrayerId::all().into_iter().zip(times) {
        let Some(rule) = settings.rules.get(&prayer) else {
            continue;
        };
        if rule.action == PrayerAlertAction::Off {
            continue;
        }
        let mut push = |kind: AlertKind, due: DateTime<Utc>| {
            events.push(ScheduledEvent {
                date_iso: date.to_string(),
                prayer,
                kind,
                due,
                prayer_time,
            });
        };
        if rule.pre_reminder_minutes > 0 {
            push(
                AlertKind::PreReminder,
                prayer_time - Duration::minutes(rule.pre_reminder_minutes as i64),
            );
        }
        push(AlertKind::Prayer, prayer_time);
        if rule.iqamah_minutes > 0 {
            push(
                AlertKind::Iqamah,
                prayer_time + Duration::minutes(rule.iqamah_minutes as i64),
            );
        }
    }
    events
}

pub fn events_around(settings: &AppSettings, today: NaiveDate) -> Vec<ScheduledEvent> {
    [today.pred_opt(), Some(today), today.succ_opt()]
        .into_iter()
        .flatten()
        .flat_map(|date| events_for(settings, date))
        .collect()
}

pub fn due_events(
    events: &[ScheduledEvent],
    fired: &mut FiredSet,
    now: DateTime<Utc>,
) -> Vec<ScheduledEvent> {
    events
        .iter()
        .filter(|event| event.due <= now && now < event.due + Duration::seconds(GRACE_SECONDS))
        .filter(|event| {
            fired
                .insert(
                    (event.date_iso.clone(), event.prayer, event.kind),
                    event.due.timestamp_millis(),
                )
                .is_none()
        })
        .cloned()
        .collect()
}

pub fn automatic_events(
    settings: &AppSettings,
    events: &[ScheduledEvent],
    fired: &mut FiredSet,
    now: DateTime<Utc>,
) -> Vec<ScheduledEvent> {
    if !settings.onboarded {
        return Vec::new();
    }
    due_events(events, fired, now)
}

pub fn refresh(app: &AppHandle) -> Option<DaySchedule> {
    let state = app.state::<AppState>();
    let settings = lock(&state.settings).clone();
    let muted = lock(&state.muted).clone();
    let schedule = prayer::build_day_schedule(&settings, Utc::now(), &muted);
    tray::update(app, schedule.as_ref());
    if let Some(schedule) = &schedule {
        let _ = app.emit(SCHEDULE_EVENT, schedule);
    }
    schedule
}

pub fn mark_changed(app: &AppHandle) -> Option<DaySchedule> {
    app.state::<AppState>().dirty.store(true, Ordering::Relaxed);
    refresh(app)
}

pub fn keep_audio_owner(previous: Option<&ActiveAlert>, audio_playing: bool, next: &mut ActiveAlert) {
    if audio_playing && previous.is_some_and(|previous| previous.alert_owns_audio) {
        next.alert_owns_audio = true;
        next.payload.is_playing_audio = true;
    }
}

fn present(app: &AppHandle, mut alert: ActiveAlert) {
    let state = app.state::<AppState>();
    let payload = {
        let mut active = lock(&state.active_alert);
        keep_audio_owner(active.as_ref(), state.audio.is_playing(), &mut alert);
        let payload = alert.payload.clone();
        *active = Some(alert);
        payload
    };
    tray::hide_popover(app);
    if let Some(window) = app.get_webview_window("alert") {
        tray::position_bottom_right(&window);
        tray::show_window(&window);
    }
    let _ = app.emit(ALERT_EVENT, &payload);
}

fn hide_alert_window(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("alert") {
        tray::hide_window(&window);
    }
}

pub fn notify_system(app: &AppHandle, title: &str, body: &str) {
    let _ = app
        .notification()
        .builder()
        .title(title)
        .body(body)
        .show();
}

pub fn notify(app: &AppHandle, message: &str) {
    notify_system(app, "Nida", message);
}

pub fn system_notification_for(
    settings: &AppSettings,
    prayer: PrayerId,
    kind: AlertKind,
    time_label: &str,
) -> Option<(String, String)> {
    let action = settings.rules.get(&prayer)?.action;
    if !settings.notifications_only
        || kind != AlertKind::Prayer
        || matches!(
            action,
            PrayerAlertAction::Off | PrayerAlertAction::ToastOnly
        )
    {
        return None;
    }
    let name = prayer.display_name();
    let body = if prayer == PrayerId::Sunrise {
        alert_message(prayer, kind, 0)
    } else {
        format!("Time for {name} prayer.")
    };
    Some((format!("{name} · {time_label}"), body))
}

pub fn should_deliver(event: &ScheduledEvent, muted: &MutedSet) -> bool {
    !muted.contains(&(event.date_iso.clone(), event.prayer))
}

fn play_soft_sound(state: &AppState, settings: &AppSettings, prayer: PrayerId, is_test: bool) {
    if state.audio.is_playing() {
        return;
    }
    if cfg!(windows) {
        windows_platform::play_system_notification_sound();
    } else {
        state
            .audio
            .play_chime(settings.volume, playback_meta(prayer, is_test));
    }
}

pub fn snoozed_message(alert: &ActiveAlertPayload) -> String {
    if alert.kind == AlertKind::PreReminder.as_str() {
        format!("Snoozed reminder: {}", alert.prayer_name)
    } else {
        alert.message.clone()
    }
}

fn playback_meta(prayer: PrayerId, is_test: bool) -> AudioPlaybackState {
    AudioPlaybackState {
        is_playing: true,
        prayer_id: Some(prayer),
        prayer_name: Some(prayer.display_name().to_string()),
        prayer_arabic: Some(prayer.arabic_name().to_string()),
        is_test,
        ..AudioPlaybackState::default()
    }
}

pub fn alert_message(prayer: PrayerId, kind: AlertKind, pre_reminder_minutes: u32) -> String {
    let name = prayer.display_name();
    match kind {
        AlertKind::Prayer if prayer == PrayerId::Sunrise => "The sun is rising".to_string(),
        AlertKind::Prayer => format!("It is time for {name}"),
        AlertKind::PreReminder if pre_reminder_minutes == 1 => format!("{name} in 1 minute"),
        AlertKind::PreReminder => format!("{name} in {pre_reminder_minutes} minutes"),
        AlertKind::Iqamah => format!("Iqamah for {name}"),
    }
}

pub fn trigger_alert(
    app: &AppHandle,
    settings: &AppSettings,
    prayer: PrayerId,
    kind: AlertKind,
    time_label: &str,
    quiet: bool,
    occurrence_key: Option<OccurrenceKey>,
) {
    let state = app.state::<AppState>();
    let is_test = occurrence_key.is_none();
    if !is_test
        && let Some((title, body)) = system_notification_for(settings, prayer, kind, time_label)
    {
        notify_system(app, &title, &body);
        if !quiet {
            windows_platform::play_system_notification_sound();
        }
        return;
    }
    let rule = settings.rules.get(&prayer);
    let message = alert_message(
        prayer,
        kind,
        rule.map(|rule| rule.pre_reminder_minutes).unwrap_or(0),
    );
    if !is_test {
        notify(app, &message);
    }
    if quiet {
        return;
    }

    let mut action = match kind {
        AlertKind::Prayer => rule
            .map(|rule| rule.action)
            .unwrap_or(PrayerAlertAction::ToastOnly),
        _ => PrayerAlertAction::ToastOnly,
    };
    if is_test
        && matches!(
            action,
            PrayerAlertAction::Off | PrayerAlertAction::ToastOnly
        )
    {
        action = if prayer == PrayerId::Fajr {
            PrayerAlertAction::FajrAdhan
        } else {
            PrayerAlertAction::FullAdhan
        };
    }
    let is_adhan = matches!(
        action,
        PrayerAlertAction::FullAdhan | PrayerAlertAction::FajrAdhan
    );
    let resource_dir = app.path().resource_dir().ok();
    let resolve =
        |voice_id: &str| audio::resolve_voice(resource_dir.as_deref(), settings, voice_id);
    let voice = match action {
        PrayerAlertAction::FajrAdhan => resolve(&settings.fajr_voice_id),
        PrayerAlertAction::FullAdhan | PrayerAlertAction::ShortTakbeer => {
            resolve(&settings.regular_voice_id)
        }
        _ => None,
    };
    let source = match (action, &voice) {
        (PrayerAlertAction::Off | PrayerAlertAction::ToastOnly, _) => None,
        (PrayerAlertAction::ShortTakbeer, Some((_, path))) => {
            Some(AudioSource::Takbeer(path.clone()))
        }
        (_, Some((_, path))) => Some(AudioSource::File(path.clone())),
        _ => Some(AudioSource::Chime),
    };
    let follow_up = (is_adhan && voice.is_some() && rule.is_some_and(|rule| rule.play_dua_after))
        .then(|| resolve(&settings.dua_voice_id))
        .flatten()
        .map(|(_, path)| path);

    let is_playing_audio = source.is_some();
    if source.is_none() {
        play_soft_sound(&state, settings, prayer, is_test);
    }
    if let Some(source) = source {
        let mut meta = playback_meta(prayer, is_test);
        meta.voice_id = voice.as_ref().map(|(voice, _)| voice.id.clone());
        meta.voice_name = voice.as_ref().map(|(voice, _)| voice.name.clone());
        state.audio.play(PlayRequest {
            source,
            volume: settings.volume,
            fade_in_seconds: settings.fade_in_seconds,
            follow_up,
            meta,
        });
    }
    present(
        app,
        ActiveAlert {
            payload: ActiveAlertPayload {
                kind: kind.as_str().to_string(),
                prayer_id: prayer,
                prayer_name: prayer.display_name().to_string(),
                prayer_arabic: prayer.arabic_name().to_string(),
                time_label: time_label.to_string(),
                voice_name: voice.map(|(voice, _)| voice.name),
                message,
                is_playing_audio,
            },
            alert_owns_audio: is_playing_audio,
            occurrence_key,
        },
    );
}

fn fire(app: &AppHandle, settings: &AppSettings, event: &ScheduledEvent) {
    let state = app.state::<AppState>();
    if !should_deliver(event, &lock(&state.muted)) {
        return;
    }
    let occurrence_key = (event.date_iso.clone(), event.prayer);
    let quiet = settings.quiet_during_fullscreen && windows_platform::is_fullscreen_busy();
    let label = prayer::format_time(
        event.prayer_time,
        prayer::tz_of(&settings.location),
        settings.time_format,
    );
    trigger_alert(
        app,
        settings,
        event.prayer,
        event.kind,
        &label,
        quiet,
        Some(occurrence_key),
    );
}

pub fn snooze(app: &AppHandle, minutes: u32) {
    let state = app.state::<AppState>();
    let active = lock(&state.active_alert).take();
    let Some(mut active) = active else {
        return;
    };
    if active.alert_owns_audio {
        state.audio.stop();
    }
    active.payload.is_playing_audio = false;
    let due_at = Utc::now().timestamp_millis() + minutes.clamp(1, 120) as i64 * 60_000;
    lock(&state.snoozed).push(Snoozed {
        id: settings::unique_tag(),
        due_at,
        expires_at: due_at + SNOOZE_EXPIRY_MS,
        occurrence_key: active.occurrence_key,
        alert: active.payload,
    });
    hide_alert_window(app);
    emit_snoozes(app);
}

pub fn active_snoozes(queue: &[Snoozed]) -> Vec<ActiveSnooze> {
    let mut list: Vec<ActiveSnooze> = queue
        .iter()
        .map(|item| ActiveSnooze {
            id: item.id.clone(),
            prayer_id: item.alert.prayer_id,
            prayer_name: item.alert.prayer_name.clone(),
            prayer_arabic: item.alert.prayer_arabic.clone(),
            kind: item.alert.kind.clone(),
            due_at_ms: item.due_at,
        })
        .collect();
    list.sort_by_key(|item| item.due_at_ms);
    list
}

pub fn list_snoozes(app: &AppHandle) -> Vec<ActiveSnooze> {
    active_snoozes(&lock(&app.state::<AppState>().snoozed))
}

fn emit_snoozes(app: &AppHandle) -> Vec<ActiveSnooze> {
    let list = list_snoozes(app);
    let _ = app.emit(SNOOZES_EVENT, &list);
    list
}

pub fn cancel_snooze(app: &AppHandle, id: &str) -> Vec<ActiveSnooze> {
    lock(&app.state::<AppState>().snoozed).retain(|item| item.id != id);
    emit_snoozes(app)
}

pub fn dismiss(app: &AppHandle) {
    let state = app.state::<AppState>();
    let active = lock(&state.active_alert).take();
    if active.is_some_and(|active| active.alert_owns_audio) {
        state.audio.stop();
    }
    hide_alert_window(app);
}

pub fn take_ready_snoozes(
    queue: &mut Vec<Snoozed>,
    settings: &AppSettings,
    muted: &MutedSet,
    now_ms: i64,
) -> Vec<Snoozed> {
    let (ready, later): (Vec<_>, Vec<_>) = queue.drain(..).partition(|item| item.due_at <= now_ms);
    *queue = later;
    ready
        .into_iter()
        .filter(|item| now_ms <= item.expires_at)
        .filter(|item| {
            item.occurrence_key.as_ref().is_none_or(|key| {
                !muted.contains(key)
                    && settings.rules.get(&key.1).is_some_and(|rule| match item.alert.kind.as_str() {
                        "pre_reminder" => rule.pre_reminder_minutes > 0,
                        "iqamah" => rule.iqamah_minutes > 0,
                        _ => rule.action != PrayerAlertAction::Off,
                    })
            })
        })
        .collect()
}

fn fire_snoozed(app: &AppHandle, settings: &AppSettings, now: DateTime<Utc>) {
    let state = app.state::<AppState>();
    let muted = lock(&state.muted).clone();
    let (ready, changed) = {
        let mut queue = lock(&state.snoozed);
        let before = queue.len();
        let ready = take_ready_snoozes(&mut queue, settings, &muted, now.timestamp_millis());
        (ready, queue.len() != before)
    };
    if changed {
        emit_snoozes(app);
    }
    for item in ready {
        let mut payload = item.alert;
        payload.message = snoozed_message(&payload);
        if settings.quiet_during_fullscreen && windows_platform::is_fullscreen_busy() {
            notify(app, &payload.message);
            continue;
        }
        play_soft_sound(&state, settings, payload.prayer_id, item.occurrence_key.is_none());
        payload.is_playing_audio = false;
        present(
            app,
            ActiveAlert {
                alert_owns_audio: false,
                occurrence_key: item.occurrence_key,
                payload,
            },
        );
    }
}

pub fn mute_target(
    settings: &AppSettings,
    prayer: PrayerId,
    now: DateTime<Utc>,
) -> Option<NaiveDate> {
    if let Some((date, id, _)) = prayer::next_salah(settings, now)
        && id == prayer
    {
        return Some(date);
    }
    let today = now
        .with_timezone(&prayer::tz_of(&settings.location))
        .date_naive();
    let index = PrayerId::all()
        .iter()
        .position(|candidate| *candidate == prayer)?;
    let times = prayer::prayer_times(today, &CalcInput::from_settings(settings))?;
    (times[index] > now).then_some(today)
}

pub fn toggle_mute(app: &AppHandle, prayer: PrayerId) -> Result<Option<DaySchedule>, String> {
    let state = app.state::<AppState>();
    let settings = lock(&state.settings).clone();
    let Some(date) = mute_target(&settings, prayer, Utc::now()) else {
        return Ok(refresh(app));
    };
    let key = (date.to_string(), prayer);
    let inserted = {
        let mut set = lock(&state.muted);
        if set.remove(&key) {
            false
        } else {
            set.insert(key.clone());
            true
        }
    };
    if let Err(error) = save_memory_checked(&state) {
        let mut set = lock(&state.muted);
        if inserted {
            set.remove(&key);
        } else {
            set.insert(key);
        }
        return Err(error);
    }
    Ok(mark_changed(app))
}

pub fn start(app: AppHandle) {
    prayer::load_hijri_cache();
    tauri::async_runtime::spawn(async move {
        let mut ticker = tokio::time::interval(std::time::Duration::from_secs(1));
        ticker.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
        let mut events: Vec<ScheduledEvent> = Vec::new();
        let mut last_minute = i64::MIN;
        let mut last_date: Option<NaiveDate> = None;
        let mut next_hijri_try = i64::MIN;
        loop {
            ticker.tick().await;
            let state = app.state::<AppState>();
            let now = Utc::now();
            let settings = lock(&state.settings).clone();
            let minute = now.timestamp().div_euclid(60);
            let dirty = state.dirty.swap(false, Ordering::Relaxed);
            if minute != last_minute || dirty {
                let today = now
                    .with_timezone(&prayer::tz_of(&settings.location))
                    .date_naive();
                events = events_around(&settings, today);
                if last_date != Some(today) {
                    last_date = Some(today);
                    prune_memory(&mut lock(&state.fired), &mut lock(&state.muted), now);
                    save_memory(&state);
                    next_hijri_try = minute;
                }
                if minute >= next_hijri_try && prayer::hijri_needs_refresh(today) {
                    next_hijri_try = minute + HIJRI_RETRY_MINUTES;
                    let handle = app.clone();
                    tauri::async_runtime::spawn(async move {
                        if prayer::refresh_hijri_online(today).await {
                            refresh(&handle);
                        }
                    });
                }
                if minute != last_minute {
                    last_minute = minute;
                    refresh(&app);
                }
            }
            let due = automatic_events(&settings, &events, &mut lock(&state.fired), now);
            if !due.is_empty() {
                save_memory(&state);
            }
            for event in due {
                fire(&app, &settings, &event);
            }
            fire_snoozed(&app, &settings, now);
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    fn dubai() -> AppSettings {
        let mut settings = AppSettings::default();
        settings.location.timezone = "Asia/Dubai".to_string();
        settings
    }

    fn day() -> NaiveDate {
        NaiveDate::from_ymd_opt(2026, 12, 6).unwrap()
    }

    #[test]
    fn default_rules_make_the_expected_events() {
        let settings = dubai();
        let events = events_for(&settings, day());
        let kinds = |prayer: PrayerId| -> Vec<AlertKind> {
            events
                .iter()
                .filter(|event| event.prayer == prayer)
                .map(|event| event.kind)
                .collect()
        };
        assert_eq!(
            kinds(PrayerId::Fajr),
            vec![AlertKind::PreReminder, AlertKind::Prayer, AlertKind::Iqamah]
        );
        assert!(kinds(PrayerId::Sunrise).is_empty());
        assert_eq!(
            kinds(PrayerId::Maghrib),
            vec![AlertKind::PreReminder, AlertKind::Prayer]
        );
        assert_eq!(events.len(), 11);

        let fajr: Vec<_> = events
            .iter()
            .filter(|e| e.prayer == PrayerId::Fajr)
            .collect();
        assert_eq!(fajr[1].due, fajr[1].prayer_time);
        assert_eq!(fajr[1].due - fajr[0].due, Duration::minutes(15));
        assert_eq!(fajr[2].due - fajr[1].due, Duration::minutes(20));
        assert!(events.iter().all(|event| event.date_iso == "2026-12-06"));
    }

    #[test]
    fn an_event_fires_once_and_only_inside_the_grace_window() {
        let settings = dubai();
        let events = events_for(&settings, day());
        let maghrib = events
            .iter()
            .find(|e| e.prayer == PrayerId::Maghrib && e.kind == AlertKind::Prayer)
            .unwrap()
            .clone();
        let mut fired = FiredSet::new();

        assert!(due_events(&events, &mut fired, maghrib.due - Duration::seconds(1)).is_empty());
        let now = due_events(&events, &mut fired, maghrib.due);
        assert_eq!(now, vec![maghrib.clone()]);
        assert!(due_events(&events, &mut fired, maghrib.due).is_empty());
        assert!(due_events(&events, &mut fired, maghrib.due + Duration::seconds(30)).is_empty());

        let mut late = FiredSet::new();
        assert!(due_events(&events, &mut late, maghrib.due + Duration::seconds(61)).is_empty());
        assert_eq!(
            due_events(&events, &mut late, maghrib.due + Duration::seconds(59)).len(),
            1
        );

        let rebuilt = events_for(&settings, day());
        assert!(due_events(&rebuilt, &mut fired, maghrib.due + Duration::seconds(5)).is_empty());
    }

    #[test]
    fn a_reminder_for_the_fajr_of_tomorrow_can_be_due_today() {
        let mut settings = AppSettings::default();
        settings.location.latitude = 51.5074;
        settings.location.longitude = -0.1278;
        settings.location.timezone = "Europe/London".to_string();
        settings
            .rules
            .get_mut(&PrayerId::Fajr)
            .unwrap()
            .pre_reminder_minutes = 120;
        let tz = prayer::tz_of(&settings.location);
        let today = NaiveDate::from_ymd_opt(2026, 6, 21).unwrap();

        let events = events_around(&settings, today);
        let reminder = events
            .iter()
            .find(|event| {
                event.date_iso == "2026-06-22"
                    && event.prayer == PrayerId::Fajr
                    && event.kind == AlertKind::PreReminder
            })
            .unwrap()
            .clone();
        assert_eq!(reminder.due.with_timezone(&tz).date_naive(), today);
        assert!(events.iter().any(|event| event.date_iso == "2026-06-20"));
        assert!(
            events_for(&settings, today)
                .iter()
                .all(|event| *event != reminder)
        );

        let mut fired = FiredSet::new();
        assert_eq!(
            due_events(&events, &mut fired, reminder.due + Duration::seconds(2)),
            vec![reminder.clone()]
        );
        let later = events_around(&settings, today.succ_opt().unwrap());
        assert!(due_events(&later, &mut fired, reminder.due + Duration::seconds(20)).is_empty());
    }

    #[test]
    fn nothing_fires_before_onboarding() {
        let mut settings = dubai();
        let events = events_for(&settings, day());
        let maghrib = events
            .iter()
            .find(|e| e.prayer == PrayerId::Maghrib && e.kind == AlertKind::Prayer)
            .unwrap()
            .clone();
        let mut fired = FiredSet::new();

        assert!(automatic_events(&settings, &events, &mut fired, maghrib.due).is_empty());
        assert!(fired.is_empty());
        settings.onboarded = true;
        assert_eq!(
            automatic_events(&settings, &events, &mut fired, maghrib.due),
            vec![maghrib]
        );
    }

    fn snoozed(due_at: i64, key: Option<OccurrenceKey>) -> Snoozed {
        Snoozed {
            id: format!("snooze-{due_at}"),
            due_at,
            expires_at: due_at + SNOOZE_EXPIRY_MS,
            occurrence_key: key,
            alert: ActiveAlertPayload {
                kind: AlertKind::Prayer.as_str().to_string(),
                prayer_id: PrayerId::Asr,
                prayer_name: "Asr".to_string(),
                prayer_arabic: String::new(),
                time_label: String::new(),
                voice_name: None,
                message: "It is time for Asr".to_string(),
                is_playing_audio: false,
            },
        }
    }

    #[test]
    fn snoozes_expire_and_respect_the_current_rules() {
        let mut settings = dubai();
        let mut muted = MutedSet::new();
        let asr = || Some(("2026-12-06".to_string(), PrayerId::Asr));
        let start = 1_000_000;

        let mut queue = vec![snoozed(start, asr()), snoozed(start + 60_000, asr())];
        assert!(take_ready_snoozes(&mut queue, &settings, &muted, start - 1).is_empty());
        assert_eq!(queue.len(), 2);
        assert_eq!(
            take_ready_snoozes(&mut queue, &settings, &muted, start).len(),
            1
        );
        assert_eq!(queue.len(), 1);

        let asleep = start + 60_000 + SNOOZE_EXPIRY_MS + 1;
        assert!(take_ready_snoozes(&mut queue, &settings, &muted, asleep).is_empty());
        assert!(queue.is_empty());

        muted.insert(("2026-12-06".to_string(), PrayerId::Asr));
        let mut queue = vec![snoozed(start, asr()), snoozed(start, None)];
        let ready = take_ready_snoozes(&mut queue, &settings, &muted, start);
        assert_eq!(ready.len(), 1);
        assert!(ready[0].occurrence_key.is_none());

        muted.clear();
        settings.rules.get_mut(&PrayerId::Asr).unwrap().action = PrayerAlertAction::Off;
        let mut queue = vec![snoozed(start, asr())];
        assert!(take_ready_snoozes(&mut queue, &settings, &muted, start).is_empty());
    }

    #[test]
    fn a_snoozed_early_reminder_gets_a_fresh_message() {
        let mut item = snoozed(0, None);
        assert_eq!(snoozed_message(&item.alert), "It is time for Asr");
        item.alert.kind = AlertKind::Iqamah.as_str().to_string();
        item.alert.message = "Iqamah for Asr".to_string();
        assert_eq!(snoozed_message(&item.alert), "Iqamah for Asr");
        item.alert.kind = AlertKind::PreReminder.as_str().to_string();
        item.alert.message = "Asr in 10 minutes".to_string();
        assert_eq!(snoozed_message(&item.alert), "Snoozed reminder: Asr");
    }

    #[test]
    fn a_silent_alert_keeps_the_stop_button_of_a_playing_adhan() {
        let alert = |owns: bool| ActiveAlert {
            payload: ActiveAlertPayload {
                is_playing_audio: owns,
                ..snoozed(0, None).alert
            },
            alert_owns_audio: owns,
            occurrence_key: None,
        };
        let adhan = alert(true);

        let mut reminder = alert(false);
        keep_audio_owner(Some(&adhan), true, &mut reminder);
        assert!(reminder.alert_owns_audio && reminder.payload.is_playing_audio);

        let mut after_the_adhan = alert(false);
        keep_audio_owner(Some(&adhan), false, &mut after_the_adhan);
        assert!(!after_the_adhan.alert_owns_audio && !after_the_adhan.payload.is_playing_audio);

        let mut during_a_preview = alert(false);
        keep_audio_owner(Some(&alert(false)), true, &mut during_a_preview);
        assert!(!during_a_preview.alert_owns_audio);

        let mut first = alert(false);
        keep_audio_owner(None, true, &mut first);
        assert!(!first.alert_owns_audio);
    }

    #[test]
    fn active_snoozes_list_the_soonest_first() {
        let queue = vec![snoozed(120_000, None), snoozed(60_000, None)];
        let list = active_snoozes(&queue);
        assert_eq!(list.len(), 2);
        assert_eq!(list[0].id, "snooze-60000");
        assert_eq!(list[0].due_at_ms, 60_000);
        assert_eq!(list[0].prayer_id, PrayerId::Asr);
        assert_eq!(list[0].kind, "prayer");
        assert_eq!(list[1].id, "snooze-120000");
        assert!(active_snoozes(&[]).is_empty());
    }

    #[test]
    fn fired_events_and_mutes_survive_a_restart() {
        let dir = std::env::temp_dir().join(format!("nida-scheduler-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let path = dir.join("scheduler_state.json");
        let settings = dubai();
        let events = events_for(&settings, day());
        let maghrib = events
            .iter()
            .find(|e| e.prayer == PrayerId::Maghrib && e.kind == AlertKind::Prayer)
            .unwrap()
            .clone();
        let now = maghrib.due + Duration::seconds(5);

        let mut fired = FiredSet::new();
        assert_eq!(due_events(&events, &mut fired, now).len(), 1);
        fired.insert(
            ("2026-12-01".to_string(), PrayerId::Fajr, AlertKind::Prayer),
            (now - Duration::hours(49)).timestamp_millis(),
        );
        let mut muted = MutedSet::new();
        muted.insert(("2026-12-07".to_string(), PrayerId::Fajr));
        muted.insert(("2026-12-01".to_string(), PrayerId::Isha));
        save_memory_to(&path, &fired, &muted).unwrap();

        let (mut restored, restored_muted) = load_memory_from(&path, now);
        assert_eq!(restored.len(), 1);
        assert!(due_events(&events, &mut restored, now + Duration::seconds(10)).is_empty());
        assert_eq!(restored_muted.len(), 1);
        assert!(restored_muted.contains(&("2026-12-07".to_string(), PrayerId::Fajr)));

        std::fs::write(&path, "{\"fired\": [").unwrap();
        let (empty, none) = load_memory_from(&path, now);
        assert!(empty.is_empty() && none.is_empty());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn mute_targets_today_or_the_exact_next_prayer() {
        let settings = dubai();
        let times = prayer::prayer_times(day(), &CalcInput::from_settings(&settings)).unwrap();
        let tomorrow = day().succ_opt().unwrap();

        let afternoon = times[3] - Duration::minutes(5);
        assert_eq!(
            mute_target(&settings, PrayerId::Asr, afternoon),
            Some(day())
        );
        assert_eq!(
            mute_target(&settings, PrayerId::Isha, afternoon),
            Some(day())
        );
        assert_eq!(mute_target(&settings, PrayerId::Dhuhr, afternoon), None);
        assert_eq!(mute_target(&settings, PrayerId::Fajr, afternoon), None);
        assert_eq!(mute_target(&settings, PrayerId::Sunrise, afternoon), None);

        let night = times[5] + Duration::minutes(5);
        assert_eq!(
            mute_target(&settings, PrayerId::Fajr, night),
            Some(tomorrow)
        );
        assert_eq!(mute_target(&settings, PrayerId::Isha, night), None);
        assert_eq!(mute_target(&settings, PrayerId::Dhuhr, night), None);
    }

    #[test]
    fn notifications_only_swaps_the_adhan_for_a_system_notification() {
        let mut settings = dubai();
        let route = |settings: &AppSettings, prayer: PrayerId, kind: AlertKind| {
            system_notification_for(settings, prayer, kind, "5:31 PM")
        };
        assert_eq!(route(&settings, PrayerId::Maghrib, AlertKind::Prayer), None);

        settings.notifications_only = true;
        assert_eq!(
            route(&settings, PrayerId::Maghrib, AlertKind::Prayer),
            Some((
                "Maghrib · 5:31 PM".to_string(),
                "Time for Maghrib prayer.".to_string()
            ))
        );
        assert!(route(&settings, PrayerId::Fajr, AlertKind::Prayer).is_some());
        assert_eq!(route(&settings, PrayerId::Fajr, AlertKind::PreReminder), None);
        assert_eq!(route(&settings, PrayerId::Fajr, AlertKind::Iqamah), None);

        let rule = |settings: &mut AppSettings, action: PrayerAlertAction| {
            settings.rules.get_mut(&PrayerId::Asr).unwrap().action = action;
        };
        for action in [PrayerAlertAction::ShortTakbeer, PrayerAlertAction::Chime] {
            rule(&mut settings, action);
            assert!(route(&settings, PrayerId::Asr, AlertKind::Prayer).is_some());
        }
        rule(&mut settings, PrayerAlertAction::ToastOnly);
        assert_eq!(route(&settings, PrayerId::Asr, AlertKind::Prayer), None);
        rule(&mut settings, PrayerAlertAction::Off);
        assert_eq!(route(&settings, PrayerId::Asr, AlertKind::Prayer), None);
        assert_eq!(route(&settings, PrayerId::Sunrise, AlertKind::Prayer), None);

        let events = events_for(&settings, day());
        assert!(events.iter().all(|event| event.prayer != PrayerId::Asr));
        let maghrib = events
            .iter()
            .find(|e| e.prayer == PrayerId::Maghrib && e.kind == AlertKind::Prayer)
            .unwrap();
        let mut muted = MutedSet::new();
        assert!(should_deliver(maghrib, &muted));
        muted.insert(("2026-12-06".to_string(), PrayerId::Maghrib));
        assert!(!should_deliver(maghrib, &muted));

        let saved: AppSettings =
            serde_json::from_value(serde_json::to_value(&settings).unwrap()).unwrap();
        assert!(saved.notifications_only);
        let mut old = serde_json::to_value(AppSettings::default()).unwrap();
        old.as_object_mut().unwrap().remove("notificationsOnly");
        assert!(
            !serde_json::from_value::<AppSettings>(old)
                .unwrap()
                .notifications_only
        );
    }

    #[test]
    fn alert_messages_read_well() {
        assert_eq!(
            alert_message(PrayerId::Maghrib, AlertKind::Prayer, 10),
            "It is time for Maghrib"
        );
        assert_eq!(
            alert_message(PrayerId::Asr, AlertKind::PreReminder, 10),
            "Asr in 10 minutes"
        );
        assert_eq!(
            alert_message(PrayerId::Asr, AlertKind::PreReminder, 1),
            "Asr in 1 minute"
        );
        assert_eq!(
            alert_message(PrayerId::Fajr, AlertKind::Iqamah, 0),
            "Iqamah for Fajr"
        );
        assert_eq!(AlertKind::PreReminder.as_str(), "pre_reminder");
    }
}

use crate::models::{DaySchedule, UpdateStatus};
use crate::{AppState, commands, scheduler};
use std::sync::atomic::{AtomicI64, Ordering};
use tauri::image::Image;
use tauri::menu::{Menu, MenuEvent, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};
use tauri::{
    AppHandle, Emitter, LogicalSize, Manager, PhysicalPosition, Webview, WebviewWindow, Wry,
};

pub const TRAY_ID: &str = "nida-tray";
pub const NAVIGATE_EVENT: &str = "nida://navigate";
pub const UPDATE_STATUS_EVENT: &str = "nida://update-status";
const REPO_URL: &str = "https://github.com/Ahmadelmacho/nida";
const TRAY_ICON: &[u8] = include_bytes!("../icons/tray.png");
const POPOVER_REOPEN_GUARD_MS: i64 = 300;
#[cfg(windows)]
const POPOVER_CLICK: MouseButtonState = MouseButtonState::Down;
#[cfg(not(windows))]
const POPOVER_CLICK: MouseButtonState = MouseButtonState::Up;
const EDGE_MARGIN: f64 = 12.0;
const POPOVER_WIDTH: f64 = 300.0;
const POPOVER_HEIGHT: f64 = 330.0;

static POPOVER_HIDDEN_AT: AtomicI64 = AtomicI64::new(0);

pub struct TrayMenu {
    status: MenuItem<Wry>,
}

pub fn countdown(seconds: i64) -> String {
    let minutes = (seconds.max(0) + 59) / 60;
    if minutes >= 60 {
        format!("{}h {}m", minutes / 60, minutes % 60)
    } else {
        format!("{minutes}m")
    }
}

pub fn status_text(schedule: Option<&DaySchedule>) -> String {
    let Some((schedule, next)) =
        schedule.and_then(|schedule| schedule.next_prayer.as_ref().map(|next| (schedule, next)))
    else {
        return "Prayer times are not available".to_string();
    };
    let muted = if next.is_muted { " · muted" } else { "" };
    format!(
        "{} in {} ({}){}",
        next.name,
        countdown(schedule.seconds_to_next),
        next.formatted_time,
        muted
    )
}

pub fn tooltip_text(schedule: Option<&DaySchedule>) -> String {
    format!("Nida: {}", status_text(schedule))
}

pub fn create(app: &AppHandle) -> tauri::Result<()> {
    let status = MenuItem::with_id(app, "status", "Nida", false, None::<&str>)?;
    let item = |id: &str, text: &str| MenuItem::with_id(app, id, text, true, None::<&str>);
    let menu = Menu::with_items(
        app,
        &[
            &status,
            &PredefinedMenuItem::separator(app)?,
            &item("open", "Open Nida")?,
            &item("tracker", "Prayer Tracker")?,
            &item("calendar", "Calendar & Occasions")?,
            &item("settings", "Settings")?,
            &PredefinedMenuItem::separator(app)?,
            &item("updates", "Check for Updates")?,
            &item("about", "About Nida (GitHub)")?,
            &PredefinedMenuItem::separator(app)?,
            &item("quit", "Quit Nida")?,
        ],
    )?;
    TrayIconBuilder::with_id(TRAY_ID)
        .icon(Image::from_bytes(TRAY_ICON)?)
        .tooltip("Nida")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_tray_icon_event(handle_tray_icon_event)
        .build(app)?;
    app.manage(TrayMenu { status });
    Ok(())
}

pub fn handle_tray_icon_event(tray: &TrayIcon<Wry>, event: TrayIconEvent) {
    match event {
        TrayIconEvent::DoubleClick {
            button: MouseButton::Left,
            ..
        } => commands::open_main_window(tray.app_handle().clone()),
        TrayIconEvent::Click {
            button: MouseButton::Left,
            button_state,
            ..
        } if button_state == POPOVER_CLICK => toggle_popover(tray.app_handle()),
        _ => {}
    }
}

pub fn handle_menu_event(app: &AppHandle, event: MenuEvent) {
    match event.id().as_ref() {
        "open" => navigate(app, "today"),
        "tracker" => navigate(app, "tracker"),
        "calendar" => navigate(app, "calendar"),
        "settings" => navigate(app, "settings"),
        "updates" => check_updates(app.clone()),
        "about" => {
            let _ = commands::open_external_url(REPO_URL.to_string());
        }
        "quit" => quit(app),
        _ => {}
    }
}

fn navigate(app: &AppHandle, tab: &str) {
    focus_main_window(app);
    let _ = app.emit(NAVIGATE_EVENT, tab);
}

pub fn update_message(status: &UpdateStatus) -> String {
    match &status.latest_version {
        Some(version) if status.available => {
            format!("Nida {version} is available. Open Settings to install it.")
        }
        _ => status
            .notes
            .clone()
            .unwrap_or_else(|| format!("Nida {} is up to date", status.current_version)),
    }
}

fn check_updates(app: AppHandle) {
    tauri::async_runtime::spawn(async move {
        let message = match commands::check_for_updates(app.clone()).await {
            Ok(status) => {
                let _ = app.emit(UPDATE_STATUS_EVENT, &status);
                update_message(&status)
            }
            Err(error) => format!("The update check did not finish: {error}"),
        };
        scheduler::notify(&app, &message);
    });
}

pub fn quit(app: &AppHandle) {
    app.state::<AppState>().audio.stop();
    app.exit(0);
}

pub fn update(app: &AppHandle, schedule: Option<&DaySchedule>) {
    if let Some(tray) = app.tray_by_id(TRAY_ID) {
        let _ = tray.set_tooltip(Some(tooltip_text(schedule)));
    }
    if let Some(menu) = app.try_state::<TrayMenu>() {
        let _ = menu.status.set_text(status_text(schedule));
    }
}

pub fn rebuild_tray(app: &AppHandle) {
    match app.tray_by_id(TRAY_ID) {
        Some(tray) => {
            let _ = tray.set_visible(true);
            if let Ok(icon) = Image::from_bytes(TRAY_ICON) {
                let _ = tray.set_icon(Some(icon));
            }
        }
        None => {
            let _ = create(app);
        }
    }
    scheduler::refresh(app);
}

pub fn show_window(window: &WebviewWindow) {
    let webview: &Webview = window.as_ref();
    let _ = webview.show();
    let _ = window.show();
}

pub fn hide_window(window: &WebviewWindow) {
    let _ = window.hide();
    let webview: &Webview = window.as_ref();
    let _ = webview.hide();
}

pub fn focus_main_window(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.unminimize();
        show_window(&window);
        let _ = window.set_focus();
    }
}

pub fn bottom_right_origin(
    area_origin: (i32, i32),
    area_size: (u32, u32),
    window_size: (u32, u32),
    margin: i32,
) -> (i32, i32) {
    let x = area_origin.0 + area_size.0 as i32 - window_size.0 as i32 - margin;
    let y = area_origin.1 + area_size.1 as i32 - window_size.1 as i32 - margin;
    (x.max(area_origin.0), y.max(area_origin.1))
}

pub fn position_bottom_right(window: &WebviewWindow) {
    let Ok(Some(monitor)) = window.app_handle().primary_monitor() else {
        return;
    };
    let Ok(size) = window.outer_size() else {
        return;
    };
    let area = monitor.work_area();
    let (x, y) = bottom_right_origin(
        (area.position.x, area.position.y),
        (area.size.width, area.size.height),
        (size.width, size.height),
        (EDGE_MARGIN * monitor.scale_factor()) as i32,
    );
    let _ = window.set_position(PhysicalPosition::new(x, y));
}

pub fn resize_alert_window(window: &WebviewWindow, height: u32) -> tauri::Result<()> {
    let Some(monitor) = window.app_handle().primary_monitor()? else {
        return Ok(());
    };
    let scale = monitor.scale_factor();
    let margin = (EDGE_MARGIN * scale) as i32;
    let area = monitor.work_area();
    let mut size = window.inner_size()?;
    let available = area.size.height.saturating_sub(2 * margin as u32).max(1);
    size.height = ((height as f64 * scale).ceil() as u32).min(available);
    window.set_size(size)?;
    position_bottom_right(window);
    Ok(())
}

pub fn popover_size(zoom: f64, available: (f64, f64)) -> (f64, f64) {
    (
        (POPOVER_WIDTH * zoom).round().min(available.0),
        (POPOVER_HEIGHT * zoom).round().min(available.1),
    )
}

pub fn position_tray_window(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("tray") {
        position_bottom_right(&window);
    }
}

pub fn resize_tray_window(app: &AppHandle, zoom: f64) {
    let (Some(window), Ok(Some(monitor))) = (app.get_webview_window("tray"), app.primary_monitor())
    else {
        return;
    };
    let scale = monitor.scale_factor();
    let area = monitor.work_area().size;
    let available = (
        area.width as f64 / scale - 2.0 * EDGE_MARGIN,
        area.height as f64 / scale - 2.0 * EDGE_MARGIN,
    );
    let (width, height) = popover_size(zoom, available);
    let _ = window.set_size(LogicalSize::new(width, height));
    position_tray_window(app);
}

fn now_ms() -> i64 {
    chrono::Utc::now().timestamp_millis()
}

pub fn toggle_popover(app: &AppHandle) {
    let Some(window) = app.get_webview_window("tray") else {
        return;
    };
    if window.is_visible().unwrap_or(false) {
        hide_popover(app);
        return;
    }
    if now_ms() - POPOVER_HIDDEN_AT.load(Ordering::Relaxed) < POPOVER_REOPEN_GUARD_MS {
        return;
    }
    position_tray_window(app);
    show_window(&window);
    let _ = window.set_focus();
}

pub fn hide_popover(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("tray")
        && window.is_visible().unwrap_or(false)
    {
        POPOVER_HIDDEN_AT.store(now_ms(), Ordering::Relaxed);
        hide_window(&window);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::{AppSettings, PrayerId};
    use crate::prayer::{CalcInput, MutedSet, build_day_schedule, prayer_times};
    use chrono::{Duration, NaiveDate};

    #[test]
    fn countdown_uses_hours_only_from_one_hour() {
        assert_eq!(countdown(6120), "1h 42m");
        assert_eq!(countdown(6061), "1h 42m");
        assert_eq!(countdown(3600), "1h 0m");
        assert_eq!(countdown(3599), "1h 0m");
        assert_eq!(countdown(2520), "42m");
        assert_eq!(countdown(1), "1m");
        assert_eq!(countdown(0), "0m");
        assert_eq!(countdown(-5), "0m");
    }

    #[test]
    fn tooltip_names_the_next_prayer() {
        let mut settings = AppSettings::default();
        settings.location.timezone = "Asia/Dubai".to_string();
        let day = NaiveDate::from_ymd_opt(2026, 12, 6).unwrap();
        let times = prayer_times(day, &CalcInput::from_settings(&settings)).unwrap();
        let now = times[4] - Duration::minutes(102);

        let schedule = build_day_schedule(&settings, now, &MutedSet::new()).unwrap();
        let time = schedule
            .next_prayer
            .as_ref()
            .unwrap()
            .formatted_time
            .clone();
        assert_eq!(
            tooltip_text(Some(&schedule)),
            format!("Nida: Maghrib in 1h 42m ({time})")
        );

        let mut muted = MutedSet::new();
        muted.insert(("2026-12-06".to_string(), PrayerId::Maghrib));
        let schedule = build_day_schedule(&settings, now + Duration::minutes(60), &muted).unwrap();
        assert_eq!(
            tooltip_text(Some(&schedule)),
            format!("Nida: Maghrib in 42m ({time}) · muted")
        );
        assert_eq!(tooltip_text(None), "Nida: Prayer times are not available");
        assert!(tooltip_text(Some(&schedule)).chars().count() < 128);
    }

    #[test]
    fn update_messages_name_the_version() {
        let mut status = UpdateStatus {
            available: true,
            current_version: "0.1.0".to_string(),
            latest_version: Some("0.2.0".to_string()),
            notes: Some("Release notes".to_string()),
            ..UpdateStatus::default()
        };
        assert_eq!(
            update_message(&status),
            "Nida 0.2.0 is available. Open Settings to install it."
        );
        status.available = false;
        status.latest_version = None;
        assert_eq!(update_message(&status), "Release notes");
        status.notes = None;
        assert_eq!(update_message(&status), "Nida 0.1.0 is up to date");
    }

    #[test]
    fn the_popover_grows_with_the_zoom_but_never_past_the_screen() {
        let screen = (1896.0, 1016.0);
        assert_eq!(popover_size(1.0, screen), (300.0, 330.0));
        assert_eq!(popover_size(1.5, screen), (450.0, 495.0));
        assert_eq!(popover_size(0.75, screen), (225.0, 248.0));
        assert_eq!(popover_size(1.1, screen), (330.0, 363.0));
        assert_eq!(popover_size(1.5, (400.0, 300.0)), (400.0, 300.0));
    }

    #[test]
    fn popover_stays_inside_the_work_area() {
        assert_eq!(
            bottom_right_origin((0, 0), (1920, 1040), (300, 330), 12),
            (1608, 698)
        );
        assert_eq!(
            bottom_right_origin((60, 0), (1860, 1080), (300, 330), 12),
            (1608, 738)
        );
        assert_eq!(
            bottom_right_origin((0, 0), (200, 200), (300, 330), 12),
            (0, 0)
        );
        assert_eq!(
            bottom_right_origin((-1920, 40), (1920, 1040), (360, 210), 0),
            (-360, 870)
        );
    }
}

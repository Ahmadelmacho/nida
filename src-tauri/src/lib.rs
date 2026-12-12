pub mod audio;
pub mod commands;
pub mod location;
pub mod models;
pub mod occasions;
pub mod prayer;
pub mod scheduler;
pub mod settings;
pub mod sync;
pub mod tracker;
pub mod tray;
pub mod updater;
pub mod windows_platform;

use models::AppSettings;
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex, MutexGuard, OnceLock};
use tauri::{AppHandle, Emitter, Manager, WindowEvent};
use tauri_plugin_autostart::MacosLauncher;

pub const MINIMIZED_ARG: &str = "--minimized";

pub struct AppState {
    pub settings: Mutex<AppSettings>,
    pub settings_write: Mutex<()>,
    pub muted: Mutex<prayer::MutedSet>,
    pub fired: Mutex<scheduler::FiredSet>,
    pub active_alert: Mutex<Option<scheduler::ActiveAlert>>,
    pub snoozed: Mutex<Vec<scheduler::Snoozed>>,
    pub dirty: AtomicBool,
    pub audio: audio::AudioHandle,
    pub sync: Arc<sync::SyncEngine>,
}

pub fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

pub fn starts_hidden(settings: &AppSettings, args: &[String]) -> bool {
    settings.onboarded && settings.start_minimized && args.iter().any(|arg| arg == MINIMIZED_ARG)
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let app_slot: Arc<OnceLock<AppHandle>> = Arc::new(OnceLock::new());
    let publisher = app_slot.clone();
    let audio = audio::spawn(move |state| {
        if let Some(app) = publisher.get() {
            let _ = app.emit(audio::AUDIO_STATE_EVENT, state);
        }
    });
    let settings = settings::load();
    let args: Vec<String> = std::env::args().collect();
    let hidden = starts_hidden(&settings, &args);
    let (fired, muted) = scheduler::load_memory();
    let sync_engine = sync::SyncEngine::new();
    let sync_for_setup = sync_engine.clone();

    tauri::Builder::default()
        .manage(AppState {
            settings: Mutex::new(settings),
            settings_write: Mutex::new(()),
            muted: Mutex::new(muted),
            fired: Mutex::new(fired),
            active_alert: Mutex::new(None),
            snoozed: Mutex::new(Vec::new()),
            dirty: AtomicBool::new(false),
            audio,
            sync: sync_engine,
        })
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            tray::focus_main_window(app);
        }))
        .plugin(tauri_plugin_autostart::init(
            MacosLauncher::LaunchAgent,
            Some(vec![MINIMIZED_ARG]),
        ))
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .plugin(tauri_plugin_process::init())
        .setup(move |app| {
            let handle = app.handle().clone();
            let _ = app_slot.set(handle.clone());
            tray::create(&handle)?;
            for window in handle.webview_windows().values() {
                tray::hide_window(window);
            }
            app.on_menu_event(tray::handle_menu_event);
            let watcher = handle.clone();
            windows_platform::watch_taskbar_created(move || {
                let app = watcher.clone();
                let _ = watcher.run_on_main_thread(move || tray::rebuild_tray(&app));
            });
            scheduler::start(handle.clone());
            sync_for_setup.start_background(handle.clone());
            if !hidden {
                tray::focus_main_window(&handle);
            }
            Ok(())
        })
        .on_window_event(|window, event| match event {
            WindowEvent::CloseRequested { api, .. } => {
                api.prevent_close();
                if window.label() == "alert" {
                    scheduler::dismiss(window.app_handle());
                }
                if let Some(webview_window) = window.get_webview_window(window.label()) {
                    tray::hide_window(&webview_window);
                }
            }
            WindowEvent::Focused(false) if window.label() == "tray" => {
                tray::hide_popover(window.app_handle());
            }
            _ => {}
        })
        .invoke_handler(tauri::generate_handler![
            commands::get_settings,
            commands::save_settings,
            commands::get_today_schedule,
            commands::get_month_schedule,
            commands::search_cities,
            commands::detect_location,
            commands::list_voices,
            commands::download_voice,
            commands::import_custom_voice,
            commands::delete_voice,
            commands::play_voice_preview,
            commands::test_adhan,
            commands::stop_audio,
            commands::get_audio_state,
            commands::toggle_mute_prayer,
            commands::snooze_alert,
            commands::dismiss_alert,
            commands::list_snoozes,
            commands::cancel_snooze,
            commands::send_test_notification,
            commands::open_external_url,
            commands::set_window_zoom,
            commands::get_tracker_range,
            commands::set_prayer_mark,
            commands::get_upcoming_occasions,
            commands::resize_alert_window,
            commands::get_active_alert,
            commands::open_main_window,
            commands::hide_tray_window,
            commands::check_for_updates,
            commands::install_update,
            commands::restart_app,
            commands::save_csv_file,
            commands::get_sync_state,
            commands::start_email_sign_in,
            commands::verify_email_sign_in,
            commands::start_google_sign_in,
            commands::cancel_google_sign_in,
            commands::sync_now,
            commands::sign_out,
            commands::forget_remembered_account,
            commands::delete_sync_account,
            commands::quit_app,
        ])
        .run(tauri::generate_context!())
        .expect("error while running nida");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn autostart_launch_stays_in_the_tray_only_after_onboarding() {
        let minimized = vec!["nida.exe".to_string(), MINIMIZED_ARG.to_string()];
        let plain = vec!["nida.exe".to_string()];
        let mut settings = AppSettings::default();

        assert!(!starts_hidden(&settings, &minimized));
        settings.onboarded = true;
        assert!(starts_hidden(&settings, &minimized));
        assert!(!starts_hidden(&settings, &plain));
        settings.start_minimized = false;
        assert!(!starts_hidden(&settings, &minimized));
    }
}

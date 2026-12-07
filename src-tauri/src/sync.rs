use crate::models::{
    AppSettings, CalculationMethodId, HighLatitudeRuleId, LocationConfig, MadhabId, PrayerId,
    PrayerMark, PrayerNotificationRule, ThemeMode, TimeFormat,
};
use crate::{AppState, lock, scheduler, settings, tracker, tray, windows_platform};
use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use chrono::Utc;
use futures_util::{SinkExt, StreamExt};
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tauri::{AppHandle, Emitter, Manager};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio::sync::{Mutex as AsyncMutex, Notify, oneshot};
use tokio_tungstenite::tungstenite::Message;
use tokio_tungstenite::tungstenite::client::IntoClientRequest;
use tokio_tungstenite::tungstenite::http::HeaderValue;

pub const SYNC_STATE_EVENT: &str = "nida://sync-state";
pub const TRACKER_EVENT: &str = "nida://tracker-updated";

const DEFAULT_SYNC_URL: &str = "https://nida-sync.buhmeed.com";
const ACCESS_TOKEN_REFRESH_MARGIN_MS: i64 = 120_000;
const WS_PING_INTERVAL_SECS: u64 = 45;
const WS_PONG_TIMEOUT_SECS: u64 = 75;
const OAUTH_TIMEOUT_SECS: u64 = 300;
const PUSH_BATCH_SIZE: usize = 250;
const PREF_SECTIONS: [&str; 5] = ["location", "calculation", "display", "voices", "rules"];

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SyncConnectionStatus {
    SignedOut,
    Connecting,
    Live,
    Syncing,
    Offline,
    Error,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncAccount {
    pub id: String,
    pub email: String,
    pub name: Option<String>,
    pub provider: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RememberedAccount {
    pub email: String,
    pub name: Option<String>,
    pub provider: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncStatePayload {
    pub signed_in: bool,
    pub user: Option<SyncAccount>,
    pub remembered_account: Option<RememberedAccount>,
    pub status: SyncConnectionStatus,
    pub last_synced_at_ms: Option<i64>,
    pub pending_count: usize,
    pub google_auth_pending: bool,
    pub error: Option<String>,
    pub server_url: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EmailStartResponse {
    pub ok: bool,
    pub expires_in_seconds: u64,
    #[serde(default)]
    pub dev_code: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct StoredSession {
    user: SyncAccount,
    access_token: String,
    access_token_expires_at_ms: i64,
    refresh_token: String,
    session_id: String,
    session_expires_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TrackerSyncItem {
    pub date_iso: String,
    pub prayer_id: PrayerId,
    pub status: Option<PrayerMark>,
    pub updated_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PrefSyncItem {
    pub value: serde_json::Value,
    pub updated_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct SyncStoreFile {
    client_id: String,
    session: Option<StoredSession>,
    #[serde(default)]
    account_user_id: Option<String>,
    #[serde(default)]
    initial_merge_done: bool,
    remembered_account: Option<RememberedAccount>,
    #[serde(default)]
    last_rev: i64,
    #[serde(default)]
    last_synced_at_ms: Option<i64>,
    #[serde(default)]
    pref_timestamps: HashMap<String, i64>,
    #[serde(default)]
    tracker_timestamps: HashMap<String, i64>,
    #[serde(default)]
    pending_tracker: HashMap<String, TrackerSyncItem>,
    #[serde(default)]
    pending_prefs: HashMap<String, PrefSyncItem>,
}

impl Default for SyncStoreFile {
    fn default() -> Self {
        Self {
            client_id: random_urlsafe(18),
            session: None,
            account_user_id: None,
            initial_merge_done: false,
            remembered_account: None,
            last_rev: 0,
            last_synced_at_ms: None,
            pref_timestamps: HashMap::new(),
            tracker_timestamps: HashMap::new(),
            pending_tracker: HashMap::new(),
            pending_prefs: HashMap::new(),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct CalculationSection {
    method: CalculationMethodId,
    madhab: MadhabId,
    high_latitude_rule: HighLatitudeRuleId,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct DisplaySection {
    theme: ThemeMode,
    time_format: TimeFormat,
    show_arabic_names: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct VoicesSection {
    regular_voice_id: String,
    fajr_voice_id: String,
    dua_voice_id: String,
    play_dua_after_default: bool,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct AuthSessionResponse {
    user: SyncAccount,
    access_token: String,
    access_token_expires_at_ms: i64,
    refresh_token: String,
    session_id: String,
    session_expires_at_ms: i64,
}

#[derive(Debug, Default, Deserialize)]
#[serde(rename_all = "camelCase")]
struct SyncConflicts {
    #[serde(default)]
    tracker: Vec<TrackerSyncItem>,
    #[serde(default)]
    prefs: HashMap<String, PrefSyncItem>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct SnapshotResponse {
    #[serde(default)]
    rev: i64,
    #[serde(default)]
    tracker: Vec<TrackerSyncItem>,
    #[serde(default)]
    prefs: HashMap<String, PrefSyncItem>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct PushResponse {
    #[serde(default)]
    conflicts: SyncConflicts,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct ErrorResponse {
    error: Option<String>,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct WsServerFrame {
    #[serde(rename = "type")]
    kind: String,
    #[serde(default)]
    request_id: Option<String>,
    #[serde(default)]
    rev: Option<i64>,
    #[serde(default)]
    tracker: Vec<TrackerSyncItem>,
    #[serde(default)]
    prefs: HashMap<String, PrefSyncItem>,
    #[serde(default)]
    conflicts: Option<SyncConflicts>,
    #[serde(default)]
    origin_client_id: Option<String>,
}

struct InFlightBatch {
    tracker: Vec<TrackerSyncItem>,
    prefs: HashMap<String, PrefSyncItem>,
}

struct RuntimeStatus {
    status: SyncConnectionStatus,
    error: Option<String>,
    google_auth_pending: bool,
    generation: u64,
}

pub struct SyncEngine {
    server_url: String,
    store_path: PathBuf,
    http: reqwest::Client,
    store: Mutex<SyncStoreFile>,
    runtime: Mutex<RuntimeStatus>,
    refresh_lock: AsyncMutex<()>,
    wake: Notify,
    google_cancel: Mutex<Option<oneshot::Sender<()>>>,
}

fn now_ms() -> i64 {
    Utc::now().timestamp_millis()
}

fn next_monotonic_ts(prev: Option<i64>) -> i64 {
    let now = now_ms();
    match prev {
        Some(p) if p >= now => p + 1,
        _ => now,
    }
}

fn random_urlsafe(bytes_len: usize) -> String {
    let mut bytes = vec![0u8; bytes_len];
    rand::thread_rng().fill_bytes(&mut bytes);
    URL_SAFE_NO_PAD.encode(bytes)
}

pub fn pkce_s256(verifier: &str) -> String {
    let digest = Sha256::digest(verifier.as_bytes());
    URL_SAFE_NO_PAD.encode(digest)
}

pub fn tracker_sync_key(date_iso: &str, prayer_id: PrayerId) -> String {
    let id = serde_json::to_value(prayer_id)
        .ok()
        .and_then(|v| v.as_str().map(str::to_string))
        .unwrap_or_else(|| "fajr".to_string());
    format!("{date_iso}|{id}")
}

fn device_name() -> String {
    std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| format!("Nida {}", platform_name()))
}

fn platform_name() -> &'static str {
    if cfg!(target_os = "windows") {
        "windows"
    } else if cfg!(target_os = "macos") {
        "macos"
    } else {
        "linux"
    }
}

fn resolve_server_url() -> String {
    std::env::var("NIDA_SYNC_URL")
        .ok()
        .map(|v| v.trim().trim_end_matches('/').to_string())
        .filter(|v| !v.is_empty())
        .unwrap_or_else(|| {
            option_env!("NIDA_SYNC_URL")
                .unwrap_or(DEFAULT_SYNC_URL)
                .trim_end_matches('/')
                .to_string()
        })
}

fn sync_file_path() -> PathBuf {
    settings::app_dir().join("sync.json")
}

#[cfg(target_os = "windows")]
#[derive(Debug, Serialize, Deserialize)]
struct EncryptedStoreEnvelope {
    v: u8,
    enc: String,
    data: String,
}

#[cfg(target_os = "windows")]
struct DpapiBufferGuard(*mut u8);

#[cfg(target_os = "windows")]
impl Drop for DpapiBufferGuard {
    fn drop(&mut self) {
        if !self.0.is_null() {
            unsafe {
                windows_sys::Win32::Foundation::LocalFree(self.0 as _);
            }
        }
    }
}

#[cfg(target_os = "windows")]
fn dpapi_protect(plaintext: &[u8]) -> Result<Vec<u8>, String> {
    use windows_sys::Win32::Security::Cryptography::{
        CRYPT_INTEGER_BLOB, CRYPTPROTECT_UI_FORBIDDEN, CryptProtectData,
    };

    let input = CRYPT_INTEGER_BLOB {
        cbData: u32::try_from(plaintext.len())
            .map_err(|_| "Sync store too large to encrypt.".to_string())?,
        pbData: plaintext.as_ptr() as *mut u8,
    };
    let mut output = CRYPT_INTEGER_BLOB {
        cbData: 0,
        pbData: std::ptr::null_mut(),
    };

    let ok = unsafe {
        CryptProtectData(
            &input,
            std::ptr::null(),
            std::ptr::null(),
            std::ptr::null_mut(),
            std::ptr::null(),
            CRYPTPROTECT_UI_FORBIDDEN,
            &mut output,
        )
    };
    let _guard = DpapiBufferGuard(output.pbData);
    if ok == 0 {
        return Err("Windows DPAPI encryption failed.".to_string());
    }
    if output.pbData.is_null() {
        return Err("Windows DPAPI encryption returned an empty buffer.".to_string());
    }
    let encrypted = unsafe { std::slice::from_raw_parts(output.pbData, output.cbData as usize).to_vec() };
    Ok(encrypted)
}

#[cfg(target_os = "windows")]
fn dpapi_unprotect(ciphertext: &[u8]) -> Result<Vec<u8>, String> {
    use windows_sys::Win32::Security::Cryptography::{
        CRYPT_INTEGER_BLOB, CRYPTPROTECT_UI_FORBIDDEN, CryptUnprotectData,
    };

    let input = CRYPT_INTEGER_BLOB {
        cbData: u32::try_from(ciphertext.len())
            .map_err(|_| "Encrypted sync store too large.".to_string())?,
        pbData: ciphertext.as_ptr() as *mut u8,
    };
    let mut output = CRYPT_INTEGER_BLOB {
        cbData: 0,
        pbData: std::ptr::null_mut(),
    };

    let ok = unsafe {
        CryptUnprotectData(
            &input,
            std::ptr::null_mut(),
            std::ptr::null(),
            std::ptr::null_mut(),
            std::ptr::null(),
            CRYPTPROTECT_UI_FORBIDDEN,
            &mut output,
        )
    };
    let _guard = DpapiBufferGuard(output.pbData);
    if ok == 0 {
        return Err("Windows DPAPI decryption failed.".to_string());
    }
    if output.pbData.is_null() {
        return Err("Windows DPAPI decryption returned an empty buffer.".to_string());
    }
    let decrypted = unsafe { std::slice::from_raw_parts(output.pbData, output.cbData as usize).to_vec() };
    Ok(decrypted)
}

fn normalize_loaded_store(mut store: SyncStoreFile) -> SyncStoreFile {
    if store.client_id.trim().is_empty() {
        store.client_id = random_urlsafe(18);
    }
    store
}

#[cfg(target_os = "windows")]
fn encode_store_bytes(store: &SyncStoreFile) -> Result<Vec<u8>, String> {
    use base64::engine::general_purpose::STANDARD;

    let plaintext = serde_json::to_vec(store).map_err(|e| e.to_string())?;
    let protected = dpapi_protect(&plaintext)?;
    let envelope = EncryptedStoreEnvelope {
        v: 1,
        enc: "dpapi".to_string(),
        data: STANDARD.encode(protected),
    };
    serde_json::to_vec(&envelope).map_err(|e| e.to_string())
}

#[cfg(not(target_os = "windows"))]
fn encode_store_bytes(store: &SyncStoreFile) -> Result<Vec<u8>, String> {
    serde_json::to_vec_pretty(store).map_err(|e| e.to_string())
}

#[cfg(target_os = "windows")]
fn load_store_from(path: &Path) -> SyncStoreFile {
    use base64::engine::general_purpose::STANDARD;

    let Ok(text) = fs::read_to_string(path) else {
        return SyncStoreFile::default();
    };
    if let Ok(envelope) = serde_json::from_str::<EncryptedStoreEnvelope>(&text)
        && envelope.v == 1
        && envelope.enc == "dpapi"
    {
        return STANDARD
            .decode(envelope.data.as_bytes())
            .ok()
            .and_then(|ciphertext| dpapi_unprotect(&ciphertext).ok())
            .and_then(|plaintext| serde_json::from_slice::<SyncStoreFile>(&plaintext).ok())
            .map(normalize_loaded_store)
            .unwrap_or_default();
    }
    if let Ok(legacy) = serde_json::from_str::<SyncStoreFile>(&text) {
        let store = normalize_loaded_store(legacy);
        let _ = save_store_to(path, &store);
        return store;
    }
    SyncStoreFile::default()
}

#[cfg(not(target_os = "windows"))]
fn load_store_from(path: &Path) -> SyncStoreFile {
    fs::read_to_string(path)
        .ok()
        .and_then(|text| serde_json::from_str::<SyncStoreFile>(&text).ok())
        .map(normalize_loaded_store)
        .unwrap_or_default()
}

fn save_store_to(path: &Path, store: &SyncStoreFile) -> Result<(), String> {
    let bytes = encode_store_bytes(store)?;
    settings::write_atomic(path, &bytes)?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = fs::set_permissions(path, fs::Permissions::from_mode(0o600));
    }
    Ok(())
}

fn extract_section_value(settings: &AppSettings, section: &str) -> Option<serde_json::Value> {
    match section {
        "location" => serde_json::to_value(&settings.location).ok(),
        "calculation" => serde_json::to_value(CalculationSection {
            method: settings.method,
            madhab: settings.madhab,
            high_latitude_rule: settings.high_latitude_rule,
        })
        .ok(),
        "display" => serde_json::to_value(DisplaySection {
            theme: settings.theme,
            time_format: settings.time_format,
            show_arabic_names: settings.show_arabic_names,
        })
        .ok(),
        "voices" => serde_json::to_value(VoicesSection {
            regular_voice_id: if settings.regular_voice_id.starts_with("custom_") {
                AppSettings::default().regular_voice_id
            } else {
                settings.regular_voice_id.clone()
            },
            fajr_voice_id: if settings.fajr_voice_id.starts_with("custom_") {
                AppSettings::default().fajr_voice_id
            } else {
                settings.fajr_voice_id.clone()
            },
            dua_voice_id: if settings.dua_voice_id.starts_with("custom_") {
                AppSettings::default().dua_voice_id
            } else {
                settings.dua_voice_id.clone()
            },
            play_dua_after_default: settings.play_dua_after_default,
        })
        .ok(),
        "rules" => serde_json::to_value(&settings.rules).ok(),
        _ => None,
    }
}

pub fn diff_shared_sections(
    previous: &AppSettings,
    updated: &AppSettings,
) -> Vec<(String, serde_json::Value)> {
    let mut changed = Vec::new();
    for section in PREF_SECTIONS {
        let prev_val = extract_section_value(previous, section);
        let next_val = extract_section_value(updated, section);
        if prev_val != next_val {
            if let Some(value) = next_val {
                changed.push((section.to_string(), value));
            }
        }
    }
    changed
}

pub fn apply_section_to_settings(
    target: &mut AppSettings,
    section: &str,
    value: &serde_json::Value,
) -> bool {
    let before = extract_section_value(target, section);
    match section {
        "location" => {
            if let Ok(loc) = serde_json::from_value::<LocationConfig>(value.clone()) {
                target.location = loc;
            }
        }
        "calculation" => {
            if let Ok(calc) = serde_json::from_value::<CalculationSection>(value.clone()) {
                target.method = calc.method;
                target.madhab = calc.madhab;
                target.high_latitude_rule = calc.high_latitude_rule;
            }
        }
        "display" => {
            if let Ok(disp) = serde_json::from_value::<DisplaySection>(value.clone()) {
                target.theme = disp.theme;
                target.time_format = disp.time_format;
                target.show_arabic_names = disp.show_arabic_names;
            }
        }
        "voices" => {
            if let Ok(voices) = serde_json::from_value::<VoicesSection>(value.clone()) {
                if !voices.regular_voice_id.starts_with("custom_")
                    && !voices.regular_voice_id.is_empty()
                {
                    target.regular_voice_id = voices.regular_voice_id;
                }
                if !voices.fajr_voice_id.starts_with("custom_") && !voices.fajr_voice_id.is_empty()
                {
                    target.fajr_voice_id = voices.fajr_voice_id;
                }
                if !voices.dua_voice_id.starts_with("custom_") && !voices.dua_voice_id.is_empty() {
                    target.dua_voice_id = voices.dua_voice_id;
                }
                target.play_dua_after_default = voices.play_dua_after_default;
            }
        }
        "rules" => {
            if let Ok(rules) =
                serde_json::from_value::<HashMap<PrayerId, PrayerNotificationRule>>(value.clone())
            {
                for (prayer_id, rule) in rules {
                    target.rules.insert(prayer_id, rule);
                }
            }
        }
        _ => return false,
    }
    *target = settings::sanitize(target.clone());
    let after = extract_section_value(target, section);
    before != after
}

fn parse_request_path_and_query(request_line: &str) -> (&str, HashMap<String, String>) {
    let mut params = HashMap::new();
    let target = request_line.split_whitespace().nth(1).unwrap_or("");
    let (path, query) = match target.split_once('?') {
        Some((p, q)) => (p, Some(q)),
        None => (target, None),
    };
    if let Some(q) = query {
        for pair in q.split('&') {
            if let Some((k, v)) = pair.split_once('=') {
                params.insert(url_decode(k), url_decode(v));
            }
        }
    }
    (path, params)
}

fn url_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b'%' if i + 2 < bytes.len() => {
                if let Ok(hex) = std::str::from_utf8(&bytes[i + 1..i + 3]) {
                    if let Ok(val) = u8::from_str_radix(hex, 16) {
                        out.push(val);
                        i += 3;
                        continue;
                    }
                }
                out.push(b'%');
                i += 1;
            }
            byte => {
                out.push(byte);
                i += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn url_encode(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for byte in input.bytes() {
        match byte {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(byte as char);
            }
            _ => out.push_str(&format!("%{:02X}", byte)),
        }
    }
    out
}

async fn read_error_message(response: reqwest::Response, fallback: &str) -> String {
    let status = response.status();
    if let Ok(parsed) = response.json::<ErrorResponse>().await {
        if let Some(msg) = parsed.error.filter(|s| !s.trim().is_empty()) {
            return msg;
        }
    }
    format!("{fallback} (HTTP {})", status.as_u16())
}

fn reset_account_state_for_user(store: &mut SyncStoreFile, next_user_id: &str) {
    if store.account_user_id.as_deref() != Some(next_user_id) {
        store.account_user_id = Some(next_user_id.to_string());
        store.initial_merge_done = false;
        store.last_rev = 0;
        store.tracker_timestamps.clear();
        store.pref_timestamps.clear();
        store.pending_tracker.clear();
        store.pending_prefs.clear();
    }
}

fn collect_initial_upload_items(
    local_entries: &[crate::models::TrackerEntry],
    local_settings: &AppSettings,
    cloud_tracker_keys: &HashSet<String>,
    cloud_pref_sections: &HashSet<String>,
    ts: i64,
) -> (Vec<TrackerSyncItem>, HashMap<String, PrefSyncItem>) {
    let mut tracker_uploads = Vec::new();
    for entry in local_entries {
        if entry.prayer_id == PrayerId::Sunrise {
            continue;
        }
        let key = tracker_sync_key(&entry.date_iso, entry.prayer_id);
        if !cloud_tracker_keys.contains(&key) {
            tracker_uploads.push(TrackerSyncItem {
                date_iso: entry.date_iso.clone(),
                prayer_id: entry.prayer_id,
                status: Some(entry.status),
                updated_at_ms: ts,
            });
        }
    }

    let mut pref_uploads = HashMap::new();
    for section in PREF_SECTIONS {
        if !cloud_pref_sections.contains(section) {
            if let Some(value) = extract_section_value(local_settings, section) {
                pref_uploads.insert(
                    section.to_string(),
                    PrefSyncItem {
                        value,
                        updated_at_ms: ts,
                    },
                );
            }
        }
    }

    (tracker_uploads, pref_uploads)
}

impl SyncEngine {
    pub fn new() -> Arc<Self> {
        let store_path = sync_file_path();
        let store = load_store_from(&store_path);
        let initial_status = if store.session.is_some() {
            SyncConnectionStatus::Connecting
        } else {
            SyncConnectionStatus::SignedOut
        };
        let http = reqwest::Client::builder()
            .timeout(Duration::from_secs(20))
            .build()
            .unwrap_or_else(|_| reqwest::Client::new());

        Arc::new(Self {
            server_url: resolve_server_url(),
            store_path,
            http,
            store: Mutex::new(store),
            runtime: Mutex::new(RuntimeStatus {
                status: initial_status,
                error: None,
                google_auth_pending: false,
                generation: 0,
            }),
            refresh_lock: AsyncMutex::new(()),
            wake: Notify::new(),
            google_cancel: Mutex::new(None),
        })
    }

    pub fn snapshot_state(&self) -> SyncStatePayload {
        let store = lock(&self.store);
        let runtime = lock(&self.runtime);
        SyncStatePayload {
            signed_in: store.session.is_some(),
            user: store.session.as_ref().map(|s| s.user.clone()),
            remembered_account: store.remembered_account.clone(),
            status: if store.session.is_some() {
                runtime.status
            } else {
                SyncConnectionStatus::SignedOut
            },
            last_synced_at_ms: store.last_synced_at_ms,
            pending_count: store.pending_tracker.len() + store.pending_prefs.len(),
            google_auth_pending: runtime.google_auth_pending,
            error: runtime.error.clone(),
            server_url: self.server_url.clone(),
        }
    }

    fn emit_state(&self, app: &AppHandle) {
        let _ = app.emit(SYNC_STATE_EVENT, self.snapshot_state());
    }

    fn set_runtime(&self, app: &AppHandle, status: SyncConnectionStatus, error: Option<String>) {
        {
            let mut runtime = lock(&self.runtime);
            runtime.status = status;
            runtime.error = error;
        }
        self.emit_state(app);
    }

    pub fn start_background(self: &Arc<Self>, app: AppHandle) {
        let engine = Arc::clone(self);
        tauri::async_runtime::spawn(async move {
            engine.run_loop(app).await;
        });
    }

    pub fn record_local_settings_change(
        &self,
        app: &AppHandle,
        previous: &AppSettings,
        updated: &AppSettings,
    ) {
        let changed = diff_shared_sections(previous, updated);
        if changed.is_empty() {
            return;
        }
        let signed_in = {
            let mut store = lock(&self.store);
            if store.session.is_none() {
                return;
            }
            for (section, value) in changed {
                let ts = next_monotonic_ts(store.pref_timestamps.get(&section).copied());
                store.pref_timestamps.insert(section.clone(), ts);
                store.pending_prefs.insert(
                    section,
                    PrefSyncItem {
                        value,
                        updated_at_ms: ts,
                    },
                );
            }
            let _ = save_store_to(&self.store_path, &store);
            true
        };
        if signed_in {
            self.emit_state(app);
            self.wake.notify_one();
        }
    }

    pub fn record_local_tracker_change(
        &self,
        app: &AppHandle,
        date_iso: &str,
        prayer_id: PrayerId,
        status: Option<PrayerMark>,
    ) {
        if prayer_id == PrayerId::Sunrise {
            return;
        }
        let key = tracker_sync_key(date_iso, prayer_id);
        let signed_in = {
            let mut store = lock(&self.store);
            if store.session.is_none() {
                return;
            }
            let ts = next_monotonic_ts(store.tracker_timestamps.get(&key).copied());
            store.tracker_timestamps.insert(key.clone(), ts);
            store.pending_tracker.insert(
                key,
                TrackerSyncItem {
                    date_iso: date_iso.to_string(),
                    prayer_id,
                    status,
                    updated_at_ms: ts,
                },
            );
            let _ = save_store_to(&self.store_path, &store);
            true
        };
        if signed_in {
            self.emit_state(app);
            self.wake.notify_one();
        }
    }

    pub async fn start_email_sign_in(&self, email: &str) -> Result<EmailStartResponse, String> {
        let trimmed = email.trim();
        if trimmed.is_empty() {
            return Err("Enter your email address.".to_string());
        }
        let url = format!("{}/auth/email/start", self.server_url);
        let res = self
            .http
            .post(url)
            .json(&serde_json::json!({ "email": trimmed }))
            .send()
            .await
            .map_err(|_| "Could not reach Nida Sync. Check your internet connection.".to_string())?;
        if !res.status().is_success() {
            return Err(read_error_message(res, "Could not send sign-in code").await);
        }
        res.json::<EmailStartResponse>()
            .await
            .map_err(|e| format!("Unexpected response from Nida Sync: {e}"))
    }

    pub async fn verify_email_sign_in(
        self: &Arc<Self>,
        app: &AppHandle,
        email: &str,
        code: &str,
    ) -> Result<SyncStatePayload, String> {
        let url = format!("{}/auth/email/verify", self.server_url);
        let res = self
            .http
            .post(url)
            .json(&serde_json::json!({
                "email": email.trim(),
                "code": code.trim(),
                "deviceName": device_name(),
                "platform": platform_name(),
            }))
            .send()
            .await
            .map_err(|_| "Could not reach Nida Sync. Check your internet connection.".to_string())?;
        if !res.status().is_success() {
            return Err(read_error_message(res, "Could not verify code").await);
        }
        let auth = res
            .json::<AuthSessionResponse>()
            .await
            .map_err(|e| format!("Unexpected sign-in response: {e}"))?;
        self.finish_sign_in(app, auth).await?;
        Ok(self.snapshot_state())
    }

    pub async fn start_google_sign_in(
        self: &Arc<Self>,
        app: &AppHandle,
    ) -> Result<SyncStatePayload, String> {
        if let Some(prev) = lock(&self.google_cancel).take() {
            let _ = prev.send(());
        }

        let listener = TcpListener::bind("127.0.0.1:0")
            .await
            .map_err(|e| format!("Could not open local sign-in callback port: {e}"))?;
        let port = listener
            .local_addr()
            .map_err(|e| format!("Could not read local callback port: {e}"))?
            .port();

        let redirect_uri = format!("http://127.0.0.1:{port}/callback");
        let state = random_urlsafe(24);
        let code_verifier = random_urlsafe(48);
        let code_challenge = pkce_s256(&code_verifier);

        let start_url = format!(
            "{}/auth/google/start?redirect_uri={}&state={}&code_challenge={}&device_name={}&platform={}",
            self.server_url,
            url_encode(&redirect_uri),
            url_encode(&state),
            url_encode(&code_challenge),
            url_encode(&device_name()),
            url_encode(platform_name()),
        );

        windows_platform::open_url(&start_url)?;

        let (cancel_tx, mut cancel_rx) = oneshot::channel::<()>();
        *lock(&self.google_cancel) = Some(cancel_tx);
        {
            let mut runtime = lock(&self.runtime);
            runtime.google_auth_pending = true;
            runtime.error = None;
        }
        self.emit_state(app);

        let engine = Arc::clone(self);
        let app_handle = app.clone();
        tauri::async_runtime::spawn(async move {
            let deadline = tokio::time::Instant::now() + Duration::from_secs(OAUTH_TIMEOUT_SECS);
            let outcome: Result<String, String> = loop {
                let remaining = deadline.saturating_duration_since(tokio::time::Instant::now());
                if remaining.is_zero() {
                    break Err("Google sign-in timed out. Try again.".to_string());
                }
                let accepted = tokio::select! {
                    _ = &mut cancel_rx => break Err("__cancelled__".to_string()),
                    _ = tokio::time::sleep(remaining) => break Err("Google sign-in timed out. Try again.".to_string()),
                    res = listener.accept() => res,
                };
                let (mut stream, _) = match accepted {
                    Ok(pair) => pair,
                    Err(e) => break Err(format!("Callback listener failed: {e}")),
                };

                let mut buf = vec![0u8; 8192];
                let n = match tokio::time::timeout(Duration::from_secs(5), stream.read(&mut buf)).await {
                    Ok(Ok(n)) if n > 0 => n,
                    _ => continue,
                };
                let raw = String::from_utf8_lossy(&buf[..n]);
                let first_line = raw.lines().next().unwrap_or("");
                let (path, params) = parse_request_path_and_query(first_line);

                if path != "/callback" {
                    let _ = stream
                        .write_all(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                        .await;
                    let _ = stream.shutdown().await;
                    continue;
                }

                let (html, result) = if params.get("state").map(String::as_str) != Some(state.as_str()) {
                    (
                        oauth_result_html(false, "Sign-in state did not match. Return to Nida and try again."),
                        Err("Google sign-in state mismatch.".to_string()),
                    )
                } else if let Some(err) = params.get("error") {
                    (
                        oauth_result_html(
                            false,
                            "Sign-in was cancelled. You can close this tab and return to Nida.",
                        ),
                        Err(if err == "cancelled" || err == "access_denied" {
                            "Google sign-in was cancelled.".to_string()
                        } else {
                            format!("Google sign-in failed: {err}")
                        }),
                    )
                } else if let Some(code) = params.get("code") {
                    (
                        oauth_result_html(true, "You are signed in to Nida. You can close this tab now."),
                        Ok(code.clone()),
                    )
                } else {
                    (
                        oauth_result_html(false, "Missing sign-in code. Return to Nida and try again."),
                        Err("Google sign-in did not return a code.".to_string()),
                    )
                };

                let response = format!(
                    "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
                    html.len(),
                    html
                );
                let _ = stream.write_all(response.as_bytes()).await;
                let _ = stream.shutdown().await;
                break result;
            };

            let _ = lock(&engine.google_cancel).take();
            match outcome {
                Ok(code) => {
                    tray::focus_main_window(&app_handle);
                    let exchange = engine
                        .exchange_google_code(&app_handle, &code, &code_verifier)
                        .await;
                    {
                        let mut runtime = lock(&engine.runtime);
                        runtime.google_auth_pending = false;
                        if let Err(err) = exchange {
                            runtime.error = Some(err);
                        }
                    }
                    engine.emit_state(&app_handle);
                }
                Err(err) => {
                    {
                        let mut runtime = lock(&engine.runtime);
                        runtime.google_auth_pending = false;
                        if err != "__cancelled__" {
                            runtime.error = Some(err);
                        }
                    }
                    engine.emit_state(&app_handle);
                }
            }
        });

        Ok(self.snapshot_state())
    }

    pub fn cancel_google_sign_in(&self, app: &AppHandle) -> SyncStatePayload {
        if let Some(tx) = lock(&self.google_cancel).take() {
            let _ = tx.send(());
        }
        {
            let mut runtime = lock(&self.runtime);
            runtime.google_auth_pending = false;
        }
        self.emit_state(app);
        self.snapshot_state()
    }

    async fn exchange_google_code(
        self: &Arc<Self>,
        app: &AppHandle,
        code: &str,
        code_verifier: &str,
    ) -> Result<(), String> {
        let url = format!("{}/auth/google/exchange", self.server_url);
        let res = self
            .http
            .post(url)
            .json(&serde_json::json!({
                "code": code,
                "codeVerifier": code_verifier
            }))
            .send()
            .await
            .map_err(|_| "Could not finish Google sign-in. Check your internet connection.".to_string())?;
        if !res.status().is_success() {
            return Err(read_error_message(res, "Could not complete Google sign-in").await);
        }
        let auth = res
            .json::<AuthSessionResponse>()
            .await
            .map_err(|e| format!("Unexpected Google sign-in response: {e}"))?;
        self.finish_sign_in(app, auth).await
    }

    async fn finish_sign_in(
        self: &Arc<Self>,
        app: &AppHandle,
        auth: AuthSessionResponse,
    ) -> Result<(), String> {
        {
            let mut store = lock(&self.store);
            reset_account_state_for_user(&mut store, &auth.user.id);
            store.remembered_account = Some(RememberedAccount {
                email: auth.user.email.clone(),
                name: auth.user.name.clone(),
                provider: auth.user.provider.clone(),
            });
            store.session = Some(StoredSession {
                user: auth.user,
                access_token: auth.access_token,
                access_token_expires_at_ms: auth.access_token_expires_at_ms,
                refresh_token: auth.refresh_token,
                session_id: auth.session_id,
                session_expires_at_ms: auth.session_expires_at_ms,
            });
            store.last_rev = 0;
            save_store_to(&self.store_path, &store)?;
        }
        {
            let mut runtime = lock(&self.runtime);
            runtime.status = SyncConnectionStatus::Syncing;
            runtime.error = None;
            runtime.generation = runtime.generation.wrapping_add(1);
        }
        self.emit_state(app);

        if let Err(err) = self.pull_and_push_http(app, true).await {
            self.set_runtime(app, SyncConnectionStatus::Offline, Some(err));
        }
        self.wake.notify_one();
        Ok(())
    }

    pub async fn sync_now(self: &Arc<Self>, app: &AppHandle) -> Result<SyncStatePayload, String> {
        if lock(&self.store).session.is_none() {
            return Ok(self.snapshot_state());
        }
        let needs_initial = !lock(&self.store).initial_merge_done;
        self.set_runtime(app, SyncConnectionStatus::Syncing, None);
        match self.pull_and_push_http(app, needs_initial).await {
            Ok(()) => {
                self.set_runtime(app, SyncConnectionStatus::Live, None);
                self.wake.notify_one();
                Ok(self.snapshot_state())
            }
            Err(err) => {
                self.set_runtime(app, SyncConnectionStatus::Offline, Some(err.clone()));
                Err(err)
            }
        }
    }

    pub async fn sign_out(&self, app: &AppHandle) -> SyncStatePayload {
        let has_pending = {
            let store = lock(&self.store);
            store.session.is_some()
                && (!store.pending_tracker.is_empty() || !store.pending_prefs.is_empty())
        };
        if has_pending {
            let _ = tokio::time::timeout(Duration::from_secs(3), async {
                if let Ok(token) = self.ensure_valid_access_token(app).await {
                    let _ = self.flush_pending_http(app, &token).await;
                }
            })
            .await;
        }

        let session = {
            let mut store = lock(&self.store);
            let old = store.session.take();
            if let Some(ref s) = old {
                store.remembered_account = Some(RememberedAccount {
                    email: s.user.email.clone(),
                    name: s.user.name.clone(),
                    provider: s.user.provider.clone(),
                });
            }
            store.pending_tracker.clear();
            store.pending_prefs.clear();
            store.tracker_timestamps.clear();
            store.pref_timestamps.clear();
            store.account_user_id = None;
            store.initial_merge_done = false;
            store.last_rev = 0;
            let _ = save_store_to(&self.store_path, &store);
            old
        };
        {
            let mut runtime = lock(&self.runtime);
            runtime.status = SyncConnectionStatus::SignedOut;
            runtime.error = None;
            runtime.generation = runtime.generation.wrapping_add(1);
        }
        self.emit_state(app);
        self.wake.notify_one();

        if let Some(s) = session {
            let url = format!("{}/auth/logout", self.server_url);
            let _ = self
                .http
                .post(url)
                .bearer_auth(&s.access_token)
                .json(&serde_json::json!({ "refreshToken": s.refresh_token }))
                .send()
                .await;
        }
        self.snapshot_state()
    }

    pub fn forget_remembered_account(&self, app: &AppHandle) -> SyncStatePayload {
        {
            let mut store = lock(&self.store);
            store.remembered_account = None;
            let _ = save_store_to(&self.store_path, &store);
        }
        self.emit_state(app);
        self.snapshot_state()
    }

    pub async fn delete_account(&self, app: &AppHandle) -> Result<SyncStatePayload, String> {
        let token = self.ensure_valid_access_token(app).await?;
        let url = format!("{}/auth/account", self.server_url);
        let res = self
            .http
            .delete(url)
            .bearer_auth(&token)
            .send()
            .await
            .map_err(|_| "Could not reach Nida Sync to delete your account.".to_string())?;
        if !res.status().is_success() {
            return Err(read_error_message(res, "Could not delete your account").await);
        }
        {
            let mut store = lock(&self.store);
            store.session = None;
            store.account_user_id = None;
            store.initial_merge_done = false;
            store.remembered_account = None;
            store.pending_tracker.clear();
            store.pending_prefs.clear();
            store.tracker_timestamps.clear();
            store.pref_timestamps.clear();
            store.last_rev = 0;
            store.last_synced_at_ms = None;
            let _ = save_store_to(&self.store_path, &store);
        }
        {
            let mut runtime = lock(&self.runtime);
            runtime.status = SyncConnectionStatus::SignedOut;
            runtime.error = None;
            runtime.generation = runtime.generation.wrapping_add(1);
        }
        self.emit_state(app);
        self.wake.notify_one();
        Ok(self.snapshot_state())
    }

    async fn ensure_valid_access_token(&self, app: &AppHandle) -> Result<String, String> {
        let _refresh_guard = self.refresh_lock.lock().await;
        let (session, start_generation) = {
            let store = lock(&self.store);
            let runtime = lock(&self.runtime);
            let sess = store
                .session
                .clone()
                .ok_or_else(|| "Not signed in.".to_string())?;
            (sess, runtime.generation)
        };

        if session.access_token_expires_at_ms - now_ms() > ACCESS_TOKEN_REFRESH_MARGIN_MS {
            return Ok(session.access_token);
        }

        let url = format!("{}/auth/refresh", self.server_url);
        let res = self
            .http
            .post(url)
            .json(&serde_json::json!({ "refreshToken": session.refresh_token }))
            .send()
            .await
            .map_err(|_| "Could not reach Nida Sync to refresh your session.".to_string())?;

        if res.status() == reqwest::StatusCode::UNAUTHORIZED {
            let cleared = {
                let mut runtime = lock(&self.runtime);
                if runtime.generation != start_generation {
                    false
                } else {
                    let mut store = lock(&self.store);
                    store.session = None;
                    store.pending_tracker.clear();
                    store.pending_prefs.clear();
                    store.account_user_id = None;
                    store.initial_merge_done = false;
                    store.last_rev = 0;
                    let _ = save_store_to(&self.store_path, &store);
                    runtime.status = SyncConnectionStatus::SignedOut;
                    runtime.error = Some("Your session expired. Please sign in again.".to_string());
                    runtime.generation = runtime.generation.wrapping_add(1);
                    true
                }
            };
            if cleared {
                self.emit_state(app);
                self.wake.notify_one();
            }
            return Err("Session expired. Please sign in again.".to_string());
        }

        if !res.status().is_success() {
            return Err(read_error_message(res, "Could not refresh session").await);
        }

        let refreshed = res
            .json::<AuthSessionResponse>()
            .await
            .map_err(|e| format!("Invalid refresh response: {e}"))?;

        let access = refreshed.access_token.clone();
        {
            let runtime = lock(&self.runtime);
            if runtime.generation != start_generation {
                return Err("Session changed during refresh.".to_string());
            }
            let mut store = lock(&self.store);
            if store.session.as_ref().map(|s| s.session_id.as_str()) != Some(session.session_id.as_str()) {
                return Err("Session changed during refresh.".to_string());
            }
            store.remembered_account = Some(RememberedAccount {
                email: refreshed.user.email.clone(),
                name: refreshed.user.name.clone(),
                provider: refreshed.user.provider.clone(),
            });
            store.session = Some(StoredSession {
                user: refreshed.user,
                access_token: refreshed.access_token,
                access_token_expires_at_ms: refreshed.access_token_expires_at_ms,
                refresh_token: refreshed.refresh_token,
                session_id: refreshed.session_id,
                session_expires_at_ms: refreshed.session_expires_at_ms,
            });
            let _ = save_store_to(&self.store_path, &store);
        }
        Ok(access)
    }

    async fn pull_and_push_http(&self, app: &AppHandle, is_initial: bool) -> Result<(), String> {
        let token = self.ensure_valid_access_token(app).await?;
        let since_rev = if is_initial {
            0
        } else {
            lock(&self.store).last_rev
        };

        let snap_url = format!("{}/sync/snapshot?sinceRev={}", self.server_url, since_rev);
        let snap_res = self
            .http
            .get(snap_url)
            .bearer_auth(&token)
            .send()
            .await
            .map_err(|_| "Offline. Changes will sync automatically when you reconnect.".to_string())?;
        if !snap_res.status().is_success() {
            return Err(read_error_message(snap_res, "Could not pull synced data").await);
        }
        let snapshot = snap_res
            .json::<SnapshotResponse>()
            .await
            .map_err(|e| format!("Invalid sync snapshot: {e}"))?;

        let cloud_tracker_keys: HashSet<String> = snapshot
            .tracker
            .iter()
            .map(|item| tracker_sync_key(&item.date_iso, item.prayer_id))
            .collect();
        let cloud_pref_sections: HashSet<String> = snapshot.prefs.keys().cloned().collect();

        self.apply_remote_changes(
            app,
            snapshot.tracker,
            snapshot.prefs,
            Some(snapshot.rev),
            is_initial,
        )?;

        if is_initial {
            self.enqueue_unmerged_local_data(app, &cloud_tracker_keys, &cloud_pref_sections);
        }

        self.flush_pending_http(app, &token).await?;

        if is_initial {
            let mut store = lock(&self.store);
            store.initial_merge_done = true;
            let _ = save_store_to(&self.store_path, &store);
        }
        Ok(())
    }

    fn enqueue_unmerged_local_data(
        &self,
        app: &AppHandle,
        cloud_tracker_keys: &HashSet<String>,
        cloud_pref_sections: &HashSet<String>,
    ) {
        let local_entries = tracker::get_all().unwrap_or_default();
        let local_settings = lock(&app.state::<AppState>().settings).clone();
        let ts = now_ms();

        let (tracker_uploads, pref_uploads) = collect_initial_upload_items(
            &local_entries,
            &local_settings,
            cloud_tracker_keys,
            cloud_pref_sections,
            ts,
        );

        let mut store = lock(&self.store);
        for item in tracker_uploads {
            let key = tracker_sync_key(&item.date_iso, item.prayer_id);
            store.tracker_timestamps.insert(key.clone(), item.updated_at_ms);
            store.pending_tracker.insert(key, item);
        }
        for (section, item) in pref_uploads {
            store.pref_timestamps.insert(section.clone(), item.updated_at_ms);
            store.pending_prefs.insert(section, item);
        }
        let _ = save_store_to(&self.store_path, &store);
    }

    async fn flush_pending_http(&self, app: &AppHandle, token: &str) -> Result<(), String> {
        loop {
            let (client_id, tracker_chunk, pref_chunk) = {
                let store = lock(&self.store);
                if store.pending_tracker.is_empty() && store.pending_prefs.is_empty() {
                    return Ok(());
                }
                let mut tracker_all: Vec<TrackerSyncItem> =
                    store.pending_tracker.values().cloned().collect();
                tracker_all.sort_by(|a, b| a.date_iso.cmp(&b.date_iso));
                let chunk: Vec<TrackerSyncItem> =
                    tracker_all.into_iter().take(PUSH_BATCH_SIZE).collect();
                (store.client_id.clone(), chunk, store.pending_prefs.clone())
            };

            let url = format!("{}/sync/push", self.server_url);
            let res = self
                .http
                .post(url)
                .bearer_auth(token)
                .json(&serde_json::json!({
                    "clientId": client_id,
                    "tracker": tracker_chunk,
                    "prefs": pref_chunk,
                }))
                .send()
                .await
                .map_err(|_| "Offline. Changes will sync automatically when you reconnect.".to_string())?;
            if !res.status().is_success() {
                return Err(read_error_message(res, "Could not push changes").await);
            }
            let pushed = res
                .json::<PushResponse>()
                .await
                .map_err(|e| format!("Invalid push response: {e}"))?;

            self.clear_acknowledged_pending(&tracker_chunk, &pref_chunk);
            if !pushed.conflicts.tracker.is_empty() || !pushed.conflicts.prefs.is_empty() {
                let _ = self.apply_remote_changes(
                    app,
                    pushed.conflicts.tracker,
                    pushed.conflicts.prefs,
                    None,
                    false,
                );
            }
            self.emit_state(app);
        }
    }

    fn clear_acknowledged_pending(
        &self,
        sent_tracker: &[TrackerSyncItem],
        sent_prefs: &HashMap<String, PrefSyncItem>,
    ) {
        let mut store = lock(&self.store);
        for item in sent_tracker {
            let key = tracker_sync_key(&item.date_iso, item.prayer_id);
            if store
                .pending_tracker
                .get(&key)
                .is_some_and(|pending| pending.updated_at_ms <= item.updated_at_ms)
            {
                store.pending_tracker.remove(&key);
            }
        }
        for (section, item) in sent_prefs {
            if store
                .pending_prefs
                .get(section)
                .is_some_and(|pending| pending.updated_at_ms <= item.updated_at_ms)
            {
                store.pending_prefs.remove(section);
            }
        }
        store.last_synced_at_ms = Some(now_ms());
        let _ = save_store_to(&self.store_path, &store);
    }

    fn apply_remote_changes(
        &self,
        app: &AppHandle,
        incoming_tracker: Vec<TrackerSyncItem>,
        incoming_prefs: HashMap<String, PrefSyncItem>,
        incoming_rev: Option<i64>,
        prefer_cloud_prefs: bool,
    ) -> Result<(), String> {
        let mut accepted_tracker = Vec::new();
        let mut accepted_prefs = Vec::new();

        {
            let store = lock(&self.store);
            for item in incoming_tracker {
                if item.prayer_id == PrayerId::Sunrise {
                    continue;
                }
                let key = tracker_sync_key(&item.date_iso, item.prayer_id);
                let local_ts = store.tracker_timestamps.get(&key).copied().unwrap_or(0);
                if item.updated_at_ms >= local_ts {
                    accepted_tracker.push(item);
                }
            }
            for (section, item) in incoming_prefs {
                if !PREF_SECTIONS.contains(&section.as_str()) {
                    continue;
                }
                let local_ts = store.pref_timestamps.get(&section).copied().unwrap_or(0);
                if prefer_cloud_prefs || item.updated_at_ms >= local_ts {
                    accepted_prefs.push((section, item));
                }
            }
        }

        if !accepted_tracker.is_empty() {
            let bulk: Vec<(String, PrayerId, Option<PrayerMark>)> = accepted_tracker
                .iter()
                .map(|i| (i.date_iso.clone(), i.prayer_id, i.status))
                .collect();
            tracker::set_marks_bulk(&bulk)?;
            for item in &accepted_tracker {
                let _ = app.emit(
                    TRACKER_EVENT,
                    serde_json::json!({
                        "dateIso": item.date_iso,
                        "prayerId": item.prayer_id,
                        "status": item.status,
                    }),
                );
            }
        }

        if !accepted_prefs.is_empty() {
            let state = app.state::<AppState>();
            let updated_settings = {
                let _writer = lock(&state.settings_write);
                let mut draft = lock(&state.settings).clone();
                let mut changed = false;
                for (section, item) in &accepted_prefs {
                    if apply_section_to_settings(&mut draft, section, &item.value) {
                        changed = true;
                    }
                }
                if prefer_cloud_prefs && !draft.onboarded {
                    draft.onboarded = true;
                    changed = true;
                }
                if changed {
                    settings::save(&draft)?;
                    *lock(&state.settings) = draft.clone();
                    Some(draft)
                } else {
                    None
                }
            };
            if let Some(saved) = updated_settings {
                let _ = app.emit(scheduler::SETTINGS_EVENT, &saved);
                scheduler::mark_changed(app);
            }
        }

        {
            let mut store = lock(&self.store);
            for item in accepted_tracker {
                let key = tracker_sync_key(&item.date_iso, item.prayer_id);
                store.tracker_timestamps.insert(key.clone(), item.updated_at_ms);
                if store
                    .pending_tracker
                    .get(&key)
                    .is_some_and(|p| p.updated_at_ms <= item.updated_at_ms)
                {
                    store.pending_tracker.remove(&key);
                }
            }
            for (section, item) in accepted_prefs {
                store.pref_timestamps.insert(section.clone(), item.updated_at_ms);
                if store
                    .pending_prefs
                    .get(&section)
                    .is_some_and(|p| p.updated_at_ms <= item.updated_at_ms)
                {
                    store.pending_prefs.remove(&section);
                }
            }
            if let Some(rev) = incoming_rev {
                if rev > store.last_rev {
                    store.last_rev = rev;
                }
            }
            store.last_synced_at_ms = Some(now_ms());
            let _ = save_store_to(&self.store_path, &store);
        }

        self.emit_state(app);
        Ok(())
    }

    async fn run_loop(self: Arc<Self>, app: AppHandle) {
        let mut backoff_secs = 2u64;
        loop {
            if lock(&self.store).session.is_none() {
                self.wake.notified().await;
                backoff_secs = 2;
                continue;
            }

            if !lock(&self.store).initial_merge_done {
                if let Err(err) = self.pull_and_push_http(&app, true).await {
                    if lock(&self.store).session.is_some() {
                        self.set_runtime(&app, SyncConnectionStatus::Offline, Some(err));
                        tokio::select! {
                            _ = tokio::time::sleep(Duration::from_secs(backoff_secs)) => {}
                            _ = self.wake.notified() => {}
                        }
                        backoff_secs = (backoff_secs * 2).min(30);
                    }
                    continue;
                }
            }

            let generation = lock(&self.runtime).generation;
            self.set_runtime(&app, SyncConnectionStatus::Connecting, None);

            let token = match self.ensure_valid_access_token(&app).await {
                Ok(t) => t,
                Err(err) => {
                    if lock(&self.store).session.is_some() {
                        self.set_runtime(&app, SyncConnectionStatus::Offline, Some(err));
                        tokio::select! {
                            _ = tokio::time::sleep(Duration::from_secs(backoff_secs)) => {}
                            _ = self.wake.notified() => {}
                        }
                        backoff_secs = (backoff_secs * 2).min(30);
                    }
                    continue;
                }
            };

            let (client_id, since_rev) = {
                let store = lock(&self.store);
                (store.client_id.clone(), store.last_rev)
            };

            let ws_base = if let Some(rest) = self.server_url.strip_prefix("https://") {
                format!("wss://{rest}")
            } else if let Some(rest) = self.server_url.strip_prefix("http://") {
                format!("ws://{rest}")
            } else {
                format!("wss://{}", self.server_url)
            };
            let ws_url = format!("{ws_base}/sync/ws?clientId={}", url_encode(&client_id));
            let mut ws_req = match ws_url.into_client_request() {
                Ok(req) => req,
                Err(_) => break,
            };
            if let Ok(header_val) = HeaderValue::from_str(&format!("Bearer {token}")) {
                ws_req.headers_mut().insert("Authorization", header_val);
            }

            match tokio_tungstenite::connect_async(ws_req).await {
                Ok((ws_stream, _)) => {
                    backoff_secs = 2;
                    let (mut write, mut read) = ws_stream.split();
                    let hello = serde_json::json!({ "type": "hello", "sinceRev": since_rev });
                    if write.send(Message::Text(hello.to_string().into())).await.is_err() {
                        continue;
                    }
                    self.set_runtime(&app, SyncConnectionStatus::Live, None);

                    let mut in_flight: HashMap<String, InFlightBatch> = HashMap::new();
                    let _ = self.send_next_pending_over_ws(&mut write, &mut in_flight).await;

                    let mut ping_interval =
                        tokio::time::interval(Duration::from_secs(WS_PING_INTERVAL_SECS));
                    ping_interval.tick().await;
                    let mut last_activity = Instant::now();

                    loop {
                        if lock(&self.runtime).generation != generation
                            || lock(&self.store).session.is_none()
                        {
                            let _ = write.close().await;
                            break;
                        }

                        tokio::select! {
                            _ = self.wake.notified() => {
                                if lock(&self.runtime).generation != generation || lock(&self.store).session.is_none() {
                                    let _ = write.close().await;
                                    break;
                                }
                                if in_flight.is_empty() && self.send_next_pending_over_ws(&mut write, &mut in_flight).await.is_err() {
                                    break;
                                }
                            }
                            _ = ping_interval.tick() => {
                                if last_activity.elapsed() > Duration::from_secs(WS_PONG_TIMEOUT_SECS) {
                                    let _ = write.close().await;
                                    break;
                                }
                                if write.send(Message::Ping(Vec::new().into())).await.is_err() {
                                    break;
                                }
                            }
                            incoming = read.next() => {
                                match incoming {
                                    Some(Ok(Message::Pong(_))) => {
                                        last_activity = Instant::now();
                                    }
                                    Some(Ok(Message::Ping(payload))) => {
                                        last_activity = Instant::now();
                                        if write.send(Message::Pong(payload)).await.is_err() {
                                            break;
                                        }
                                    }
                                    Some(Ok(Message::Text(text))) => {
                                        last_activity = Instant::now();
                                        let text_str: &str = text.as_ref();
                                        if text_str == "pong" {
                                            continue;
                                        }
                                        if let Ok(frame) = serde_json::from_str::<WsServerFrame>(text_str) {
                                            match frame.kind.as_str() {
                                                "snapshot" | "delta" => {
                                                    if frame.origin_client_id.as_deref() != Some(client_id.as_str()) {
                                                        let _ = self.apply_remote_changes(
                                                            &app,
                                                            frame.tracker,
                                                            frame.prefs,
                                                            frame.rev,
                                                            false,
                                                        );
                                                    }
                                                }
                                                "ack" => {
                                                    if let Some(req_id) = frame.request_id.as_deref() {
                                                        if let Some(batch) = in_flight.remove(req_id) {
                                                            self.clear_acknowledged_pending(&batch.tracker, &batch.prefs);
                                                        }
                                                    }
                                                    if let Some(conflicts) = frame.conflicts {
                                                        if !conflicts.tracker.is_empty() || !conflicts.prefs.is_empty() {
                                                            let _ = self.apply_remote_changes(
                                                                &app,
                                                                conflicts.tracker,
                                                                conflicts.prefs,
                                                                None,
                                                                false,
                                                            );
                                                        }
                                                    }
                                                    self.emit_state(&app);
                                                    if in_flight.is_empty() {
                                                        let _ = self.send_next_pending_over_ws(&mut write, &mut in_flight).await;
                                                    }
                                                }
                                                "session_revoked" | "account_deleted" => {
                                                    let is_deleted = frame.kind == "account_deleted";
                                                    {
                                                        let mut store = lock(&self.store);
                                                        store.session = None;
                                                        store.account_user_id = None;
                                                        store.initial_merge_done = false;
                                                        if is_deleted {
                                                            store.remembered_account = None;
                                                        }
                                                        store.pending_tracker.clear();
                                                        store.pending_prefs.clear();
                                                        store.last_rev = 0;
                                                        let _ = save_store_to(&self.store_path, &store);
                                                    }
                                                    self.set_runtime(
                                                        &app,
                                                        SyncConnectionStatus::SignedOut,
                                                        if is_deleted { None } else { Some("Signed out on this device.".to_string()) },
                                                    );
                                                    break;
                                                }
                                                _ => {}
                                            }
                                        }
                                    }
                                    Some(Ok(Message::Close(_))) | Some(Err(_)) | None => {
                                        break;
                                    }
                                    _ => {}
                                }
                            }
                        }
                    }
                }
                Err(_) => {
                    if lock(&self.store).session.is_some() {
                        self.set_runtime(&app, SyncConnectionStatus::Offline, None);
                    }
                }
            }

            if lock(&self.store).session.is_some() {
                tokio::select! {
                    _ = tokio::time::sleep(Duration::from_secs(backoff_secs)) => {}
                    _ = self.wake.notified() => {}
                }
                backoff_secs = (backoff_secs * 2).min(30);
            }
        }
    }

    async fn send_next_pending_over_ws<S>(
        &self,
        write: &mut S,
        in_flight: &mut HashMap<String, InFlightBatch>,
    ) -> Result<(), ()>
    where
        S: SinkExt<Message> + Unpin,
    {
        let (tracker_chunk, pref_chunk) = {
            let store = lock(&self.store);
            if store.pending_tracker.is_empty() && store.pending_prefs.is_empty() {
                return Ok(());
            }
            let mut tracker_all: Vec<TrackerSyncItem> =
                store.pending_tracker.values().cloned().collect();
            tracker_all.sort_by(|a, b| a.date_iso.cmp(&b.date_iso));
            let chunk: Vec<TrackerSyncItem> =
                tracker_all.into_iter().take(PUSH_BATCH_SIZE).collect();
            (chunk, store.pending_prefs.clone())
        };

        let request_id = random_urlsafe(12);
        let frame = serde_json::json!({
            "type": "push",
            "requestId": request_id,
            "tracker": tracker_chunk,
            "prefs": pref_chunk,
        });
        write
            .send(Message::Text(frame.to_string().into()))
            .await
            .map_err(|_| ())?;
        in_flight.insert(
            request_id,
            InFlightBatch {
                tracker: tracker_chunk,
                prefs: pref_chunk,
            },
        );
        Ok(())
    }
}

fn oauth_result_html(ok: bool, message: &str) -> String {
    let heading = if ok { "Signed in to Nida" } else { "Sign-in could not finish" };
    let color = if ok { "#6ca982" } else { "#e58a72" };
    format!(
        r#"<!doctype html><html lang="en"><head><meta charset="utf-8"/><title>{heading}</title><style>body{{margin:0;min-height:100vh;display:grid;place-items:center;background:#111110;color:#f3f0e8;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;padding:24px}}.card{{max-width:400px;width:100%;background:#181715;border:1px solid #2a2724;border-radius:10px;padding:28px;text-align:center}}.brand{{color:#de9f48;font-weight:600;margin:0 0 8px;font-size:14px}}h1{{margin:0 0 10px;font-size:20px;color:{color}}}p{{margin:0;color:#b3ada1;font-size:14px;line-height:1.5}}</style></head><body><div class="card"><p class="brand">Nida · نداء</p><h1>{heading}</h1><p>{message}</p></div></body></html>"#
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::{CustomVoice, MadhabId, TimeFormat, TrackerEntry};

    #[test]
    fn pkce_challenge_matches_rfc7636_test_vector() {
        let verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
        let expected = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";
        assert_eq!(pkce_s256(verifier), expected);
    }

    #[test]
    fn shared_section_diff_ignores_device_local_settings() {
        let base = AppSettings::default();
        let mut device_only = base.clone();
        device_only.volume = 25;
        device_only.fade_in_seconds = 10;
        device_only.launch_at_login = false;
        device_only.start_minimized = false;
        device_only.quiet_during_fullscreen = false;
        device_only.notifications_only = true;
        device_only.auto_check_updates = false;
        assert!(diff_shared_sections(&base, &device_only).is_empty());

        let mut shared = base.clone();
        shared.madhab = MadhabId::Hanafi;
        shared.time_format = TimeFormat::H24;
        let diff = diff_shared_sections(&base, &shared);
        let sections: Vec<&str> = diff.iter().map(|(s, _)| s.as_str()).collect();
        assert_eq!(sections, vec!["calculation", "display"]);
    }

    #[test]
    fn applying_remote_sections_preserves_device_local_and_custom_voices() {
        let mut local = AppSettings::default();
        local.volume = 33;
        local.notifications_only = true;
        local.custom_voices.push(CustomVoice {
            id: "custom_1".to_string(),
            name: "Local file".to_string(),
            kind: "regular".to_string(),
            file_path: "C:/local.mp3".to_string(),
        });

        let applied = apply_section_to_settings(
            &mut local,
            "display",
            &serde_json::json!({ "theme": "light", "timeFormat": "24h", "showArabicNames": false }),
        );
        assert!(applied);
        assert_eq!(local.theme, ThemeMode::Light);
        assert_eq!(local.time_format, TimeFormat::H24);
        assert!(!local.show_arabic_names);
        assert_eq!(local.volume, 33);
        assert!(local.notifications_only);
        assert_eq!(local.custom_voices.len(), 1);

        let prev_voice = local.regular_voice_id.clone();
        apply_section_to_settings(
            &mut local,
            "voices",
            &serde_json::json!({
                "regularVoiceId": "custom_999",
                "fajrVoiceId": "makkah_fajr",
                "duaVoiceId": "dua_after_adhan",
                "playDuaAfterDefault": false
            }),
        );
        assert_eq!(local.regular_voice_id, prev_voice);
        assert_eq!(local.fajr_voice_id, "makkah_fajr");
        assert!(!local.play_dua_after_default);
    }

    #[test]
    fn query_parser_extracts_path_and_decodes_params() {
        let (path, params) = parse_request_path_and_query("GET /callback?code=abc%2B123&state=xyz_99 HTTP/1.1");
        assert_eq!(path, "/callback");
        assert_eq!(params.get("code").map(String::as_str), Some("abc+123"));
        assert_eq!(params.get("state").map(String::as_str), Some("xyz_99"));

        let (fav_path, _) = parse_request_path_and_query("GET /favicon.ico HTTP/1.1");
        assert_eq!(fav_path, "/favicon.ico");
    }

    #[test]
    fn initial_upload_uploads_signed_out_marks_and_missing_pref_sections() {
        let local_entries = vec![
            TrackerEntry {
                date_iso: "2026-12-06".to_string(),
                prayer_id: PrayerId::Fajr,
                status: PrayerMark::OnTime,
            },
            TrackerEntry {
                date_iso: "2026-12-07".to_string(),
                prayer_id: PrayerId::Dhuhr,
                status: PrayerMark::Late,
            },
        ];
        let mut cloud_tracker = HashSet::new();
        cloud_tracker.insert("2026-12-06|fajr".to_string());
        let mut cloud_prefs = HashSet::new();
        cloud_prefs.insert("display".to_string());

        let (tracker_up, prefs_up) = collect_initial_upload_items(
            &local_entries,
            &AppSettings::default(),
            &cloud_tracker,
            &cloud_prefs,
            1_700_000_000_000,
        );
        assert_eq!(tracker_up.len(), 1);
        assert_eq!(tracker_up[0].date_iso, "2026-12-07");
        assert_eq!(tracker_up[0].prayer_id, PrayerId::Dhuhr);
        assert!(!prefs_up.contains_key("display"));
        assert_eq!(prefs_up.len(), 4);
    }

    #[test]
    fn account_switch_resets_outbox_and_cursor() {
        let mut store = SyncStoreFile::default();
        store.account_user_id = Some("user-a".to_string());
        store.initial_merge_done = true;
        store.last_rev = 42;
        store.pending_tracker.insert(
            "2026-12-07|fajr".to_string(),
            TrackerSyncItem {
                date_iso: "2026-12-07".to_string(),
                prayer_id: PrayerId::Fajr,
                status: Some(PrayerMark::OnTime),
                updated_at_ms: 100,
            },
        );

        reset_account_state_for_user(&mut store, "user-b");
        assert_eq!(store.account_user_id.as_deref(), Some("user-b"));
        assert!(!store.initial_merge_done);
        assert_eq!(store.last_rev, 0);
        assert!(store.pending_tracker.is_empty());
    }

    #[cfg(target_os = "windows")]
    #[test]
    fn dpapi_encrypts_sync_store_and_migrates_legacy_plaintext() {
        let dir = std::env::temp_dir().join(format!("nida-sync-dpapi-{}", settings::unique_tag()));
        let path = dir.join("sync.json");

        let sample_session = StoredSession {
            user: SyncAccount {
                id: "usr_dpapi_test".to_string(),
                email: "user@example.com".to_string(),
                name: Some("Test User".to_string()),
                provider: "email".to_string(),
            },
            access_token: "secret-access-token-12345".to_string(),
            access_token_expires_at_ms: 1_900_000_000_000,
            refresh_token: "secret-refresh-token-67890".to_string(),
            session_id: "sess_test_1".to_string(),
            session_expires_at_ms: 1_950_000_000_000,
        };

        let mut store = SyncStoreFile::default();
        store.client_id = "client-dpapi-roundtrip".to_string();
        store.session = Some(sample_session.clone());
        store.last_rev = 7;

        save_store_to(&path, &store).unwrap();
        let on_disk = fs::read_to_string(&path).unwrap();
        assert!(!on_disk.contains("secret-access-token-12345"));
        assert!(!on_disk.contains("secret-refresh-token-67890"));
        let envelope: EncryptedStoreEnvelope = serde_json::from_str(&on_disk).unwrap();
        assert_eq!(envelope.v, 1);
        assert_eq!(envelope.enc, "dpapi");
        assert!(!envelope.data.is_empty());

        let restored = load_store_from(&path);
        assert_eq!(restored.client_id, "client-dpapi-roundtrip");
        assert_eq!(restored.last_rev, 7);
        let restored_session = restored.session.unwrap();
        assert_eq!(restored_session.access_token, "secret-access-token-12345");
        assert_eq!(restored_session.refresh_token, "secret-refresh-token-67890");
        assert_eq!(restored_session.user.email, "user@example.com");

        let legacy_path = dir.join("sync_legacy.json");
        let legacy_json = serde_json::to_vec_pretty(&store).unwrap();
        settings::write_atomic(&legacy_path, &legacy_json).unwrap();
        assert!(
            fs::read_to_string(&legacy_path)
                .unwrap()
                .contains("secret-access-token-12345")
        );

        let migrated = load_store_from(&legacy_path);
        let migrated_session = migrated.session.unwrap();
        assert_eq!(migrated_session.access_token, "secret-access-token-12345");
        assert_eq!(migrated_session.refresh_token, "secret-refresh-token-67890");

        let migrated_on_disk = fs::read_to_string(&legacy_path).unwrap();
        assert!(!migrated_on_disk.contains("secret-access-token-12345"));
        let migrated_envelope: EncryptedStoreEnvelope =
            serde_json::from_str(&migrated_on_disk).unwrap();
        assert_eq!(migrated_envelope.v, 1);
        assert_eq!(migrated_envelope.enc, "dpapi");

        let reloaded = load_store_from(&legacy_path);
        assert_eq!(
            reloaded.session.unwrap().refresh_token,
            "secret-refresh-token-67890"
        );

        let _ = fs::remove_dir_all(&dir);
    }
}

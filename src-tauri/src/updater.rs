use crate::AppState;
use crate::models::{InstallOutcome, UpdateProgress, UpdateStatus};
use serde::Deserialize;
use std::path::PathBuf;
use std::time::{Duration, Instant};
use tauri::{AppHandle, Emitter, Manager};
use tauri_plugin_updater::UpdaterExt;
use tokio::io::AsyncWriteExt;

pub const UPDATE_PROGRESS_EVENT: &str = "nida://update-progress";

const GITHUB_RELEASE_API: &str = "https://api.github.com/repos/Ahmadelmacho/nida/releases/latest";
const GITHUB_RELEASE_PAGE: &str = "https://github.com/Ahmadelmacho/nida/releases/latest";
const GITHUB_DOWNLOAD_PREFIX: &str = "https://github.com/Ahmadelmacho/nida/releases/download/";
const MAX_INSTALLER_BYTES: u64 = 150 * 1024 * 1024;
const PROGRESS_THROTTLE_MS: u64 = 90;

#[derive(Debug, Deserialize)]
struct GithubRelease {
    tag_name: String,
    body: Option<String>,
    html_url: Option<String>,
    published_at: Option<String>,
    #[serde(default)]
    assets: Vec<GithubAsset>,
}

#[derive(Debug, Deserialize)]
struct GithubAsset {
    name: String,
    browser_download_url: String,
    size: Option<u64>,
}

pub fn updater_is_signed(app: &AppHandle) -> bool {
    app.config()
        .plugins
        .0
        .get("updater")
        .and_then(|updater| updater.get("pubkey"))
        .and_then(|pubkey| pubkey.as_str())
        .is_some_and(|pubkey| !pubkey.trim().is_empty())
}

pub fn parse_semver(raw: &str) -> Option<(u64, u64, u64, bool)> {
    let trimmed = raw.trim().trim_start_matches(['v', 'V']);
    let (core, is_prerelease) = match trimmed.split_once('-') {
        Some((c, _)) => (c, true),
        None => (trimmed, false),
    };
    let core = core.split_once('+').map_or(core, |(c, _)| c);
    let mut parts = core.split('.');
    let major = parts.next()?.parse::<u64>().ok()?;
    let minor = parts.next().unwrap_or("0").parse::<u64>().ok()?;
    let patch = parts.next().unwrap_or("0").parse::<u64>().ok()?;
    if parts.next().is_some() {
        return None;
    }
    Some((major, minor, patch, is_prerelease))
}

pub fn is_newer_version(current: &str, candidate: &str) -> bool {
    let (Some(cur), Some(cand)) = (parse_semver(current), parse_semver(candidate)) else {
        return false;
    };
    let cur_num = (cur.0, cur.1, cur.2);
    let cand_num = (cand.0, cand.1, cand.2);
    if cand_num != cur_num {
        return cand_num > cur_num;
    }
    cur.3 && !cand.3
}

pub fn normalize_version(raw: &str) -> String {
    raw.trim().trim_start_matches(['v', 'V']).to_string()
}

pub fn is_verified_download_url(url: &str) -> bool {
    url.starts_with(GITHUB_DOWNLOAD_PREFIX) && !url.contains("..") && !url.contains('\\')
}

fn pick_windows_asset(assets: &[GithubAsset]) -> Option<&GithubAsset> {
    let valid = |asset: &&GithubAsset| {
        let lower = asset.name.to_ascii_lowercase();
        is_verified_download_url(&asset.browser_download_url)
            && (lower.ends_with(".exe") || lower.ends_with(".msi"))
            && !asset.name.contains('/')
            && !asset.name.contains('\\')
    };
    assets
        .iter()
        .filter(valid)
        .find(|asset| {
            let lower = asset.name.to_ascii_lowercase();
            lower.contains("setup") && lower.ends_with(".exe")
        })
        .or_else(|| {
            assets
                .iter()
                .filter(valid)
                .find(|asset| asset.name.to_ascii_lowercase().ends_with(".exe"))
        })
        .or_else(|| assets.iter().find(valid))
}

fn build_http_client(current_version: &str, timeout: Duration) -> Result<reqwest::Client, String> {
    reqwest::Client::builder()
        .timeout(timeout)
        .user_agent(format!("Nida/{current_version}"))
        .build()
        .map_err(|e| format!("Could not prepare update request: {e}"))
}

fn emit_progress(app: &AppHandle, phase: &str, downloaded: u64, total: Option<u64>) {
    let percent = total.and_then(|t| {
        if t == 0 {
            None
        } else {
            Some(((downloaded.saturating_mul(100)) / t).min(100) as u8)
        }
    });
    let _ = app.emit(
        UPDATE_PROGRESS_EVENT,
        UpdateProgress {
            phase: phase.to_string(),
            downloaded_bytes: downloaded,
            total_bytes: total,
            percent,
        },
    );
}

fn clean_release_notes(raw: Option<String>) -> Option<String> {
    raw.map(|text| text.trim().to_string())
        .filter(|text| !text.is_empty())
}

async fn check_github_release(current_version: &str) -> Result<UpdateStatus, String> {
    let client = build_http_client(current_version, Duration::from_secs(12))?;
    let response = client
        .get(GITHUB_RELEASE_API)
        .header("Accept", "application/vnd.github+json")
        .send()
        .await
        .map_err(|_| "Could not reach GitHub to check for updates. Check your internet connection.".to_string())?;

    if response.status().as_u16() == 404 {
        return Ok(UpdateStatus {
            available: false,
            current_version: current_version.to_string(),
            latest_version: Some(current_version.to_string()),
            notes: None,
            release_url: Some(GITHUB_RELEASE_PAGE.to_string()),
            download_url: None,
            published_at: None,
            asset_size_bytes: None,
            can_auto_install: false,
        });
    }

    if !response.status().is_success() {
        return Err(format!(
            "Update check failed with status {}. Try again later.",
            response.status().as_u16()
        ));
    }

    let release: GithubRelease = response
        .json()
        .await
        .map_err(|_| "Could not read update details from GitHub.".to_string())?;

    let latest = normalize_version(&release.tag_name);
    let available = is_newer_version(current_version, &latest);
    let asset = if cfg!(target_os = "windows") {
        pick_windows_asset(&release.assets)
    } else {
        None
    };
    let download_url = asset.map(|item| item.browser_download_url.clone());
    let asset_size_bytes = asset.and_then(|item| item.size);

    Ok(UpdateStatus {
        available,
        current_version: current_version.to_string(),
        latest_version: Some(latest),
        notes: if available {
            clean_release_notes(release.body)
        } else {
            None
        },
        release_url: release
            .html_url
            .filter(|url| url.starts_with("https://github.com/Ahmadelmacho/nida"))
            .or_else(|| Some(GITHUB_RELEASE_PAGE.to_string())),
        download_url: if available { download_url.clone() } else { None },
        published_at: release.published_at,
        asset_size_bytes: if available { asset_size_bytes } else { None },
        can_auto_install: available && download_url.is_some(),
    })
}

pub async fn check(app: &AppHandle) -> Result<UpdateStatus, String> {
    let current_version = app.package_info().version.to_string();
    if !updater_is_signed(app) {
        return check_github_release(&current_version).await;
    }

    let update = app
        .updater()
        .map_err(|e| e.to_string())?
        .check()
        .await
        .map_err(|_| "Could not check for updates. Check your internet connection.".to_string())?;

    let available = update.is_some();
    let latest_version = update
        .as_ref()
        .map(|u| normalize_version(&u.version))
        .or_else(|| Some(current_version.clone()));
    let notes = update.and_then(|u| clean_release_notes(u.body));

    Ok(UpdateStatus {
        available,
        current_version,
        latest_version,
        notes,
        release_url: Some(GITHUB_RELEASE_PAGE.to_string()),
        download_url: None,
        published_at: None,
        asset_size_bytes: None,
        can_auto_install: available,
    })
}

fn sanitize_filename_version(version: &str) -> String {
    let clean: String = version
        .chars()
        .filter(|c| c.is_ascii_alphanumeric() || *c == '.' || *c == '-' || *c == '_')
        .take(32)
        .collect();
    if clean.is_empty() {
        "latest".to_string()
    } else {
        clean
    }
}

fn installer_target_path(version: &str, download_url: &str) -> PathBuf {
    let ext = if download_url.to_ascii_lowercase().ends_with(".msi") {
        "msi"
    } else {
        "exe"
    };
    std::env::temp_dir().join(format!(
        "Nida-update-{}-setup.{ext}",
        sanitize_filename_version(version)
    ))
}

#[cfg(target_os = "windows")]
fn launch_installer(path: &PathBuf) -> Result<(), String> {
    let is_msi = path
        .extension()
        .and_then(|e| e.to_str())
        .is_some_and(|e| e.eq_ignore_ascii_case("msi"));
    if is_msi {
        std::process::Command::new("msiexec")
            .arg("/i")
            .arg(path)
            .spawn()
            .map_err(|e| format!("Could not start the Windows installer: {e}"))?;
    } else {
        std::process::Command::new(path)
            .spawn()
            .map_err(|e| format!("Could not start the Nida installer: {e}"))?;
    }
    Ok(())
}

#[cfg(not(target_os = "windows"))]
fn launch_installer(_path: &PathBuf) -> Result<(), String> {
    Err("Direct installer launch is supported on Windows. Download the release from GitHub.".to_string())
}

async fn install_via_github(app: &AppHandle, current_version: &str) -> Result<InstallOutcome, String> {
    let status = check_github_release(current_version).await?;
    if !status.available {
        return Err("Nida is already up to date.".to_string());
    }
    let download_url = status
        .download_url
        .filter(|url| is_verified_download_url(url))
        .ok_or_else(|| "No compatible installer was found for this platform. Download it from GitHub.".to_string())?;
    let version = status
        .latest_version
        .unwrap_or_else(|| "latest".to_string());

    emit_progress(app, "downloading", 0, status.asset_size_bytes);

    let client = build_http_client(current_version, Duration::from_secs(300))?;
    let mut response = client
        .get(&download_url)
        .send()
        .await
        .map_err(|_| "Could not download the update. Check your connection and try again.".to_string())?;

    if !response.status().is_success() {
        return Err(format!(
            "Update download failed with status {}.",
            response.status().as_u16()
        ));
    }

    let total_bytes = response.content_length().or(status.asset_size_bytes);
    if let Some(total) = total_bytes
        && total > MAX_INSTALLER_BYTES
    {
        return Err("The update file is larger than expected.".to_string());
    }

    let target_path = installer_target_path(&version, &download_url);
    let part_path = target_path.with_extension("part");
    let mut file = tokio::fs::File::create(&part_path)
        .await
        .map_err(|e| format!("Could not prepare temporary update file: {e}"))?;

    let mut downloaded: u64 = 0;
    let mut last_emit = Instant::now();
    while let Some(chunk) = response
        .chunk()
        .await
        .map_err(|_| "The update download was interrupted. Try again.".to_string())?
    {
        downloaded = downloaded.saturating_add(chunk.len() as u64);
        if downloaded > MAX_INSTALLER_BYTES {
            drop(file);
            let _ = tokio::fs::remove_file(&part_path).await;
            return Err("The update file exceeded the size limit.".to_string());
        }
        if let Err(err) = file.write_all(&chunk).await {
            drop(file);
            let _ = tokio::fs::remove_file(&part_path).await;
            return Err(format!("Could not write update file: {err}"));
        }
        if last_emit.elapsed() >= Duration::from_millis(PROGRESS_THROTTLE_MS) {
            emit_progress(app, "downloading", downloaded, total_bytes);
            last_emit = Instant::now();
        }
    }
    file.flush()
        .await
        .map_err(|e| format!("Could not finish writing update file: {e}"))?;
    drop(file);

    let _ = tokio::fs::remove_file(&target_path).await;
    tokio::fs::rename(&part_path, &target_path)
        .await
        .map_err(|e| format!("Could not finalize installer file: {e}"))?;

    emit_progress(app, "installing", downloaded, Some(downloaded));
    launch_installer(&target_path)?;
    emit_progress(app, "launched", downloaded, Some(downloaded));

    let app_handle = app.clone();
    tauri::async_runtime::spawn(async move {
        tokio::time::sleep(Duration::from_millis(450)).await;
        app_handle.state::<AppState>().audio.stop();
        app_handle.exit(0);
    });

    Ok(InstallOutcome {
        mode: "installer_launched".to_string(),
    })
}

pub async fn install(app: &AppHandle) -> Result<InstallOutcome, String> {
    let current_version = app.package_info().version.to_string();
    if !updater_is_signed(app) {
        return install_via_github(app, &current_version).await;
    }

    let update = app
        .updater()
        .map_err(|e| e.to_string())?
        .check()
        .await
        .map_err(|_| "Could not verify the update. Check your internet connection.".to_string())?
        .ok_or_else(|| "Nida is already up to date.".to_string())?;

    emit_progress(app, "downloading", 0, None);
    let mut downloaded: u64 = 0;
    let mut last_emit = Instant::now();
    let app_progress = app.clone();
    let app_install = app.clone();

    update
        .download_and_install(
            move |chunk_len, total| {
                downloaded = downloaded.saturating_add(chunk_len as u64);
                if last_emit.elapsed() >= Duration::from_millis(PROGRESS_THROTTLE_MS) {
                    emit_progress(&app_progress, "downloading", downloaded, total);
                    last_emit = Instant::now();
                }
            },
            move || {
                emit_progress(&app_install, "installing", 100, Some(100));
            },
        )
        .await
        .map_err(|e| format!("The update could not be installed: {e}"))?;

    emit_progress(app, "ready", 100, Some(100));
    Ok(InstallOutcome {
        mode: "restart_required".to_string(),
    })
}

pub fn restart_app(app: &AppHandle) {
    app.state::<AppState>().audio.stop();
    app.restart();
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn semver_comparison_handles_v_prefix_and_prereleases() {
        assert!(is_newer_version("0.1.0", "0.2.0"));
        assert!(is_newer_version("0.1.0", "v0.1.1"));
        assert!(is_newer_version("0.1.0", "1.0.0"));
        assert!(is_newer_version("0.2.0-beta.1", "0.2.0"));
        assert!(!is_newer_version("0.2.0", "0.2.0"));
        assert!(!is_newer_version("0.2.0", "0.1.9"));
        assert!(!is_newer_version("0.2.0", "0.2.0-rc.1"));
        assert!(!is_newer_version("0.1.0", "invalid"));
    }

    #[test]
    fn windows_asset_picker_prefers_setup_exe_on_verified_github_url() {
        let assets = vec![
            GithubAsset {
                name: "Nida-Android.apk".to_string(),
                browser_download_url: "https://github.com/Ahmadelmacho/nida/releases/download/v0.2.0/Nida-Android.apk".to_string(),
                size: Some(10_000_000),
            },
            GithubAsset {
                name: "Nida_0.2.0_x64_en-US.msi".to_string(),
                browser_download_url: "https://github.com/Ahmadelmacho/nida/releases/download/v0.2.0/Nida_0.2.0_x64_en-US.msi".to_string(),
                size: Some(13_000_000),
            },
            GithubAsset {
                name: "Nida_0.2.0_x64-setup.exe".to_string(),
                browser_download_url: "https://github.com/Ahmadelmacho/nida/releases/download/v0.2.0/Nida_0.2.0_x64-setup.exe".to_string(),
                size: Some(11_200_000),
            },
            GithubAsset {
                name: "evil-setup.exe".to_string(),
                browser_download_url: "https://evil.example.com/setup.exe".to_string(),
                size: Some(1_000),
            },
        ];
        let picked = pick_windows_asset(&assets).unwrap();
        assert_eq!(picked.name, "Nida_0.2.0_x64-setup.exe");

        let only_untrusted = vec![GithubAsset {
            name: "Nida_0.2.0_x64-setup.exe".to_string(),
            browser_download_url: "https://evil.example.com/Nida_0.2.0_x64-setup.exe".to_string(),
            size: Some(1_000),
        }];
        assert!(pick_windows_asset(&only_untrusted).is_none());
    }
}

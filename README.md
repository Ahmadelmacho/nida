<p align="center">
  <img src="src/assets/nida-logo.png" alt="Nida prayer times app logo" width="84" />
</p>

<h1 align="center">Nida (نداء)</h1>

<p align="center">
  An open-source, offline-first Islamic prayer times, Adhan, Qibla compass, and prayer tracker app for Windows and Android.<br />
  Free, with no ads or analytics, plus optional real-time sync across devices. macOS and iOS support are in progress.
</p>

<p align="center">
  <a href="https://github.com/Ahmadelmacho/nida/releases/latest"><strong>Download for Windows (.exe / .msi)</strong></a>
  &nbsp;&middot;&nbsp;
  <a href="https://github.com/Ahmadelmacho/nida/releases/latest"><strong>Download for Android (.apk)</strong></a>
  &nbsp;&middot;&nbsp;
  <a href="https://nida-sync.buhmeed.com/"><strong>Web Overview</strong></a>
</p>

---

<p align="center">
  <img src="docs/screenshots/windows-today.png" alt="Nida Windows desktop prayer timetable, countdown, and solar arc" width="100%" />
</p>

<p align="center">
  <img src="docs/screenshots/android-today.png" alt="Nida Android daily prayer times and Qibla direction" width="31%" />
  &nbsp;
  <img src="docs/screenshots/android-lockscreen.png" alt="Nida Android lock screen next prayer countdown notification" width="31%" />
  &nbsp;
  <img src="docs/screenshots/android-widgets.png" alt="Nida Android home screen prayer times and prayer tracker widgets" width="31%" />
</p>

## Download and install

### Quick install on Windows (PowerShell)

Run this command in PowerShell on Windows 10 or 11 (64-bit) to download the latest Windows installer, verify its SHA-256 checksum, install Nida for your user, and launch it (see [install.ps1](install.ps1)):

```powershell
irm https://nida-sync.buhmeed.com/install.ps1 | iex
```

### Manual download

Download the latest release from [GitHub Releases](https://github.com/Ahmadelmacho/nida/releases/latest):

- Windows 10 and 11: run `Nida-Windows-x64-setup.exe` (or the `.msi` installer). Because the installer is unsigned, Windows SmartScreen may ask you to choose **More info** and then **Run anyway**.
- Android 10 and newer: download `Nida-Android.apk` and open it to install. Allow notifications and exact alarms during setup so Fajr and the other prayers ring on time.
- macOS and iOS: planned for a later release.

Both the Windows and Android apps can check GitHub Releases for new versions and download updates from inside Settings.

## What Nida does

Nida calculates prayer times, Qibla direction, and Hijri dates directly on your device, so it works without an internet connection.

| Area | Details |
| --- | --- |
| Offline prayer times and Qibla | Calculates Fajr, Sunrise, Dhuhr, Asr, Maghrib, and Isha locally using 12 methods, Shafi'i or Hanafi Asr, high-latitude rules, per-prayer minute offsets, and a live Qibla compass. |
| Adhan voices | Includes 25 muezzin recordings, with 9 bundled offline (starting with Sheikh Abdul Basit Abdus Samad for regular prayers and Kuwait Fajr Adhan for Fajr). Download the other 16 inside the app or import your own MP3, WAV, OGG, or FLAC files. |
| Prayer tracker and Islamic calendar | Mark Fajr through Isha as On time, Late, or Missed by week, export monthly prayer schedules to CSV, and view upcoming dates for Ramadan, Laylat al-Qadr, Eid al-Fitr, Arafah, Eid al-Adha, and Ashura with Umm al-Qura Hijri dates. |
| Windows desktop app | Runs in the system tray (~35 MB RAM), restores the tray icon if Windows Explorer restarts, stays quiet during fullscreen games or videos, and lets you switch to Windows system notifications instead of Adhan audio. |
| Android app | Uses Doze-safe exact alarms that survive reboots and app updates, offers a lock screen countdown notification, includes three home screen widgets (Next Prayer, Daily Timetable, and an interactive 4x1 Prayer Tracker), and silences the Adhan with Volume Up, Volume Down, or the Power button. |
| Optional Nida Sync | Sign in with Google or a 6-digit email code to keep your prayer tracker and shared preferences in sync between Windows and Android. Everything still works offline without an account. |

### Supported prayer calculation methods

Umm al-Qura (Makkah), Muslim World League (MWL), Islamic Society of North America (ISNA), Egyptian General Authority of Survey, University of Islamic Sciences (Karachi), Diyanet (Turkey), Dubai, Kuwait, Qatar, Singapore (MUIS), Institute of Geophysics (Tehran), and Moonsighting Committee, each with Shafi'i and Hanafi Asr options.

### Optional cross-device sync

Creating an account is optional. If you sign in with Google (`openid`, `email`, and `profile`) or a 6-digit email code, Nida syncs your prayer tracker marks and shared preferences (city, coordinates, timezone, calculation method, madhab, high-latitude rule, prayer alert rules, built-in voice choices, theme, time format, and Arabic names). Local audio volume, custom imported audio files, and Windows startup or tray settings stay on each device. You can delete your cloud account and synced data at any time from Settings. See [PRIVACY.md](PRIVACY.md) or [nida-sync.buhmeed.com/privacy](https://nida-sync.buhmeed.com/privacy).

## Build from source

### Desktop (Windows, Tauri v2, Rust, React)

```sh
pnpm install
pnpm tauri dev
```

Run desktop type checks and tests:

```sh
pnpm typecheck && pnpm test
cargo test --manifest-path src-tauri/Cargo.toml
```

Build Windows installers:

```powershell
.\build.ps1
```

### Android (Kotlin, Jetpack Compose, JDK 17, Android SDK 35)

```sh
cd android
./gradlew testDebugUnitTest assembleRelease
```

The release APK is written to `android/app/build/outputs/apk/release/app-release.apk`.

### Sync server (Cloudflare Workers, D1, Durable Objects)

See [sync-server/README.md](sync-server/README.md) for local development and deployment instructions.

## Privacy and license

- [Privacy policy](PRIVACY.md)
- MIT License

<p align="center">
  <img src="src/assets/nida-logo.png" alt="Nida prayer times app logo" width="88" />
</p>

<h1 align="center">Nida (نداء)</h1>

<p align="center">
  Offline-first Islamic prayer times, Adhan alerts, Qibla compass, and prayer tracker for Windows and Android.<br />
  Free and open source, with no ads, no analytics, and optional real-time sync across devices.
</p>

<p align="center">
  <a href="https://github.com/Ahmadelmacho/nida/releases/latest"><img src="https://img.shields.io/github/v/release/Ahmadelmacho/nida?style=flat-square&label=release&color=de9f48&labelColor=181715" alt="Latest release" /></a>
  <a href="#download-and-install"><img src="https://img.shields.io/badge/platforms-Windows%20%C2%B7%20Android-2a2724?style=flat-square&labelColor=181715" alt="Platforms Windows and Android" /></a>
  <a href="PRIVACY.md"><img src="https://img.shields.io/badge/mode-offline--first-2a2724?style=flat-square&labelColor=181715" alt="Offline-first" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-2a2724?style=flat-square&labelColor=181715" alt="MIT License" /></a>
</p>

<p align="center">
  <a href="https://github.com/Ahmadelmacho/nida/releases/latest"><strong>Download for Windows</strong></a>
  &nbsp;&middot;&nbsp;
  <a href="https://github.com/Ahmadelmacho/nida/releases/latest"><strong>Download for Android</strong></a>
  &nbsp;&middot;&nbsp;
  <a href="https://nida-sync.buhmeed.com/"><strong>Web overview</strong></a>
  &nbsp;&middot;&nbsp;
  <a href="PRIVACY.md"><strong>Privacy policy</strong></a>
</p>

---

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/windows-today.png" />
    <source media="(prefers-color-scheme: light)" srcset="docs/screenshots/windows-today-light.png" />
    <img src="docs/screenshots/windows-today.png" alt="Nida on Windows showing next prayer countdown, prayer window progress bar, daily timetable, and solar path" width="100%" />
  </picture>
</p>

<p align="center">
  <em>Windows desktop Today screen in dark and light themes with next prayer countdown, progress bar, daily timetable, and solar path.</em>
</p>

<p align="center">
  <img src="docs/screenshots/windows-tracker.png" alt="Nida Windows weekly prayer tracker showing on time, late, and missed prayer marks" width="48%" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/windows-calendar.png" alt="Nida Windows monthly prayer timetable with Umm al-Qura Hijri dates, upcoming Islamic occasions, and CSV export" width="48%" />
</p>

<p align="center">
  <em>Weekly prayer tracker on the left, monthly Umm al-Qura Hijri timetable with upcoming Islamic occasions and CSV export on the right.</em>
</p>

<p align="center">
  <img src="docs/screenshots/android-today.png" alt="Nida Android Today screen with next prayer countdown, Qibla bearing, and daily timetable" width="31%" />
  &nbsp;
  <img src="docs/screenshots/android-lockscreen.png" alt="Nida Android lock screen ongoing prayer countdown notification" width="31%" />
  &nbsp;
  <img src="docs/screenshots/android-widgets.png" alt="Nida Android home screen showing daily prayer times, next prayer countdown, and interactive prayer tracker widgets" width="31%" />
</p>

<p align="center">
  <em>Android app Today screen, persistent lock screen countdown notification, and all three home screen widgets.</em>
</p>

## Download and install

### Quick install on Windows

On 64-bit Windows 10 or 11, run this command in PowerShell. The script downloads the latest Windows installer from GitHub Releases, verifies its SHA-256 checksum against `SHA256SUMS.txt`, installs Nida for the current user, and launches the app (see [install.ps1](install.ps1)).

```powershell
irm https://nida-sync.buhmeed.com/install.ps1 | iex
```

### Manual download

Download the latest release files from [GitHub Releases](https://github.com/Ahmadelmacho/nida/releases/latest).

| Platform | Release file | Requirements and notes |
| --- | --- | --- |
| Windows (64-bit) | `Nida-Windows-x64-setup.exe` or `Nida-Windows-x64.msi` | Windows 10 or 11. Because the installer is unsigned, Windows SmartScreen may ask you to select **More info** and then **Run anyway**. |
| Android | `Nida-Android.apk` | Android 8.0 and newer. Allow notifications and exact alarms during setup so alerts ring on time. |
| macOS and iOS | Planned | Native macOS and iOS code lives in this repository and is planned for a later release. |

Both the Windows and Android apps check GitHub Releases for new versions and download updates inside **Settings**.

## What Nida does

Nida calculates prayer times, Qibla bearing, and Hijri dates on your device, so the app works without an internet connection.

| Area | Details |
| --- | --- |
| Offline prayer times and Qibla | Calculates Fajr, Sunrise, Dhuhr, Asr, Maghrib, and Isha on your device with 12 calculation methods, Shafi'i or Hanafi Asr, high-latitude rules, per-prayer minute offsets, and a Qibla compass. |
| Adhan voices | Includes 25 muezzin recordings, with 9 bundled offline (Sheikh Abdul Basit Abdus Samad for regular prayers and Kuwait Fajr Adhan for Fajr by default). Download the remaining 16 inside the app or import MP3, WAV, OGG, or FLAC audio files. |
| Prayer tracker and calendar | Mark Fajr, Dhuhr, Asr, Maghrib, and Isha as On time, Late, or Missed by day or week, export monthly prayer schedules to CSV, and track upcoming dates for Ramadan, Laylat al-Qadr, Eid al-Fitr, Arafah, Eid al-Adha, and Ashura with Umm al-Qura Hijri dates. |
| Windows desktop app | Built with Tauri v2 and Rust to stay in the system tray, restore the tray icon if Windows Explorer restarts, stay quiet during fullscreen apps, support dark and light themes, and optionally use Windows notifications instead of Adhan audio. |
| Android app | Uses Doze-safe exact alarms that survive reboots and app updates, displays a lock screen countdown notification, includes three home screen widgets (Daily Timetable, Next Prayer, and an interactive Prayer Tracker), and silences the Adhan with Volume Up, Volume Down, or the Power button. |
| Optional Nida Sync | Sign in with Google or a 6-digit email code to sync prayer tracker marks and shared preferences in real time across Windows and Android. Everything still works offline without an account. |

### Supported prayer calculation methods

Umm al-Qura (Makkah), Muslim World League (MWL), Islamic Society of North America (ISNA), Egyptian General Authority of Survey, University of Islamic Sciences (Karachi), Diyanet (Turkey), Dubai, Kuwait, Qatar, Singapore (MUIS), Institute of Geophysics (Tehran), and Moonsighting Committee, each with Shafi'i and Hanafi Asr options.

### Optional cross-device sync

Creating an account is optional. If you sign in with Google (`openid`, `email`, and `profile`) or a 6-digit email code, Nida syncs your prayer tracker marks and shared preferences (city, coordinates, timezone, calculation method, madhab, high-latitude rule, prayer alert rules, built-in voice choices, theme, time format, and Arabic names). Local audio volume, fade-in duration, custom imported audio files, and Windows startup or tray settings stay on each device. You can delete your cloud account and synced data at any time inside **Settings**. Read [PRIVACY.md](PRIVACY.md) or [nida-sync.buhmeed.com/privacy](https://nida-sync.buhmeed.com/privacy) for full details.

## Build from source

### Desktop (Windows, Tauri v2, Rust, React)

Install frontend dependencies and start the desktop app in development mode:

```sh
pnpm install
pnpm tauri dev
```

Run desktop type checks, frontend tests, and Rust tests:

```sh
pnpm typecheck && pnpm test
cargo test --manifest-path src-tauri/Cargo.toml
```

Build the Windows `.exe` and `.msi` installers:

```powershell
.\build.ps1
```

### Android (Kotlin, Jetpack Compose, JDK 17, Android SDK 35)

Run Android unit tests and build the release APK:

```sh
cd android
./gradlew testDebugUnitTest assembleRelease
```

Gradle writes the release APK to `android/app/build/outputs/apk/release/app-release.apk`.

### Sync server (Cloudflare Workers, D1, Durable Objects)

Read [sync-server/README.md](sync-server/README.md) for local development and Cloudflare deployment steps.

## Privacy and license

- [Privacy policy](PRIVACY.md)
- [MIT License](LICENSE)

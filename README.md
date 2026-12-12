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
  <a href="https://github.com/Ahmadelmacho/nida/releases/latest/download/Nida-Windows-x64-setup.exe"><strong>Download for Windows</strong></a>
  &nbsp;&middot;&nbsp;
  <a href="https://github.com/Ahmadelmacho/nida/releases/latest/download/Nida-Android.apk"><strong>Download for Android</strong></a>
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
  <em>See the next prayer, today's timetable, and the path of the sun in one view.</em>
</p>

## Download and install

### Quick install on Windows

On 64-bit Windows 10 or 11, run this command in PowerShell. The [install script](install.ps1) verifies the SHA-256 checksum, installs Nida for your Windows account, and opens the app.

```powershell
irm https://nida-sync.buhmeed.com/install.ps1 | iex
```

### Manual download

Choose an installer below or browse the [latest release](https://github.com/Ahmadelmacho/nida/releases/latest) for checksums and release notes.

| Platform | Release file | Requirements and notes |
| --- | --- | --- |
| Windows (64-bit) | [Setup EXE](https://github.com/Ahmadelmacho/nida/releases/latest/download/Nida-Windows-x64-setup.exe) or [MSI](https://github.com/Ahmadelmacho/nida/releases/latest/download/Nida-Windows-x64.msi) | Windows 10 or 11. Because the installer is unsigned, Windows SmartScreen may ask you to select **More info** and then **Run anyway**. |
| Android | [Download APK](https://github.com/Ahmadelmacho/nida/releases/latest/download/Nida-Android.apk) | Android 8.0 and newer. Allow notifications and exact alarms during setup so alerts ring on time. |
| macOS and iOS | Planned | Source code is available in this repository. |

Already using Nida? Open **Settings** to check for updates on either platform.

## What Nida does

Nida calculates prayer times, Qibla bearing, and Hijri dates on your device. You can use all three offline without an account.

| Feature | How it works |
| --- | --- |
| Prayer times | Choose from 12 calculation methods, Shafi'i or Hanafi Asr, high-latitude rules, and minute offsets for each prayer. |
| Adhan voices | Nine of the 25 recordings work offline from the first launch. Download the other 16 in the app or import MP3, WAV, OGG, or FLAC files. |
| Calendar | View the monthly timetable with Umm al-Qura Hijri dates, check upcoming Islamic occasions, and export prayer times to CSV. |
| Optional sync | Sign in with Google or a 6-digit email code to share prayer marks and preferences across Windows and Android. |

### Prayer tracker

When the next obligatory prayer begins, Nida marks the previous prayer **Missed** if you left it unchecked. Tap an empty or missed prayer once for **On time**. Tap again for **Late**.

Fajr stays open until Dhuhr, even after sunrise. Isha stays open until the next Fajr. Nida applies the same rule to earlier weeks, and your saved marks always take priority.

<p align="center">
  <img src="docs/screenshots/windows-tracker.png" alt="Nida Windows weekly prayer tracker showing on time, late, and missed prayer marks" width="48%" />
  &nbsp;&nbsp;
  <img src="docs/screenshots/windows-calendar.png" alt="Nida Windows monthly prayer timetable with Umm al-Qura Hijri dates, upcoming Islamic occasions, and CSV export" width="48%" />
</p>

### Windows tray and alerts

Click the tray icon to open a small panel where you can check off a prayer or mute the next Adhan. Double-click the icon to open the full app. Early reminders stay compact, and the prayer alert expands when you open the dua.

<p align="center">
  <img src="docs/screenshots/windows-tray-alerts.png" alt="Windows tray showing a missed Dhuhr and a Mute Maghrib button, alongside the early reminder and Adhan playback controls" width="681" />
</p>

You can also keep Nida quiet during full-screen apps or use Windows notifications in place of Adhan audio.

### Android notifications and widgets

When the Adhan starts, Nida clears the early reminder for that prayer. Other reminders stay in place. Press either volume button or the power button to silence playback.

Prayer alarms survive restarts and app updates. Keep the countdown on your lock screen, or add **Next Prayer**, **Daily Timetable**, and **Prayer Tracker** widgets to your home screen. Tap a prayer in the tracker widget to update it without opening the app.

<p align="center">
  <img src="docs/screenshots/android-today.png" alt="Nida Android Today screen with next prayer countdown, Qibla bearing, and daily timetable" width="31%" />
  &nbsp;
  <img src="docs/screenshots/android-lockscreen.png" alt="Nida Android lock screen ongoing prayer countdown notification" width="31%" />
  &nbsp;
  <img src="docs/screenshots/android-widgets.png" alt="Nida Android home screen showing daily prayer times, next prayer countdown, and interactive prayer tracker widgets" width="31%" />
</p>

### Supported prayer calculation methods

Umm al-Qura (Makkah), Muslim World League (MWL), Islamic Society of North America (ISNA), Egyptian General Authority of Survey, University of Islamic Sciences (Karachi), Diyanet (Turkey), Dubai, Kuwait, Qatar, Singapore (MUIS), Institute of Geophysics (Tehran), and Moonsighting Committee, each with Shafi'i and Hanafi Asr options.

### Optional cross-device sync

If you sign in, Nida syncs your saved prayer marks, location, calculation settings, alert rules, built-in voice choices, theme, time format, and Arabic name preferences.

Volume, fade-in duration, imported audio, and Windows startup and tray settings stay on each device. You can delete your account and synced data in **Settings**. See the [privacy policy](PRIVACY.md) for details.

## Build from source

### Desktop (Windows, Tauri v2, Rust, React)

Install the frontend dependencies and start the desktop app in development mode.

```sh
pnpm install
pnpm tauri dev
```

Run the type checks and the frontend and Rust tests.

```sh
pnpm typecheck && pnpm test
cargo test --manifest-path src-tauri/Cargo.toml
```

Build the Windows `.exe` and `.msi` installers.

```powershell
.\build.ps1
```

### Android (Kotlin, Jetpack Compose, JDK 17, Android SDK 35)

Run the Android unit tests and build the release APK.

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

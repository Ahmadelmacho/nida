<p align="center">
  <img src="src/assets/nida-logo.png" alt="Nida logo" width="84" />
</p>

<h1 align="center">Nida (نداء)</h1>

<p align="center">
  A fast, quiet, offline Adhan and Islamic prayer times app for <strong>Windows</strong> and <strong>Android</strong>.<br />
  No ads. No accounts. No tracking. macOS and iOS coming soon.
</p>

<p align="center">
  <a href="https://github.com/Ahmadelmacho/nida/releases/latest"><strong>Download for Windows (.exe)</strong></a>
  &nbsp;&middot;&nbsp;
  <a href="https://github.com/Ahmadelmacho/nida/releases/latest"><strong>Download for Android (.apk)</strong></a>
</p>

---

<p align="center">
  <img src="docs/screenshots/windows-today.png" alt="Nida Windows desktop prayer times and solar arc" width="100%" />
</p>

<p align="center">
  <img src="docs/screenshots/android-today.png" alt="Nida Android prayer times screen" width="31%" />
  &nbsp;
  <img src="docs/screenshots/android-lockscreen.png" alt="Nida Android persistent lock screen countdown widget" width="31%" />
  &nbsp;
  <img src="docs/screenshots/android-widgets.png" alt="Nida Android prayer tracker home screen widget" width="31%" />
</p>

## Install

Grab the latest build from [GitHub Releases](https://github.com/Ahmadelmacho/nida/releases/latest):

- **Windows 10 / 11:** Run `Nida-Windows-x64-setup.exe` (or the `.msi`). Since the installer is unsigned, Windows SmartScreen may ask you to click **More info** then **Run anyway**.
- **Android 10+:** Download `Nida-Android.apk` and open it to install. Allow notifications and exact alarms during setup so Fajr and other prayers fire on time.
- **macOS & iOS:** Coming soon.

## Why Nida

- **Works completely offline.** Prayer times and Qibla direction are calculated locally on your device across 12 calculation methods (Umm al-Qura, MWL, ISNA, Egyptian, Karachi, Diyanet, Kuwait, Qatar, Singapore, Tehran, and more) with Shafi'i and Hanafi Asr options.
- **25 Adhan voices, 9 bundled offline.** Starts with Sheikh Abdul Basit Abdus Samad for daily prayers and Kuwait Fajr Adhan for Fajr. Download 16 more voices in one click or import your own MP3, WAV, OGG, or FLAC audio.
- **Prayer Tracker & Islamic Occasions.** Tap to mark Fajr through Isha as On time, Late, or Missed, and see upcoming dates for Ramadan, Laylat al-Qadr, Eid al-Fitr, Arafah, Eid al-Adha, and Ashura synced with Umm al-Qura Hijri dates.
- **Built for daily use on Windows.** Lives quietly in the system tray (~35 MB RAM), recovers if Windows Explorer restarts, stays silent during fullscreen games or movies, and lets you switch to system notifications instead of Adhan audio anytime.
- **Built for daily use on Android.** Doze-safe exact prayer alarms that survive reboots and updates, optional persistent lock-screen countdown notification, three home screen widgets (Next Prayer, Daily Timetable, and interactive 4x1 Prayer Tracker), live true-north Qibla compass, and instant silence with Volume Up, Volume Down, or the Power button if you are already praying.

## Build from source

**Desktop (Windows / Tauri v2 + Rust + React):**

```sh
pnpm install
pnpm tauri dev
```

Run checks:

```sh
pnpm typecheck && pnpm test
cargo test --manifest-path src-tauri/Cargo.toml
```

**Android (Kotlin + Jetpack Compose, JDK 17, Android SDK 35):**

```sh
cd android
./gradlew testDebugUnitTest assembleRelease
```

The release APK is written to `android/app/build/outputs/apk/release/app-release.apk`.

## License

MIT

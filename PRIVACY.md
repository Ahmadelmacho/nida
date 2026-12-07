# Nida privacy policy

Last updated: December 7, 2026

Nida is a free, open-source Islamic prayer times and prayer tracker app. You can use Nida completely offline without an account.

## 1. Offline mode

When you do not sign in, Nida stores your location, prayer preferences, and prayer tracker history only on your device. Nothing is sent to Nida's sync servers.

## 2. Optional account and Nida Sync

If you sign in with your email address (using a 6-digit code) or with Google (`openid`, `email`, and `profile` scopes), Nida stores only what is needed to sign you in and sync your devices:

- Account identity: your email address, optional display name, and Google user ID (when you sign in with Google).
- Synced app data: your prayer tracker marks (date, prayer, status, and timestamp) and shared preferences (city, coordinates, timezone, calculation method, madhab, high-latitude rule, prayer alert rules and offsets, selected built-in voice IDs, theme, time format, and Arabic name preference).
- Active sessions: device name, platform (Windows or Android), last-seen time, and hashed session tokens so you stay signed in between app restarts.

Device-only settings stay on your device and are never uploaded. That includes local audio volume, fade-in duration, custom imported audio files, and Windows startup or tray options.

## 3. How Nida uses this data

Nida uses your account data only to sign you in, email 6-digit login codes when you ask for one, and sync your tracked prayers and shared preferences across devices where you are signed in.

Nida has no ads, no third-party analytics, and no data brokers. We never sell or rent your data, and we do not share Google user data with external AI models or advertisers. Google user data is used only to authenticate and sync your Nida account, in line with the Google API Services User Data Policy (including the Limited Use requirements).

## 4. Infrastructure providers

Nida Sync runs on Cloudflare (Workers, D1, and Durable Objects) over HTTPS and WSS connections. When you request an email login code, Nida sends that email through Brevo.

## 5. Data retention and deleting your account

Synced data stays on our servers while your account is active. Six-digit login codes expire after 10 minutes, and expired login records are cleared daily.

You can delete your cloud account and all synced data at any time inside Nida under Settings, Account & Sync, then Delete account and cloud data. Deletion removes your user record, active sessions, and all synced prayer tracker and preference data from our servers right away while keeping your local device files untouched. You can also ask for deletion by emailing `nida@buhmeed.com`.

## 6. Contact

If you have questions about this policy or your data, email `nida@buhmeed.com` or open an issue at [github.com/Ahmadelmacho/nida](https://github.com/Ahmadelmacho/nida).

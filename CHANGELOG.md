# Changelog

## 1.3.0

- Added silent notification recall support (`ulaq_action=cancel`, `UlaqNotifications.cancelNotification`, `UlaqClient.cancelNotification`) with automatic handling in `UlaqMessagingReceiver`.
- Added built-in foreground notification display (`UlaqNotifications`, `UlaqClient.showForegroundNotification`, `UlaqClient.setShowForegroundNotifications`) with granular `UlaqForegroundOptions` (`enabled`, `sound`, `channelId`, `channelName`, `smallIconResId`).
- Hardened notification image downloads (HTTPS-only, max 3 redirects, bounded memory downscaling) and filtered reserved intent extra namespaces (`ulaq.`, `android.`, `com.android.`, `google.`, `gcm.`).
- Aligned `nid` validation (`^[A-Za-z0-9._:-]{1,128}$`, rejecting `.` and `..`) across all SDKs and backend endpoints.

## 1.2.0

- Added zero-boilerplate automatic notification open tracking via `UlaqInitProvider` (`ContentProvider`) + `ActivityLifecycleCallbacks` (`UlaqClient.attachLifecycle`), non-destructively inspecting notification launch intents without mutating extras or consuming `getInitialMessage()`.
- Added `UlaqClient.handleNotificationIntent()` (strict notification marker guard for FCM, local notification `SELECT_NOTIFICATION`/`SELECT_FOREGROUND_NOTIFICATION`, and `ulaq.notification=true`) and `UlaqClient.handleIntent()` (explicit custom PendingIntent helper), including JSON `payload` `nid` extraction.
- Added 48-hour persistent client-side receipt deduplication (`ulaq.sent_receipts`) preventing duplicate `delivered`/`opened` sends across automatic lifecycle hooks, `UlaqMessagingReceiver`, and host callbacks.

## 1.1.1

- Accepted 11-character legacy Android Firebase Instance IDs (`IidStore` migrations) in `UlaqClient.isFid()` alongside 22-character FIDs so migrated installs emit `"fid"` cleanly on `/hi`.

## 1.1.0

- Enabled **Firebase Installation ID (FID)** mode by default via Android manifest merge (`firebase_messaging_installation_id_enabled = true`); host apps can opt out with `tools:replace="android:value"`.
- Added full **Firebase Installation ID (FID)** support alongside legacy FCM registration tokens during Google's migration period.
- Added `UlaqClient.syncFid()`, `UlaqClient.syncRegistration()`, `UlaqClient.isFid()`, `UlaqClient.isFidEnabled()`, and `fid` parameter on `UlaqClient.init()` / `UlaqClient.hello()`.
- Marked `UlaqClient.syncToken()` as `@Deprecated` while keeping full compatibility for both legacy FCM tokens and FIDs.
- `/hi` payload automatically emits `"fid"` for 22-character FIDs and `"token"` for legacy FCM registration tokens.

## 1.0.0

- Initial standalone release of `io.ulaq:ulaq-android`.
- Native device metadata collection (`brand`, `model`, `osVersion`, `appVersion`, `appVersionCode`, `isEmulator`, `debugMode`).
- HMAC-SHA256 signed `/hi` registration with 24-hour fingerprint deduplication.
- `identify()` / `logout()` multi-device `userId` binding.
- `isTestDevice` QA device targeting.
- Automatic background delivery receipts via `UlaqMessagingReceiver` and 48-hour disk retry queue.

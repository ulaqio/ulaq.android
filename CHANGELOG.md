# Changelog

## 1.0.0

- Initial standalone release of `io.ulaq:ulaq-android`.
- Native device metadata collection (`brand`, `model`, `osVersion`, `appVersion`, `appVersionCode`, `isEmulator`, `debugMode`).
- HMAC-SHA256 signed `/hi` registration with 24-hour fingerprint deduplication.
- `identify()` / `logout()` multi-device `userId` binding.
- `isTestDevice` QA device targeting.
- Automatic background delivery receipts via `UlaqMessagingReceiver` and 48-hour disk retry queue.

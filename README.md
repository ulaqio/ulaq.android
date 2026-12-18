# Ulaq Android SDK

[![CI](https://github.com/ulaqio/ulaq.android/actions/workflows/ci.yml/badge.svg)](https://github.com/ulaqio/ulaq.android/actions/workflows/ci.yml)
[![Version](https://img.shields.io/badge/version-1.3.0-0ea5e9)](https://github.com/ulaqio/ulaq.android/releases)
[![API](https://img.shields.io/badge/API-24%2B-22c55e)](https://developer.android.com/about/versions/nougat)
[![License: MIT](https://img.shields.io/badge/license-MIT-zinc)](LICENSE)

Official native Android (Kotlin) SDK for **[Ulaq](https://ulaq.io)** — a self-managed Firebase Cloud Messaging (FCM) push control plane with zero vendor lock-in.

[Website](https://ulaq.io) · [Documentation](https://docs.ulaq.io) · [Live API Playground](https://playground.ulaq.io) · [iOS SDK](https://github.com/ulaqio/ulaq.ios) · [Flutter SDK](https://github.com/ulaqio/ulaq.flutter) · [Web SDK](https://github.com/ulaqio/ulaq.web)

---

## Features

- **Zero Lock-in:** Runs directly on your own Firebase project — Ulaq never replaces FCM.
- **Automatic Background Delivery Receipts:** Bundled `UlaqMessagingReceiver` intercepts FCM C2DM broadcasts (protected by `com.google.android.c2dm.permission.SEND`) and reports delivered receipts even while the app is killed.
- **Multi-Device `userId` Fan-out:** Bind an authenticated user with `UlaqClient.identify()` and unlink cleanly on `UlaqClient.logout()`.
- **FCM FID + Legacy Token Migration Support:** First-class support for Firebase BoM 35+ **Firebase Installation IDs (FIDs)** via `UlaqClient.syncFid()` alongside legacy FCM registration tokens (`onNewToken` / `token`) during Google's migration window.
- **HMAC-SHA256 Signed Telemetry:** Requests to `stats.ulaq.io` are signed with your telemetry-only `statsKey` — never embed a send API key in client apps.
- **Native Metadata & Smart Deduplication:** Collects `brand`, `model`, `osVersion`, `appVersion`, `appVersionCode`, `isEmulator`, and `debugMode` natively, with 24-hour `/hi` fingerprint deduplication.
- **48-Hour Offline Retry Queue:** Network errors, `408`, `429`, and `5xx` responses are persisted to disk and retried with jittered backoff.
- **QA Test Devices:** Pass `isTestDevice = BuildConfig.DEBUG` to group developer phones under **Test Devices** in the Ulaq console.

---

## Requirements

- Android **minSdk 24** (Android 7.0+)
- **Java 17** / Kotlin
- Firebase Cloud Messaging (`google-services.json`) configured in your host app

---

## Installation

Add `io.ulaq:ulaq-android` alongside Firebase Messaging in your app module's `build.gradle.kts`:

```kotlin
dependencies {
  implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
  implementation("com.google.firebase:firebase-messaging")
  implementation("io.ulaq:ulaq-android:1.3.0")
}
```

Or in Groovy (`build.gradle`):

```groovy
dependencies {
  implementation platform('com.google.firebase:firebase-bom:35.2.0')
  implementation 'com.google.firebase:firebase-messaging'
  implementation 'io.ulaq:ulaq-android:1.3.0'
}
```

> **ProGuard / R8:** Consumer rules (`consumer-rules.pro`) are bundled in the AAR automatically — no manual keep rules required.

---

## Quickstart

### 1. Initialize in `Application.onCreate()`

Find your **Project ID (PID)** under *Settings* and your **Stats Key** under *Keys → Stats Keys* in [ulaq.io](https://ulaq.io).

```kotlin
package com.example.app

import android.app.Application
import com.google.firebase.messaging.FirebaseMessaging
import io.ulaq.sdk.UlaqClient

class MyApplication : Application() {
  override fun onCreate() {
    super.onCreate()

    // 1. Initialize Ulaq SDK (returns persistent lowercase clientId)
    UlaqClient.init(
      context = applicationContext,
      projectId = "YOUR_PROJECT_ID",
      statsKey = "YOUR_STATS_KEY",
      isTestDevice = BuildConfig.DEBUG,
      enableLogs = BuildConfig.DEBUG,
    )

    // 2. Register with FCM (FID mode if enabled in AndroidManifest.xml, else legacy token)
    if (UlaqClient.isFidEnabled(applicationContext)) {
      FirebaseMessaging.getInstance().register()
    } else {
      @Suppress("DEPRECATION")
      FirebaseMessaging.getInstance().token.addOnSuccessListener { fcmToken ->
        UlaqClient.syncRegistration(context = applicationContext, token = fcmToken)
      }
    }

    // 3. Subscribe to a topic via FCM
    FirebaseMessaging.getInstance().subscribeToTopic("news")
  }
}
```

### 2. Keep FID / FCM Token Synced in `FirebaseMessagingService`

`io.ulaq:ulaq-android` enables **FID mode by default** via Android manifest merge (`firebase_messaging_installation_id_enabled = true`) — no manual `AndroidManifest.xml` edit is required.

> **Opting out during migration:** If your app needs to stay on legacy FCM tokens temporarily, add `tools:replace="android:value"` with `android:value="false"` for `firebase_messaging_installation_id_enabled` in your app's `AndroidManifest.xml`.

```kotlin
package com.example.app

import com.google.firebase.messaging.FirebaseMessagingService
import io.ulaq.sdk.UlaqClient

class MyFirebaseMessagingService : FirebaseMessagingService() {
  // Recommended (Firebase BoM 35+ FID mode)
  override fun onRegistered(installationId: String) {
    super.onRegistered(installationId)
    UlaqClient.syncFid(context = applicationContext, fid = installationId)
  }

  // Legacy FCM token callback during Google's migration window
  override fun onNewToken(token: String) {
    super.onNewToken(token)
    UlaqClient.syncRegistration(context = applicationContext, token = token)
  }
}
```

### 3. Report Opened Receipts on Notification Tap

```kotlin
package com.example.app

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import io.ulaq.sdk.UlaqClient

class MainActivity : AppCompatActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    trackNotificationOpen(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    trackNotificationOpen(intent)
  }

  private fun trackNotificationOpen(intent: Intent?) {
    val nid = intent?.getStringExtra("nid")
    if (!nid.isNullOrBlank()) {
      UlaqClient.receipt(
        context = applicationContext,
        nid = nid,
        status = UlaqClient.STATUS_OPENED,
      )
    }
  }
}
```

### 4. Multi-Device User Targeting (`userId`)

```kotlin
// Call after your user signs in — pushes targeting userId: "user_42"
// will fan out to all active devices of that user.
UlaqClient.identify(applicationContext, "user_42")

// Call when your user signs out — unlinks this device from personal pushes
// while keeping anonymous topic subscriptions intact.
UlaqClient.logout(applicationContext)
```

See the full sample files in [`examples/`](examples/).

---

## API Reference

| Method | Description |
|---|---|
| `UlaqClient.init(context, projectId, statsKey, ...)` | Persists credentials, collects native device info, sends `/hi`, returns persistent `clientId`. |
| `UlaqClient.syncFid(context, fid)` | Syncs a Firebase Installation ID (FID) via `/hi` (24h deduped). |
| `UlaqClient.syncRegistration(context, fid = ..., token = ...)` | Syncs either a FID or legacy FCM registration token via `/hi`. |
| `UlaqClient.syncToken(context, token)` *(deprecated)* | Legacy alias for syncing an FCM token (kept for migration compatibility). |
| `UlaqClient.hello(context, fid = ..., token = ...)` | Syncs updated FID/token or device metadata (24h deduped when unchanged). |
| `UlaqClient.isFid(value)` / `UlaqClient.isFidEnabled(context)` | Checks FID format / reads `firebase_messaging_installation_id_enabled` from `AndroidManifest.xml`. |
| `UlaqClient.identify(context, userId)` | Associates this device with `userId` (1..128 chars) and syncs `/hi`. |
| `UlaqClient.logout(context)` | Clears bound `userId` and syncs `/hi` with `"userId": ""`. |
| `UlaqClient.receipt(context, nid, status)` | Sends `STATUS_DELIVERED` (`1`) or `STATUS_OPENED` (`2`) receipt (48h deduped). |
| `UlaqClient.handleNotificationIntent(context, intent)` | Non-destructively reports `STATUS_OPENED` for notification intents (called automatically via `UlaqInitProvider` / lifecycle hooks). |
| `UlaqClient.handleIntent(context, intent)` | Explicitly reports `STATUS_OPENED` from a custom `PendingIntent` carrying `nid` or JSON `payload`. |
| `UlaqClient.setTestDevice(context, enabled)` | Toggles QA test-device grouping in Ulaq Console and syncs `/hi`. |
| `UlaqClient.getClientId(context)` | Returns the stable lowercase UUIDv4 install ID. |
| `UlaqClient.getUserId(context)` | Returns the currently bound `userId`, or `null`. |
| `UlaqClient.flushPending(context)` | Immediately retries any queued offline requests. |

---

## Debugging

Filter Android logcat with the `Ulaq` tag when `enableLogs = true`:

```bash
adb logcat -s Ulaq
```

---

## Related Links

- **Documentation:** [https://docs.ulaq.io](https://docs.ulaq.io)
- **Live API Playground:** [https://playground.ulaq.io](https://playground.ulaq.io)
- **Console:** [https://ulaq.io](https://ulaq.io)
- **Other Official SDKs:** [iOS](https://github.com/ulaqio/ulaq.ios) · [Flutter](https://github.com/ulaqio/ulaq.flutter) · [Web](https://github.com/ulaqio/ulaq.web)

## License

MIT © [Ulaq](https://ulaq.io)

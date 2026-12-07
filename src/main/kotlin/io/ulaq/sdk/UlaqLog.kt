package io.ulaq.sdk

import android.util.Log

/// Shared logcat tag for all native Ulaq diagnostics.
///
/// Filter: `adb logcat -s Ulaq`
///
/// [d] / [w] respect [enabled]. [e] always logs.
internal object UlaqLog {
  const val TAG = "Ulaq"

  /// Non-error diagnostics. Synced from prefs on init / receiver.
  @Volatile
  var enabled: Boolean = false

  fun d(message: String) {
    if (!enabled) return
    Log.d(TAG, message)
  }

  fun w(message: String) {
    if (!enabled) return
    Log.w(TAG, message)
  }

  fun e(message: String, error: Throwable? = null) {
    if (error == null) {
      Log.e(TAG, message)
    } else {
      Log.e(TAG, message, error)
    }
  }
}

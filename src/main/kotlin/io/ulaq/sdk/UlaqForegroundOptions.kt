package io.ulaq.sdk

/// Cross-platform foreground notification display options for Android.
///
/// All fields default to standard behavior (`enabled = true`, `sound = true`,
/// channel/icon resolved from FCM payload or `AndroidManifest.xml` metadata).
data class UlaqForegroundOptions(
  val enabled: Boolean = true,
  val sound: Boolean = true,
  val channelId: String? = null,
  val channelName: String? = null,
  val smallIconResId: Int? = null,
)

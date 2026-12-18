package io.ulaq.sdk

import android.Manifest
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Process
import com.google.firebase.messaging.RemoteMessage
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/// Handles cross-platform notification recall (cancel) and optional built-in
/// foreground notification presentation using pure Android framework APIs
/// (zero external library dependencies).
internal object UlaqNotifications {
  const val ACTION_CANCEL = "cancel"
  const val KEY_ACTION = "ulaq_action"
  const val KEY_CANCEL_NID = "ulaq_cancel_nid"
  const val KEY_CANCEL_TAG = "ulaq_cancel_tag"
  const val EXTRA_ULAQ_NID = "ulaq.nid"

  const val DEFAULT_CHANNEL_ID = "ulaq_default_channel"
  private const val DEFAULT_CHANNEL_NAME = "Notifications"
  private const val META_DEFAULT_CHANNEL = "com.google.firebase.messaging.default_notification_channel_id"
  private const val META_DEFAULT_ICON = "com.google.firebase.messaging.default_notification_icon"
  private const val META_DEFAULT_COLOR = "com.google.firebase.messaging.default_notification_color"

  private const val IMAGE_TIMEOUT_MS = 3_000
  private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
  private const val MAX_IMAGE_REDIRECTS = 3
  private const val MAX_IMAGE_WIDTH = 1024
  private const val MAX_IMAGE_HEIGHT = 512

  private val reservedExtraPrefixes = listOf(
    "ulaq.",
    "android.",
    "com.android.",
    "google.",
    "gcm.",
  )

  private val displayExecutor = Executors.newFixedThreadPool(2)

  /// True when [data] carries an Ulaq silent recall command.
  fun isCancelAction(data: Map<String, String>): Boolean {
    return data[KEY_ACTION]?.trim().equals(ACTION_CANCEL, ignoreCase = true)
  }

  /// Extracts `(tag, nid)` from a recall data payload.
  fun parseCancelTarget(data: Map<String, String>): Pair<String?, String?> {
    val tag = data[KEY_CANCEL_TAG]?.trim()?.takeIf { it.isNotEmpty() }
    val nid = data[KEY_CANCEL_NID]?.trim()?.takeIf { it.isNotEmpty() }
      ?: data["nid"]?.trim()?.takeIf { it.isNotEmpty() }
    return Pair(tag, nid)
  }

  /// Cancels an active notification matching [tag] and/or [nid] from the Android
  /// notification tray. Matches both FCM background notifications (`(tag, 0)`)
  /// and Ulaq foreground notifications.
  fun cancel(context: Context, tag: String? = null, nid: String? = null): Boolean {
    val cleanTag = tag?.trim()?.takeIf { it.isNotEmpty() }
    val cleanNid = nid?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanTag == null && cleanNid == null) return false

    val manager = context.applicationContext
      .getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return false

    var matched = false
    if (cleanTag != null) {
      // FCM CommonNotificationBuilder and UlaqNotifications both post with id = 0.
      manager.cancel(cleanTag, 0)
      matched = true
    }

    try {
      for (sbn in manager.activeNotifications) {
        val tagMatches = cleanTag != null && sbn.tag == cleanTag
        val nidMatches = cleanNid != null &&
          sbn.notification?.extras?.getString(EXTRA_ULAQ_NID) == cleanNid
        if (tagMatches || nidMatches) {
          manager.cancel(sbn.tag, sbn.id)
          matched = true
        }
      }
    } catch (error: Throwable) {
      UlaqLog.w("cancel activeNotifications scan failed: ${error.message}")
    }

    UlaqLog.d("cancel notification tag=$cleanTag nid=$cleanNid matched=$matched")
    return matched
  }

  /// Mirrors Firebase's `DisplayNotification.isAppForeground()` so Ulaq only
  /// renders notifications when FCM suppresses its own automatic tray display.
  fun isAppForeground(context: Context): Boolean {
    val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    if (keyguard != null && keyguard.isKeyguardLocked) {
      return false
    }
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
      ?: return false
    val pid = Process.myPid()
    val processes = am.runningAppProcesses ?: return false
    return processes.any {
      it.pid == pid && it.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
  }

  /// Renders a foreground notification off the main thread when enabled and
  /// permitted, calling [onDone] once complete.
  fun showForegroundAsync(
    context: Context,
    message: RemoteMessage,
    onDone: () -> Unit,
  ) {
    val app = context.applicationContext
    displayExecutor.execute {
      try {
        showForegroundSync(app, message)
      } catch (error: Throwable) {
        UlaqLog.e("foreground display failed: ${error.message}", error)
      } finally {
        onDone()
      }
    }
  }

  private fun showForegroundSync(context: Context, message: RemoteMessage) {
    val notification = message.notification ?: return
    val options = UlaqConfig.foregroundOptions(context)
    if (!options.enabled) {
      UlaqLog.d("foreground display skip: disabled")
      return
    }
    if (UlaqClient.foregroundNotificationFilter?.invoke(message) == false) {
      UlaqLog.d("foreground display skip: filtered by host callback")
      return
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
      UlaqLog.w("foreground display skip: POST_NOTIFICATIONS not granted")
      return
    }

    val title = notification.title?.trim().orEmpty()
    val body = notification.body?.trim().orEmpty()
    if (title.isEmpty() && body.isEmpty()) {
      return
    }

    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return

    val meta = readManifestMetadata(context)
    val channelId = resolveChannelId(manager, notification.channelId, options, meta)
    val smallIcon = resolveSmallIcon(context, options, meta)
    val accentColor = resolveAccentColor(context, notification.color, meta)
    val tag = resolveTag(notification.tag, message.data["nid"])
    val nid = message.data["nid"]?.trim()?.takeIf { it.isNotEmpty() }

    val imageUrl = notification.imageUrl?.toString()?.trim()
    val bitmap = if (!imageUrl.isNullOrEmpty()) fetchBitmap(imageUrl) else null

    val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      Notification.Builder(context, channelId)
    } else {
      @Suppress("DEPRECATION")
      Notification.Builder(context)
        .setPriority(Notification.PRIORITY_HIGH)
        .apply {
          if (options.sound) {
            setDefaults(Notification.DEFAULT_ALL)
          } else {
            setDefaults(Notification.DEFAULT_LIGHTS)
            setSound(null)
          }
        }
    }

    builder
      .setSmallIcon(smallIcon)
      .setAutoCancel(true)
      .setShowWhen(true)

    if (title.isNotEmpty()) {
      builder.setContentTitle(title)
    }
    if (body.isNotEmpty()) {
      builder.setContentText(body)
    }
    if (accentColor != null) {
      builder.setColor(accentColor)
    }

    if (bitmap != null) {
      builder.setLargeIcon(bitmap)
      builder.style = Notification.BigPictureStyle()
        .bigPicture(bitmap)
        .bigLargeIcon(null as Bitmap?)
        .also { style ->
          if (title.isNotEmpty()) style.setBigContentTitle(title)
          if (body.isNotEmpty()) style.setSummaryText(body)
        }
    } else if (body.isNotEmpty()) {
      builder.style = Notification.BigTextStyle().bigText(body)
    }

    if (nid != null) {
      builder.addExtras(Bundle().apply { putString(EXTRA_ULAQ_NID, nid) })
    }

    buildTapPendingIntent(context, message, tag)?.let { builder.setContentIntent(it) }

    manager.notify(tag, 0, builder.build())
    UlaqLog.d("foreground displayed tag=$tag nid=$nid channel=$channelId image=${bitmap != null}")
  }

  internal fun resolveTag(notificationTag: String?, nid: String?): String {
    notificationTag?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    nid?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    return "Ulaq-Notification:${System.currentTimeMillis()}"
  }

  private fun readManifestMetadata(context: Context): Bundle? {
    return try {
      val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getApplicationInfo(
          context.packageName,
          PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()),
        )
      } else {
        @Suppress("DEPRECATION")
        context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
      }
      appInfo.metaData
    } catch (_: Throwable) {
      null
    }
  }

  private fun resolveChannelId(
    manager: NotificationManager,
    payloadChannelId: String?,
    options: UlaqForegroundOptions,
    meta: Bundle?,
  ): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
      return options.channelId ?: DEFAULT_CHANNEL_ID
    }

    val payloadId = payloadChannelId?.trim()?.takeIf { it.isNotEmpty() }
    if (payloadId != null && manager.getNotificationChannel(payloadId) != null) {
      return payloadId
    }

    val configuredId = options.channelId?.trim()?.takeIf { it.isNotEmpty() }
    if (configuredId != null) {
      if (manager.getNotificationChannel(configuredId) == null) {
        val channel = NotificationChannel(
          configuredId,
          options.channelName?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_CHANNEL_NAME,
          NotificationManager.IMPORTANCE_HIGH,
        )
        if (!options.sound) {
          channel.setSound(null, null)
        }
        manager.createNotificationChannel(channel)
      }
      return configuredId
    }

    val manifestId = meta?.getString(META_DEFAULT_CHANNEL)?.trim()?.takeIf { it.isNotEmpty() }
    if (manifestId != null && manager.getNotificationChannel(manifestId) != null) {
      return manifestId
    }

    val fallbackId = if (options.sound) DEFAULT_CHANNEL_ID else "${DEFAULT_CHANNEL_ID}_silent"
    if (manager.getNotificationChannel(fallbackId) == null) {
      val channel = NotificationChannel(
        fallbackId,
        options.channelName?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_CHANNEL_NAME,
        NotificationManager.IMPORTANCE_HIGH,
      )
      if (!options.sound) {
        channel.setSound(null, null)
      }
      manager.createNotificationChannel(channel)
    }
    return fallbackId
  }

  private fun resolveSmallIcon(
    context: Context,
    options: UlaqForegroundOptions,
    meta: Bundle?,
  ): Int {
    val configuredIcon = options.smallIconResId ?: 0
    if (configuredIcon != 0) {
      return configuredIcon
    }
    val manifestIcon = meta?.getInt(META_DEFAULT_ICON, 0) ?: 0
    if (manifestIcon != 0) {
      return manifestIcon
    }
    val appIcon = context.applicationInfo.icon
    return if (appIcon != 0) appIcon else android.R.drawable.ic_dialog_info
  }

  private fun resolveAccentColor(context: Context, payloadColor: String?, meta: Bundle?): Int? {
    val cleanColor = payloadColor?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanColor != null) {
      try {
        return Color.parseColor(cleanColor)
      } catch (_: IllegalArgumentException) {
        // Fall through to manifest color.
      }
    }
    val colorRes = meta?.getInt(META_DEFAULT_COLOR, 0) ?: 0
    if (colorRes != 0) {
      return try {
        context.getColor(colorRes)
      } catch (_: Throwable) {
        null
      }
    }
    return null
  }

  internal fun isReservedExtraKey(key: String): Boolean {
    val lower = key.trim().lowercase()
    return reservedExtraPrefixes.any { lower.startsWith(it) }
  }

  internal fun isAllowedImageUrl(rawUrl: String): Boolean {
    val clean = rawUrl.trim()
    if (!clean.startsWith("https://", ignoreCase = true)) {
      return false
    }
    return try {
      val parsed = URL(clean)
      parsed.protocol.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()
    } catch (_: Throwable) {
      false
    }
  }

  internal fun calculateInSampleSize(
    rawWidth: Int,
    rawHeight: Int,
    maxWidth: Int = MAX_IMAGE_WIDTH,
    maxHeight: Int = MAX_IMAGE_HEIGHT,
  ): Int {
    var inSampleSize = 1
    if (rawHeight > maxHeight || rawWidth > maxWidth) {
      val halfHeight = rawHeight / 2
      val halfWidth = rawWidth / 2
      while ((halfHeight / inSampleSize) >= maxHeight || (halfWidth / inSampleSize) >= maxWidth) {
        inSampleSize *= 2
      }
    }
    return inSampleSize
  }

  private fun buildTapPendingIntent(
    context: Context,
    message: RemoteMessage,
    tag: String,
  ): PendingIntent? {
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
    launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    for ((key, value) in message.data) {
      if (!isReservedExtraKey(key)) {
        launch.putExtra(key, value)
      }
    }
    message.messageId?.takeIf { it.isNotEmpty() }?.let {
      launch.putExtra("google.message_id", it)
    }
    if (message.sentTime > 0L) {
      launch.putExtra("google.sent_time", message.sentTime)
    }
    launch.putExtra("ulaq.notification", true)

    val requestCode = (message.messageId ?: tag).hashCode()
    return PendingIntent.getActivity(
      context,
      requestCode,
      launch,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun fetchBitmap(rawUrl: String): Bitmap? {
    if (!isAllowedImageUrl(rawUrl)) {
      return null
    }
    return try {
      var currentUrl = URL(rawUrl.trim())
      var bytes: ByteArray? = null
      for (hop in 0..MAX_IMAGE_REDIRECTS) {
        var conn: HttpURLConnection? = null
        try {
          conn = (currentUrl.openConnection() as HttpURLConnection).apply {
            connectTimeout = IMAGE_TIMEOUT_MS
            readTimeout = IMAGE_TIMEOUT_MS
            instanceFollowRedirects = false
            doInput = true
          }
          val code = conn.responseCode
          if (code in 300..399) {
            if (hop >= MAX_IMAGE_REDIRECTS) return null
            val location = conn.getHeaderField("Location")?.trim() ?: return null
            val nextUrl = URL(currentUrl, location)
            if (!isAllowedImageUrl(nextUrl.toString())) {
              return null
            }
            currentUrl = nextUrl
            continue
          }
          if (code !in 200..299) {
            return null
          }
          val contentLength = conn.contentLength
          if (contentLength > MAX_IMAGE_BYTES) {
            return null
          }
          val out = ByteArrayOutputStream()
          val buffer = ByteArray(8192)
          var total = 0
          conn.inputStream.use { input ->
            while (true) {
              val n = input.read(buffer)
              if (n <= 0) break
              total += n
              if (total > MAX_IMAGE_BYTES) return null
              out.write(buffer, 0, n)
            }
          }
          bytes = out.toByteArray()
          break
        } finally {
          conn?.disconnect()
        }
      }
      val data = bytes ?: return null
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
        return null
      }
      val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight)
      }
      BitmapFactory.decodeByteArray(data, 0, data.size, decodeOpts)
    } catch (error: Throwable) {
      UlaqLog.w("foreground image fetch failed: ${error.message}")
      null
    }
  }
}

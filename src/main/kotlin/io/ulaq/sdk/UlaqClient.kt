package io.ulaq.sdk

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/// Native signed HTTP client for device hello and notification receipts.
///
/// Requests failing due to network issues, 408, 429, or 5xx are persisted to a disk
/// queue and retried with jittered backoff for up to 48 hours. Other 4xx answers are final.
object UlaqClient {
  const val STATUS_DELIVERED = 1
  const val STATUS_OPENED = 2

  private val nidPattern = Regex("^[A-Za-z0-9._:-]{1,128}$")
  private val fidPattern = Regex("^(?:[A-Za-z0-9_-]{11}|[cdef][A-Za-z0-9_-]{21})$")

  internal fun isValidNid(value: String): Boolean {
    val clean = value.trim()
    return clean != "." && clean != ".." && nidPattern.matches(clean)
  }
  private val retryDelaysSeconds = longArrayOf(30, 120, 600, 1800, 3600)

  private class HttpFailure(
    val code: Int,
    message: String,
    val retryAfterSeconds: Long? = null,
  ) : IOException(message)

  private val executor = Executors.newSingleThreadScheduledExecutor()
  private val scheduledKeys = ConcurrentHashMap.newKeySet<String>()
  private val lifecycleAttached = AtomicBoolean(false)

  /// Optional per-message foreground display filter for native Android hosts.
  /// Return `false` to suppress Ulaq's built-in foreground notification for a
  /// specific [RemoteMessage] (e.g. when its target screen is already open).
  @Volatile
  var foregroundNotificationFilter: ((RemoteMessage) -> Boolean)? = null

  /// Touched only on [executor].
  private var attempt = 0
  private var retryScheduled = false
  private var inFlightHelloHash: String? = null

  private fun itemKey(item: UlaqPending): String =
    if (item.kind == UlaqPending.KIND_HELLO) "hello" else "r:${item.nid}:${item.status}"

  /// Configures the SDK, persists credentials, collects native device metadata,
  /// and posts an initial device hello. Returns the stable lowercase install [clientId].
  fun init(
    context: Context,
    projectId: String,
    statsKey: String,
    isTestDevice: Boolean = false,
    userId: String? = null,
    enableLogs: Boolean = false,
    token: String? = null,
    locale: String? = null,
    isEmulator: Boolean? = null,
    debugMode: Boolean? = null,
    appVersionCode: String? = null,
    osVersion: String? = null,
    appVersion: String? = null,
    brand: String? = null,
    model: String? = null,
    fid: String? = null,
    showForegroundNotifications: Boolean? = null,
    foregroundOptions: UlaqForegroundOptions? = null,
  ): String {
    val pid = projectId.trim()
    val key = statsKey.trim()
    require(pid.isNotEmpty() && key.isNotEmpty()) { "projectId and statsKey required" }

    val app = context.applicationContext
    attachLifecycle(app)
    UlaqConfig.save(app, pid, key)
    UlaqConfig.setTestDevice(app, isTestDevice)
    if (!userId.isNullOrBlank()) {
      UlaqConfig.setUserId(app, userId)
    }
    UlaqConfig.setEnableLogs(app, enableLogs)
    if (foregroundOptions != null) {
      UlaqConfig.setForegroundOptions(app, foregroundOptions)
    } else if (showForegroundNotifications != null) {
      UlaqConfig.setShowForegroundNotifications(app, showForegroundNotifications)
    }
    val clientId = UlaqConfig.resolveClientId(app)
    UlaqLog.d("init saved projectId=$pid clientId=$clientId isTestDevice=$isTestDevice")
    hello(
      context = app,
      token = token,
      locale = locale,
      isEmulator = isEmulator,
      debugMode = debugMode,
      isTestDevice = isTestDevice,
      userId = userId,
      appVersionCode = appVersionCode,
      osVersion = osVersion,
      appVersion = appVersion,
      brand = brand,
      model = model,
      fid = fid,
    )
    return clientId
  }

  /// Associates this install with [userId] and immediately syncs `/hi`.
  fun identify(context: Context, userId: String) {
    val trimmed = userId.trim()
    require(trimmed.isNotEmpty() && trimmed.length <= 128) {
      "userId must be 1..128 non-blank characters"
    }
    val app = context.applicationContext
    UlaqConfig.setUserId(app, trimmed)
    if (UlaqConfig.isReady(app)) {
      hello(context = app, userId = trimmed)
    }
  }

  /// Unlinks the current userId (call on app sign-out) and immediately syncs
  /// `/hi` with `"userId": ""` so personal pushes stop targeting this device.
  fun logout(context: Context) {
    val app = context.applicationContext
    UlaqConfig.clearUserId(app)
    if (UlaqConfig.isReady(app)) {
      hello(context = app)
    }
  }

  /// Returns the currently bound userId, or null when logged out.
  fun getUserId(context: Context): String? = UlaqConfig.userId(context.applicationContext)

  /// Updates the QA/test device flag and immediately syncs `/hi` if initialized.
  fun setTestDevice(context: Context, enabled: Boolean) {
    val app = context.applicationContext
    UlaqConfig.setTestDevice(app, enabled)
    if (UlaqConfig.isReady(app)) {
      hello(context = app, isTestDevice = enabled)
    }
  }

  /// True when this install is marked as a QA/test device.
  fun isTestDevice(context: Context): Boolean = UlaqConfig.isTestDevice(context.applicationContext)

  /// Returns the stable lowercase install identifier.
  fun getClientId(context: Context): String = UlaqConfig.resolveClientId(context.applicationContext)

  /// True after [init] has persisted project credentials.
  fun isInitialized(context: Context): Boolean = UlaqConfig.isReady(context.applicationContext)

  /// Restores native diagnostic log setting from persisted preferences.
  fun syncLogging(context: Context) = UlaqConfig.syncLogging(context.applicationContext)

  /// True when non-error SDK diagnostic logs are enabled.
  fun isLogsEnabled(context: Context): Boolean = UlaqConfig.isLogsEnabled(context.applicationContext)

  /// Enables or disables Ulaq's built-in foreground notification display on
  /// Android (default: `true`). Disable when the host app renders foreground
  /// notifications itself.
  fun setShowForegroundNotifications(context: Context, enabled: Boolean) {
    UlaqConfig.setShowForegroundNotifications(context.applicationContext, enabled)
  }

  /// True when Ulaq automatically displays incoming notification pushes while
  /// the app is in the foreground (default: `true`).
  fun isShowForegroundNotifications(context: Context): Boolean =
    UlaqConfig.showForegroundNotifications(context.applicationContext)

  /// Configures granular foreground notification options (enable/disable,
  /// sound, custom notification channel, and small icon resource).
  fun setForegroundOptions(context: Context, options: UlaqForegroundOptions) {
    UlaqConfig.setForegroundOptions(context.applicationContext, options)
  }

  /// Returns the currently persisted [UlaqForegroundOptions].
  fun getForegroundOptions(context: Context): UlaqForegroundOptions =
    UlaqConfig.foregroundOptions(context.applicationContext)

  /// Cancels an active notification from the Android tray by [tag] and/or [nid].
  fun cancelNotification(
    context: Context,
    tag: String? = null,
    nid: String? = null,
  ): Boolean = UlaqNotifications.cancel(context.applicationContext, tag = tag, nid = nid)

  /// True when [value] matches the 22-character or legacy 11-character
  /// Firebase Installation ID (FID) format.
  fun isFid(value: String): Boolean = fidPattern.matches(value.trim())

  /// True when `firebase_messaging_installation_id_enabled` is `true` in `AndroidManifest.xml`.
  fun isFidEnabled(context: Context): Boolean {
    val app = context.applicationContext
    return try {
      val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        app.packageManager.getApplicationInfo(
          app.packageName,
          PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()),
        )
      } else {
        @Suppress("DEPRECATION")
        app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
      }
      appInfo.metaData?.getBoolean("firebase_messaging_installation_id_enabled", false) ?: false
    } catch (_: Throwable) {
      false
    }
  }

  /// Syncs a Firebase Installation ID (FID) with Ulaq via `/hi`.
  fun syncFid(context: Context, fid: String) {
    hello(context = context, fid = fid)
  }

  /// Syncs either a Firebase Installation ID (FID) or a legacy FCM registration
  /// token with Ulaq via `/hi`.
  fun syncRegistration(context: Context, fid: String? = null, token: String? = null) {
    hello(context = context, fid = fid, token = token)
  }

  /// Syncs a legacy FCM registration token with Ulaq via `/hi`.
  @Deprecated(
    message = "Use syncFid() or syncRegistration() instead. Kept for legacy FCM token migration compatibility.",
    replaceWith = ReplaceWith("syncRegistration(context = context, token = token)"),
  )
  fun syncToken(context: Context, token: String) {
    hello(context = context, token = token)
  }

  /// Posts device hello. Missing metadata fields are collected natively from Android OS.
  ///
  /// Pass [fid] (recommended for Firebase BoM 35+ FID mode) or legacy [token]
  /// during Google's migration window.
  fun hello(
    context: Context,
    token: String? = null,
    locale: String? = null,
    isEmulator: Boolean? = null,
    debugMode: Boolean? = null,
    isTestDevice: Boolean? = null,
    userId: String? = null,
    appVersionCode: String? = null,
    osVersion: String? = null,
    appVersion: String? = null,
    brand: String? = null,
    model: String? = null,
    fid: String? = null,
  ) {
    val app = context.applicationContext
    if (!UlaqConfig.isReady(app)) {
      UlaqLog.w("hello skip: config not ready")
      return
    }

    if (isTestDevice != null) {
      UlaqConfig.setTestDevice(app, isTestDevice)
    }
    if (!userId.isNullOrBlank()) {
      UlaqConfig.setUserId(app, userId)
    }

    val native = UlaqConfig.collectNativeDeviceFields(app)
    UlaqConfig.saveDeviceFields(
      app,
      UlaqDeviceFields(
        isEmulator = isEmulator ?: native.isEmulator,
        debugMode = debugMode ?: native.debugMode,
        appVersionCode = appVersionCode?.trim()?.takeIf { it.isNotEmpty() } ?: native.appVersionCode,
        osVersion = osVersion?.trim()?.takeIf { it.isNotEmpty() } ?: native.osVersion,
        appVersion = appVersion?.trim()?.takeIf { it.isNotEmpty() } ?: native.appVersion,
        brand = brand?.trim()?.takeIf { it.isNotEmpty() } ?: native.brand,
        model = model?.trim()?.takeIf { it.isNotEmpty() } ?: native.model,
      ),
    )

    val explicit = fid?.trim()?.takeIf { it.isNotEmpty() }
      ?: token?.trim()?.takeIf { it.isNotEmpty() }
    if (explicit != null) {
      UlaqConfig.setRegistration(app, explicit)
    }
    val registration = explicit ?: UlaqConfig.registration(app)
    val item = UlaqPending(
      kind = UlaqPending.KIND_HELLO,
      token = registration,
      locale = locale?.trim()?.takeIf { it.isNotEmpty() },
    )
    submit(app, item)
  }

  /// Sends everything waiting in the retry queue.
  fun flushPending(context: Context) {
    val app = context.applicationContext
    executor.execute { flush(app) }
  }

  /// Attaches process-wide Activity lifecycle callbacks to automatically detect
  /// notification opens from cold-start and warm-start intents without mutating
  /// the intent or interfering with Firebase `getInitialMessage()`.
  fun attachLifecycle(context: Context) {
    val application = context.applicationContext as? Application ?: return
    if (!lifecycleAttached.compareAndSet(false, true)) return
    UlaqConfig.syncLogging(application)
    application.registerActivityLifecycleCallbacks(
      object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
          if (savedInstanceState == null) {
            handleNotificationIntent(activity, activity.intent)
          }
        }

        override fun onActivityResumed(activity: Activity) {
          handleNotificationIntent(activity, activity.intent)
        }

        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
      },
    )
    UlaqLog.d("lifecycle open tracker attached")
  }

  /// Non-destructively inspects [intent] ONLY when it carries genuine
  /// notification markers (FCM `google.message_id`/`gcm.message_id`/
  /// `message_id`/`google.sent_time`, local notification `SELECT_NOTIFICATION`
  /// action, or explicit `ulaq.notification = true` opt-in). Used by automatic
  /// lifecycle and plugin hooks so unrelated internal app activities carrying
  /// an extra named `"nid"` never emit false-positive open receipts.
  fun handleNotificationIntent(context: Context, intent: Intent?): Boolean {
    if (intent == null) return false
    if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
      return false
    }
    val extras = try {
      intent.extras
    } catch (_: Throwable) {
      null
    } ?: return false

    val nid = extractNidFromNotificationIntent(intent.action, extras) ?: return false
    UlaqLog.d("handleNotificationIntent detected opened nid=$nid")
    receipt(context, nid, STATUS_OPENED)
    return true
  }

  /// Non-destructively inspects [intent] for a notification `nid` (direct extra
  /// or JSON `payload` extra) and posts an opened receipt once per notification.
  /// Prefer [handleNotificationIntent] for automatic lifecycle hooks; use this
  /// for explicit manual calls on custom PendingIntents. Never mutates [intent].
  fun handleIntent(context: Context, intent: Intent?): Boolean {
    if (intent == null) return false
    if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
      return false
    }
    val extras = try {
      intent.extras
    } catch (_: Throwable) {
      null
    } ?: return false

    val nid = extractNidFromExtras(extras) ?: return false
    UlaqLog.d("handleIntent detected opened nid=$nid")
    receipt(context, nid, STATUS_OPENED)
    return true
  }

  /// Extracts a valid `nid` only when the intent carries notification markers.
  internal fun extractNidFromNotificationIntent(action: String?, extras: Bundle): String? {
    val isLocalTap = action == "SELECT_NOTIFICATION" ||
      action == "SELECT_FOREGROUND_NOTIFICATION"
    val isFcmTap = try {
      extras.containsKey("google.message_id") ||
        extras.containsKey("gcm.message_id") ||
        extras.containsKey("message_id") ||
        extras.containsKey("google.sent_time")
    } catch (_: Throwable) {
      false
    }
    val isExplicitUlaq = try {
      extras.getBoolean("ulaq.notification", false)
    } catch (_: Throwable) {
      false
    }
    if (!isFcmTap && !isLocalTap && !isExplicitUlaq) {
      return null
    }
    return extractNidFromExtras(extras)
  }

  /// Extracts a valid `nid` from Android intent extras without modifying them.
  internal fun extractNidFromExtras(extras: Bundle): String? {
    val direct = try {
      extras.getString("nid")?.trim()
    } catch (_: Throwable) {
      null
    }
    if (!direct.isNullOrEmpty() && isValidNid(direct)) {
      return direct
    }

    val payload = try {
      extras.getString("payload")?.trim()
    } catch (_: Throwable) {
      null
    }
    return extractNidFromPayloadJson(payload)
  }

  /// Extracts a valid `nid` from a JSON payload string (e.g. local notifications).
  internal fun extractNidFromPayloadJson(payload: String?): String? {
    val clean = payload?.trim().orEmpty()
    if (clean.isEmpty() || !clean.startsWith("{")) return null
    return try {
      val json = JSONObject(clean)
      val direct = json.optString("nid", "").trim()
      if (direct.isNotEmpty() && isValidNid(direct)) {
        direct
      } else {
        val nested = json.optJSONObject("data")?.optString("nid", "")?.trim().orEmpty()
        nested.takeIf { it.isNotEmpty() && isValidNid(it) }
      }
    } catch (_: Exception) {
      null
    }
  }

  /// Posts one receipt when [nid] is valid. [onDone] always fires once.
  fun receipt(context: Context, nid: String, status: Int, onDone: (() -> Unit)? = null) {
    val trimmed = nid.trim()

    if (!isValidNid(trimmed) || (status != STATUS_DELIVERED && status != STATUS_OPENED)) {
      UlaqLog.w("receipt skip: nid='$trimmed' status=$status")
      onDone?.invoke()
      return
    }

    val item = UlaqPending(UlaqPending.KIND_RECEIPT, nid = trimmed, status = status)
    val app = context.applicationContext

    if (!UlaqConfig.tryEnqueueReceipt(app, item)) {
      UlaqLog.d("receipt skip: duplicate nid=$trimmed status=$status")
      onDone?.invoke()
      return
    }

    if (!UlaqConfig.isReady(app)) {
      UlaqLog.w("receipt queued: config not ready nid=$trimmed")
      onDone?.invoke()
      return
    }

    submit(app, item, onDone, alreadyEnqueued = true)
  }

  /// Delivered receipt from FCM data map when `nid` is set.
  fun receiptFromData(
    context: Context,
    data: Map<String, String>,
    status: Int,
    onDone: (() -> Unit)? = null,
  ) {
    val nid = data["nid"].orEmpty()
    UlaqLog.d("receiptFromData nid=$nid status=$status keys=${data.keys}")
    receipt(context, nid, status, onDone)
  }

  private fun helloFingerprint(context: Context, item: UlaqPending): String? {
    val projectId = UlaqConfig.projectId(context) ?: return null
    val clientId = UlaqConfig.resolveClientId(context)
    val fields = UlaqConfig.deviceFields(context)
    val locale = item.locale ?: Locale.getDefault().toString()
    val canonical = listOf(
      projectId,
      clientId,
      item.token.orEmpty(),
      locale,
      if (fields.isEmulator) "1" else "0",
      if (fields.debugMode) "1" else "0",
      if (UlaqConfig.isTestDevice(context)) "1" else "0",
      UlaqConfig.userId(context) ?: if (UlaqConfig.isUserIdCleared(context)) "__cleared__" else "",
      fields.appVersionCode,
      UlaqConfig.SDK_VERSION,
      fields.osVersion,
      fields.appVersion,
      fields.brand,
      fields.model,
    ).joinToString("\u001F")
    return UlaqHmac.sha256Hex(canonical)
  }

  private fun submit(
    context: Context,
    item: UlaqPending,
    onDone: (() -> Unit)? = null,
    alreadyEnqueued: Boolean = false,
  ) {
    val app = context.applicationContext
    val shortTimeout = onDone != null
    if (item.kind == UlaqPending.KIND_RECEIPT && !alreadyEnqueued) {
      UlaqConfig.enqueuePending(app, item)
    }
    val delayMs = if (item.kind == UlaqPending.KIND_RECEIPT && item.status == STATUS_DELIVERED) {
      val maxJitter = if (shortTimeout) 2_501L else 7_001L
      ThreadLocalRandom.current().nextLong(0, maxJitter)
    } else {
      0L
    }
    val key = itemKey(item)
    if (item.kind == UlaqPending.KIND_RECEIPT) {
      scheduledKeys.add(key)
    }
    executor.schedule({
      var helloHash: String? = null
      if (item.kind == UlaqPending.KIND_HELLO) {
        helloHash = helloFingerprint(app, item)
        if (helloHash != null) {
          if (UlaqConfig.isHelloFresh(app, helloHash)) {
            UlaqLog.d("hello skip: unchanged within 24h")
            onDone?.invoke()
            flush(app)
            return@schedule
          }
          if (inFlightHelloHash == helloHash) {
            UlaqLog.d("hello skip: identical hello already in-flight")
            onDone?.invoke()
            return@schedule
          }
          inFlightHelloHash = helloHash
        }
        UlaqConfig.enqueuePending(app, item)
        scheduledKeys.add(key)
      }
      scheduledKeys.remove(key)
      val ok = try {
        send(app, item, shortTimeout)
      } finally {
        if (helloHash != null && inFlightHelloHash == helloHash) {
          inFlightHelloHash = null
        }
        onDone?.invoke()
      }
      if (ok) {
        flush(app)
      }
    }, delayMs, TimeUnit.MILLISECONDS)
  }

  private fun flush(app: Context) {
    val items = UlaqConfig.drainPending(app)
    if (items.isEmpty()) return
    UlaqLog.d("flushing ${items.size} pending")

    for (item in items) {
      if (scheduledKeys.contains(itemKey(item))) continue
      if (!send(app, item)) {
        return
      }
    }
  }

  private fun send(app: Context, item: UlaqPending, shortTimeout: Boolean = false): Boolean {
    if (item.kind == UlaqPending.KIND_RECEIPT &&
      item.nid != null &&
      UlaqConfig.isReceiptSent(app, item.nid, item.status)
    ) {
      UlaqConfig.removePending(app, item)
      return true
    }
    var retryAfter: Long? = null
    try {
      post(app, item, shortTimeout)
      UlaqConfig.removePending(app, item)
      if (item.kind == UlaqPending.KIND_HELLO) {
        helloFingerprint(app, item)?.let { UlaqConfig.recordHelloSent(app, it) }
      } else if (item.kind == UlaqPending.KIND_RECEIPT && item.nid != null) {
        UlaqConfig.markReceiptSent(app, item.nid, item.status)
      }
      attempt = 0
      return true
    } catch (error: HttpFailure) {
      val retryable = error.code == 408 || error.code == 429 || error.code >= 500
      UlaqLog.e("${item.kind} failed: ${error.message}", error)
      if (!retryable) {
        UlaqConfig.removePending(app, item)
        if (item.kind == UlaqPending.KIND_RECEIPT && item.nid != null) {
          UlaqConfig.markReceiptSent(app, item.nid, item.status)
        }
        return true
      }
      retryAfter = error.retryAfterSeconds
    } catch (error: Exception) {
      UlaqLog.e("${item.kind} failed: ${error.message}", error)
    }

    UlaqConfig.enqueuePending(app, item)
    scheduleRetry(app, retryAfter)
    return false
  }

  private fun scheduleRetry(app: Context, retryAfterSeconds: Long? = null) {
    if (retryScheduled) return
    retryScheduled = true
    val base = retryAfterSeconds ?: retryDelaysSeconds[minOf(attempt, retryDelaysSeconds.lastIndex)]
    if (retryAfterSeconds == null) {
      attempt++
    }
    val jitterRange = (base / 4L).coerceAtLeast(1L)
    val delay = base + ThreadLocalRandom.current().nextLong(0, jitterRange + 1L)
    UlaqLog.d("retry in ${delay}s")
    executor.schedule({
      retryScheduled = false
      flush(app)
    }, delay, TimeUnit.SECONDS)
  }

  private fun post(context: Context, item: UlaqPending, shortTimeout: Boolean = false) {
    val projectId = UlaqConfig.projectId(context)
      ?: throw IllegalStateException("projectId is null")
    val statsKey = UlaqConfig.statsKey(context)
      ?: throw IllegalStateException("statsKey is null")

    val clientId = UlaqConfig.resolveClientId(context)
    val body = JSONObject()
      .put("clientId", clientId)
      .put("platform", "android")

    val path = if (item.kind == UlaqPending.KIND_HELLO) {
      val fields = UlaqConfig.deviceFields(context)
      body
        .put("locale", item.locale ?: Locale.getDefault().toString())
        .put("isEmulator", fields.isEmulator)
        .put("debugMode", fields.debugMode)
        .put("isTestDevice", UlaqConfig.isTestDevice(context))
        .put("appVersionCode", fields.appVersionCode)
        .put("sdkVersion", UlaqConfig.SDK_VERSION)
        .put("osVersion", fields.osVersion)
        .put("appVersion", fields.appVersion)
        .put("brand", fields.brand)
        .put("model", fields.model)
      val currentUserId = UlaqConfig.userId(context)
      if (currentUserId != null) {
        body.put("userId", currentUserId)
      } else if (UlaqConfig.isUserIdCleared(context)) {
        body.put("userId", "")
      }
      item.token?.let { reg ->
        body.put(if (isFid(reg)) "fid" else "token", reg)
      }
      "/$projectId/hi"
    } else {
      body.put("status", item.status)
      "/$projectId/n/${item.nid}"
    }

    val raw = body.toString()
    val timestamp = System.currentTimeMillis() / 1000L
    val signature = UlaqHmac.signature(
      method = "POST",
      pathAndQuery = path,
      unixSeconds = timestamp,
      body = raw,
      key = statsKey,
    )

    val url = URL("${UlaqConfig.baseUrl()}/v1$path")
    UlaqLog.d("POST start $url body=$raw")

    val timeoutMs = if (shortTimeout) 2_500 else 15_000
    val connection = (url.openConnection() as HttpURLConnection).apply {
      requestMethod = "POST"
      connectTimeout = timeoutMs
      readTimeout = timeoutMs
      doOutput = true
      setRequestProperty("content-type", "application/json")
      setRequestProperty("x-timestamp", timestamp.toString())
      setRequestProperty("x-signature", signature)
    }

    try {
      OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(raw) }

      val code = connection.responseCode
      val responseBody = readBody(connection, code)
      val retryAfter = parseRetryAfter(connection.getHeaderField("retry-after"))
      UlaqLog.d("POST response path=$path http=$code body=$responseBody")
      if (code !in 200..299) {
        throw HttpFailure(code, "HTTP $code: $responseBody", retryAfter)
      }
      checkLegacyEnvelopeError(responseBody)
    } finally {
      connection.disconnect()
    }
  }

  private fun checkLegacyEnvelopeError(responseBody: String) {
    val trimmed = responseBody.trim()
    if (!trimmed.startsWith("{")) return
    val json = try {
      JSONObject(trimmed)
    } catch (_: Exception) {
      return
    }
    if (json.has("status") && !json.optBoolean("status", true)) {
      val message = json.optString("message", "Server rejected request")
      val lower = message.lowercase()
      val code = when {
        "too many" in lower -> 429
        "something went wrong" in lower -> 500
        else -> 400
      }
      throw HttpFailure(code, "API error: $message")
    }
  }

  private fun parseRetryAfter(header: String?): Long? {
    val seconds = header?.trim()?.toLongOrNull() ?: return null
    return seconds.coerceIn(1L, 300L)
  }

  private fun readBody(connection: HttpURLConnection, code: Int): String {
    val stream = if (code >= 400) connection.errorStream else connection.inputStream
    return stream?.let {
      BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
    }.orEmpty()
  }
}

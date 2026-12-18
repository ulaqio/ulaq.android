package io.ulaq.sdk

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/// Device metadata included on `/hi` registration requests.
internal data class UlaqDeviceFields(
  val isEmulator: Boolean,
  val debugMode: Boolean,
  val appVersionCode: String,
  val osVersion: String,
  val appVersion: String,
  val brand: String,
  val model: String,
)

/// A hello or receipt waiting to be re-sent. [at] is when it was first queued.
internal data class UlaqPending(
  val kind: String,
  val nid: String? = null,
  val status: Int = 0,
  val token: String? = null,
  val locale: String? = null,
  val at: Long = System.currentTimeMillis(),
) {
  /// Hello entries collapse to one. Receipts are unique per nid and status.
  fun sameAs(other: UlaqPending): Boolean {
    if (kind != other.kind) return false
    return kind == KIND_HELLO || (nid == other.nid && status == other.status)
  }

  fun toJson(): JSONObject = JSONObject()
    .put("kind", kind)
    .put("nid", nid)
    .put("status", status)
    .put("token", token)
    .put("locale", locale)
    .put("at", at)

  companion object {
    const val KIND_HELLO = "hello"
    const val KIND_RECEIPT = "receipt"

    fun fromJson(json: JSONObject) = UlaqPending(
      kind = json.getString("kind"),
      nid = json.optString("nid").takeIf { it.isNotEmpty() && it != "null" },
      status = json.optInt("status"),
      token = json.optString("token").takeIf { it.isNotEmpty() && it != "null" },
      locale = json.optString("locale").takeIf { it.isNotEmpty() && it != "null" },
      at = json.optLong("at"),
    )
  }
}

/// Persists project credentials, install id, and native device fields.
internal object UlaqConfig {
  private const val PREFS = "ulaq"
  const val PROJECT_ID = "ulaq.project_id"
  const val STATS_KEY = "ulaq.stats_key"
  const val CLIENT_ID = "ulaq.clientId"
  const val IS_EMULATOR = "ulaq.is_emulator"
  const val DEBUG_MODE = "ulaq.debug_mode"
  const val APP_VERSION_CODE = "ulaq.app_version_code"
  const val OS_VERSION = "ulaq.os_version"
  const val APP_VERSION = "ulaq.app_version"
  const val BRAND = "ulaq.brand"
  const val MODEL = "ulaq.model"
  const val IS_TEST_DEVICE = "ulaq.is_test_device"
  const val USER_ID = "ulaq.user_id"
  const val USER_ID_CLEARED = "ulaq.user_id_cleared"
  const val REGISTRATION = "ulaq.registration"
  const val ENABLE_LOGS = "ulaq.enable_logs"
  const val SHOW_FOREGROUND_NOTIFICATIONS = "ulaq.show_foreground_notifications"
  const val FOREGROUND_SOUND = "ulaq.foreground_sound"
  const val FOREGROUND_CHANNEL_ID = "ulaq.foreground_channel_id"
  const val FOREGROUND_CHANNEL_NAME = "ulaq.foreground_channel_name"
  const val FOREGROUND_SMALL_ICON = "ulaq.foreground_small_icon"
  const val HELLO_HASH = "ulaq.hello_hash"
  const val HELLO_SENT_AT = "ulaq.hello_sent_at"
  /// 24-hour TTL for unchanged device hello payloads.
  const val HELLO_TTL_MS = 24L * 60 * 60 * 1000
  const val PENDING_QUEUE = "ulaq.pending_queue"
  const val SENT_RECEIPTS = "ulaq.sent_receipts"
  const val MAX_PENDING = 200
  const val MAX_SENT_RECEIPTS = 200
  const val PENDING_MAX_AGE_MS = 48L * 60 * 60 * 1000
  const val DEFAULT_BASE_URL = "https://stats.ulaq.io"

  /// Sourced from build.gradle.kts via BuildConfig.
  val SDK_VERSION: String get() = BuildConfig.SDK_VERSION

  fun prefs(context: Context): SharedPreferences {
    return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
  }

  /// Stores [projectId] and [statsKey] only.
  fun save(
    context: Context,
    projectId: String,
    statsKey: String,
  ) {
    prefs(context)
      .edit()
      .putString(PROJECT_ID, projectId)
      .putString(STATS_KEY, statsKey)
      .apply()
  }

  fun setTestDevice(context: Context, enabled: Boolean) {
    prefs(context).edit().putBoolean(IS_TEST_DEVICE, enabled).apply()
  }

  fun isTestDevice(context: Context): Boolean {
    return prefs(context).getBoolean(IS_TEST_DEVICE, false)
  }

  fun setUserId(context: Context, userId: String) {
    val trimmed = userId.trim().take(128)
    if (trimmed.isEmpty()) {
      clearUserId(context)
      return
    }
    prefs(context)
      .edit()
      .putString(USER_ID, trimmed)
      .putBoolean(USER_ID_CLEARED, false)
      .apply()
  }

  fun clearUserId(context: Context) {
    prefs(context)
      .edit()
      .remove(USER_ID)
      .putBoolean(USER_ID_CLEARED, true)
      .apply()
  }

  fun userId(context: Context): String? {
    return prefs(context).getString(USER_ID, null)?.trim()?.takeIf { it.isNotEmpty() }
  }

  fun isUserIdCleared(context: Context): Boolean {
    return prefs(context).getBoolean(USER_ID_CLEARED, false)
  }

  fun setRegistration(context: Context, value: String) {
    val clean = value.trim()
    if (clean.isEmpty()) return
    prefs(context).edit().putString(REGISTRATION, clean).apply()
  }

  fun clearRegistration(context: Context) {
    prefs(context).edit().remove(REGISTRATION).apply()
  }

  fun registration(context: Context): String? {
    return prefs(context).getString(REGISTRATION, null)?.trim()?.takeIf { it.isNotEmpty() }
  }

  fun setEnableLogs(context: Context, enabled: Boolean) {
    prefs(context).edit().putBoolean(ENABLE_LOGS, enabled).apply()
    UlaqLog.enabled = enabled
  }

  fun syncLogging(context: Context) {
    UlaqLog.enabled = prefs(context).getBoolean(ENABLE_LOGS, false)
  }

  fun isLogsEnabled(context: Context): Boolean {
    return prefs(context).getBoolean(ENABLE_LOGS, false)
  }

  fun setShowForegroundNotifications(context: Context, enabled: Boolean) {
    prefs(context).edit().putBoolean(SHOW_FOREGROUND_NOTIFICATIONS, enabled).apply()
  }

  fun showForegroundNotifications(context: Context): Boolean {
    return prefs(context).getBoolean(SHOW_FOREGROUND_NOTIFICATIONS, true)
  }

  fun setForegroundOptions(context: Context, options: UlaqForegroundOptions) {
    val editor = prefs(context).edit()
      .putBoolean(SHOW_FOREGROUND_NOTIFICATIONS, options.enabled)
      .putBoolean(FOREGROUND_SOUND, options.sound)
    val channelId = options.channelId?.trim()?.takeIf { it.isNotEmpty() }
    if (channelId != null) {
      editor.putString(FOREGROUND_CHANNEL_ID, channelId)
    } else {
      editor.remove(FOREGROUND_CHANNEL_ID)
    }
    val channelName = options.channelName?.trim()?.takeIf { it.isNotEmpty() }
    if (channelName != null) {
      editor.putString(FOREGROUND_CHANNEL_NAME, channelName)
    } else {
      editor.remove(FOREGROUND_CHANNEL_NAME)
    }
    val iconRes = options.smallIconResId?.takeIf { it != 0 }
    if (iconRes != null) {
      editor.putInt(FOREGROUND_SMALL_ICON, iconRes)
    } else {
      editor.remove(FOREGROUND_SMALL_ICON)
    }
    editor.apply()
  }

  fun foregroundOptions(context: Context): UlaqForegroundOptions {
    val store = prefs(context)
    val icon = store.getInt(FOREGROUND_SMALL_ICON, 0)
    return UlaqForegroundOptions(
      enabled = store.getBoolean(SHOW_FOREGROUND_NOTIFICATIONS, true),
      sound = store.getBoolean(FOREGROUND_SOUND, true),
      channelId = store.getString(FOREGROUND_CHANNEL_ID, null)?.trim()?.takeIf { it.isNotEmpty() },
      channelName = store.getString(FOREGROUND_CHANNEL_NAME, null)?.trim()?.takeIf { it.isNotEmpty() },
      smallIconResId = if (icon != 0) icon else null,
    )
  }

  /// Collects device and host-app metadata directly from Android OS APIs.
  fun collectNativeDeviceFields(context: Context): UlaqDeviceFields {
    val app = context.applicationContext
    val pkgInfo = try {
      val pm = app.packageManager
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0))
      } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(app.packageName, 0)
      }
    } catch (_: Exception) {
      null
    }

    val appVersionCode = pkgInfo?.let {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        it.longVersionCode.toString()
      } else {
        @Suppress("DEPRECATION")
        it.versionCode.toString()
      }
    }?.takeIf { it.isNotEmpty() } ?: "1"

    val appVersion = pkgInfo?.versionName?.trim()?.takeIf { it.isNotEmpty() } ?: "1.0.0"
    val debugMode = (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    val osVersion = Build.VERSION.RELEASE?.trim()?.takeIf { it.isNotEmpty() } ?: "unknown"
    val brand = Build.MANUFACTURER?.trim()?.takeIf { it.isNotEmpty() }
      ?: Build.BRAND?.trim()?.takeIf { it.isNotEmpty() }
      ?: "Android"
    val model = Build.MODEL?.trim()?.takeIf { it.isNotEmpty() } ?: "Device"

    return UlaqDeviceFields(
      isEmulator = isRunningOnEmulator(),
      debugMode = debugMode,
      appVersionCode = appVersionCode,
      osVersion = osVersion,
      appVersion = appVersion,
      brand = brand,
      model = model,
    )
  }

  private fun isRunningOnEmulator(): Boolean {
    val fingerprint = Build.FINGERPRINT.orEmpty().lowercase()
    val model = Build.MODEL.orEmpty().lowercase()
    val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
    val brand = Build.BRAND.orEmpty().lowercase()
    val device = Build.DEVICE.orEmpty().lowercase()
    val product = Build.PRODUCT.orEmpty().lowercase()
    val hardware = Build.HARDWARE.orEmpty().lowercase()

    return fingerprint.startsWith("generic") ||
      fingerprint.startsWith("unknown") ||
      model.contains("google_sdk") ||
      model.contains("emulator") ||
      model.contains("android sdk built for x86") ||
      manufacturer.contains("genymotion") ||
      hardware.contains("goldfish") ||
      hardware.contains("ranchu") ||
      product.contains("sdk") ||
      product.contains("emulator") ||
      product.contains("simulator") ||
      (brand.startsWith("generic") && device.startsWith("generic"))
  }

  /// Persists device fields from hello so background receipts can reuse them.
  fun saveDeviceFields(context: Context, fields: UlaqDeviceFields) {
    prefs(context)
      .edit()
      .putBoolean(IS_EMULATOR, fields.isEmulator)
      .putBoolean(DEBUG_MODE, fields.debugMode)
      .putString(APP_VERSION_CODE, fields.appVersionCode)
      .putString(OS_VERSION, fields.osVersion)
      .putString(APP_VERSION, fields.appVersion)
      .putString(BRAND, fields.brand)
      .putString(MODEL, fields.model)
      .apply()
  }

  /// Resolves device fields by merging native OS metadata with any persisted overrides.
  fun deviceFields(context: Context): UlaqDeviceFields {
    val native = collectNativeDeviceFields(context)
    val store = prefs(context)
    return UlaqDeviceFields(
      isEmulator = if (store.contains(IS_EMULATOR)) store.getBoolean(IS_EMULATOR, native.isEmulator) else native.isEmulator,
      debugMode = if (store.contains(DEBUG_MODE)) store.getBoolean(DEBUG_MODE, native.debugMode) else native.debugMode,
      appVersionCode = store.getString(APP_VERSION_CODE, null)?.trim()?.takeIf { it.isNotEmpty() } ?: native.appVersionCode,
      osVersion = store.getString(OS_VERSION, null)?.trim()?.takeIf { it.isNotEmpty() } ?: native.osVersion,
      appVersion = store.getString(APP_VERSION, null)?.trim()?.takeIf { it.isNotEmpty() } ?: native.appVersion,
      brand = store.getString(BRAND, null)?.trim()?.takeIf { it.isNotEmpty() } ?: native.brand,
      model = store.getString(MODEL, null)?.trim()?.takeIf { it.isNotEmpty() } ?: native.model,
    )
  }

  @Synchronized
  fun isReceiptSent(
    context: Context,
    nid: String,
    status: Int,
    nowMs: Long = System.currentTimeMillis(),
  ): Boolean {
    return readSentReceipts(context, nowMs).containsKey("$nid:$status")
  }

  @Synchronized
  fun tryEnqueueReceipt(context: Context, item: UlaqPending): Boolean {
    if (item.kind != UlaqPending.KIND_RECEIPT) return false
    val nid = item.nid ?: return false
    val now = System.currentTimeMillis()
    val sent = readSentReceipts(context, now)
    val receiptKey = "$nid:${item.status}"
    if (sent.containsKey(receiptKey)) {
      return false
    }
    val existing = readPending(context).filter { now - it.at < PENDING_MAX_AGE_MS }
    if (existing.any { it.sameAs(item) }) {
      return false
    }
    val list = existing.toMutableList()
    list.add(item)
    while (list.size > MAX_PENDING) list.removeAt(0)
    writePending(context, list)
    UlaqLog.d("enqueued pending ${item.kind} total=${list.size}")
    return true
  }

  @Synchronized
  fun markReceiptSent(
    context: Context,
    nid: String,
    status: Int,
    nowMs: Long = System.currentTimeMillis(),
  ) {
    val sent = readSentReceipts(context, nowMs)
    sent["$nid:$status"] = nowMs
    val entries = sent.entries
      .sortedByDescending { it.value }
      .take(MAX_SENT_RECEIPTS)
    val obj = JSONObject()
    for ((k, ts) in entries) {
      obj.put(k, ts)
    }
    prefs(context).edit().putString(SENT_RECEIPTS, obj.toString()).apply()
  }

  private fun readSentReceipts(context: Context, nowMs: Long): MutableMap<String, Long> {
    val raw = prefs(context).getString(SENT_RECEIPTS, null) ?: return mutableMapOf()
    return try {
      val obj = JSONObject(raw)
      val out = mutableMapOf<String, Long>()
      val keys = obj.keys()
      while (keys.hasNext()) {
        val key = keys.next()
        val ts = obj.optLong(key, 0L)
        if (ts > 0L && nowMs - ts < PENDING_MAX_AGE_MS) {
          out[key] = ts
        }
      }
      out
    } catch (_: Exception) {
      mutableMapOf()
    }
  }

  @Synchronized
  fun enqueuePending(context: Context, item: UlaqPending) {
    val now = System.currentTimeMillis()
    val existing = readPending(context).filter { now - it.at < PENDING_MAX_AGE_MS }
    val match = existing.firstOrNull { it.sameAs(item) }
    val merged = if (match != null) item.copy(at = match.at) else item
    val list = existing.filterNot { it.sameAs(item) }.toMutableList()
    list.add(merged)
    while (list.size > MAX_PENDING) list.removeAt(0)
    writePending(context, list)
    UlaqLog.d("enqueued pending ${item.kind} total=${list.size}")
  }

  @Synchronized
  fun removePending(context: Context, item: UlaqPending) {
    val now = System.currentTimeMillis()
    val list = readPending(context).filter { now - it.at < PENDING_MAX_AGE_MS && !it.sameAs(item) }
    writePending(context, list)
  }

  @Synchronized
  fun drainPending(context: Context): List<UlaqPending> {
    val now = System.currentTimeMillis()
    val list = readPending(context).filter { now - it.at < PENDING_MAX_AGE_MS }
    writePending(context, list)
    return list
  }

  private fun readPending(context: Context): List<UlaqPending> {
    val raw = prefs(context).getString(PENDING_QUEUE, null) ?: return emptyList()
    return try {
      val array = JSONArray(raw)
      (0 until array.length()).map { UlaqPending.fromJson(array.getJSONObject(it)) }
    } catch (_: Exception) {
      emptyList()
    }
  }

  private fun writePending(context: Context, list: List<UlaqPending>) {
    val array = JSONArray()
    list.forEach { array.put(it.toJson()) }
    prefs(context).edit().putString(PENDING_QUEUE, array.toString()).apply()
  }

  fun projectId(context: Context): String? {
    return prefs(context).getString(PROJECT_ID, null)?.trim()?.takeIf { it.isNotEmpty() }
  }

  fun statsKey(context: Context): String? {
    return prefs(context).getString(STATS_KEY, null)?.trim()?.takeIf { it.isNotEmpty() }
  }

  /// Fixed stats API base URL.
  fun baseUrl(): String = DEFAULT_BASE_URL

  fun resolveClientId(context: Context): String {
    val prefs = prefs(context)
    val existing = prefs.getString(CLIENT_ID, null)?.trim()
    if (!existing.isNullOrEmpty()) {
      val lower = existing.lowercase()
      if (lower != existing) {
        prefs.edit().putString(CLIENT_ID, lower).apply()
      }
      return lower
    }

    val created = UUID.randomUUID().toString().lowercase()
    prefs.edit().putString(CLIENT_ID, created).apply()
    return created
  }

  fun recordHelloSent(context: Context, hash: String, nowMs: Long = System.currentTimeMillis()) {
    prefs(context)
      .edit()
      .putString(HELLO_HASH, hash)
      .putLong(HELLO_SENT_AT, nowMs)
      .apply()
  }

  fun isHelloFresh(context: Context, hash: String, nowMs: Long = System.currentTimeMillis()): Boolean {
    val store = prefs(context)
    val savedHash = store.getString(HELLO_HASH, null)?.trim()
    if (savedHash.isNullOrEmpty() || savedHash != hash) return false
    val sentAt = store.getLong(HELLO_SENT_AT, 0L)
    if (sentAt <= 0L) return false
    val elapsed = nowMs - sentAt
    return elapsed in 0L until HELLO_TTL_MS
  }

  fun isReady(context: Context): Boolean {
    return projectId(context) != null && statsKey(context) != null
  }
}

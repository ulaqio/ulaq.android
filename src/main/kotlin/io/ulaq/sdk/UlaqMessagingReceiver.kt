package io.ulaq.sdk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.firebase.messaging.RemoteMessage
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/// Native FCM receive hook:
/// 1. Silently cancels delivered tray notifications on `ulaq_action = "cancel"`.
/// 2. Optionally displays incoming notification pushes while the app is in the
///    foreground (matching FCM background presentation, default enabled).
/// 3. Posts delivered receipts when `data.nid` is set.
class UlaqMessagingReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    UlaqConfig.syncLogging(context)
    UlaqLog.d("receiver.onReceive action=${intent.action}")

    val extras = intent.extras
    if (extras == null) {
      UlaqLog.w("receiver skip: extras=null")
      return
    }

    // Ignore Firebase Analytics notification dismiss/event wrapped intents.
    @Suppress("DEPRECATION")
    if (intent.getParcelableExtra<Intent>("wrapped_intent") != null) {
      UlaqLog.d("receiver skip: wrapped_intent event")
      return
    }

    val messageType = intent.getStringExtra("message_type")
    if (messageType != null && messageType != "gcm") {
      UlaqLog.d("receiver skip: message_type=$messageType")
      return
    }

    val remoteMessage = try {
      RemoteMessage(extras)
    } catch (error: Exception) {
      UlaqLog.e("receiver parse failed: ${error.message}", error)
      return
    }

    val data = remoteMessage.data

    // Handle Ulaq silent recall command without emitting a delivered receipt.
    if (UlaqNotifications.isCancelAction(data)) {
      val (tag, cancelNid) = UlaqNotifications.parseCancelTarget(data)
      UlaqNotifications.cancel(context, tag = tag, nid = cancelNid)
      return
    }

    val shouldShowForeground =
      remoteMessage.notification != null &&
        UlaqConfig.showForegroundNotifications(context) &&
        UlaqNotifications.isAppForeground(context)
    val hasNid = !data["nid"].isNullOrBlank()

    UlaqLog.d(
      "receiver dataKeys=${data.keys} nid=${data["nid"]} " +
        "foregroundDisplay=$shouldShowForeground ready=${UlaqConfig.isReady(context)}",
    )

    if (!hasNid && !shouldShowForeground) {
      return
    }

    val taskCount = (if (hasNid) 1 else 0) + (if (shouldShowForeground) 1 else 0)
    val remaining = AtomicInteger(taskCount)
    val finished = AtomicBoolean(false)
    val pending = goAsync()
    val completeTask = {
      if (remaining.decrementAndGet() <= 0 && finished.compareAndSet(false, true)) {
        UlaqLog.d("receiver goAsync finished")
        pending.finish()
      }
    }

    if (shouldShowForeground) {
      UlaqNotifications.showForegroundAsync(context, remoteMessage, completeTask)
    }

    if (hasNid) {
      try {
        UlaqClient.receiptFromData(context, data, UlaqClient.STATUS_DELIVERED, completeTask)
      } catch (error: Exception) {
        UlaqLog.e("receiver dispatch failed: ${error.message}", error)
        completeTask()
      }
    }
  }
}

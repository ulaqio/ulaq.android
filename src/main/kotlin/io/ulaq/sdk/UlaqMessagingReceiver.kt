package io.ulaq.sdk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.firebase.messaging.RemoteMessage
import java.util.concurrent.atomic.AtomicBoolean

/// Native FCM receive hook. Posts delivered when `data.nid` is set.
class UlaqMessagingReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    UlaqConfig.syncLogging(context)
    UlaqLog.d("receiver.onReceive action=${intent.action}")

    val extras = intent.extras
    if (extras == null) {
      UlaqLog.w("receiver skip: extras=null")
      return
    }

    val data = try {
      RemoteMessage(extras).data
    } catch (error: Exception) {
      UlaqLog.e("receiver parse failed: ${error.message}", error)
      return
    }

    UlaqLog.d("receiver dataKeys=${data.keys} nid=${data["nid"]} ready=${UlaqConfig.isReady(context)}")

    if (data.isEmpty()) {
      UlaqLog.w("receiver skip: data empty")
      return
    }

    // Keep the process alive until the POST completes, ensuring finish() fires exactly once.
    val pending = goAsync()
    val finished = AtomicBoolean(false)
    val finishOnce = {
      if (finished.compareAndSet(false, true)) {
        UlaqLog.d("receiver goAsync finished")
        pending.finish()
      }
    }

    try {
      UlaqClient.receiptFromData(context, data, UlaqClient.STATUS_DELIVERED, finishOnce)
    } catch (error: Exception) {
      UlaqLog.e("receiver dispatch failed: ${error.message}", error)
      finishOnce()
    }
  }
}

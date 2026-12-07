package com.example.ulaqdemo

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import io.ulaq.sdk.UlaqClient

/**
 * Sample Activity showing notification open tracking and userId identify/logout.
 */
class DemoMainActivity : AppCompatActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    handlePushIntent(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handlePushIntent(intent)
  }

  fun onUserSignedIn(userId: String) {
    UlaqClient.identify(applicationContext, userId)
  }

  fun onUserSignedOut() {
    UlaqClient.logout(applicationContext)
  }

  private fun handlePushIntent(intent: Intent?) {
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

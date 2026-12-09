package com.example.ulaqdemo

import android.app.Application
import com.google.firebase.messaging.FirebaseMessaging
import io.ulaq.sdk.UlaqClient

/**
 * Sample Application setup showing initialization, token sync, and topic subscription.
 */
class DemoApplication : Application() {
  override fun onCreate() {
    super.onCreate()

    val clientId = UlaqClient.init(
      context = applicationContext,
      projectId = "YOUR_PROJECT_ID",
      statsKey = "YOUR_STATS_KEY",
      isTestDevice = true, // Set to BuildConfig.DEBUG in production
      enableLogs = true,   // Set to BuildConfig.DEBUG in production
    )

    if (UlaqClient.isFidEnabled(applicationContext)) {
      // Firebase BoM 35+ FID mode (AndroidManifest: firebase_messaging_installation_id_enabled=true)
      // FID is delivered asynchronously to FirebaseMessagingService.onRegistered(installationId).
      FirebaseMessaging.getInstance().register()
    } else {
      // Legacy FCM registration token flow during Google's migration window.
      @Suppress("DEPRECATION")
      FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
        UlaqClient.syncRegistration(context = applicationContext, token = token)
      }
    }

    FirebaseMessaging.getInstance().subscribeToTopic("news")
  }
}

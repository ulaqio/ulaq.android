package io.ulaq.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UlaqNotificationsTest {
  @Test
  fun detectsCancelActionCaseInsensitively() {
    assertTrue(UlaqNotifications.isCancelAction(mapOf("ulaq_action" to "cancel")))
    assertTrue(UlaqNotifications.isCancelAction(mapOf("ulaq_action" to " CANCEL ")))
    assertFalse(UlaqNotifications.isCancelAction(mapOf("ulaq_action" to "open")))
    assertFalse(UlaqNotifications.isCancelAction(mapOf("nid" to "abc-123")))
    assertFalse(UlaqNotifications.isCancelAction(emptyMap()))
  }

  @Test
  fun parsesCancelTagAndNidWithFallback() {
    val (tag1, nid1) = UlaqNotifications.parseCancelTarget(
      mapOf(
        "ulaq_action" to "cancel",
        "ulaq_cancel_tag" to "tag_123",
        "ulaq_cancel_nid" to "nid_456",
      ),
    )
    assertEquals("tag_123", tag1)
    assertEquals("nid_456", nid1)

    val (tag2, nid2) = UlaqNotifications.parseCancelTarget(
      mapOf(
        "ulaq_action" to "cancel",
        "nid" to "legacy_nid",
      ),
    )
    assertNull(tag2)
    assertEquals("legacy_nid", nid2)
  }

  @Test
  fun resolvesTagPreferringNotificationTagThenNid() {
    assertEquals("tag_from_fcm", UlaqNotifications.resolveTag("tag_from_fcm", "nid_1"))
    assertEquals("nid_1", UlaqNotifications.resolveTag("   ", "nid_1"))
    assertEquals("nid_1", UlaqNotifications.resolveTag(null, "nid_1"))
    assertTrue(UlaqNotifications.resolveTag(null, null).startsWith("Ulaq-Notification:"))
  }

  @Test
  fun validatesNidMatchingBackendRegex() {
    assertTrue(UlaqClient.isValidNid("haber-123_abc"))
    assertTrue(UlaqClient.isValidNid("order.42:v1"))
    assertFalse(UlaqClient.isValidNid(""))
    assertFalse(UlaqClient.isValidNid("bad nid!"))
    assertFalse(UlaqClient.isValidNid("../escape"))
    assertFalse(UlaqClient.isValidNid("a".repeat(129)))
  }

  @Test
  fun enforcesHttpsOnlyImageUrlsAndBoundedSampleSize() {
    assertTrue(UlaqNotifications.isAllowedImageUrl("https://cdn.ulaq.io/images/a.jpg"))
    assertFalse(UlaqNotifications.isAllowedImageUrl("http://cdn.ulaq.io/images/a.jpg"))
    assertFalse(UlaqNotifications.isAllowedImageUrl("file:///etc/passwd"))
    assertFalse(UlaqNotifications.isAllowedImageUrl("javascript:alert(1)"))
    assertFalse(UlaqNotifications.isAllowedImageUrl("https://"))

    assertEquals(1, UlaqNotifications.calculateInSampleSize(800, 400))
    assertEquals(2, UlaqNotifications.calculateInSampleSize(2048, 1024))
    assertEquals(4, UlaqNotifications.calculateInSampleSize(4096, 2048))
  }

  @Test
  fun filtersReservedIntentExtraPrefixes() {
    assertTrue(UlaqNotifications.isReservedExtraKey("ulaq.notification"))
    assertTrue(UlaqNotifications.isReservedExtraKey("google.message_id"))
    assertTrue(UlaqNotifications.isReservedExtraKey("android.intent.extra.TEXT"))
    assertTrue(UlaqNotifications.isReservedExtraKey("gcm.n.title"))
    assertFalse(UlaqNotifications.isReservedExtraKey("nid"))
    assertFalse(UlaqNotifications.isReservedExtraKey("articleId"))
  }

  @Test
  fun foregroundOptionsDefaultsAreGeneric() {
    val opts = UlaqForegroundOptions()
    assertTrue(opts.enabled)
    assertTrue(opts.sound)
    assertNull(opts.channelId)
    assertNull(opts.channelName)
    assertNull(opts.smallIconResId)
  }
}

package io.ulaq.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UlaqHmacTest {
  @Test
  fun sha256HexMatchesStandardVector() {
    assertEquals(
      "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
      UlaqHmac.sha256Hex(""),
    )
    assertEquals(
      "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
      UlaqHmac.sha256Hex("hello"),
    )
  }

  @Test
  fun isFidDistinguishesValidFidsFromLegacyTokensAndGarbage() {
    assertTrue(UlaqClient.isFid("dK3x9aB2cE4fG5hI6jK7lM"))
    assertTrue(UlaqClient.isFid("  c0_9-aB2cE4fG5hI6jK7lM  "))
    assertTrue(UlaqClient.isFid("cqQdF_tJux8"))
    assertTrue(UlaqClient.isFid("  A0_9-bC2dE4  "))
    assertFalse(UlaqClient.isFid("aK3x9aB2cE4fG5hI6jK7lM"))
    assertFalse(UlaqClient.isFid("short-random-token-123"))
    assertFalse(UlaqClient.isFid("dK3x9aB2cE4fG5hI6jK7lM:APA91b" + "x".repeat(120)))
  }

  @Test
  fun extractNidFromPayloadJsonHandlesDirectAndNestedData() {
    assertEquals("haber-1187081", UlaqClient.extractNidFromPayloadJson("""{"nid":"haber-1187081","type":"news"}"""))
    assertEquals("ilan-87233", UlaqClient.extractNidFromPayloadJson("""{"data":{"nid":" ilan-87233 "}}"""))
    assertEquals(null, UlaqClient.extractNidFromPayloadJson("""{"type":"news"}"""))
    assertEquals(null, UlaqClient.extractNidFromPayloadJson("""{"nid":"bad nid!"}"""))
    assertEquals(null, UlaqClient.extractNidFromPayloadJson("not-json"))
    assertEquals(null, UlaqClient.extractNidFromPayloadJson(null))
  }
}

package io.ulaq.sdk

import org.junit.Assert.assertEquals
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
}

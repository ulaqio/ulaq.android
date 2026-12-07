package io.ulaq.sdk

import android.util.Base64
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/// HMAC-SHA256 signing for the stats API.
internal object UlaqHmac {
  fun signature(
    method: String,
    pathAndQuery: String,
    unixSeconds: Long,
    body: String,
    key: String,
  ): String {
    val canonical = listOf(
      method.uppercase(),
      pathAndQuery,
      unixSeconds.toString(),
      body,
    ).joinToString("\n")

    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    val digest = mac.doFinal(canonical.toByteArray(Charsets.UTF_8))
    return Base64.encodeToString(digest, Base64.NO_WRAP)
  }

  /// Lowercase hex SHA-256 digest of UTF-8 [input].
  fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
      .digest(input.toByteArray(Charsets.UTF_8))
    val sb = StringBuilder(digest.size * 2)
    for (b in digest) {
      sb.append(String.format(java.util.Locale.US, "%02x", b))
    }
    return sb.toString()
  }
}

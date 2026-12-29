package com.aegisvault.app.login

import com.aegisvault.app.crypto.MemoryWipe
import java.net.URLDecoder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class TotpAlgorithm(val label: String, val macName: String) {
  SHA1("SHA1", "HmacSHA1"),
  SHA256("SHA256", "HmacSHA256"),
  SHA512("SHA512", "HmacSHA512"),
}

/** Settings for time-based login codes (RFC 6238). [secret] is Base32 without spaces or padding. */
data class TotpConfig(
  val secret: String,
  val algorithm: TotpAlgorithm = TotpAlgorithm.SHA1,
  val digits: Int = 6,
  val periodSeconds: Int = 30,
) {
  // Never let the secret reach a log line.
  override fun toString(): String = "TotpConfig(hidden)"
}

object Totp {
  private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
  private const val MAX_SECRET_CHARS = 256

  fun code(config: TotpConfig, epochMs: Long): String? {
    val key = decodeBase32(config.secret) ?: return null
    try {
      var counter = Math.floorDiv(epochMs / 1000, config.periodSeconds.toLong())
      val message = ByteArray(8)
      for (i in 7 downTo 0) {
        message[i] = counter.toByte()
        counter = counter shr 8
      }
      val mac = Mac.getInstance(config.algorithm.macName)
      mac.init(SecretKeySpec(key, config.algorithm.macName))
      val hash = mac.doFinal(message)
      val offset = hash.last().toInt() and 0x0F
      val number = ((hash[offset].toInt() and 0x7F) shl 24) or
        ((hash[offset + 1].toInt() and 0xFF) shl 16) or
        ((hash[offset + 2].toInt() and 0xFF) shl 8) or
        (hash[offset + 3].toInt() and 0xFF)
      var modulus = 1
      repeat(config.digits) { modulus *= 10 }
      return (number % modulus).toString().padStart(config.digits, '0')
    } finally {
      MemoryWipe.zero(key)
    }
  }

  fun secondsLeft(config: TotpConfig, epochMs: Long): Int =
    config.periodSeconds - Math.floorMod(epochMs / 1000, config.periodSeconds.toLong()).toInt()

  /** Accepts a setup key as websites show it, or a whole `otpauth://totp/` link. Null if unusable. */
  fun parse(input: String): TotpConfig? {
    val text = input.trim()
    if (!text.startsWith("otpauth:", ignoreCase = true)) return normalSecret(text)?.let { TotpConfig(it) }
    if (!text.startsWith("otpauth://totp/", ignoreCase = true)) return null
    val params = HashMap<String, String>()
    for (part in text.substringAfter('?', "").substringBefore('#').split('&')) {
      val name = part.substringBefore('=').lowercase()
      if (name.isEmpty()) continue
      val value = try {
        URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
      } catch (_: IllegalArgumentException) {
        return null
      }
      if (params.put(name, value) != null) return null
    }
    val secret = normalSecret(params["secret"] ?: return null) ?: return null
    val algorithm = when (val name = params["algorithm"]) {
      null -> TotpAlgorithm.SHA1
      else -> TotpAlgorithm.entries.firstOrNull { it.label.equals(name.replace("-", ""), ignoreCase = true) } ?: return null
    }
    val digits = params["digits"]?.let { it.toIntOrNull() ?: return null } ?: 6
    val period = params["period"]?.let { it.toIntOrNull() ?: return null } ?: 30
    if (digits !in 6..8 || period !in 10..300) return null
    return TotpConfig(secret, algorithm, digits, period)
  }

  /** The stored form: just the key when everything is standard, otherwise a full link. */
  fun format(config: TotpConfig): String =
    if (config == TotpConfig(config.secret)) {
      config.secret
    } else {
      "otpauth://totp/AegisVault?secret=${config.secret}&algorithm=${config.algorithm.label}" +
        "&digits=${config.digits}&period=${config.periodSeconds}"
    }

  private fun normalSecret(raw: String): String? {
    val cleaned = raw.filterNot { it.isWhitespace() || it == '-' }.trimEnd('=').uppercase(java.util.Locale.ROOT)
    if (cleaned.length !in 8..MAX_SECRET_CHARS) return null
    val bytes = decodeBase32(cleaned) ?: return null
    MemoryWipe.zero(bytes)
    return cleaned
  }

  internal fun decodeBase32(text: String): ByteArray? {
    // These lengths can't come from whole bytes, so a character is missing.
    if (text.isEmpty() || text.length % 8 in intArrayOf(1, 3, 6)) return null
    val out = ByteArray(text.length * 5 / 8)
    var buffer = 0
    var bits = 0
    var next = 0
    for (c in text) {
      val value = BASE32.indexOf(c)
      if (value < 0) {
        MemoryWipe.zero(out)
        return null
      }
      buffer = ((buffer shl 5) or value) and 0xFFF
      bits += 5
      if (bits >= 8) {
        bits -= 8
        out[next++] = (buffer shr bits).toByte()
      }
    }
    return out
  }
}

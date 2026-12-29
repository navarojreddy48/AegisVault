package com.aegisvault.app.login

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** Finds a QR code in one camera picture, in memory and offline. */
class QrReader {
  private val reader = QRCodeReader()
  private val hints = mapOf(DecodeHintType.TRY_HARDER to true)

  /** [gray] holds brightness values, one byte per pixel, in rows of [rowStride] bytes. Null if there is no readable code. */
  fun read(gray: ByteArray, rowStride: Int, width: Int, height: Int): String? {
    if (width <= 0 || height <= 0 || rowStride < width || gray.size < rowStride.toLong() * (height - 1) + width) return null
    // The last row may be shorter than the others.
    val rows = if (gray.size.toLong() >= rowStride.toLong() * height) gray else gray.copyOf(rowStride * height)
    val source = PlanarYUVLuminanceSource(rows, rowStride, height, 0, 0, width, height, false)
    // Websites in dark mode may show light squares on a dark background.
    for (picture in listOf(source, source.invert())) {
      try {
        return reader.decode(BinaryBitmap(HybridBinarizer(picture)), hints).text
      } catch (_: ReaderException) {
        // No code in this one.
      } finally {
        reader.reset()
      }
    }
    return null
  }
}

/** What a website's two-step sign-in QR code holds. */
class ScannedLoginCode(val config: TotpConfig, val website: String, val account: String) {
  override fun toString(): String = "ScannedLoginCode(hidden)"

  companion object {
    /** Null unless [text] is a time-based login code. */
    fun from(text: String): ScannedLoginCode? {
      val link = text.trim()
      if (!link.startsWith("otpauth://totp/", ignoreCase = true)) return null
      val config = Totp.parse(link) ?: return null
      val label = decode(link.substring("otpauth://totp/".length).substringBefore('?').substringBefore('#'))
      val issuer = link.substringAfter('?', "").substringBefore('#').split('&')
        .firstOrNull { it.startsWith("issuer=", ignoreCase = true) }?.substringAfter('=')?.let(::decode).orEmpty()
      return ScannedLoginCode(
        config,
        website = clean(issuer.ifBlank { label.substringBefore(':', "") }),
        account = clean(label.substringAfter(':')),
      )
    }

    // Unlike in the settings after "?", a plus sign here is really a plus, as in me+shop@example.com.
    private fun decode(value: String): String = try {
      java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
      ""
    }

    private fun clean(value: String) = value.filterNot(Char::isISOControl).trim().take(100)
  }
}

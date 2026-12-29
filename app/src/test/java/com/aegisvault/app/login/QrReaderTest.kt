package com.aegisvault.app.login

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrReaderTest {
  private val link = "otpauth://totp/Example%20Shop:someone.long@example.com?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ" +
    "&issuer=Example%20Shop&algorithm=SHA1&digits=6&period=30"
  private val width = 960
  private val height = 720

  /** A camera-like picture: the code on a plain wall, with row padding, noise, and a turn. */
  private fun picture(text: String, stride: Int, turns: Int = 0, dark: Int = 30, light: Int = 220): ByteArray {
    val size = 420
    val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val noise = Random(7)
    val out = ByteArray(stride * height)
    for (y in 0 until height) for (x in 0 until width) {
      var u = x - 250
      var v = y - 140
      repeat(turns) { val t = u; u = v; v = size - 1 - t }
      val black = u in 0 until size && v in 0 until size && code[u, v]
      out[y * stride + x] = ((if (black) dark else light) + noise.nextInt(17) - 8).coerceIn(0, 255).toByte()
    }
    return out
  }

  @Test
  fun codesAreReadHoweverTheyAreHeldOrColoured() {
    val reader = QrReader()
    for (turns in 0..3) assertEquals(link, reader.read(picture(link, width, turns), width, width, height))
    assertEquals(link, reader.read(picture(link, 1024), 1024, width, height))
    assertEquals(link, reader.read(picture(link, 1024).copyOf(1024 * (height - 1) + width), 1024, width, height))
    assertEquals("faint", link, reader.read(picture(link, width, dark = 90, light = 150), width, width, height))
    assertEquals("dark mode", link, reader.read(picture(link, width, dark = 220, light = 30), width, width, height))
  }

  @Test
  fun picturesWithoutACodeGiveNothing() {
    val reader = QrReader()
    assertNull(reader.read(ByteArray(width * height) { 120 }, width, width, height))
    assertNull(reader.read(ByteArray(width * height).also(Random(1)::nextBytes), width, width, height))
    assertNull(reader.read(ByteArray(10), width, width, height))
    assertNull(reader.read(ByteArray(0), 0, 0, 0))
  }

  @Test
  fun onlyTimeBasedLoginCodesAreAccepted() {
    val scanned = checkNotNull(ScannedLoginCode.from(link))
    assertEquals("Example Shop", scanned.website)
    assertEquals("someone.long@example.com", scanned.account)
    assertEquals("GitHub", ScannedLoginCode.from("otpauth://totp/GitHub:me?secret=GEZDGNBVGY3TQOJQ")?.website)
    val bare = checkNotNull(ScannedLoginCode.from("otpauth://totp/me%0A?secret=GEZDGNBVGY3TQOJQ"))
    assertEquals(listOf("", "me"), listOf(bare.website, bare.account))
    for (bad in listOf("", "GEZDGNBVGY3TQOJQ", "https://example.com", "otpauth://hotp/x?secret=GEZDGNBVGY3TQOJQ&counter=1",
      "otpauth-migration://offline?data=abc", "otpauth://totp/x?secret=!!")) {
      assertNull(bad, ScannedLoginCode.from(bad))
    }
  }
}

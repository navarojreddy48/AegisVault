package com.aegisvault.app.vault

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

enum class SupportedImportType(
  val mimeType: String,
  val itemType: VaultItemType,
) {
  PDF("application/pdf", VaultItemType.DOCUMENT),
  JPEG("image/jpeg", VaultItemType.IMAGE),
  PNG("image/png", VaultItemType.IMAGE),
  WEBP("image/webp", VaultItemType.IMAGE),
  PLAIN_TEXT("text/plain", VaultItemType.DOCUMENT),
}

/**
 * Verifies allowed import file types using file content signatures rather than trusting
 * the reported MIME type or file extension alone.
 */
object FileSignatureValidator {
  private val PDF_MAGIC = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D) // "%PDF-"
  private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
  private val PNG_MAGIC = byteArrayOf(
    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
  )
  private val RIFF_MAGIC = byteArrayOf(0x52, 0x49, 0x46, 0x46) // "RIFF"
  private val WEBP_MAGIC = byteArrayOf(0x57, 0x45, 0x42, 0x50) // "WEBP"

  // Common disallowed binary headers to prevent spoofing plain text.
  private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
  private val ELF_MAGIC = byteArrayOf(0x7F, 0x45, 0x4C, 0x46)
  private val MZ_MAGIC = byteArrayOf(0x4D, 0x5A)
  private val GIF_MAGIC = byteArrayOf(0x47, 0x49, 0x46, 0x38)
  private val BMP_MAGIC = byteArrayOf(0x42, 0x4D)

  fun normalizeMimeType(rawMime: String?): String? {
    if (rawMime.isNullOrBlank()) return null
    val base = rawMime.substringBefore(';').trim().lowercase()
    return when {
      base.isEmpty() -> null
      base == "image/jpg" || base == "image/pjpeg" -> "image/jpeg"
      base == "application/x-pdf" -> "application/pdf"
      else -> base
    }
  }

  /**
   * Returns the verified [SupportedImportType] or `null` if the content is unsupported or
   * conflicts with a declared specific MIME type.
   */
  fun verify(
    prefix: ByteArray,
    prefixLength: Int,
    reportedMimeType: String?,
  ): SupportedImportType? {
    val len = prefixLength.coerceIn(0, prefix.size)
    val normalizedMime = normalizeMimeType(reportedMimeType)

    val detectedBinary = detectBinarySignature(prefix, len)
    if (detectedBinary != null) {
      // Reject if the source explicitly declared a different allowed MIME type.
      if (normalizedMime != null &&
        normalizedMime != "application/octet-stream" &&
        normalizedMime != detectedBinary.mimeType
      ) {
        return null
      }
      return detectedBinary
    }

    // If the source claims to be PDF/JPEG/PNG/WebP, reject because the magic bytes did not match.
    if (normalizedMime == SupportedImportType.PDF.mimeType ||
      normalizedMime == SupportedImportType.JPEG.mimeType ||
      normalizedMime == SupportedImportType.PNG.mimeType ||
      normalizedMime == SupportedImportType.WEBP.mimeType
    ) {
      return null
    }

    // Plain text is allowed only when reported as text/plain (or unspecified/octet-stream with
    // non-empty valid UTF-8 text and no binary signatures).
    val explicitlyText = normalizedMime == SupportedImportType.PLAIN_TEXT.mimeType
    val unspecifiedMime = normalizedMime == null || normalizedMime == "application/octet-stream"
    if (!explicitlyText && !unspecifiedMime) {
      return null
    }

    if (len == 0) {
      return if (explicitlyText) SupportedImportType.PLAIN_TEXT else null
    }

    if (hasDisallowedBinarySignature(prefix, len)) {
      return null
    }

    return if (looksLikeValidUtf8PlainText(prefix, len)) {
      SupportedImportType.PLAIN_TEXT
    } else {
      null
    }
  }

  fun isPlainTextChunkValid(chunk: ByteArray, offset: Int, length: Int): Boolean {
    val end = offset + length
    for (i in offset until end) {
      val b = chunk[i].toInt() and 0xFF
      if (b == 0x00) return false
      if (b < 0x20 && b != 0x09 && b != 0x0A && b != 0x0D && b != 0x0C) {
        return false
      }
    }
    return true
  }

  private fun detectBinarySignature(bytes: ByteArray, len: Int): SupportedImportType? {
    if (startsWith(bytes, len, PDF_MAGIC)) return SupportedImportType.PDF
    if (startsWith(bytes, len, JPEG_MAGIC)) return SupportedImportType.JPEG
    if (startsWith(bytes, len, PNG_MAGIC)) return SupportedImportType.PNG
    if (len >= 12 &&
      startsWith(bytes, len, RIFF_MAGIC) &&
      matchesAt(bytes, len, 8, WEBP_MAGIC)
    ) {
      return SupportedImportType.WEBP
    }
    return null
  }

  private fun hasDisallowedBinarySignature(bytes: ByteArray, len: Int): Boolean {
    return startsWith(bytes, len, ZIP_MAGIC) ||
      startsWith(bytes, len, ELF_MAGIC) ||
      startsWith(bytes, len, MZ_MAGIC) ||
      startsWith(bytes, len, GIF_MAGIC) ||
      startsWith(bytes, len, BMP_MAGIC)
  }

  private fun looksLikeValidUtf8PlainText(bytes: ByteArray, len: Int): Boolean {
    if (!isPlainTextChunkValid(bytes, 0, len)) return false

    // Skip UTF-8 BOM if present.
    val startOffset = if (len >= 3 &&
      bytes[0] == 0xEF.toByte() &&
      bytes[1] == 0xBB.toByte() &&
      bytes[2] == 0xBF.toByte()
    ) {
      3
    } else {
      0
    }
    if (startOffset >= len) return true

    // Trim up to 3 trailing continuation bytes in case the prefix cut a multi-byte UTF-8 char.
    var decodeEnd = len
    if (len >= VaultConstants.IMPORT_SNIFF_BYTES) {
      var trimmed = 0
      while (decodeEnd > startOffset && trimmed < 3 && (bytes[decodeEnd - 1].toInt() and 0xC0) == 0x80) {
        decodeEnd--
        trimmed++
      }
      if (decodeEnd > startOffset && (bytes[decodeEnd - 1].toInt() and 0xC0) == 0xC0) {
        decodeEnd--
      }
    }

    val decoder = Charsets.UTF_8.newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
      decoder.decode(ByteBuffer.wrap(bytes, startOffset, decodeEnd - startOffset))
      true
    } catch (_: CharacterCodingException) {
      false
    }
  }

  private fun startsWith(bytes: ByteArray, len: Int, prefix: ByteArray): Boolean =
    matchesAt(bytes, len, 0, prefix)

  private fun matchesAt(bytes: ByteArray, len: Int, offset: Int, target: ByteArray): Boolean {
    if (len < offset + target.size) return false
    for (i in target.indices) {
      if (bytes[offset + i] != target[i]) return false
    }
    return true
  }
}

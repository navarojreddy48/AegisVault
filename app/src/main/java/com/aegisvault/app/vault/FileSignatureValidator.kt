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
  HEIC("image/heic", VaultItemType.IMAGE),
  PLAIN_TEXT("text/plain", VaultItemType.DOCUMENT),
  MP4("video/mp4", VaultItemType.VIDEO),
  MOV("video/quicktime", VaultItemType.VIDEO),
  THREE_GP("video/3gpp", VaultItemType.VIDEO),
  WEBM("video/webm", VaultItemType.VIDEO),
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
  private val FTYP_MAGIC = byteArrayOf(0x66, 0x74, 0x79, 0x70) // "ftyp"
  private val EBML_MAGIC = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())

  private const val EBML_ID_DOC_TYPE = 0x4282L
  private const val MAX_DOC_TYPE_BYTES = 64L

  // Still photos. Image sequences ("hevc", "msf1") and AVIF are not supported.
  private val HEIC_BRANDS = setOf("heic", "heix", "heim", "heis")
  private val AVIF_BRANDS = setOf("avif", "avis")
  private val DISALLOWED_IMAGE_BRANDS = setOf(
    "heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs",
    "avif", "avis", "mif1", "msf1", "miaf", "j2ki", "j2is", "jp2 ",
  )
  private val DISALLOWED_AUDIO_BRANDS = setOf(
    "M4A ", "M4B ", "M4P ", "mp4a", "3ga ", "f4a ", "f4b ",
  )
  private val GENERIC_ISOBMFF_BRANDS = setOf(
    "isom", "iso2", "iso3", "iso4", "iso5", "iso6", "iso7", "iso8", "iso9",
    "mp41", "mp42",
  )
  private val EXPLICIT_MP4_VIDEO_BRANDS = setOf(
    "avc1", "mmp4", "M4V ", "M4VP", "M4VH", "MSNV", "f4v ", "mp71",
  )
  private val MP4_VIDEO_BRANDS = GENERIC_ISOBMFF_BRANDS + EXPLICIT_MP4_VIDEO_BRANDS
  private val MOV_VIDEO_BRANDS = setOf("qt  ")
  private val THREE_GP_VIDEO_BRANDS = setOf(
    "3gp1", "3gp2", "3gp3", "3gp4", "3gp5", "3gp6", "3gp7", "3gp8", "3gp9",
    "3g2a", "3g2b", "3g2c", "3ge6", "3ge7", "3gg6", "3gr6", "3gs6",
  )
  private val ISO_BMFF_VIDEO_TYPES = setOf(
    SupportedImportType.MP4,
    SupportedImportType.MOV,
    SupportedImportType.THREE_GP,
  )
  private val ISO_BMFF_VIDEO_MIME_TYPES = ISO_BMFF_VIDEO_TYPES.map { it.mimeType }.toSet()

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
      base == "image/heif" -> "image/heic"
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
      // Reject if the source explicitly declared an incompatible MIME type.
      // MP4, MOV, and 3GP share one ISO BMFF container format, so accept any of those
      // three reported types when the content is detected as any of the three, and
      // store the detected type.
      val compatibleIsoBmffVideo =
        detectedBinary in ISO_BMFF_VIDEO_TYPES && normalizedMime in ISO_BMFF_VIDEO_MIME_TYPES
      if (normalizedMime != null &&
        normalizedMime != "application/octet-stream" &&
        normalizedMime != detectedBinary.mimeType &&
        !compatibleIsoBmffVideo
      ) {
        return null
      }
      return detectedBinary
    }

    // If the source claims a binary media/document format, reject because the magic bytes did not match.
    if (normalizedMime == SupportedImportType.PDF.mimeType ||
      normalizedMime == SupportedImportType.JPEG.mimeType ||
      normalizedMime == SupportedImportType.PNG.mimeType ||
      normalizedMime == SupportedImportType.WEBP.mimeType ||
      normalizedMime == SupportedImportType.HEIC.mimeType ||
      normalizedMime == SupportedImportType.MP4.mimeType ||
      normalizedMime == SupportedImportType.MOV.mimeType ||
      normalizedMime == SupportedImportType.THREE_GP.mimeType ||
      normalizedMime == SupportedImportType.WEBM.mimeType
    ) {
      return null
    }

    // Never allow a malformed/unrecognized ftyp or EBML container to fall through as plain text.
    if (isFtypBox(prefix, len) || startsWith(prefix, len, EBML_MAGIC)) {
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
    if (isFtypBox(bytes, len)) return detectIsoBmff(bytes, len)
    if (startsWith(bytes, len, EBML_MAGIC)) return detectWebmVideo(bytes, len)
    return null
  }

  private fun isFtypBox(bytes: ByteArray, len: Int): Boolean =
    len >= 8 && matchesAt(bytes, len, 4, FTYP_MAGIC)

  private fun detectIsoBmff(bytes: ByteArray, len: Int): SupportedImportType? {
    if (len < 16) return null
    val boxSize32 = readUint32Be(bytes, 0)
    val headerSize: Long
    val boxSize: Long
    if (boxSize32 == 1L) {
      if (len < 24) return null
      boxSize = readInt64Be(bytes, 8)
      headerSize = 16L
    } else if (boxSize32 == 0L) {
      // ftyp extending to EOF is malformed.
      return null
    } else {
      boxSize = boxSize32
      headerSize = 8L
    }

    // Require room for major_brand (4B) + minor_version (4B) and full box within sniff buffer.
    val minBoxSize = headerSize + 8L
    if (boxSize < minBoxSize || boxSize > len.toLong()) return null
    val compatStart = (headerSize + 8L).toInt()
    val boxEnd = boxSize.toInt()
    if ((boxEnd - compatStart) % 4 != 0) return null

    val majorBrand = readFourCc(bytes, headerSize.toInt()) ?: return null
    if (majorBrand in HEIC_BRANDS || majorBrand == "mif1") {
      val brands = (compatStart until boxEnd step 4).map { readFourCc(bytes, it) ?: return null } + majorBrand
      return if (brands.any { it in HEIC_BRANDS } && brands.none { it in AVIF_BRANDS }) SupportedImportType.HEIC else null
    }
    if (majorBrand in DISALLOWED_IMAGE_BRANDS || majorBrand in DISALLOWED_AUDIO_BRANDS) {
      return null
    }

    val compatibleBrands = ArrayList<String>((boxEnd - compatStart) / 4)
    var pos = compatStart
    while (pos + 4 <= boxEnd) {
      val brand = readFourCc(bytes, pos) ?: return null
      if (brand in DISALLOWED_IMAGE_BRANDS) return null
      compatibleBrands.add(brand)
      pos += 4
    }

    val hasExplicitVideoCompat = compatibleBrands.any {
      it in EXPLICIT_MP4_VIDEO_BRANDS || it in MOV_VIDEO_BRANDS || it in THREE_GP_VIDEO_BRANDS
    }
    val hasDisallowedAudioCompat = compatibleBrands.any { it in DISALLOWED_AUDIO_BRANDS }

    return when {
      majorBrand in MOV_VIDEO_BRANDS -> SupportedImportType.MOV
      majorBrand in THREE_GP_VIDEO_BRANDS -> SupportedImportType.THREE_GP
      majorBrand in EXPLICIT_MP4_VIDEO_BRANDS -> SupportedImportType.MP4
      majorBrand in GENERIC_ISOBMFF_BRANDS -> {
        if (hasDisallowedAudioCompat && !hasExplicitVideoCompat) {
          return null
        }
        when {
          compatibleBrands.any { it in EXPLICIT_MP4_VIDEO_BRANDS } -> SupportedImportType.MP4
          compatibleBrands.any { it in THREE_GP_VIDEO_BRANDS } -> SupportedImportType.THREE_GP
          compatibleBrands.any { it in MOV_VIDEO_BRANDS } -> SupportedImportType.MOV
          else -> SupportedImportType.MP4
        }
      }
      else -> null
    }
  }

  private fun detectWebmVideo(bytes: ByteArray, len: Int): SupportedImportType? {
    if (len < 6) return null
    val headerSizeVint = readEbmlVint(bytes, offset = 4, limit = len, maskMarker = true) ?: return null
    if (headerSizeVint.isUnknownSize || headerSizeVint.value <= 0L) return null
    val headerStart = headerSizeVint.nextOffset
    if (headerSizeVint.value > (len - headerStart).toLong()) return null
    val headerEnd = headerStart + headerSizeVint.value.toInt()

    var pos = headerStart
    var foundDocType: String? = null
    while (pos < headerEnd) {
      val idVint = readEbmlVint(bytes, offset = pos, limit = headerEnd, maskMarker = false) ?: return null
      val sizeVint = readEbmlVint(bytes, offset = idVint.nextOffset, limit = headerEnd, maskMarker = true) ?: return null
      if (sizeVint.isUnknownSize || sizeVint.value < 0L) return null
      val dataStart = sizeVint.nextOffset
      if (sizeVint.value > (headerEnd - dataStart).toLong()) return null
      val dataEnd = dataStart + sizeVint.value.toInt()

      if (idVint.value == EBML_ID_DOC_TYPE) {
        if (foundDocType != null || sizeVint.value <= 0L || sizeVint.value > MAX_DOC_TYPE_BYTES) {
          return null
        }
        val docTypeBytes = bytes.copyOfRange(dataStart, dataEnd)
        if (docTypeBytes.any { it.toInt() !in 0x20..0x7E }) {
          return null
        }
        foundDocType = String(docTypeBytes, Charsets.US_ASCII)
      }
      pos = dataEnd
    }

    return if (pos == headerEnd && foundDocType == "webm") {
      SupportedImportType.WEBM
    } else {
      null
    }
  }

  private data class EbmlVint(
    val value: Long,
    val nextOffset: Int,
    val isUnknownSize: Boolean,
  )

  private fun readEbmlVint(bytes: ByteArray, offset: Int, limit: Int, maskMarker: Boolean): EbmlVint? {
    if (offset >= limit) return null
    val first = bytes[offset].toInt() and 0xFF
    if (first == 0) return null
    val maxLen = if (maskMarker) 8 else 4
    var mask = 0x80
    var vintLen = 1
    while (vintLen <= maxLen && (first and mask) == 0) {
      mask = mask ushr 1
      vintLen++
    }
    if (vintLen > maxLen || offset + vintLen > limit) return null

    var value = if (maskMarker) (first and (mask - 1)).toLong() else first.toLong()
    var allOnes = maskMarker && (first and (mask - 1)) == (mask - 1)
    for (i in 1 until vintLen) {
      val b = bytes[offset + i].toInt() and 0xFF
      if (b != 0xFF) allOnes = false
      value = (value shl 8) or b.toLong()
    }
    return EbmlVint(value = value, nextOffset = offset + vintLen, isUnknownSize = allOnes)
  }

  private fun readFourCc(bytes: ByteArray, offset: Int): String? {
    val chars = CharArray(4)
    for (i in 0 until 4) {
      val b = bytes[offset + i].toInt() and 0xFF
      if (b !in 0x20..0x7E) return null
      chars[i] = b.toChar()
    }
    return String(chars)
  }

  private fun readUint32Be(bytes: ByteArray, offset: Int): Long {
    return ((bytes[offset].toLong() and 0xFFL) shl 24) or
      ((bytes[offset + 1].toLong() and 0xFFL) shl 16) or
      ((bytes[offset + 2].toLong() and 0xFFL) shl 8) or
      (bytes[offset + 3].toLong() and 0xFFL)
  }

  private fun readInt64Be(bytes: ByteArray, offset: Int): Long {
    var result = 0L
    for (i in 0 until 8) {
      result = (result shl 8) or (bytes[offset + i].toLong() and 0xFFL)
    }
    return result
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

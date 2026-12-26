package com.aegisvault.app.ui.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.aegisvault.app.vault.VaultConstants
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.FileDescriptor
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Decodes images strictly from in-memory bytes without any disk cache, applying power-of-two
 * sampling and dimension capping so large images cannot exhaust process memory.
 */
object InMemoryImageDecoder {
  fun decodeSampled(
    bytes: ByteArray,
    maxDimensionPx: Int = VaultConstants.MAX_IMAGE_DECODE_DIMENSION_PX,
    applyExif: Boolean = true,
  ): Bitmap? {
    val bitmap = try {
      decodeWithoutOrientation(bytes, maxDimensionPx)
    } catch (_: OutOfMemoryError) {
      null // A small file can claim a huge picture. Show it as unreadable.
    } ?: return null
    val matrix = (if (applyExif) exifMatrix(bytes) else null) ?: return bitmap
    return try {
      Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
        if (it !== bitmap) bitmap.recycle()
      }
    } catch (_: OutOfMemoryError) {
      bitmap
    }
  }

  /** Phone cameras often store photos sideways and note the turn in EXIF. */
  private fun exifMatrix(bytes: ByteArray): Matrix? {
    val isJpeg = bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
    if (!isJpeg) return null
    val orientation = try {
      ExifInterface(ByteArrayInputStream(bytes))
        .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: Exception) {
      return null
    }
    return Matrix().apply {
      when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
        else -> return null
      }
    }
  }

  private fun decodeWithoutOrientation(bytes: ByteArray, maxDimensionPx: Int): Bitmap? {
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply {
      inJustDecodeBounds = true
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    while (sampleSize < (1 shl 29) &&
      (bounds.outWidth / sampleSize > maxDimensionPx * 2 ||
        bounds.outHeight / sampleSize > maxDimensionPx * 2)
    ) {
      sampleSize *= 2
    }

    val decodeOpts = BitmapFactory.Options().apply {
      inSampleSize = sampleSize
      inPreferredConfig = Bitmap.Config.ARGB_8888
      inMutable = false
    }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null

    val maxSide = max(decoded.width, decoded.height)
    if (maxSide <= maxDimensionPx) {
      return decoded
    }

    val scale = maxDimensionPx.toFloat() / maxSide.toFloat()
    val targetW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
    val targetH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
    return try {
      val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
      if (scaled !== decoded) {
        decoded.recycle()
      }
      scaled
    } catch (_: OutOfMemoryError) {
      decoded.recycle()
      null
    }
  }
}

enum class PdfOpenError {
  ENCRYPTED_PDF,
  MALFORMED_PDF,
  EMPTY_PDF,
  MEMORY_FILE_FAILED,
}

sealed class PdfSessionResult {
  data class Success(val session: InMemoryPdfSession) : PdfSessionResult()
  data class Failure(val error: PdfOpenError) : PdfSessionResult()
}

/**
 * Holds a [PdfRenderer] backed strictly by an anonymous Linux memfd (`Os.memfd_create`).
 * Plaintext PDF bytes never touch cacheDir, filesDir, or any filesystem path.
 *
 * Keeps only nearby pages cached in memory (`[current - 1, current + 1]`) and recycles
 * bitmaps immediately upon eviction or [close].
 */
class InMemoryPdfSession private constructor(
  private val pfd: ParcelFileDescriptor,
  private val renderer: PdfRenderer,
) : Closeable {
  private val lock = Any()
  private var closed = false
  private val pageCache = LinkedHashMap<Int, Bitmap>(4, 0.75f, false)

  val pageCount: Int get() = synchronized(lock) { if (closed) 0 else renderer.pageCount }

  fun renderPageAndEvictFar(
    targetIndex: Int,
    maxDimensionPx: Int = VaultConstants.MAX_PDF_RENDER_DIMENSION_PX,
  ): Bitmap? = synchronized(lock) {
    if (closed || targetIndex !in 0 until renderer.pageCount) return null

    // Evict and recycle any cached pages outside [target - 1, target + 1].
    val iterator = pageCache.entries.iterator()
    while (iterator.hasNext()) {
      val (idx, bmp) = iterator.next()
      if (idx < targetIndex - 1 || idx > targetIndex + 1) {
        iterator.remove()
        if (!bmp.isRecycled) {
          bmp.recycle()
        }
      }
    }

    pageCache[targetIndex]?.let { existing ->
      if (!existing.isRecycled) return existing
      pageCache.remove(targetIndex)
    }

    return try {
      renderer.openPage(targetIndex).use { page ->
        val srcW = page.width.coerceAtLeast(1)
        val srcH = page.height.coerceAtLeast(1)
        val maxSrc = max(srcW, srcH)
        val scale = maxDimensionPx.toFloat() / maxSrc.toFloat()
        val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
        val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        pageCache[targetIndex] = bitmap
        bitmap
      }
    } catch (_: OutOfMemoryError) {
      null
    } catch (_: IllegalStateException) {
      null
    } catch (_: SecurityException) {
      null
    }
  }

  override fun close() {
    synchronized(lock) {
      if (closed) return
      closed = true
      pageCache.values.forEach { bmp ->
        if (!bmp.isRecycled) {
          bmp.recycle()
        }
      }
      pageCache.clear()
      try {
        renderer.close()
      } catch (_: IllegalStateException) {
        // Already closed.
      }
      try {
        pfd.close()
      } catch (_: IOException) {
        // Best-effort close.
      }
    }
  }

  companion object {
    fun open(pdfBytes: ByteArray): PdfSessionResult {
      if (pdfBytes.isEmpty()) return PdfSessionResult.Failure(PdfOpenError.EMPTY_PDF)
      var rawFd: FileDescriptor? = null
      var dupPfd: ParcelFileDescriptor? = null
      return try {
        rawFd = Os.memfd_create("aegis_pdf", 0)
        var offset = 0
        while (offset < pdfBytes.size) {
          val written = Os.write(rawFd, pdfBytes, offset, pdfBytes.size - offset)
          if (written <= 0) {
            closeQuietly(rawFd)
            return PdfSessionResult.Failure(PdfOpenError.MEMORY_FILE_FAILED)
          }
          offset += written
        }
        Os.lseek(rawFd, 0L, OsConstants.SEEK_SET)
        dupPfd = ParcelFileDescriptor.dup(rawFd)
        closeQuietly(rawFd)
        rawFd = null

        val renderer = PdfRenderer(dupPfd)
        if (renderer.pageCount <= 0) {
          renderer.close()
          dupPfd.close()
          return PdfSessionResult.Failure(PdfOpenError.EMPTY_PDF)
        }
        PdfSessionResult.Success(InMemoryPdfSession(dupPfd, renderer))
      } catch (_: SecurityException) {
        closeQuietly(rawFd)
        try {
          dupPfd?.close()
        } catch (_: IOException) {
        }
        PdfSessionResult.Failure(PdfOpenError.ENCRYPTED_PDF)
      } catch (_: IOException) {
        closeQuietly(rawFd)
        try {
          dupPfd?.close()
        } catch (_: IOException) {
        }
        PdfSessionResult.Failure(PdfOpenError.MALFORMED_PDF)
      } catch (_: ErrnoException) {
        closeQuietly(rawFd)
        try {
          dupPfd?.close()
        } catch (_: IOException) {
        }
        PdfSessionResult.Failure(PdfOpenError.MEMORY_FILE_FAILED)
      } catch (_: IllegalStateException) {
        closeQuietly(rawFd)
        try {
          dupPfd?.close()
        } catch (_: IOException) {
        }
        PdfSessionResult.Failure(PdfOpenError.MALFORMED_PDF)
      }
    }

    private fun closeQuietly(fd: FileDescriptor?) {
      if (fd == null) return
      try {
        Os.close(fd)
      } catch (_: ErrnoException) {
        // Ignore close errors.
      }
    }
  }
}

data class DecodedTextPreview(
  val text: String,
  val isTruncated: Boolean,
  val totalBytes: Int,
)

object BoundedUtf8TextDecoder {
  fun decode(
    bytes: ByteArray,
    maxDisplayBytes: Int = VaultConstants.MAX_TEXT_DISPLAY_BYTES,
  ): DecodedTextPreview? {
    val total = bytes.size
    val truncated = total > maxDisplayBytes
    var end = if (truncated) maxDisplayBytes else total

    // Avoid splitting a multi-byte UTF-8 sequence at the truncation boundary.
    if (truncated) {
      var trimmed = 0
      while (end > 0 && trimmed < 3 && (bytes[end - 1].toInt() and 0xC0) == 0x80) {
        end--
        trimmed++
      }
      if (end > 0 && (bytes[end - 1].toInt() and 0xC0) == 0xC0) {
        end--
      }
    }

    val decoder = Charsets.UTF_8.newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
      val text = decoder.decode(ByteBuffer.wrap(bytes, 0, end)).toString()
      DecodedTextPreview(
        text = text,
        isTruncated = truncated,
        totalBytes = total,
      )
    } catch (_: CharacterCodingException) {
      null
    }
  }
}

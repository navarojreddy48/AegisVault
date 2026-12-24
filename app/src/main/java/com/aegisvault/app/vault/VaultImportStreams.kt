package com.aegisvault.app.vault

import com.aegisvault.app.crypto.MemoryWipe
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal enum class StreamAbortReason {
  CANCELLED,
  VAULT_LOCKED,
  FILE_TOO_LARGE,
  UNSUPPORTED_TYPE,
  LOW_STORAGE,
}

/**
 * Streams an already-read header prefix followed directly by [delegate] without creating any
 * plaintext temporary file. Counts exact bytes read, enforces [maxBytes], checks cancellation
 * and vault lock state on every read, and validates subsequent chunks for plain text files.
 */
internal class VerifiedImportInputStream(
  private val prefix: ByteArray,
  private val prefixLength: Int,
  private val delegate: InputStream,
  private val maxBytes: Long,
  private val enforcePlainTextChunks: Boolean,
  private val isCancelled: () -> Boolean,
  private val isSessionActive: () -> Boolean,
  private val onBytesRead: (Long) -> Unit,
) : InputStream() {
  private var prefixPos: Int = 0
  private var totalBytesRead: Long = 0L
  private var lastReportedBytes: Long = 0L

  @Volatile
  var abortReason: StreamAbortReason? = null
    private set

  val bytesRead: Long get() = totalBytesRead

  override fun read(): Int {
    val single = ByteArray(1)
    val n = read(single, 0, 1)
    return if (n == -1) -1 else single[0].toInt() and 0xFF
  }

  override fun read(b: ByteArray, off: Int, len: Int): Int {
    checkAllowed()
    if (len == 0) return 0

    val readCount = if (prefixPos < prefixLength) {
      val toCopy = minOf(len, prefixLength - prefixPos)
      System.arraycopy(prefix, prefixPos, b, off, toCopy)
      prefixPos += toCopy
      toCopy
    } else {
      val n = delegate.read(b, off, len)
      if (n > 0 && enforcePlainTextChunks && !FileSignatureValidator.isPlainTextChunkValid(b, off, n)) {
        abortReason = StreamAbortReason.UNSUPPORTED_TYPE
        throw IOException("Unsupported content.")
      }
      n
    }

    if (readCount > 0) {
      totalBytesRead += readCount.toLong()
      if (totalBytesRead > maxBytes) {
        abortReason = StreamAbortReason.FILE_TOO_LARGE
        throw IOException("File exceeds maximum allowed size.")
      }
      if (totalBytesRead - lastReportedBytes >= PROGRESS_STEP_BYTES) {
        lastReportedBytes = totalBytesRead
        onBytesRead(totalBytesRead)
      }
    } else if (readCount == -1 && totalBytesRead != lastReportedBytes) {
      lastReportedBytes = totalBytesRead
      onBytesRead(totalBytesRead)
    }

    return readCount
  }

  override fun close() {
    MemoryWipe.zero(prefix)
    // Caller owns delegate lifecycle; do not double-close unexpectedly.
  }

  private fun checkAllowed() {
    if (!isSessionActive()) {
      abortReason = StreamAbortReason.VAULT_LOCKED
      throw IOException("Vault locked.")
    }
    if (isCancelled()) {
      abortReason = StreamAbortReason.CANCELLED
      throw IOException("Import cancelled.")
    }
  }

  private companion object {
    const val PROGRESS_STEP_BYTES = 128L * 1024L
  }
}

/**
 * Counts bytes written and prevents Tink's encrypting stream from closing the underlying
 * [java.io.FileOutputStream] before the caller calls `fd.sync()`.
 */
internal class CountingNonClosingOutputStream(
  private val delegate: OutputStream,
) : OutputStream() {
  var bytesWritten: Long = 0L
    private set

  override fun write(b: Int) {
    delegate.write(b)
    bytesWritten += 1L
  }

  override fun write(b: ByteArray, off: Int, len: Int) {
    delegate.write(b, off, len)
    bytesWritten += len.toLong()
  }

  override fun flush() {
    delegate.flush()
  }

  override fun close() {
    delegate.flush()
    // Intentionally do not close delegate so caller can fsync before closing.
  }
}

internal object ItemNameSanitizer {
  fun sanitize(rawName: String?, fallback: String): String {
    if (rawName.isNullOrBlank()) return fallback
    val baseName = rawName.substringAfterLast('/').substringAfterLast('\\')
    val filtered = buildString(baseName.length) {
      for (ch in baseName) {
        if (!ch.isISOControl()) {
          append(ch)
        }
      }
    }.trim()
    if (filtered.isEmpty() || filtered == "." || filtered == "..") {
      return fallback
    }
    return truncateUtf8(filtered, VaultConstants.MAX_ITEM_NAME_BYTES)
  }

  /**
   * Sanitizes note display titles by replacing `/` and `\` with `-` instead of discarding text
   * before separators. Imported file names continue using [sanitize].
   */
  fun sanitizeNoteTitle(rawTitle: String?, fallback: String): String {
    if (rawTitle.isNullOrBlank()) return fallback
    val filtered = buildString(rawTitle.length) {
      for (ch in rawTitle) {
        when {
          ch == '/' || ch == '\\' -> append('-')
          !ch.isISOControl() -> append(ch)
        }
      }
    }.trim()
    if (filtered.isEmpty() || filtered == "." || filtered == "..") {
      return fallback
    }
    return truncateUtf8(filtered, VaultConstants.MAX_ITEM_NAME_BYTES)
  }

  fun isValidRename(name: String): Boolean {
    val trimmed = name.trim()
    if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return false
    if (trimmed.contains('/') || trimmed.contains('\\')) return false
    if (trimmed.any { it.isISOControl() }) return false
    return trimmed.toByteArray(Charsets.UTF_8).size <= VaultConstants.MAX_ITEM_NAME_BYTES
  }

  private fun truncateUtf8(value: String, maxBytes: Int): String {
    var bytes = 0
    var i = 0
    while (i < value.length) {
      val codePoint = value.codePointAt(i)
      val charCount = Character.charCount(codePoint)
      val utf8Len = when {
        codePoint <= 0x7F -> 1
        codePoint <= 0x7FF -> 2
        codePoint <= 0xFFFF -> 3
        else -> 4
      }
      if (bytes + utf8Len > maxBytes) break
      bytes += utf8Len
      i += charCount
    }
    return value.substring(0, i).trim().ifEmpty { "Item" }
  }
}

internal object ByteSizeFormatter {
  fun format(bytes: Long): String {
    if (bytes < 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(java.util.Locale.US, "%.1f MB", mb)
  }
}

internal fun isLikelyLowStorageError(throwable: Throwable): Boolean {
  var current: Throwable? = throwable
  while (current != null) {
    val msg = current.message?.lowercase().orEmpty()
    if (msg.contains("enospc") || msg.contains("no space left") || msg.contains("disk full")) {
      return true
    }
    current = current.cause
  }
  return false
}

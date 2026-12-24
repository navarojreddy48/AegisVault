package com.aegisvault.app.vault

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object AtomicFileWriter {
  /**
   * Atomically writes [bytes] to [target]: writes a sibling temp file, calls fsync,
   * closes the stream, and renames over [target].
   */
  fun writeAtomically(target: File, bytes: ByteArray) {
    val parent = target.parentFile ?: throw IOException("Target has no parent directory.")
    if (!parent.exists() && !parent.mkdirs()) {
      throw IOException("Failed to create directory.")
    }
    val tempFile = File.createTempFile(".${target.name}.tmp.", "", parent)
    var moved = false
    try {
      FileOutputStream(tempFile).use { fos ->
        fos.write(bytes)
        fos.flush()
        fos.fd.sync()
      }
      try {
        Files.move(
          tempFile.toPath(),
          target.toPath(),
          StandardCopyOption.REPLACE_EXISTING,
          StandardCopyOption.ATOMIC_MOVE,
        )
      } catch (_: AtomicMoveNotSupportedException) {
        Files.move(
          tempFile.toPath(),
          target.toPath(),
          StandardCopyOption.REPLACE_EXISTING,
        )
      }
      moved = true
    } finally {
      if (!moved && tempFile.exists()) {
        tempFile.delete()
      }
    }
  }

  /**
   * Reads up to [maxBytes] from [file]. Rejects files exceeding [maxBytes] before allocating.
   */
  fun readBounded(file: File, maxBytes: Int): ByteArray? {
    if (!file.exists() || !file.isFile) return null
    val len = file.length()
    if (len < 0L || len > maxBytes.toLong()) return null
    val size = len.toInt()
    val result = ByteArray(size)
    FileInputStream(file).use { fis ->
      var offset = 0
      while (offset < size) {
        val read = fis.read(result, offset, size - offset)
        if (read == -1) return null
        offset += read
      }
      if (fis.read() != -1) return null
    }
    return result
  }
}

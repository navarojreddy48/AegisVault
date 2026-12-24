package com.aegisvault.app.platform

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import java.io.IOException
import java.io.OutputStream

/**
 * Opens an [OutputStream] that truncates any existing content so overwriting a longer file never
 * leaves stale trailing bytes behind.
 *
 * Tries mode `"wt"` first. If the provider rejects `"wt"`, falls back to opening a write
 * descriptor and explicitly truncating it to 0 bytes before returning a stream.
 */
internal fun openTruncatingOutputStream(
  contentResolver: ContentResolver,
  uri: Uri,
): OutputStream {
  try {
    val stream = contentResolver.openOutputStream(uri, "wt")
    if (stream != null) return stream
  } catch (_: IllegalArgumentException) {
    // Provider does not support "wt"; fall back to explicit ftruncate.
  } catch (_: UnsupportedOperationException) {
    // Provider does not support "wt"; fall back to explicit ftruncate.
  }

  val pfd = try {
    contentResolver.openFileDescriptor(uri, "w")
  } catch (e: IOException) {
    throw e
  } catch (_: Exception) {
    throw IOException("Unable to open destination file for truncation.")
  } ?: throw IOException("Unable to open destination file.")

  val stream = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
  return try {
    val channel = stream.channel
    channel.truncate(0L)
    if (channel.size() != 0L) {
      Os.ftruncate(pfd.fileDescriptor, 0L)
    }
    if (channel.size() != 0L) {
      throw IOException("Destination file could not be truncated.")
    }
    channel.position(0L)
    stream
  } catch (e: IOException) {
    try {
      stream.close()
    } catch (_: Exception) {
      // Ignore close error on failure path.
    }
    throw e
  } catch (_: Exception) {
    try {
      stream.close()
    } catch (_: Exception) {
      // Ignore close error on failure path.
    }
    throw IOException("Unable to truncate destination file.")
  }
}

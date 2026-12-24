package com.aegisvault.app.ui.viewer

import android.media.MediaDataSource
import com.aegisvault.app.crypto.MemoryWipe
import java.io.IOException

/**
 * Thread-safe, in-memory [MediaDataSource] backed strictly by a decrypted vault [ByteArray].
 *
 * - Never writes plaintext bytes to disk, cache, or temporary files.
 * - Strictly validates position/offset/size bounds and integer overflow.
 * - Throws [IOException] once closed instead of ever returning zeroed bytes as data.
 * - Guards [readAt], [getSize], and [close] under one lock so concurrent close/lock cannot crash
 *   or leak partially zeroed bytes to the media extractor.
 */
open class InMemoryVideoDataSource(
  bytes: ByteArray,
) : MediaDataSource() {
  private val lock = Any()
  private var data: ByteArray? = bytes
  private var closed: Boolean = false

  val isClosed: Boolean
    get() = synchronized(lock) { closed }

  override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
    synchronized(lock) {
      val bytes = data
      if (closed || bytes == null) {
        throw IOException("In-memory video data source is closed")
      }
      if (position < 0L || offset < 0 || size < 0) {
        throw IOException("Negative read bounds are not allowed")
      }
      if (offset.toLong() + size.toLong() > buffer.size.toLong()) {
        throw IOException("Read size exceeds destination buffer bounds")
      }
      if (size == 0) {
        return 0
      }
      val length = bytes.size.toLong()
      if (position >= length) {
        return -1
      }
      val remaining = length - position
      val count = minOf(size.toLong(), remaining).toInt()
      System.arraycopy(bytes, position.toInt(), buffer, offset, count)
      return count
    }
  }

  override fun getSize(): Long {
    synchronized(lock) {
      val bytes = data
      if (closed || bytes == null) {
        throw IOException("In-memory video data source is closed")
      }
      return bytes.size.toLong()
    }
  }

  override fun close() {
    synchronized(lock) {
      if (closed) return
      closed = true
      val bytes = data
      data = null
      if (bytes != null) {
        MemoryWipe.zero(bytes)
      }
    }
  }
}

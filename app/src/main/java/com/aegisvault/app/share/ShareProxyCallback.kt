package com.aegisvault.app.share

import android.content.Context
import android.os.ProxyFileDescriptorCallback
import android.system.ErrnoException
import android.system.OsConstants
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [ProxyFileDescriptorCallback] serving bytes strictly from [ShareGrantStore] for a single token.
 *
 * Extracted as its own class so random-access reads, EOF handling, expiry/revocation, and
 * concurrent-end races can be unit tested directly even where `openProxyFileDescriptor` is not
 * supported.
 */
class ShareProxyCallback(
  private val token: String,
  private val store: ShareGrantStore = ShareGrantStore,
  private val context: Context? = null,
) : ProxyFileDescriptorCallback() {
  private val released = AtomicBoolean(false)

  override fun onGetSize(): Long {
    if (released.get()) {
      throw ErrnoException("onGetSize", OsConstants.EIO)
    }
    return store.getSizeIfLive(token, context)
      ?: throw ErrnoException("onGetSize", OsConstants.EIO)
  }

  override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
    if (released.get()) {
      throw ErrnoException("onRead", OsConstants.EIO)
    }
    if (offset < 0L || size < 0 || size > data.size) {
      throw ErrnoException("onRead", OsConstants.EINVAL)
    }
    val read = store.readIfLive(token, offset, size, data, context)
    if (read == ShareGrantStore.READ_UNAVAILABLE) {
      throw ErrnoException("onRead", OsConstants.EIO)
    }
    return read
  }

  override fun onRelease() {
    // Release only this descriptor handle. Do NOT end the grant, because a receiving app may
    // close and reopen the URI multiple times before the 5-minute deadline.
    released.set(true)
  }
}

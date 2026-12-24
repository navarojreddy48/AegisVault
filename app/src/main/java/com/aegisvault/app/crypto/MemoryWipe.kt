package com.aegisvault.app.crypto

import java.io.ByteArrayOutputStream
import java.util.Arrays

/**
 * Best-effort memory wiping helpers.
 *
 * IMPORTANT: Zeroing arrays on the JVM is strictly best effort.
 * The garbage collector may relocate arrays, the JIT compiler may keep copies in registers,
 * immutable Strings (e.g., from java.text.Normalizer.normalize) cannot be overwritten in place,
 * and the OS may page memory to disk.
 */
object MemoryWipe {
  fun zero(vararg arrays: ByteArray?) {
    for (array in arrays) {
      if (array != null) {
        Arrays.fill(array, 0.toByte())
      }
    }
  }

  fun zero(array: CharArray?) {
    if (array != null) {
      Arrays.fill(array, '\u0000')
    }
  }

  inline fun <T> useBytes(bytes: ByteArray, block: (ByteArray) -> T): T {
    return try {
      block(bytes)
    } finally {
      zero(bytes)
    }
  }
}

/**
 * ByteArrayOutputStream that zeroes its internal buffer when reset, wiped, or closed.
 * Zeroing is best effort on the JVM.
 */
internal class WipeableByteArrayOutputStream(initialCapacity: Int = 1024) :
  ByteArrayOutputStream(initialCapacity) {

  fun wipeAndReset() {
    Arrays.fill(buf, 0.toByte())
    count = 0
  }

  override fun close() {
    wipeAndReset()
    super.close()
  }
}

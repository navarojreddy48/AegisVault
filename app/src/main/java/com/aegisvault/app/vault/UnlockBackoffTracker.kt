package com.aegisvault.app.vault

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.min

/**
 * Counts wrong passphrases and computes an increasing delay after 5 failures.
 *
 * The count (never the passphrase) is kept in [storeFile], so closing the app does not clear it.
 * After a restart the current delay starts again in full, which needs no trustworthy clock.
 *
 * IMPORTANT SECURITY NOTE:
 * This delay is strictly a client-side friction measure against casual on-device guessing.
 * It does NOT stop or slow down offline brute-force guessing against a copied vault file
 * (offline resistance comes from Argon2id and a strong passphrase).
 */
class UnlockBackoffTracker(
  private val storeFile: File? = null,
  private val clockMs: () -> Long,
) {
  var failedAttempts: Int = readStoredCount()
    private set

  private var lockedUntilElapsedMs: Long = clockMs() + delayFor(failedAttempts)

  @Synchronized
  fun remainingDelayMs(): Long {
    val now = clockMs()
    val remaining = lockedUntilElapsedMs - now
    return if (remaining > 0L) remaining else 0L
  }

  fun isCoolingDown(): Boolean = remainingDelayMs() > 0L

  @Synchronized
  fun recordFailure(): Long {
    failedAttempts = min(failedAttempts + 1, MAX_COUNT)
    storeFile?.let {
      try {
        AtomicFileWriter.writeAtomically(it, ByteBuffer.allocate(Int.SIZE_BYTES).putInt(failedAttempts).array())
      } catch (_: IOException) {
        // Storage is full or failing. The delay still applies until the app closes.
      }
    }
    val delayMs = delayFor(failedAttempts)
    if (delayMs > 0L) lockedUntilElapsedMs = clockMs() + delayMs
    return delayMs
  }

  @Synchronized
  fun reset() {
    failedAttempts = 0
    lockedUntilElapsedMs = clockMs()
    storeFile?.delete()
  }

  private fun delayFor(failures: Int): Long {
    if (failures <= FREE_ATTEMPTS) return 0L
    val exponent = min(failures - FREE_ATTEMPTS - 1, 5)
    return min(BASE_DELAY_MS shl exponent, MAX_DELAY_MS)
  }

  /** A missing or damaged file counts as no failures, so it can never lock the owner out. */
  private fun readStoredCount(): Int {
    val bytes = try {
      storeFile?.let { AtomicFileWriter.readBounded(it, Int.SIZE_BYTES) }
    } catch (_: IOException) {
      null
    }
    if (bytes == null || bytes.size != Int.SIZE_BYTES) return 0
    return ByteBuffer.wrap(bytes).int.coerceIn(0, MAX_COUNT)
  }

  private companion object {
    const val FREE_ATTEMPTS = 5
    const val BASE_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 60_000L
    const val MAX_COUNT = 1_000
  }
}

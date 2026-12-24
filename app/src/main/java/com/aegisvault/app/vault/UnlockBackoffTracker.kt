package com.aegisvault.app.vault

import kotlin.math.min

/**
 * Tracks failed unlock attempts in memory and computes an increasing UI delay after 5 failures.
 *
 * IMPORTANT SECURITY NOTE:
 * This delay is strictly a client-side friction measure against casual on-device guessing.
 * It does NOT stop or slow down offline brute-force guessing against a copied vault file
 * (offline resistance comes from Argon2id and a strong passphrase).
 */
class UnlockBackoffTracker(
  private val clockMs: () -> Long,
) {
  var failedAttempts: Int = 0
    private set

  private var lockedUntilElapsedMs: Long = 0L

  fun remainingDelayMs(): Long {
    val now = clockMs()
    val remaining = lockedUntilElapsedMs - now
    return if (remaining > 0L) remaining else 0L
  }

  fun isCoolingDown(): Boolean = remainingDelayMs() > 0L

  fun recordFailure(): Long {
    failedAttempts += 1
    if (failedAttempts <= FREE_ATTEMPTS) {
      return 0L
    }
    val exponent = min(failedAttempts - FREE_ATTEMPTS - 1, 5)
    val delayMs = min(BASE_DELAY_MS shl exponent, MAX_DELAY_MS)
    lockedUntilElapsedMs = clockMs() + delayMs
    return delayMs
  }

  fun reset() {
    failedAttempts = 0
    lockedUntilElapsedMs = 0L
  }

  private companion object {
    const val FREE_ATTEMPTS = 5
    const val BASE_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 60_000L
  }
}

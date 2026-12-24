package com.aegisvault.app.vault

enum class AutoLockTimeout(
  val minutes: Int,
  val durationMs: Long,
) {
  ONE_MINUTE(1, 60_000L),
  TWO_MINUTES(2, 120_000L),
  FIVE_MINUTES(5, 300_000L);

  companion object {
    val DEFAULT: AutoLockTimeout = TWO_MINUTES
  }
}

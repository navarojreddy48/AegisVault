package com.aegisvault.app.login

import java.security.SecureRandom

object PasswordGenerator {
  const val MIN_LENGTH = 12
  const val MAX_LENGTH = 64
  const val DEFAULT_LENGTH = 20

  // Characters that are easy to mix up (0/O, 1/l/I) are left out.
  private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
  private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
  private const val DIGITS = "23456789"
  private const val SYMBOLS = "!#$%&*+-=?@_"

  /** Always has at least one character of each kind, as many websites require. */
  fun generate(length: Int = DEFAULT_LENGTH, symbols: Boolean = true, random: SecureRandom = SecureRandom()): String {
    require(length in MIN_LENGTH..MAX_LENGTH)
    val groups = listOfNotNull(LOWER, UPPER, DIGITS, SYMBOLS.takeIf { symbols })
    val all = groups.joinToString("")
    // Trying again until every kind appears keeps all valid passwords equally likely.
    while (true) {
      val candidate = String(CharArray(length) { all[random.nextInt(all.length)] })
      if (groups.all { group -> candidate.any { it in group } }) return candidate
    }
  }
}

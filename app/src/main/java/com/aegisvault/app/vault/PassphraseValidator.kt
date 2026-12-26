package com.aegisvault.app.vault

import java.text.Normalizer

enum class PassphraseStrength {
  TOO_SHORT,
  COMMON_PASSWORD,
  MINIMUM_MET,
  GOOD,
  STRONG,
}

sealed class PassphraseValidationResult {
  data class Valid(val strength: PassphraseStrength) : PassphraseValidationResult()
  data object TooShort : PassphraseValidationResult()
  data object CommonPassword : PassphraseValidationResult()
}

object PassphraseValidator {
  private val COMMON_PASSWORDS: Set<String> = setOf(
    "password",
    "password1",
    "password12",
    "password123",
    "passw0rd",
    "passw0rd1",
    "12345678",
    "123456789",
    "1234567890",
    "12345678910",
    "87654321",
    "987654321",
    "0987654321",
    "11223344",
    "1q2w3e4r",
    "1q2w3e4r5t",
    "1qaz2wsx",
    "qwertyui",
    "qwertyuiop",
    "qwerty12",
    "qwerty123",
    "qwerty1234",
    "asdfghjk",
    "asdfghjkl",
    "zxcvbnm1",
    "abcdefgh",
    "abcd1234",
    "abc12345",
    "a1b2c3d4",
    "iloveyou",
    "iloveyou1",
    "sunshine",
    "princess",
    "football",
    "baseball",
    "superman",
    "trustno1",
    "welcome1",
    "welcome123",
    "letmein1",
    "letmein123",
    "changeme",
    "admin123",
    "admin1234",
    "computer",
    "internet",
    "whatever",
    "starwars",
    "pokemon1",
    "michelle",
    "jennifer",
    "liverpool",
    "chelsea1",
    "india123",
    "aegisvault",
    "aegisvault1",
    "blackbox",
    "fortress",
    "password1234",
    "password12345",
    "password123456",
    "passw0rd1234",
    "passw0rd12345",
    "123456789012",
    "1234567890123",
    "12345678901234",
    "qwertyuiop12",
    "qwertyuiopas",
    "qwerty123456",
    "letmein12345",
    "welcome12345",
    "iloveyou1234",
    "admin1234567",
    "administrator",
    "abcdefghijkl",
    "000000000000",
    "111111111111",
    "aaaaaaaaaaaa",
    "correcthorsebatterystaple",
    "trustno11234",
    "monkey123456",
    "dragon123456",
    "master123456",
    "superman1234",
    "changeme1234",
    "sunshine1234",
    "football1234",
    "baseball1234",
    "aegisvault12",
    "aegisvault123",
  )

  fun validate(passphrase: CharSequence): PassphraseValidationResult {
    // Do not trim: any characters including leading/trailing spaces are allowed.
    val codePointCount = Character.codePointCount(passphrase, 0, passphrase.length)
    if (codePointCount < VaultConstants.MIN_PASSPHRASE_LENGTH) {
      return PassphraseValidationResult.TooShort
    }

    val normalized = Normalizer.normalize(passphrase, Normalizer.Form.NFKC)
    val collapsed = normalized.lowercase().filterNot { it == ' ' || it == '-' || it == '_' }
    if (COMMON_PASSWORDS.contains(normalized.lowercase()) || COMMON_PASSWORDS.contains(collapsed)) {
      return PassphraseValidationResult.CommonPassword
    }
    if (collapsed.isNotEmpty() && collapsed.all { it == collapsed[0] }) {
      return PassphraseValidationResult.CommonPassword
    }

    val wordCount = normalized.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
    val strength = when {
      wordCount >= 5 && codePointCount >= 22 -> PassphraseStrength.STRONG
      codePointCount >= 20 || wordCount >= 4 -> PassphraseStrength.GOOD
      else -> PassphraseStrength.MINIMUM_MET
    }
    return PassphraseValidationResult.Valid(strength)
  }

  fun evaluateStrength(passphrase: CharSequence): PassphraseStrength {
    return when (val result = validate(passphrase)) {
      is PassphraseValidationResult.Valid -> result.strength
      PassphraseValidationResult.TooShort -> PassphraseStrength.TOO_SHORT
      PassphraseValidationResult.CommonPassword -> PassphraseStrength.COMMON_PASSWORD
    }
  }
}

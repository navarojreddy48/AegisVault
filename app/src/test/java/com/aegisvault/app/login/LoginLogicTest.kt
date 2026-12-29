package com.aegisvault.app.login

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginLogicTest {
  // The secrets of RFC 6238, appendix B, in Base32.
  private val sha1 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
  private val sha256 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA"
  private val sha512 =
    "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNA"

  @Test
  fun codesMatchThePublishedTestVectors() {
    val expected = mapOf(
      59L to listOf("94287082", "46119246", "90693936"),
      1111111109L to listOf("07081804", "68084774", "25091201"),
      1111111111L to listOf("14050471", "67062674", "99943326"),
      1234567890L to listOf("89005924", "91819424", "93441116"),
      2000000000L to listOf("69279037", "90698825", "38618901"),
      20000000000L to listOf("65353130", "77737706", "47863826"),
    )
    for ((seconds, codes) in expected) {
      val made = listOf(sha1 to TotpAlgorithm.SHA1, sha256 to TotpAlgorithm.SHA256, sha512 to TotpAlgorithm.SHA512)
        .map { (secret, algorithm) -> Totp.code(TotpConfig(secret, algorithm, digits = 8), seconds * 1000) }
      assertEquals(codes, made)
    }
    assertEquals("287082", Totp.code(TotpConfig(sha1), 59_000))
    assertEquals(1, Totp.secondsLeft(TotpConfig(sha1), 59_999))
    assertEquals(30, Totp.secondsLeft(TotpConfig(sha1), 60_000))
  }

  @Test
  fun setupKeysAreReadTheWayWebsitesShowThem() {
    assertEquals(TotpConfig(sha1), Totp.parse(" gezd gnbv-gy3t qojq gezd gnbv gy3t qojq "))
    assertEquals(
      TotpConfig(sha1, TotpAlgorithm.SHA256, 8, 60),
      Totp.parse("otpauth://totp/Shop:me%40x.com?secret=$sha1&issuer=Shop&algorithm=SHA256&digits=8&period=60"),
    )
    for (bad in listOf("", "hello", "12345678", "otpauth://hotp/x?secret=$sha1", "otpauth://totp/x", "otpauth://totp/x?secret=$sha1&digits=99",
      "otpauth://totp/x?secret=$sha1&secret=$sha1", "otpauth://totp/x?secret=$sha1&algorithm=MD5", "ABCDEFGHI")) {
      assertNull(bad, Totp.parse(bad))
    }
    for (config in listOf(TotpConfig(sha1), TotpConfig(sha512, TotpAlgorithm.SHA512, 7, 45))) {
      assertEquals(config, Totp.parse(Totp.format(config)))
    }
  }

  @Test
  fun loginsSurviveSavingExactly() {
    val entries = listOf(
      LoginEntry(),
      LoginEntry("me@example.com", " p:a\\ss \u0c05\"# ", "https://example.com/?a=b", TotpConfig(sha1), "line one\n\nNotes:\nPassword: x\n"),
      LoginEntry(totp = TotpConfig(sha256, TotpAlgorithm.SHA256, 8, 60)),
    )
    for (entry in entries) assertEquals(entry, LoginEntry.fromText(entry.toText()))
    assertNull(LoginEntry.fromText("just a note"))
    assertNull(LoginEntry.fromText(entries[1].toText().replace("Website: ", "Site: ")))
    assertFalse(entries[1].toString().contains("p:a"))
    assertFalse(TotpConfig(sha1).toString().contains(sha1))
  }

  @Test
  fun generatedPasswordsHaveEveryKindOfCharacter() {
    val made = List(300) { PasswordGenerator.generate(12) }
    assertEquals(300, made.toSet().size)
    assertTrue(made.all { p -> p.length == 12 && p.any(Char::isLowerCase) && p.any(Char::isUpperCase) && p.any(Char::isDigit) && p.any { !it.isLetterOrDigit() } })
    val plain = PasswordGenerator.generate(64, symbols = false)
    assertEquals(64, plain.length)
    assertTrue(plain.all(Char::isLetterOrDigit))
    assertTrue(made.none { p -> p.any { it in "0O1lI" } })
    assertNotNull(PasswordGenerator.generate())
  }
}

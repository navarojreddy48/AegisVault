package com.aegisvault.app.crypto

import com.aegisvault.app.crypto.selftest.CryptoSelfTestSuite
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoSelfTestUnitTest {

  private val engine = DefaultCryptoEngine()

  @Test
  fun allSelfTestChecksPass() {
    val result = CryptoSelfTestSuite.runAll(engine)
    val failures = result.checks.filterNot { it.passed || it.skipped }
    assertTrue(
      "Self-test failures: ${failures.joinToString { "${it.id}: ${it.detail}" }}",
      failures.isEmpty(),
    )
    assertEquals(25, result.checks.size)
    val bioCheck = result.checks.single { it.id == com.aegisvault.app.crypto.selftest.SelfTestId.BIOMETRIC_KEY_REQUIRES_AUTH }
    assertTrue("Check 24 must either pass on hardware or be explicitly skipped", bioCheck.passed || bioCheck.skipped)
    assertFalse("Check 24 cannot be both passed and skipped", bioCheck.passed && bioCheck.skipped)
    val fortressCheck = result.checks.single { it.id == com.aegisvault.app.crypto.selftest.SelfTestId.FORTRESS_HARDWARE_PROTECTION }
    assertTrue("Check 25 must either pass on hardware or be explicitly skipped", fortressCheck.passed || fortressCheck.skipped)
    assertFalse("Check 25 cannot be both passed and skipped", fortressCheck.passed && fortressCheck.skipped)
    assertTrue("Argon2 duration should be recorded", result.argon2DefaultDurationMs >= 0L)
  }

  @Test
  fun passphraseEnvelopeRoundTripAndNfkcNormalization() {
    val vmk = engine.generateVmk()
    val vaultId = engine.generateVaultId()
    val params = engine.generateArgon2Parameters()
    // U+212B (ANGSTROM SIGN) normalizes under NFKC to U+00C5 (LATIN CAPITAL LETTER A WITH RING ABOVE)
    val passComposed = charArrayOf('\u00C5', 'e', 'g', 'i', 's')
    val passAngstrom = charArrayOf('\u212B', 'e', 'g', 'i', 's')

    try {
      val sealResult = engine.sealVmkWithPassphrase(
        vmk = vmk,
        passphrase = passComposed,
        vaultId = vaultId,
        securityMode = SecurityMode.STANDARD,
        parameters = params,
      )
      assertTrue(sealResult is CryptoResult.Success)
      val envelope = (sealResult as CryptoResult.Success).value
      val encoded = envelope.encode()

      val decodedResult = PassphraseEnvelope.decode(encoded)
      assertTrue(decodedResult is CryptoResult.Success)
      val decoded = (decodedResult as CryptoResult.Success).value

      val openResult = engine.openVmkWithPassphrase(decoded, passAngstrom)
      assertTrue(openResult is CryptoResult.Success)
      val openedVmk = (openResult as CryptoResult.Success).value
      try {
        assertArrayEquals(vmk, openedVmk)
      } finally {
        MemoryWipe.zero(openedVmk)
      }

      // Trailing byte on encoded envelope must be rejected
      val withTrailing = encoded.copyOf(encoded.size + 1)
      assertTrue(PassphraseEnvelope.decode(withTrailing) is CryptoResult.Failure)

      // Wrong passphrase must fail closed
      val wrongPass = "wrong".toCharArray()
      try {
        assertTrue(engine.openVmkWithPassphrase(decoded, wrongPass) is CryptoResult.Failure)
      } finally {
        MemoryWipe.zero(wrongPass)
      }
    } finally {
      MemoryWipe.zero(vmk)
      MemoryWipe.zero(passComposed)
      MemoryWipe.zero(passAngstrom)
      params.wipeSalt()
    }
  }

  @Test
  fun associatedDataUsesLengthPrefixingAndSeparatesBoundaries() {
    val vaultA = "ab".toByteArray(Charsets.UTF_8)
    val objA = "c".toByteArray(Charsets.UTF_8)
    val vaultB = "a".toByteArray(Charsets.UTF_8)
    val objB = "bc".toByteArray(Charsets.UTF_8)

    val adA = AssociatedDataBuilder.build(
      AssociatedDataContext(
        purpose = AdPurpose.SMALL_DATA,
        vaultId = vaultA,
        securityMode = SecurityMode.STANDARD,
        objectId = objA,
      ),
    )
    val adB = AssociatedDataBuilder.build(
      AssociatedDataContext(
        purpose = AdPurpose.SMALL_DATA,
        vaultId = vaultB,
        securityMode = SecurityMode.STANDARD,
        objectId = objB,
      ),
    )
    assertFalse("Length prefixing must distinguish (ab,c) from (a,bc)", adA.contentEquals(adB))
  }

  @Test
  fun derivedVaultKeysAreDistinctAndWipedOnClose() {
    val vmk = engine.generateVmk()
    val keys = engine.deriveVaultKeys(vmk)
    try {
      assertEquals(32, keys.indexKey.size)
      assertEquals(32, keys.dekWrapKey.size)
      assertEquals(32, keys.backupManifestKey.size)
      assertFalse(keys.indexKey.contentEquals(keys.dekWrapKey))
      assertFalse(keys.indexKey.contentEquals(keys.backupManifestKey))
      assertFalse(keys.dekWrapKey.contentEquals(keys.backupManifestKey))
    } finally {
      keys.close()
      MemoryWipe.zero(vmk)
    }
    assertTrue(keys.indexKey.all { it == 0.toByte() })
    assertTrue(keys.dekWrapKey.all { it == 0.toByte() })
    assertTrue(keys.backupManifestKey.all { it == 0.toByte() })
  }

  @Test(expected = java.io.IOException::class)
  fun containsAnyMarkerFailsClosedOnUnreadableFile() {
    val missing = java.io.File(System.getProperty("java.io.tmpdir"), "aegis-missing-leak-scan-${System.nanoTime()}.bin")
    assertFalse(missing.exists())
    CryptoSelfTestSuite.containsAnyMarker(missing, listOf("secret".toByteArray(Charsets.UTF_8)))
  }
}

package com.aegisvault.app.crypto.selftest

import com.aegisvault.app.crypto.AdPurpose
import com.aegisvault.app.crypto.Argon2Parameters
import com.aegisvault.app.crypto.Argon2Primitive
import com.aegisvault.app.crypto.AssociatedDataBuilder
import com.aegisvault.app.crypto.AssociatedDataContext
import com.aegisvault.app.crypto.AndroidFortressKeyProvider
import com.aegisvault.app.crypto.BiometricKeyManager
import com.aegisvault.app.crypto.BiometricSelfTestProbeResult
import com.aegisvault.app.crypto.CryptoConstants
import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.CryptoErrorReason
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressSelfTestProbeResult
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.vault.AtomicFileWriter
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.SecureRandom
import kotlin.system.measureTimeMillis

enum class SelfTestId(val index: Int) {
  ARGON2ID_RFC9106(1),
  HKDF_RFC5869(2),
  ROUND_TRIPS(3),
  BIT_FLIPS(4),
  STRUCTURAL_TAMPERING(5),
  CONTEXT_AND_KEY_MISMATCH(6),
  ARGON2_BOUNDS(7),
  NON_DETERMINISM(8),
  VAULT_CORRECT_UNLOCK(9),
  VAULT_WRONG_PASSPHRASE(10),
  VAULT_RECOVERY_UNLOCK(11),
  VAULT_MISTYPED_RECOVERY(12),
  VAULT_PASSPHRASE_CHANGE(13),
  VAULT_MODIFIED_HEADER(14),
  VAULT_MODIFIED_INDEX(15),
  VAULT_IMPORT_DECRYPT_ROUND_TRIP(16),
  VAULT_INTERRUPTED_IMPORT_CONSISTENT(17),
  VAULT_NO_PLAINTEXT_LEAK_SCAN(18),
  VAULT_BACKUP_RESTORE_ROUND_TRIP(19),
  VAULT_BACKUP_WRONG_RECOVERY(20),
  VAULT_BACKUP_MODIFIED(21),
  VAULT_BACKUP_TRUNCATED_EXTENDED(22),
  VAULT_BACKUP_DUPLICATE_OBJECT_ID(23),
  BIOMETRIC_KEY_REQUIRES_AUTH(24),
  FORTRESS_HARDWARE_PROTECTION(25),
}

data class SelfTestCheckResult(
  val id: SelfTestId,
  val passed: Boolean,
  val detail: String,
  val skipped: Boolean = false,
)

data class SelfTestSuiteResult(
  val checks: List<SelfTestCheckResult>,
  val argon2DefaultDurationMs: Long,
) {
  // Skipped checks are shown as SKIPPED (never PASS) and do not fail the runnable suite.
  val allPassed: Boolean get() = checks.all { it.passed || it.skipped }
}

object CryptoSelfTestSuite {
  private const val EXACT_ONE_SEGMENT_PLAINTEXT =
    CryptoConstants.STREAM_CIPHERTEXT_SEGMENT_SIZE -
      CryptoConstants.STREAM_HEADER_SIZE_BYTES -
      CryptoConstants.STREAM_TAG_SIZE_BYTES // 1,048,520 bytes
  private const val FIVE_MB = 5 * 1024 * 1024

  fun runAll(
    engine: CryptoEngine = DefaultCryptoEngine(),
    appPrivateStorageRoots: List<File> = emptyList(),
  ): SelfTestSuiteResult {
    var argon2DurationMs = 0L

    val results = listOf(
      runCheck(SelfTestId.ARGON2ID_RFC9106) {
        val vectorDetail = checkArgon2idRfc9106()
        val samplePass = "AegisVault-SelfTest-Passphrase".toCharArray()
        val params = engine.generateArgon2Parameters()
        var derived: ByteArray? = null
        try {
          argon2DurationMs = measureTimeMillis {
            derived = engine.derivePassphraseKey(samplePass, params)
          }
          check(derived?.size == CryptoConstants.ARGON2_OUTPUT_SIZE_BYTES) {
            "Unexpected Argon2id output length."
          }
        } finally {
          MemoryWipe.zero(samplePass)
          MemoryWipe.zero(derived)
          params.wipeSalt()
        }
        "$vectorDetail Vault Argon2id (64 MiB, t=3, p=4) took ${argon2DurationMs} ms."
      },
      runCheck(SelfTestId.HKDF_RFC5869) { checkHkdfRfc5869(engine) },
      runCheck(SelfTestId.ROUND_TRIPS) { checkRoundTrips(engine) },
      runCheck(SelfTestId.BIT_FLIPS) { checkBitFlips(engine) },
      runCheck(SelfTestId.STRUCTURAL_TAMPERING) { checkStructuralTampering(engine) },
      runCheck(SelfTestId.CONTEXT_AND_KEY_MISMATCH) { checkContextAndKeyMismatch(engine) },
      runCheck(SelfTestId.ARGON2_BOUNDS) { checkArgon2Bounds(engine) },
      runCheck(SelfTestId.NON_DETERMINISM) { checkNonDeterminism(engine) },
    ) + runTempVaultChecks(engine, appPrivateStorageRoots) + listOf(
      runBiometricKeyAuthCheck(),
      runFortressHardwareCheck(engine),
    )

    return SelfTestSuiteResult(
      checks = results,
      argon2DefaultDurationMs = argon2DurationMs,
    )
  }

  private fun runBiometricKeyAuthCheck(): SelfTestCheckResult {
    return when (val probe = BiometricKeyManager.probeUnauthenticatedUseRejected()) {
      is BiometricSelfTestProbeResult.Passed -> SelfTestCheckResult(
        id = SelfTestId.BIOMETRIC_KEY_REQUIRES_AUTH,
        passed = true,
        detail = "Hardware-backed (${probe.backingLabel}) biometric key rejected use without authentication.",
      )
      is BiometricSelfTestProbeResult.Skipped -> SelfTestCheckResult(
        id = SelfTestId.BIOMETRIC_KEY_REQUIRES_AUTH,
        passed = false,
        skipped = true,
        detail = probe.reason,
      )
      is BiometricSelfTestProbeResult.Failed -> SelfTestCheckResult(
        id = SelfTestId.BIOMETRIC_KEY_REQUIRES_AUTH,
        passed = false,
        skipped = false,
        detail = probe.reason,
      )
    }
  }

  private fun runFortressHardwareCheck(engine: CryptoEngine): SelfTestCheckResult {
    return when (val probe = AndroidFortressKeyProvider.probeFortressRoundTrip(engine)) {
      is FortressSelfTestProbeResult.Passed -> SelfTestCheckResult(
        id = SelfTestId.FORTRESS_HARDWARE_PROTECTION,
        passed = true,
        detail = probe.detail,
      )
      is FortressSelfTestProbeResult.Skipped -> SelfTestCheckResult(
        id = SelfTestId.FORTRESS_HARDWARE_PROTECTION,
        passed = false,
        skipped = true,
        detail = probe.reason,
      )
      is FortressSelfTestProbeResult.Failed -> SelfTestCheckResult(
        id = SelfTestId.FORTRESS_HARDWARE_PROTECTION,
        passed = false,
        skipped = false,
        detail = probe.reason,
      )
    }
  }

  private fun runCheck(id: SelfTestId, block: () -> String): SelfTestCheckResult {
    return try {
      val detail = block()
      SelfTestCheckResult(id = id, passed = true, detail = detail)
    } catch (t: Throwable) {
      val message = t.message?.take(140) ?: "Check failed."
      SelfTestCheckResult(id = id, passed = false, detail = message)
    }
  }

  /**
   * RFC 9106 Section 5.3 Argon2id test vector (called at primitive level because
   * memoryKiB = 32 is intentionally outside vault minimum bounds).
   */
  private fun checkArgon2idRfc9106(): String {
    val password = ByteArray(32) { 0x01 }
    val salt = ByteArray(16) { 0x02 }
    val secret = ByteArray(8) { 0x03 }
    val ad = ByteArray(12) { 0x04 }
    val expected = hexToBytes(
      "0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659",
    )

    val actual = Argon2Primitive.hash(
      password = password,
      salt = salt,
      memoryKiB = 32,
      iterations = 3,
      parallelism = 4,
      outputLength = 32,
      secret = secret,
      associatedData = ad,
    )
    check(actual.contentEquals(expected)) {
      "RFC 9106 Argon2id vector mismatch."
    }
    return "RFC 9106 Section 5.3 tag matched (32 bytes)."
  }

  /**
   * RFC 5869 Appendix A.1 HKDF-SHA-256 test case 1.
   */
  private fun checkHkdfRfc5869(engine: CryptoEngine): String {
    val ikm = hexToBytes("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b")
    val salt = hexToBytes("000102030405060708090a0b0c")
    val info = hexToBytes("f0f1f2f3f4f5f6f7f8f9")
    val expectedOkm = hexToBytes(
      "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf" +
        "34007208d5b887185865",
    )

    val actualOkm = engine.deriveSubkey(
      masterKey = ikm,
      infoLabel = info,
      salt = salt,
      outputLength = 42,
    )
    check(actualOkm.contentEquals(expectedOkm)) {
      "RFC 5869 Test Case 1 OKM mismatch."
    }
    return "RFC 5869 Appendix A.1 OKM matched (42 bytes)."
  }

  private fun checkRoundTrips(engine: CryptoEngine): String {
    val vaultId = engine.generateVaultId()
    val objectId = "roundtrip-object".toByteArray(Charsets.UTF_8)
    val ad = AssociatedDataBuilder.build(
      AssociatedDataContext(
        purpose = AdPurpose.FILE_STREAM,
        vaultId = vaultId,
        securityMode = SecurityMode.STANDARD,
        objectId = objectId,
      ),
    )
    val sizes = listOf(0, 1, EXACT_ONE_SEGMENT_PLAINTEXT, FIVE_MB)
    val prng = SecureRandom(byteArrayOf(0x11, 0x22, 0x33, 0x44))

    for (size in sizes) {
      val dek = engine.generateDek()
      try {
        val plaintext = ByteArray(size).also { if (size > 0) prng.nextBytes(it) }
        val ciphertextOut = ByteArrayOutputStream()
        val encResult = engine.encryptStream(dek, ByteArrayInputStream(plaintext), ciphertextOut, ad)
        check(encResult is CryptoResult.Success && encResult.value == size.toLong()) {
          "Stream encryption failed for size $size."
        }
        val ciphertext = ciphertextOut.toByteArray()
        if (size == EXACT_ONE_SEGMENT_PLAINTEXT) {
          check(ciphertext.size == CryptoConstants.STREAM_CIPHERTEXT_SEGMENT_SIZE) {
            "Expected exact 1 segment ciphertext of 1048576 bytes, got ${ciphertext.size}."
          }
        }
        val decResult = engine.decryptStream(dek, ByteArrayInputStream(ciphertext), ad)
        check(decResult is CryptoResult.Success && decResult.value.contentEquals(plaintext)) {
          "Stream decryption mismatch for size $size."
        }
      } finally {
        MemoryWipe.zero(dek)
      }
    }
    return "Verified 0 B, 1 B, 1 segment (1,048,520 B -> 1,048,576 B), and 5 MB."
  }

  private fun checkBitFlips(engine: CryptoEngine): String {
    val vaultId = engine.generateVaultId()
    val objectId = "bitflip-object".toByteArray(Charsets.UTF_8)
    val key = engine.generateDek()
    try {
      val smallAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          purpose = AdPurpose.SMALL_DATA,
          vaultId = vaultId,
          securityMode = SecurityMode.STANDARD,
          objectId = objectId,
        ),
      )
      val smallCiphertext = engine.encryptSmall(key, ByteArray(128) { 0x5A }, smallAd)
      val smallPositions = listOf(0, smallCiphertext.size / 2, smallCiphertext.lastIndex)
      for (pos in smallPositions) {
        val mutated = smallCiphertext.copyOf()
        mutated[pos] = (mutated[pos].toInt() xor 0x01).toByte()
        check(engine.decryptSmall(key, mutated, smallAd) is CryptoResult.Failure) {
          "Small ciphertext accepted bit flip at index $pos."
        }
      }

      val streamAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          purpose = AdPurpose.FILE_STREAM,
          vaultId = vaultId,
          securityMode = SecurityMode.STANDARD,
          objectId = objectId,
        ),
      )
      val streamOut = ByteArrayOutputStream()
      engine.encryptStream(key, ByteArrayInputStream(ByteArray(4096) { 0x3C }), streamOut, streamAd)
      val streamCiphertext = streamOut.toByteArray()
      val streamPositions = listOf(0, streamCiphertext.size / 2, streamCiphertext.lastIndex)
      for (pos in streamPositions) {
        val mutated = streamCiphertext.copyOf()
        mutated[pos] = (mutated[pos].toInt() xor 0x01).toByte()
        check(engine.decryptStream(key, ByteArrayInputStream(mutated), streamAd) is CryptoResult.Failure) {
          "Stream ciphertext accepted bit flip at index $pos."
        }
      }
    } finally {
      MemoryWipe.zero(key)
    }
    return "Start, middle, and end 1-byte flips rejected for XChaCha20 and Streaming AEAD."
  }

  private fun checkStructuralTampering(engine: CryptoEngine): String {
    val vaultId = engine.generateVaultId()
    val objectId = "tamper-object".toByteArray(Charsets.UTF_8)
    val ad = AssociatedDataBuilder.build(
      AssociatedDataContext(
        purpose = AdPurpose.FILE_STREAM,
        vaultId = vaultId,
        securityMode = SecurityMode.STANDARD,
        objectId = objectId,
      ),
    )
    val dek = engine.generateDek()
    try {
      // Create a 3-segment payload so segments 0 and 1 can be reordered.
      val multiSegmentPlaintext = ByteArray(2_200_000) { (it % 251).toByte() }
      val streamOut = ByteArrayOutputStream()
      val encResult = engine.encryptStream(
        dek,
        ByteArrayInputStream(multiSegmentPlaintext),
        streamOut,
        ad,
      )
      check(encResult is CryptoResult.Success) { "Failed to encrypt multi-segment test payload." }
      val ciphertext = streamOut.toByteArray()
      val segSize = CryptoConstants.STREAM_CIPHERTEXT_SEGMENT_SIZE
      val headerSize = CryptoConstants.STREAM_HEADER_SIZE_BYTES
      check(ciphertext.size > segSize * 2) { "Test payload did not span 3 segments." }

      // 1. Truncated ciphertext
      val truncatedTail = ciphertext.copyOf(ciphertext.size - 1)
      check(engine.decryptStream(dek, ByteArrayInputStream(truncatedTail), ad) is CryptoResult.Failure) {
        "Truncated ciphertext was not rejected."
      }
      val truncatedSegment = ciphertext.copyOf(segSize)
      check(engine.decryptStream(dek, ByteArrayInputStream(truncatedSegment), ad) is CryptoResult.Failure) {
        "Segment-truncated ciphertext was not rejected."
      }

      // 2. Reordered segments (swap body of segment 0 and segment 1)
      val reordered = ciphertext.copyOf()
      val seg0BodyLen = segSize - headerSize
      val seg0Body = ciphertext.copyOfRange(headerSize, segSize)
      val seg1Body = ciphertext.copyOfRange(segSize, segSize + seg0BodyLen)
      System.arraycopy(seg1Body, 0, reordered, headerSize, seg0BodyLen)
      System.arraycopy(seg0Body, 0, reordered, segSize, seg0BodyLen)
      check(engine.decryptStream(dek, ByteArrayInputStream(reordered), ad) is CryptoResult.Failure) {
        "Reordered-segment ciphertext was not rejected."
      }

      // 3. Appended data
      val appended = ciphertext.copyOf(ciphertext.size + 1)
      appended[appended.lastIndex] = 0x7F
      check(engine.decryptStream(dek, ByteArrayInputStream(appended), ad) is CryptoResult.Failure) {
        "Appended-data ciphertext was not rejected."
      }
    } finally {
      MemoryWipe.zero(dek)
    }
    return "Truncated, reordered-segment, and appended-data ciphertexts rejected."
  }

  private fun checkContextAndKeyMismatch(engine: CryptoEngine): String {
    val vmk = engine.generateVmk()
    val wrongVmk = engine.generateVmk()
    val vaultId = engine.generateVaultId()
    val wrongVaultId = engine.generateVaultId()
    val objectId = "obj-alpha".toByteArray(Charsets.UTF_8)
    val wrongObjectId = "obj-beta".toByteArray(Charsets.UTF_8)
    val dek = engine.generateDek()
    val wrongDek = engine.generateDek()

    engine.deriveVaultKeys(vmk).use { keys ->
      engine.deriveVaultKeys(wrongVmk).use { wrongKeys ->
        try {
          val validCtx = AssociatedDataContext(
            purpose = AdPurpose.DEK_WRAP,
            vaultId = vaultId,
            securityMode = SecurityMode.STANDARD,
            objectId = objectId,
          )
          val wrappedResult = engine.wrapDek(keys.dekWrapKey, dek, validCtx)
          check(wrappedResult is CryptoResult.Success) { "Failed to wrap DEK." }
          val wrapped = wrappedResult.value

          // Wrong key
          check(engine.unwrapDek(wrongKeys.dekWrapKey, wrapped, validCtx) is CryptoResult.Failure) {
            "Wrong key accepted on unwrapDek."
          }

          // Wrong object ID
          val wrongObjCtx = AssociatedDataContext(
            purpose = AdPurpose.DEK_WRAP,
            vaultId = vaultId,
            securityMode = SecurityMode.STANDARD,
            objectId = wrongObjectId,
          )
          check(engine.unwrapDek(keys.dekWrapKey, wrapped, wrongObjCtx) is CryptoResult.Failure) {
            "Wrong object ID accepted on unwrapDek."
          }

          // Wrong vault ID
          val wrongVaultCtx = AssociatedDataContext(
            purpose = AdPurpose.DEK_WRAP,
            vaultId = wrongVaultId,
            securityMode = SecurityMode.STANDARD,
            objectId = objectId,
          )
          check(engine.unwrapDek(keys.dekWrapKey, wrapped, wrongVaultCtx) is CryptoResult.Failure) {
            "Wrong vault ID accepted on unwrapDek."
          }

          // Wrong mode
          val wrongModeCtx = AssociatedDataContext(
            purpose = AdPurpose.DEK_WRAP,
            vaultId = vaultId,
            securityMode = SecurityMode.PASSPHRASE_ONLY,
            objectId = objectId,
          )
          check(engine.unwrapDek(keys.dekWrapKey, wrapped, wrongModeCtx) is CryptoResult.Failure) {
            "Wrong security mode accepted on unwrapDek."
          }

          // Stream wrong key & wrong AD
          val validStreamAd = AssociatedDataBuilder.build(
            AssociatedDataContext(
              purpose = AdPurpose.FILE_STREAM,
              vaultId = vaultId,
              securityMode = SecurityMode.STANDARD,
              objectId = objectId,
            ),
          )
          val wrongStreamAd = AssociatedDataBuilder.build(
            AssociatedDataContext(
              purpose = AdPurpose.FILE_STREAM,
              vaultId = vaultId,
              securityMode = SecurityMode.HARDWARE_BOUND,
              objectId = objectId,
            ),
          )
          val streamOut = ByteArrayOutputStream()
          engine.encryptStream(dek, ByteArrayInputStream(ByteArray(256) { 0x42 }), streamOut, validStreamAd)
          val streamCiphertext = streamOut.toByteArray()

          check(engine.decryptStream(wrongDek, ByteArrayInputStream(streamCiphertext), validStreamAd) is CryptoResult.Failure) {
            "Wrong DEK accepted on decryptStream."
          }
          check(engine.decryptStream(dek, ByteArrayInputStream(streamCiphertext), wrongStreamAd) is CryptoResult.Failure) {
            "Wrong mode AD accepted on decryptStream."
          }
        } finally {
          MemoryWipe.zero(vmk, wrongVmk, dek, wrongDek)
        }
      }
    }
    return "Wrong key, object ID, vault ID, and security mode all rejected."
  }

  private fun checkArgon2Bounds(engine: CryptoEngine): String {
    val validSalt = ByteArray(16) { 0x07 }
    val invalidCases = listOf(
      Argon2Parameters(memoryKiB = 32, iterations = 3, parallelism = 4, salt = validSalt),
      Argon2Parameters(memoryKiB = 65_535, iterations = 3, parallelism = 4, salt = validSalt),
      Argon2Parameters(memoryKiB = 262_145, iterations = 3, parallelism = 4, salt = validSalt),
      Argon2Parameters(memoryKiB = 65_536, iterations = 2, parallelism = 4, salt = validSalt),
      Argon2Parameters(memoryKiB = 65_536, iterations = 11, parallelism = 4, salt = validSalt),
      Argon2Parameters(memoryKiB = 65_536, iterations = 3, parallelism = 0, salt = validSalt),
      Argon2Parameters(memoryKiB = 65_536, iterations = 3, parallelism = 5, salt = validSalt),
      Argon2Parameters(memoryKiB = 65_536, iterations = 3, parallelism = 4, salt = ByteArray(15)),
      Argon2Parameters(memoryKiB = 65_536, iterations = 3, parallelism = 4, salt = ByteArray(17)),
      Argon2Parameters(memoryKiB = 65_536, iterations = 3, parallelism = 4, salt = validSalt, version = 0x10),
    )

    val dummyPass = "test".toCharArray()
    val vmk = engine.generateVmk()
    val vaultId = engine.generateVaultId()
    try {
      for (params in invalidCases) {
        var threw = false
        try {
          engine.derivePassphraseKey(dummyPass, params)
        } catch (_: IllegalArgumentException) {
          threw = true
        }
        check(threw) { "Out-of-range Argon2 params were not rejected before allocation." }

        val sealResult = engine.sealVmkWithPassphrase(vmk, dummyPass, vaultId, SecurityMode.STANDARD, params)
        check(sealResult is CryptoResult.Failure && sealResult.reason == CryptoErrorReason.INVALID_PARAMETERS) {
          "sealVmkWithPassphrase did not reject out-of-range Argon2 params."
        }
      }

      // Boundary checks for accepted values
      check(Argon2Parameters(65_536, 3, 1, validSalt).isWithinVaultBounds()) { "Lower bounds should be accepted." }
      check(Argon2Parameters(262_144, 10, 4, validSalt).isWithinVaultBounds()) { "Upper bounds should be accepted." }
    } finally {
      MemoryWipe.zero(dummyPass)
      MemoryWipe.zero(vmk)
    }
    return "All ${invalidCases.size} out-of-range cases rejected before memory allocation."
  }

  private fun checkNonDeterminism(engine: CryptoEngine): String {
    val key = engine.generateDek()
    val vaultId = engine.generateVaultId()
    val ad = AssociatedDataBuilder.build(
      AssociatedDataContext(
        purpose = AdPurpose.SMALL_DATA,
        vaultId = vaultId,
        securityMode = SecurityMode.STANDARD,
        objectId = "nondet-obj".toByteArray(Charsets.UTF_8),
      ),
    )
    val payload = ByteArray(512) { 0x2A }
    try {
      val c1 = engine.encryptSmall(key, payload, ad)
      val c2 = engine.encryptSmall(key, payload, ad)
      check(!c1.contentEquals(c2)) { "encryptSmall produced identical ciphertexts." }

      val s1 = ByteArrayOutputStream()
      val s2 = ByteArrayOutputStream()
      engine.encryptStream(key, ByteArrayInputStream(payload), s1, ad)
      engine.encryptStream(key, ByteArrayInputStream(payload), s2, ad)
      check(!s1.toByteArray().contentEquals(s2.toByteArray())) {
        "encryptStream produced identical ciphertexts."
      }
    } finally {
      MemoryWipe.zero(key)
    }
    return "Repeated encryptions produced distinct ciphertexts for small and stream modes."
  }

  private fun runTempVaultChecks(
    engine: CryptoEngine,
    appPrivateStorageRoots: List<File>,
  ): List<SelfTestCheckResult> {
    val tempDir: File = Files.createTempDirectory("aegis-selftest-vault").toFile()
    val passA = "river cedar lantern meadow".toCharArray()
    val passB = "amber compass harbor granite".toCharArray()
    val wrongPass = "incorrect-test-passphrase".toCharArray()
    var originalVmk: ByteArray? = null
    var recoveryCode: CharArray? = null
    var initialSalt: ByteArray? = null
    val repo = VaultRepository(tempDir, engine)

    try {
      // Create one temporary Standard vault and reuse it cleanly across the vault checks.
      val createResult = repo.createStandardVault(passA)
      if (createResult !is VaultOperationResult.Success) {
        return listOf(
          SelfTestId.VAULT_CORRECT_UNLOCK,
          SelfTestId.VAULT_WRONG_PASSPHRASE,
          SelfTestId.VAULT_RECOVERY_UNLOCK,
          SelfTestId.VAULT_MISTYPED_RECOVERY,
          SelfTestId.VAULT_PASSPHRASE_CHANGE,
          SelfTestId.VAULT_MODIFIED_HEADER,
          SelfTestId.VAULT_MODIFIED_INDEX,
          SelfTestId.VAULT_IMPORT_DECRYPT_ROUND_TRIP,
          SelfTestId.VAULT_INTERRUPTED_IMPORT_CONSISTENT,
          SelfTestId.VAULT_NO_PLAINTEXT_LEAK_SCAN,
          SelfTestId.VAULT_BACKUP_RESTORE_ROUND_TRIP,
          SelfTestId.VAULT_BACKUP_WRONG_RECOVERY,
          SelfTestId.VAULT_BACKUP_MODIFIED,
          SelfTestId.VAULT_BACKUP_TRUNCATED_EXTENDED,
          SelfTestId.VAULT_BACKUP_DUPLICATE_OBJECT_ID,
        ).map { SelfTestCheckResult(it, passed = false, detail = "Failed to initialize temporary test vault.") }
      }

      val created = createResult.value
      originalVmk = created.session.useVmk { it.copyOf() }
      recoveryCode = created.recoveryCodeChars
      created.session.lock()
      val headerBefore = repo.readHeaderForInspection()
      initialSalt = (headerBefore as? VaultOperationResult.Success)?.value?.argon2Parameters?.copySalt()

      val correctUnlock = runCheck(SelfTestId.VAULT_CORRECT_UNLOCK) {
        val unlocked = repo.unlockWithPassphrase(passA)
        check(unlocked is VaultOperationResult.Success) { "Correct passphrase unlock failed." }
        val session = unlocked.value
        try {
          val matches = session.useVmk { it.contentEquals(originalVmk) }
          check(matches) { "Unlocked VMK did not match created VMK." }
        } finally {
          session.lock()
        }
        "Created temp vault unlocked with matching VMK."
      }

      val wrongUnlock = runCheck(SelfTestId.VAULT_WRONG_PASSPHRASE) {
        val unlocked = repo.unlockWithPassphrase(wrongPass)
        check(unlocked is VaultOperationResult.Failure) { "Wrong passphrase was accepted." }
        "Wrong passphrase rejected."
      }

      val recoveryUnlock = runCheck(SelfTestId.VAULT_RECOVERY_UNLOCK) {
        val code = checkNotNull(recoveryCode)
        val unlocked = repo.unlockWithRecoveryCode(code)
        check(unlocked is VaultOperationResult.Success) { "Valid recovery code unlock failed." }
        val session = unlocked.value
        try {
          val matches = session.useVmk { it.contentEquals(originalVmk) }
          check(matches) { "Recovery unlocked VMK mismatch." }
        } finally {
          session.lock()
        }
        "Recovery code unlocked the vault with matching VMK."
      }

      val mistypedRecovery = runCheck(SelfTestId.VAULT_MISTYPED_RECOVERY) {
        val badCode = checkNotNull(recoveryCode).copyOf()
        badCode[0] = if (badCode[0] == 'A') 'B' else 'A'
        try {
          val unlocked = repo.unlockWithRecoveryCode(badCode)
          check(unlocked is VaultOperationResult.Failure) { "Mistyped recovery code was accepted." }
        } finally {
          MemoryWipe.zero(badCode)
        }
        "Single-character mistyped recovery code rejected."
      }

      val passphraseChange = runCheck(SelfTestId.VAULT_PASSPHRASE_CHANGE) {
        val changed = repo.changePassphrase(passA, passB)
        check(changed is VaultOperationResult.Success) { "Passphrase change failed." }
        val oldUnlock = repo.unlockWithPassphrase(passA)
        check(oldUnlock is VaultOperationResult.Failure) { "Old passphrase still worked after change." }
        val newUnlock = repo.unlockWithPassphrase(passB)
        check(newUnlock is VaultOperationResult.Success) { "New passphrase failed after change." }
        val session = newUnlock.value
        try {
          check(session.useVmk { it.contentEquals(originalVmk) }) {
            "VMK changed during passphrase change."
          }
        } finally {
          session.lock()
        }
        val headerAfter = repo.readHeaderForInspection()
        val newSalt = (headerAfter as? VaultOperationResult.Success)?.value?.argon2Parameters?.copySalt()
        check(newSalt != null && initialSalt != null && !newSalt.contentEquals(initialSalt)) {
          "Salt was not rotated during passphrase change."
        }
        MemoryWipe.zero(newSalt)
        "Old passphrase rejected, new salt applied, same VMK unlocked."
      }

      val modifiedHeader = runCheck(SelfTestId.VAULT_MODIFIED_HEADER) {
        val headerFile = repo.headerFileForTest()
        val originalHeader = AtomicFileWriter.readBounded(headerFile, 16 * 1024)
          ?: error("Missing temp header.")
        val parsedHeader = (repo.readHeaderForInspection() as? VaultOperationResult.Success)?.value
          ?: error("Missing parsed temp header.")
        val passEnvSize = parsedHeader.passphraseEnvelope.encode().size
        val recEnvSize = parsedHeader.recoveryEnvelope.encode().size
        // Layout: [outer fields][4B passEnvLen][passEnv][4B recEnvLen][recEnv]
        val passEnvCiphertextByteIndex = originalHeader.size - recEnvSize - 4 - 5
        val recEnvCiphertextByteIndex = originalHeader.size - 5
        val outerVaultIdByteIndex = 12 // 4B magic + 4B version + 4B vaultIdLen

        check(passEnvSize > 16 && recEnvSize > 16) { "Unexpected envelope sizes." }

        val mutations = listOf(
          Triple("outer metadata", outerVaultIdByteIndex) { repo.unlockWithPassphrase(passB) },
          Triple("passphrase envelope", passEnvCiphertextByteIndex) { repo.unlockWithPassphrase(passB) },
          Triple("recovery envelope", recEnvCiphertextByteIndex) {
            repo.unlockWithRecoveryCode(checkNotNull(recoveryCode))
          },
        )
        try {
          for ((label, index, attempt) in mutations) {
            val mutatedHeader = originalHeader.copyOf()
            mutatedHeader[index] = (mutatedHeader[index].toInt() xor 0x01).toByte()
            // The app repairs one damaged file from its copy, so both must be changed.
            AtomicFileWriter.writeAtomically(headerFile, mutatedHeader)
            AtomicFileWriter.writeAtomically(File(headerFile.parentFile, "header.copy"), mutatedHeader)
            check(attempt() is VaultOperationResult.Failure) {
              "Modified header ($label) was accepted."
            }
          }
        } finally {
          AtomicFileWriter.writeAtomically(headerFile, originalHeader)
          AtomicFileWriter.writeAtomically(File(headerFile.parentFile, "header.copy"), originalHeader)
        }
        "1-byte modifications in outer metadata, passphrase envelope, and recovery envelope rejected."
      }

      val modifiedIndex = runCheck(SelfTestId.VAULT_MODIFIED_INDEX) {
        val indexFile = repo.indexFileForTest()
        val originalIndex = AtomicFileWriter.readBounded(indexFile, 1024 * 1024)
          ?: error("Missing temp index.")
        val mutatedIndex = originalIndex.copyOf()
        mutatedIndex[mutatedIndex.lastIndex] = (mutatedIndex[mutatedIndex.lastIndex].toInt() xor 0x01).toByte()
        AtomicFileWriter.writeAtomically(indexFile, mutatedIndex)
        AtomicFileWriter.writeAtomically(File(indexFile.parentFile, "index.copy"), mutatedIndex)
        try {
          check(repo.unlockWithPassphrase(passB) is VaultOperationResult.Failure) {
            "Modified index was accepted."
          }
        } finally {
          AtomicFileWriter.writeAtomically(indexFile, originalIndex)
          AtomicFileWriter.writeAtomically(File(indexFile.parentFile, "index.copy"), originalIndex)
        }
        "1-byte index modification rejected."
      }

      val canaryMarker = "AEGIS_PLAINTEXT_CANARY_9F3A7C2E_55B1"
      val canaryFileName = "secret_tax_return_canary_2026.pdf"
      val interruptedMarker = "AEGIS_INTERRUPTED_CANARY_D48E10A9"
      val interruptedFileName = "interrupted_passport_scan_2026.pdf"

      val importRoundTrip = runCheck(SelfTestId.VAULT_IMPORT_DECRYPT_ROUND_TRIP) {
        val unlocked = repo.unlockWithPassphrase(passB)
        check(unlocked is VaultOperationResult.Success) { "Unlock before import failed." }
        val session = unlocked.value
        try {
          val pdfBytes = ("%PDF-1.7\n% $canaryMarker\n" + "0123456789ABCDEF\n".repeat(4096))
            .toByteArray(Charsets.UTF_8)
          val importRes = repo.importDocumentStream(
            session = session,
            inputStream = ByteArrayInputStream(pdfBytes),
            rawDisplayName = canaryFileName,
            reportedMimeType = "application/pdf",
          )
          check(importRes is VaultOperationResult.Success) { "PDF import failed." }
          val item = importRes.value
          check(item.name == canaryFileName) { "Imported display name mismatch." }

          val decRes = repo.readDecryptedItemBytes(session, item)
          check(decRes is VaultOperationResult.Success) { "Decryption of imported PDF failed." }
          val decrypted = decRes.value
          try {
            check(decrypted.contentEquals(pdfBytes)) { "Decrypted bytes did not match original." }
          } finally {
            MemoryWipe.zero(decrypted)
          }

          // Wrong signature (text bytes claiming to be JPEG) must be rejected.
          val spoofedJpeg = repo.importDocumentStream(
            session = session,
            inputStream = ByteArrayInputStream("not a jpeg file".toByteArray(Charsets.UTF_8)),
            rawDisplayName = "fake.jpg",
            reportedMimeType = "image/jpeg",
          )
          check(spoofedJpeg is VaultOperationResult.Failure) { "Spoofed JPEG was accepted." }
        } finally {
          session.lock()
        }
        "Imported PDF decrypted byte-for-byte; spoofed JPEG rejected."
      }

      val interruptedImport = runCheck(SelfTestId.VAULT_INTERRUPTED_IMPORT_CONSISTENT) {
        val sessionBefore = (repo.unlockWithPassphrase(passB) as? VaultOperationResult.Success)?.value
          ?: error("Unlock failed.")
        val itemsBefore: Int
        val revisionBefore: Long
        try {
          val idx = (repo.loadIndex(sessionBefore) as? VaultOperationResult.Success)?.value
            ?: error("Index load failed.")
          itemsBefore = idx.items.size
          revisionBefore = idx.revision

          val failingStream = object : InputStream() {
            private val header = "%PDF-1.7\n% $interruptedMarker\n".toByteArray(Charsets.UTF_8)
            private var pos = 0
            override fun read(): Int {
              val b = ByteArray(1)
              return if (read(b, 0, 1) == -1) -1 else b[0].toInt() and 0xFF
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
              if (pos < header.size) {
                val n = minOf(len, header.size - pos)
                System.arraycopy(header, pos, b, off, n)
                pos += n
                return n
              }
              if (pos < 20_000) {
                val n = minOf(len, 4096)
                b.fill(0x41, off, off + n)
                pos += n
                return n
              }
              throw IOException("Simulated mid-stream interruption.")
            }
          }

          val failedRes = repo.importDocumentStream(
            session = sessionBefore,
            inputStream = failingStream,
            rawDisplayName = interruptedFileName,
            reportedMimeType = "application/pdf",
          )
          check(failedRes is VaultOperationResult.Failure) { "Interrupted import should have failed." }

          val idxAfter = (repo.loadIndex(sessionBefore) as? VaultOperationResult.Success)?.value
            ?: error("Index unreadable after interrupted import.")
          check(idxAfter.items.size == itemsBefore && idxAfter.revision == revisionBefore) {
            "Index changed after interrupted import."
          }
          val leftovers = repo.objectsDirForTest().listFiles().orEmpty()
            .filter { it.name.endsWith(".partial") }
          check(leftovers.isEmpty()) { "Partial file was not deleted after interrupted import." }
        } finally {
          sessionBefore.lock()
        }

        // Plant stray .partial and orphan files, then confirm unlock cleans both.
        val strayPartial = File(repo.objectsDirForTest(), "deadbeef.partial")
        val strayOrphan = File(repo.objectsDirForTest(), "00112233445566778899aabbccddeeff")
        strayPartial.writeText("stray")
        strayOrphan.writeText("orphan")
        val unlockedAgain = repo.unlockWithPassphrase(passB)
        check(unlockedAgain is VaultOperationResult.Success) { "Unlock after stray files failed." }
        unlockedAgain.value.lock()
        check(!strayPartial.exists() && !strayOrphan.exists()) {
          "Unlock did not clean stray .partial or orphan object files."
        }
        "Interrupted import kept index unchanged; unlock removed stray .partial and orphan files."
      }

      val leakScan = runCheck(SelfTestId.VAULT_NO_PLAINTEXT_LEAK_SCAN) {
        val scanRoots = (listOf(tempDir) + appPrivateStorageRoots).distinctBy {
          runCatching { it.canonicalPath }.getOrDefault(it.absolutePath)
        }
        val needles = listOf(
          canaryMarker.toByteArray(Charsets.UTF_8),
          canaryFileName.toByteArray(Charsets.UTF_8),
          interruptedMarker.toByteArray(Charsets.UTF_8),
          interruptedFileName.toByteArray(Charsets.UTF_8),
        )
        var filesScanned = 0
        for (root in scanRoots) {
          if (!root.exists()) continue
          root.walkTopDown().forEach { file ->
            if (!file.isFile) return@forEach
            check(file.canRead()) {
              "Unreadable file encountered during leak scan: ${file.name}"
            }
            filesScanned += 1
            check(!containsAnyMarker(file, needles)) {
              "Plaintext marker or file name found in app storage."
            }
          }
        }
        check(filesScanned > 0) { "No files scanned." }
        "Scanned $filesScanned files across storage roots; no marker strings or file names found."
      }

      val backupChecks = BackupSelfTestChecks.runAll(
        engine = engine,
        sourceRepo = repo,
        sourcePassphrase = passB,
        recoveryCode = checkNotNull(recoveryCode),
      )

      return listOf(
        correctUnlock,
        wrongUnlock,
        recoveryUnlock,
        mistypedRecovery,
        passphraseChange,
        modifiedHeader,
        modifiedIndex,
        importRoundTrip,
        interruptedImport,
        leakScan,
      ) + backupChecks
    } finally {
      MemoryWipe.zero(passA)
      MemoryWipe.zero(passB)
      MemoryWipe.zero(wrongPass)
      MemoryWipe.zero(recoveryCode)
      MemoryWipe.zero(originalVmk)
      MemoryWipe.zero(initialSalt)
      tempDir.deleteRecursively()
    }
  }

  internal fun containsAnyMarker(file: File, needles: List<ByteArray>): Boolean {
    val maxNeedleLen = needles.maxOfOrNull { it.size } ?: return false
    val window = ByteArray(64 * 1024 + maxNeedleLen)
    var carry = 0
    FileInputStream(file).use { fis ->
      while (true) {
        val read = fis.read(window, carry, window.size - carry)
        if (read == -1) break
        val total = carry + read
        for (needle in needles) {
          if (indexOfSubArray(window, total, needle) >= 0) return true
        }
        if (total >= maxNeedleLen) {
          val keep = maxNeedleLen - 1
          System.arraycopy(window, total - keep, window, 0, keep)
          carry = keep
        } else {
          carry = total
        }
      }
    }
    return false
  }

  private fun indexOfSubArray(haystack: ByteArray, haystackLen: Int, needle: ByteArray): Int {
    if (needle.isEmpty() || needle.size > haystackLen) return -1
    val lastStart = haystackLen - needle.size
    outer@ for (i in 0..lastStart) {
      for (j in needle.indices) {
        if (haystack[i + j] != needle[j]) continue@outer
      }
      return i
    }
    return -1
  }

  private fun hexToBytes(hex: String): ByteArray {
    val cleaned = hex.replace(" ", "")
    require(cleaned.length % 2 == 0) { "Invalid hex length." }
    return ByteArray(cleaned.length / 2) { index ->
      cleaned.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
  }
}

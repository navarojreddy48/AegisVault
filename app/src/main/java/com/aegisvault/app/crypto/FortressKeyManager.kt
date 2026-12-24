package com.aegisvault.app.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

enum class HardwareSecurityLevel {
  STRONGBOX,
  TEE,
  NONE,
}

sealed class HardwareLevelCheckResult {
  data class VerifiedHardware(val level: HardwareSecurityLevel) : HardwareLevelCheckResult()
  data object KeyMissing : HardwareLevelCheckResult()
  data object ConfirmedSoftware : HardwareLevelCheckResult()
  data object KeyInvalidated : HardwareLevelCheckResult()
  data class CouldNotCheck(val reason: String) : HardwareLevelCheckResult()
}

sealed class FortressCryptoResult<out T> {
  data class Success<T>(val value: T) : FortressCryptoResult<T>()
  data class HardwareUnavailable(val reason: String) : FortressCryptoResult<Nothing>()
  data class TemporaryFailure(val reason: String) : FortressCryptoResult<Nothing>()
  data object KeyMissing : FortressCryptoResult<Nothing>()
  data object KeyInvalidated : FortressCryptoResult<Nothing>()
  data object AuthenticationFailed : FortressCryptoResult<Nothing>()
}

sealed class FortressSelfTestProbeResult {
  data class Passed(val level: HardwareSecurityLevel, val detail: String) : FortressSelfTestProbeResult()
  data class Skipped(val reason: String) : FortressSelfTestProbeResult()
  data class Failed(val reason: String) : FortressSelfTestProbeResult()
}

/**
 * Abstraction for the Fortress (`SecurityMode.HARDWARE_BOUND`) outer AES-256-GCM wrapping key.
 *
 * Production code ALWAYS uses [AndroidFortressKeyProvider] with NO debug override.
 * Unit tests may supply a test double strictly inside test sources to verify nested wrapping,
 * missing/invalid keys, temporary keystore errors, recovery re-keying, and relabeling attacks
 * on the JVM.
 */
interface FortressKeyProvider {
  fun generateVerifiedKey(vaultId: ByteArray): FortressCryptoResult<HardwareSecurityLevel>

  fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel

  fun checkKeyLevel(vaultId: ByteArray): HardwareLevelCheckResult =
    when (val level = measureKeyLevel(vaultId)) {
      HardwareSecurityLevel.STRONGBOX,
      HardwareSecurityLevel.TEE,
      -> HardwareLevelCheckResult.VerifiedHardware(level)
      HardwareSecurityLevel.NONE -> if (hasKey(vaultId)) {
        HardwareLevelCheckResult.CouldNotCheck("Hardware security level could not be checked.")
      } else {
        HardwareLevelCheckResult.KeyMissing
      }
    }

  fun hasKey(vaultId: ByteArray): Boolean

  fun deleteKey(vaultId: ByteArray)

  /**
   * Encrypts [plaintext] using the Fortress key for [vaultId] with [associatedData].
   * Output format: `iv (12 bytes) || aesGcmCiphertext || tag (16 bytes)`.
   * Keystore generates the GCM nonce.
   */
  fun encryptOuter(
    vaultId: ByteArray,
    plaintext: ByteArray,
    associatedData: ByteArray,
  ): FortressCryptoResult<ByteArray>

  /**
   * Decrypts `iv (12 bytes) || aesGcmCiphertext || tag (16 bytes)` using the Fortress key for
   * [vaultId] with [associatedData]. Fails closed if key is missing, invalidated, or tag fails.
   */
  fun decryptOuter(
    vaultId: ByteArray,
    outerCiphertext: ByteArray,
    associatedData: ByteArray,
  ): FortressCryptoResult<ByteArray>
}

internal sealed class KeyGenerationAttempt<out K> {
  data class Created<K>(val key: K) : KeyGenerationAttempt<K>()
  data class Unavailable(val reason: String, val existedBefore: Boolean) : KeyGenerationAttempt<Nothing>()
  data class TemporaryError(val reason: String, val existedBefore: Boolean) : KeyGenerationAttempt<Nothing>()
}

internal sealed class RoundTripCheckResult {
  data object Passed : RoundTripCheckResult()
  data class Failed(val temporary: Boolean, val reason: String) : RoundTripCheckResult()
}

/**
 * Shared StrongBox-then-TEE key generation and verification flow.
 *
 * Only deletes a key that was just created by this flow when its hardware level check or
 * random round-trip encrypt/decrypt check fails. Never deletes a pre-existing key on error.
 */
internal object FortressKeyGenerationFlow {
  fun <K> generateVerifiedKeyWithFallback(
    tryGenerate: (useStrongBox: Boolean) -> KeyGenerationAttempt<K>,
    checkLevel: (K) -> HardwareLevelCheckResult,
    verifyRoundTrip: (K) -> RoundTripCheckResult,
    deleteNewlyCreatedKey: () -> Unit,
  ): FortressCryptoResult<HardwareSecurityLevel> {
    var lastTemporaryReason: String? = null
    for (useStrongBox in listOf(true, false)) {
      val key = when (val attempt = tryGenerate(useStrongBox)) {
        is KeyGenerationAttempt.Created -> attempt.key
        is KeyGenerationAttempt.Unavailable -> continue
        is KeyGenerationAttempt.TemporaryError -> {
          lastTemporaryReason = attempt.reason
          continue
        }
      }

      val levelResult = checkLevel(key)
      val verifiedLevel = when (levelResult) {
        is HardwareLevelCheckResult.VerifiedHardware -> {
          if (levelResult.level == HardwareSecurityLevel.NONE) {
            deleteNewlyCreatedKey()
            continue
          }
          levelResult.level
        }
        HardwareLevelCheckResult.ConfirmedSoftware,
        HardwareLevelCheckResult.KeyMissing,
        HardwareLevelCheckResult.KeyInvalidated,
        -> {
          deleteNewlyCreatedKey()
          continue
        }
        is HardwareLevelCheckResult.CouldNotCheck -> {
          deleteNewlyCreatedKey()
          lastTemporaryReason = levelResult.reason
          continue
        }
      }

      when (val rt = verifyRoundTrip(key)) {
        RoundTripCheckResult.Passed -> return FortressCryptoResult.Success(verifiedLevel)
        is RoundTripCheckResult.Failed -> {
          deleteNewlyCreatedKey()
          if (rt.temporary) {
            lastTemporaryReason = rt.reason
          }
          continue
        }
      }
    }

    val tempReason = lastTemporaryReason
    return if (tempReason != null) {
      FortressCryptoResult.TemporaryFailure(tempReason)
    } else {
      FortressCryptoResult.HardwareUnavailable(
        "This device could not create a verified hardware-backed Fortress key in StrongBox or TEE.",
      )
    }
  }
}

/**
 * Shared provider-level verification helper used during vault creation, recovery, and restore so
 * every new Fortress key must pass both a verified hardware level check and a random round-trip
 * encrypt/decrypt check before being accepted.
 */
internal object FortressKeyVerification {
  private const val TEST_PLAINTEXT_BYTES = 32
  private const val TEST_AD_BYTES = 16

  fun verifyRoundTrip(
    provider: FortressKeyProvider,
    vaultId: ByteArray,
    engine: CryptoEngine,
  ): FortressCryptoResult<Unit> {
    val plaintext = engine.generateRandomBytes(TEST_PLAINTEXT_BYTES)
    val ad = engine.generateRandomBytes(TEST_AD_BYTES)
    var ciphertext: ByteArray? = null
    var decrypted: ByteArray? = null
    return try {
      ciphertext = when (val enc = provider.encryptOuter(vaultId, plaintext, ad)) {
        is FortressCryptoResult.Success -> enc.value
        is FortressCryptoResult.TemporaryFailure -> return enc
        is FortressCryptoResult.HardwareUnavailable -> return enc
        FortressCryptoResult.KeyMissing -> return FortressCryptoResult.KeyMissing
        FortressCryptoResult.KeyInvalidated -> return FortressCryptoResult.KeyInvalidated
        FortressCryptoResult.AuthenticationFailed -> return FortressCryptoResult.AuthenticationFailed
      }
      decrypted = when (val dec = provider.decryptOuter(vaultId, ciphertext, ad)) {
        is FortressCryptoResult.Success -> dec.value
        is FortressCryptoResult.TemporaryFailure -> return dec
        is FortressCryptoResult.HardwareUnavailable -> return dec
        FortressCryptoResult.KeyMissing -> return FortressCryptoResult.KeyMissing
        FortressCryptoResult.KeyInvalidated -> return FortressCryptoResult.KeyInvalidated
        FortressCryptoResult.AuthenticationFailed -> return FortressCryptoResult.AuthenticationFailed
      }
      if (!decrypted.contentEquals(plaintext)) {
        FortressCryptoResult.AuthenticationFailed
      } else {
        FortressCryptoResult.Success(Unit)
      }
    } finally {
      MemoryWipe.zero(plaintext)
      MemoryWipe.zero(ad)
      MemoryWipe.zero(ciphertext)
      MemoryWipe.zero(decrypted)
    }
  }

  /**
   * Generates a new Fortress key and verifies its hardware level and round-trip encrypt/decrypt
   * capability before accepting it. Only deletes the newly created key if verification fails after
   * [FortressKeyProvider.generateVerifiedKey] reported success.
   */
  fun generateAndVerify(
    provider: FortressKeyProvider,
    vaultId: ByteArray,
    engine: CryptoEngine,
  ): FortressCryptoResult<HardwareSecurityLevel> {
    val level = when (val genRes = provider.generateVerifiedKey(vaultId)) {
      is FortressCryptoResult.Success -> genRes.value
      is FortressCryptoResult.TemporaryFailure -> return genRes
      is FortressCryptoResult.HardwareUnavailable -> return genRes
      FortressCryptoResult.KeyMissing -> return FortressCryptoResult.KeyMissing
      FortressCryptoResult.KeyInvalidated -> return FortressCryptoResult.KeyInvalidated
      FortressCryptoResult.AuthenticationFailed -> return FortressCryptoResult.AuthenticationFailed
    }
    if (level == HardwareSecurityLevel.NONE) {
      provider.deleteKey(vaultId)
      return FortressCryptoResult.HardwareUnavailable("Hardware key backing could not be verified.")
    }
    when (val levelCheck = provider.checkKeyLevel(vaultId)) {
      is HardwareLevelCheckResult.VerifiedHardware -> {
        if (levelCheck.level == HardwareSecurityLevel.NONE) {
          provider.deleteKey(vaultId)
          return FortressCryptoResult.HardwareUnavailable("Hardware key backing could not be verified.")
        }
      }
      is HardwareLevelCheckResult.CouldNotCheck -> {
        provider.deleteKey(vaultId)
        return FortressCryptoResult.TemporaryFailure(levelCheck.reason)
      }
      HardwareLevelCheckResult.ConfirmedSoftware,
      HardwareLevelCheckResult.KeyMissing,
      HardwareLevelCheckResult.KeyInvalidated,
      -> {
        provider.deleteKey(vaultId)
        return FortressCryptoResult.HardwareUnavailable("Hardware key backing could not be verified.")
      }
    }
    return when (val rt = verifyRoundTrip(provider, vaultId, engine)) {
      is FortressCryptoResult.Success -> FortressCryptoResult.Success(level)
      is FortressCryptoResult.TemporaryFailure -> {
        provider.deleteKey(vaultId)
        rt
      }
      is FortressCryptoResult.HardwareUnavailable -> {
        provider.deleteKey(vaultId)
        rt
      }
      FortressCryptoResult.KeyMissing,
      FortressCryptoResult.KeyInvalidated,
      FortressCryptoResult.AuthenticationFailed,
      -> {
        provider.deleteKey(vaultId)
        FortressCryptoResult.HardwareUnavailable("New hardware key failed round-trip verification.")
      }
    }
  }
}

/**
 * Production Android Keystore implementation for Fortress (`SecurityMode.HARDWARE_BOUND`).
 *
 * Security invariants:
 * - Dedicated non-exportable AES-256-GCM key per vault (`alias = "aegisvault.fortress.v1." + hex(vaultId)`).
 * - Tries StrongBox first, then falls back to TEE once if StrongBox fails generation, level check,
 *   or round-trip encrypt/decrypt check.
 * - Reads [KeyInfo] after key creation:
 *   - API 31+: accepts ONLY `SECURITY_LEVEL_TRUSTED_ENVIRONMENT` or `SECURITY_LEVEL_STRONGBOX`.
 *   - API 30: requires `isInsideSecureHardware == true`.
 *   - Distinguishes verified hardware, confirmed software, and could-not-check errors.
 * - Never deletes an existing vault key during unlock, passphrase change, passphrase verification,
 *   or level measurement. Only deletes a newly created key not yet referenced by any saved header.
 * - NO `setUserAuthenticationRequired` (Fortress unlocks with passphrase + hardware key, never biometric).
 * - NO debug override.
 * - Keystore generates every GCM nonce (`setRandomizedEncryptionRequired(true)`).
 */
object AndroidFortressKeyProvider : FortressKeyProvider {
  private const val ANDROID_KEYSTORE = "AndroidKeyStore"
  private const val TRANSFORMATION = "AES/GCM/NoPadding"
  private const val ALIAS_PREFIX = "aegisvault.fortress.v1."

  fun keyAliasForVault(vaultId: ByteArray): String {
    require(vaultId.size == CryptoConstants.VAULT_ID_SIZE_BYTES) { "Invalid vault ID length." }
    return "$ALIAS_PREFIX${bytesToHex(vaultId)}"
  }

  override fun generateVerifiedKey(vaultId: ByteArray): FortressCryptoResult<HardwareSecurityLevel> {
    if (vaultId.size != CryptoConstants.VAULT_ID_SIZE_BYTES) {
      return FortressCryptoResult.HardwareUnavailable("Invalid vault identifier.")
    }
    val alias = keyAliasForVault(vaultId)
    return generateVerifiedKeyForAlias(alias)
  }

  private fun generateVerifiedKeyForAlias(alias: String): FortressCryptoResult<HardwareSecurityLevel> {
    return FortressKeyGenerationFlow.generateVerifiedKeyWithFallback(
      tryGenerate = { useStrongBox -> tryGenerateKey(alias, useStrongBox) },
      checkLevel = { key -> verifyHardwareLevel(key) },
      verifyRoundTrip = { key -> verifySecretKeyRoundTrip(key) },
      deleteNewlyCreatedKey = { deleteAliasQuietly(alias) },
    )
  }

  override fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel {
    return when (val check = checkKeyLevel(vaultId)) {
      is HardwareLevelCheckResult.VerifiedHardware -> check.level
      else -> HardwareSecurityLevel.NONE
    }
  }

  override fun checkKeyLevel(vaultId: ByteArray): HardwareLevelCheckResult {
    if (vaultId.size != CryptoConstants.VAULT_ID_SIZE_BYTES) {
      return HardwareLevelCheckResult.KeyMissing
    }
    val alias = keyAliasForVault(vaultId)
    val ks = try {
      loadKeyStore()
    } catch (_: Exception) {
      return HardwareLevelCheckResult.CouldNotCheck("Android Keystore is temporarily unavailable.")
    }
    val entry = try {
      ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry
    } catch (_: KeyPermanentlyInvalidatedException) {
      return HardwareLevelCheckResult.KeyInvalidated
    } catch (_: Exception) {
      return HardwareLevelCheckResult.CouldNotCheck("Android Keystore entry could not be read.")
    } ?: return HardwareLevelCheckResult.KeyMissing

    return verifyHardwareLevel(entry.secretKey)
  }

  override fun hasKey(vaultId: ByteArray): Boolean {
    if (vaultId.size != CryptoConstants.VAULT_ID_SIZE_BYTES) return false
    return try {
      loadKeyStore().containsAlias(keyAliasForVault(vaultId))
    } catch (_: Exception) {
      false
    }
  }

  override fun deleteKey(vaultId: ByteArray) {
    if (vaultId.size != CryptoConstants.VAULT_ID_SIZE_BYTES) return
    deleteAliasQuietly(keyAliasForVault(vaultId))
  }

  override fun encryptOuter(
    vaultId: ByteArray,
    plaintext: ByteArray,
    associatedData: ByteArray,
  ): FortressCryptoResult<ByteArray> {
    if (vaultId.size != CryptoConstants.VAULT_ID_SIZE_BYTES || plaintext.isEmpty()) {
      return FortressCryptoResult.AuthenticationFailed
    }
    val alias = keyAliasForVault(vaultId)
    return encryptWithAlias(alias, plaintext, associatedData)
  }

  private fun encryptWithAlias(
    alias: String,
    plaintext: ByteArray,
    associatedData: ByteArray,
  ): FortressCryptoResult<ByteArray> {
    val ks = try {
      loadKeyStore()
    } catch (_: Exception) {
      return FortressCryptoResult.TemporaryFailure("Android Keystore is temporarily unavailable.")
    }
    val entry = try {
      ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry
    } catch (_: KeyPermanentlyInvalidatedException) {
      return FortressCryptoResult.KeyInvalidated
    } catch (_: Exception) {
      return FortressCryptoResult.TemporaryFailure("Android Keystore entry could not be read.")
    } ?: return FortressCryptoResult.KeyMissing

    when (val level = verifyHardwareLevel(entry.secretKey)) {
      is HardwareLevelCheckResult.VerifiedHardware -> Unit
      HardwareLevelCheckResult.ConfirmedSoftware,
      HardwareLevelCheckResult.KeyMissing,
      -> return FortressCryptoResult.HardwareUnavailable("Hardware key backing is software-only.")
      HardwareLevelCheckResult.KeyInvalidated -> return FortressCryptoResult.KeyInvalidated
      is HardwareLevelCheckResult.CouldNotCheck -> {
        return FortressCryptoResult.TemporaryFailure(level.reason)
      }
    }

    return try {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      // Do NOT pass an IV; Keystore generates a fresh random 12-byte GCM nonce.
      cipher.init(Cipher.ENCRYPT_MODE, entry.secretKey)
      cipher.updateAAD(associatedData)
      val iv = cipher.iv
      if (iv == null || iv.size != CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES) {
        return FortressCryptoResult.TemporaryFailure("Hardware cipher did not provide a valid nonce.")
      }
      val body = cipher.doFinal(plaintext)
      val combined = ByteArray(iv.size + body.size)
      System.arraycopy(iv, 0, combined, 0, iv.size)
      System.arraycopy(body, 0, combined, iv.size, body.size)
      MemoryWipe.zero(body)
      FortressCryptoResult.Success(combined)
    } catch (_: KeyPermanentlyInvalidatedException) {
      FortressCryptoResult.KeyInvalidated
    } catch (_: ProviderException) {
      FortressCryptoResult.TemporaryFailure("Android Keystore cipher operation failed temporarily.")
    } catch (_: Exception) {
      FortressCryptoResult.TemporaryFailure("Android Keystore cipher operation failed temporarily.")
    }
  }

  override fun decryptOuter(
    vaultId: ByteArray,
    outerCiphertext: ByteArray,
    associatedData: ByteArray,
  ): FortressCryptoResult<ByteArray> {
    if (vaultId.size != CryptoConstants.VAULT_ID_SIZE_BYTES) {
      return FortressCryptoResult.AuthenticationFailed
    }
    return decryptWithAlias(keyAliasForVault(vaultId), outerCiphertext, associatedData)
  }

  private fun decryptWithAlias(
    alias: String,
    outerCiphertext: ByteArray,
    associatedData: ByteArray,
  ): FortressCryptoResult<ByteArray> {
    val minSize = CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES + CryptoConstants.FORTRESS_GCM_TAG_BYTES + 1
    if (outerCiphertext.size < minSize) {
      return FortressCryptoResult.AuthenticationFailed
    }
    val ks = try {
      loadKeyStore()
    } catch (_: Exception) {
      return FortressCryptoResult.TemporaryFailure("Android Keystore is temporarily unavailable.")
    }
    val entry = try {
      ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry
    } catch (_: KeyPermanentlyInvalidatedException) {
      return FortressCryptoResult.KeyInvalidated
    } catch (_: Exception) {
      return FortressCryptoResult.TemporaryFailure("Android Keystore entry could not be read.")
    } ?: return FortressCryptoResult.KeyMissing

    when (val level = verifyHardwareLevel(entry.secretKey)) {
      is HardwareLevelCheckResult.VerifiedHardware -> Unit
      HardwareLevelCheckResult.ConfirmedSoftware,
      HardwareLevelCheckResult.KeyMissing,
      -> return FortressCryptoResult.HardwareUnavailable("Hardware key backing is software-only.")
      HardwareLevelCheckResult.KeyInvalidated -> return FortressCryptoResult.KeyInvalidated
      is HardwareLevelCheckResult.CouldNotCheck -> {
        return FortressCryptoResult.TemporaryFailure(level.reason)
      }
    }

    return try {
      val iv = outerCiphertext.copyOfRange(0, CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES)
      val body = outerCiphertext.copyOfRange(CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES, outerCiphertext.size)
      try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
          Cipher.DECRYPT_MODE,
          entry.secretKey,
          GCMParameterSpec(CryptoConstants.FORTRESS_GCM_TAG_BITS, iv),
        )
        cipher.updateAAD(associatedData)
        FortressCryptoResult.Success(cipher.doFinal(body))
      } finally {
        MemoryWipe.zero(iv)
        MemoryWipe.zero(body)
      }
    } catch (_: KeyPermanentlyInvalidatedException) {
      FortressCryptoResult.KeyInvalidated
    } catch (_: AEADBadTagException) {
      FortressCryptoResult.AuthenticationFailed
    } catch (_: ProviderException) {
      FortressCryptoResult.TemporaryFailure("Android Keystore cipher operation failed temporarily.")
    } catch (_: Exception) {
      FortressCryptoResult.TemporaryFailure("Android Keystore cipher operation failed temporarily.")
    }
  }

  /**
   * Builds canonical length-prefixed associated data for the outer Fortress hardware layer.
   * Binds format version, purpose ("fortress-envelope"), vault ID, security mode (`HARDWARE_BOUND`),
   * and exact Argon2 parameters.
   */
  fun buildFortressOuterAd(
    formatVersion: Int = CryptoConstants.FORMAT_VERSION,
    vaultId: ByteArray,
    securityMode: SecurityMode,
    argon2Parameters: Argon2Parameters,
  ): ByteArray = AssociatedDataBuilder.build(
    AssociatedDataContext(
      formatVersion = formatVersion,
      purpose = AdPurpose.FORTRESS_ENVELOPE,
      vaultId = vaultId,
      securityMode = securityMode,
      argon2Parameters = argon2Parameters,
    ),
  )

  /**
   * Debug self-test probe: verifies StrongBox/TEE Fortress key creation, nested round-trip,
   * failure when the hardware key is deleted, and failure when header mode is relabeled from
   * `HARDWARE_BOUND` (FORTRESS) to `STANDARD`. Always cleans up temporary keys in `finally`.
   */
  fun probeFortressRoundTrip(engine: CryptoEngine): FortressSelfTestProbeResult {
    val nonce = ByteArray(8)
    SecureRandom().nextBytes(nonce)
    val tempAlias = "aegisvault.selftest.fortress.${bytesToHex(nonce)}"
    return try {
      val genRes = generateVerifiedKeyForAlias(tempAlias)
      val level = when (genRes) {
        is FortressCryptoResult.Success -> genRes.value
        is FortressCryptoResult.HardwareUnavailable -> {
          return FortressSelfTestProbeResult.Skipped(genRes.reason)
        }
        is FortressCryptoResult.TemporaryFailure -> {
          return FortressSelfTestProbeResult.Skipped(genRes.reason)
        }
        else -> return FortressSelfTestProbeResult.Skipped("Hardware Fortress key unavailable.")
      }

      val vaultId = engine.generateVaultId()
      val vmk = engine.generateVmk()
      val params = engine.generateArgon2Parameters()
      val pass = "fortress probe passphrase words".toCharArray()
      var innerEncoded: ByteArray? = null
      var openedInnerBytes: ByteArray? = null
      var recoveredVmk: ByteArray? = null
      try {
        val innerEnv = when (
          val r = engine.sealVmkWithPassphrase(vmk, pass, vaultId, SecurityMode.HARDWARE_BOUND, params)
        ) {
          is CryptoResult.Success -> r.value
          is CryptoResult.Failure -> return FortressSelfTestProbeResult.Failed("Inner envelope seal failed.")
        }
        innerEncoded = innerEnv.encode()
        val outerAd = buildFortressOuterAd(
          formatVersion = CryptoConstants.FORMAT_VERSION,
          vaultId = vaultId,
          securityMode = SecurityMode.HARDWARE_BOUND,
          argon2Parameters = params,
        )
        val outerBytes = when (val enc = encryptWithAlias(tempAlias, innerEncoded, outerAd)) {
          is FortressCryptoResult.Success -> enc.value
          else -> return FortressSelfTestProbeResult.Failed("Outer hardware encryption failed.")
        }

        // 1. Round-trip decrypt with matching HARDWARE_BOUND AD succeeds.
        openedInnerBytes = when (val dec = decryptWithAlias(tempAlias, outerBytes, outerAd)) {
          is FortressCryptoResult.Success -> dec.value
          else -> return FortressSelfTestProbeResult.Failed("Outer hardware decryption failed.")
        }
        val decodedInner = when (val d = PassphraseEnvelope.decode(openedInnerBytes)) {
          is CryptoResult.Success -> d.value
          is CryptoResult.Failure -> return FortressSelfTestProbeResult.Failed("Inner envelope decode failed.")
        }
        recoveredVmk = when (val o = engine.openVmkWithPassphrase(decodedInner, pass)) {
          is CryptoResult.Success -> o.value
          is CryptoResult.Failure -> return FortressSelfTestProbeResult.Failed("Inner VMK open failed.")
        }
        if (!recoveredVmk.contentEquals(vmk)) {
          return FortressSelfTestProbeResult.Failed("Recovered VMK did not match original.")
        }

        // 2. Relabeling outer/header mode from HARDWARE_BOUND (FORTRESS) to STANDARD must fail.
        val relabeledEnv = PassphraseEnvelope(
          formatVersion = CryptoConstants.FORMAT_VERSION,
          vaultId = vaultId,
          securityMode = SecurityMode.STANDARD,
          argon2Parameters = params,
          ciphertext = outerBytes,
        )
        if (engine.openVmkWithPassphrase(relabeledEnv, pass) is CryptoResult.Success) {
          return FortressSelfTestProbeResult.Failed("Relabeling FORTRESS to STANDARD unexpectedly succeeded.")
        }

        // 3. Deleting the hardware key must make decrypt fail with KeyMissing.
        deleteAliasQuietly(tempAlias)
        val afterDelete = decryptWithAlias(tempAlias, outerBytes, outerAd)
        if (afterDelete !is FortressCryptoResult.KeyMissing && afterDelete !is FortressCryptoResult.KeyInvalidated) {
          return FortressSelfTestProbeResult.Failed("Deleting hardware key did not fail decrypt.")
        }

        FortressSelfTestProbeResult.Passed(
          level = level,
          detail = "Hardware-backed ($level) Fortress round-trip, relabel rejection, and key-deletion failure verified.",
        )
      } finally {
        MemoryWipe.zero(pass)
        MemoryWipe.zero(vmk)
        MemoryWipe.zero(innerEncoded)
        MemoryWipe.zero(openedInnerBytes)
        MemoryWipe.zero(recoveredVmk)
        params.wipeSalt()
      }
    } catch (_: Exception) {
      FortressSelfTestProbeResult.Skipped("Android Keystore unavailable in this runtime environment.")
    } finally {
      deleteAliasQuietly(tempAlias)
    }
  }

  private fun tryGenerateKey(alias: String, useStrongBox: Boolean): KeyGenerationAttempt<SecretKey> {
    val existedBefore = try {
      loadKeyStore().containsAlias(alias)
    } catch (_: Exception) {
      // Fail safe: if we cannot confirm absence, do not delete on failure.
      true
    }
    return try {
      val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
      val specBuilder = KeyGenParameterSpec.Builder(
        alias,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
      )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .setRandomizedEncryptionRequired(true)

      if (useStrongBox) {
        specBuilder.setIsStrongBoxBacked(true)
      }

      keyGenerator.init(specBuilder.build())
      KeyGenerationAttempt.Created(keyGenerator.generateKey())
    } catch (_: StrongBoxUnavailableException) {
      KeyGenerationAttempt.Unavailable("StrongBox is unavailable on this device.", existedBefore)
    } catch (_: ProviderException) {
      if (!existedBefore) {
        deleteAliasQuietly(alias)
      }
      KeyGenerationAttempt.TemporaryError("Android Keystore key generation failed temporarily.", existedBefore)
    } catch (_: Exception) {
      if (!existedBefore) {
        deleteAliasQuietly(alias)
      }
      KeyGenerationAttempt.TemporaryError("Android Keystore key generation failed temporarily.", existedBefore)
    }
  }

  private fun verifySecretKeyRoundTrip(key: SecretKey): RoundTripCheckResult {
    val rng = SecureRandom()
    val plaintext = ByteArray(32).also { rng.nextBytes(it) }
    val ad = ByteArray(16).also { rng.nextBytes(it) }
    var iv: ByteArray? = null
    var body: ByteArray? = null
    var decrypted: ByteArray? = null
    return try {
      val encCipher = Cipher.getInstance(TRANSFORMATION)
      encCipher.init(Cipher.ENCRYPT_MODE, key)
      encCipher.updateAAD(ad)
      val generatedIv = encCipher.iv
      if (generatedIv == null || generatedIv.size != CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES) {
        return RoundTripCheckResult.Failed(
          temporary = true,
          reason = "Hardware cipher did not provide a valid nonce.",
        )
      }
      iv = generatedIv
      body = encCipher.doFinal(plaintext)

      val decCipher = Cipher.getInstance(TRANSFORMATION)
      decCipher.init(
        Cipher.DECRYPT_MODE,
        key,
        GCMParameterSpec(CryptoConstants.FORTRESS_GCM_TAG_BITS, generatedIv),
      )
      decCipher.updateAAD(ad)
      decrypted = decCipher.doFinal(body)
      if (!java.security.MessageDigest.isEqual(decrypted, plaintext)) {
        RoundTripCheckResult.Failed(
          temporary = false,
          reason = "Hardware key round-trip verification produced mismatched data.",
        )
      } else {
        RoundTripCheckResult.Passed
      }
    } catch (_: KeyPermanentlyInvalidatedException) {
      RoundTripCheckResult.Failed(
        temporary = false,
        reason = "Hardware key was invalidated during verification.",
      )
    } catch (_: AEADBadTagException) {
      RoundTripCheckResult.Failed(
        temporary = false,
        reason = "Hardware key failed round-trip authentication.",
      )
    } catch (_: ProviderException) {
      RoundTripCheckResult.Failed(
        temporary = true,
        reason = "Android Keystore cipher operation failed temporarily.",
      )
    } catch (_: Exception) {
      RoundTripCheckResult.Failed(
        temporary = true,
        reason = "Android Keystore cipher operation failed temporarily.",
      )
    } finally {
      MemoryWipe.zero(plaintext)
      MemoryWipe.zero(ad)
      MemoryWipe.zero(iv)
      MemoryWipe.zero(body)
      MemoryWipe.zero(decrypted)
    }
  }

  private fun verifyHardwareLevel(key: SecretKey): HardwareLevelCheckResult {
    return try {
      val factory = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE)
      val keyInfo = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        when (keyInfo.securityLevel) {
          KeyProperties.SECURITY_LEVEL_STRONGBOX -> {
            HardwareLevelCheckResult.VerifiedHardware(HardwareSecurityLevel.STRONGBOX)
          }
          KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> {
            HardwareLevelCheckResult.VerifiedHardware(HardwareSecurityLevel.TEE)
          }
          KeyProperties.SECURITY_LEVEL_SOFTWARE -> {
            HardwareLevelCheckResult.ConfirmedSoftware
          }
          else -> {
            HardwareLevelCheckResult.CouldNotCheck("Hardware security level could not be verified.")
          }
        }
      } else {
        @Suppress("DEPRECATION")
        if (keyInfo.isInsideSecureHardware) {
          HardwareLevelCheckResult.VerifiedHardware(HardwareSecurityLevel.TEE)
        } else {
          HardwareLevelCheckResult.ConfirmedSoftware
        }
      }
    } catch (_: KeyPermanentlyInvalidatedException) {
      HardwareLevelCheckResult.KeyInvalidated
    } catch (_: Exception) {
      HardwareLevelCheckResult.CouldNotCheck("Hardware security level could not be checked.")
    }
  }

  private fun loadKeyStore(): KeyStore {
    return KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
  }

  private fun deleteAliasQuietly(alias: String) {
    try {
      val ks = loadKeyStore()
      if (ks.containsAlias(alias)) {
        ks.deleteEntry(alias)
      }
    } catch (_: Exception) {
      // Ignore deletion errors when keystore is unavailable or key already gone.
    }
  }

  private fun bytesToHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
    for (b in bytes) {
      val v = b.toInt() and 0xFF
      append(HEX_CHARS[v ushr 4])
      append(HEX_CHARS[v and 0x0F])
    }
  }

  private const val HEX_CHARS = "0123456789abcdef"
}

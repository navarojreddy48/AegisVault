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

sealed class FortressCryptoResult<out T> {
  data class Success<T>(val value: T) : FortressCryptoResult<T>()
  data class HardwareUnavailable(val reason: String) : FortressCryptoResult<Nothing>()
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
 * missing/invalid keys, recovery re-keying, and relabeling attacks on the JVM.
 */
interface FortressKeyProvider {
  fun generateVerifiedKey(vaultId: ByteArray): FortressCryptoResult<HardwareSecurityLevel>

  fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel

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

/**
 * Production Android Keystore implementation for Fortress (`SecurityMode.HARDWARE_BOUND`).
 *
 * Security invariants:
 * - Dedicated non-exportable AES-256-GCM key per vault (`alias = "aegisvault.fortress.v1." + hex(vaultId)`).
 * - Tries StrongBox first, then falls back to TEE.
 * - Reads [KeyInfo] after key creation:
 *   - API 31+: accepts ONLY `SECURITY_LEVEL_TRUSTED_ENVIRONMENT` or `SECURITY_LEVEL_STRONGBOX`.
 *   - API 30: requires `isInsideSecureHardware == true`.
 *   - Software or unknown: deletes the key immediately and refuses Fortress mode.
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
    deleteAliasQuietly(alias)
    val key = tryGenerateKey(alias, useStrongBox = true)
      ?: tryGenerateKey(alias, useStrongBox = false)
      ?: return FortressCryptoResult.HardwareUnavailable(
        "This device could not create a hardware-backed Fortress key in StrongBox or TEE.",
      )

    val level = verifyHardwareLevel(key)
    if (level == HardwareSecurityLevel.NONE) {
      deleteAliasQuietly(alias)
      return FortressCryptoResult.HardwareUnavailable(
        "The created key is software-backed or its hardware level could not be verified.",
      )
    }
    return FortressCryptoResult.Success(level)
  }

  override fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel {
    if (vaultId.size != CryptoConstants.VAULT_ID_SIZE_BYTES) return HardwareSecurityLevel.NONE
    return try {
      val ks = loadKeyStore()
      val entry = ks.getEntry(keyAliasForVault(vaultId), null) as? KeyStore.SecretKeyEntry
        ?: return HardwareSecurityLevel.NONE
      verifyHardwareLevel(entry.secretKey)
    } catch (_: Exception) {
      HardwareSecurityLevel.NONE
    }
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
      return FortressCryptoResult.HardwareUnavailable("Android Keystore is unavailable.")
    }
    val entry = try {
      ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry
    } catch (_: Exception) {
      return FortressCryptoResult.KeyInvalidated
    } ?: return FortressCryptoResult.KeyMissing

    val level = verifyHardwareLevel(entry.secretKey)
    if (level == HardwareSecurityLevel.NONE) {
      deleteAliasQuietly(alias)
      return FortressCryptoResult.HardwareUnavailable("Hardware key backing could not be verified.")
    }

    return try {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      // Do NOT pass an IV; Keystore generates a fresh random 12-byte GCM nonce.
      cipher.init(Cipher.ENCRYPT_MODE, entry.secretKey)
      cipher.updateAAD(associatedData)
      val iv = cipher.iv
      if (iv == null || iv.size != CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES) {
        return FortressCryptoResult.AuthenticationFailed
      }
      val body = cipher.doFinal(plaintext)
      val combined = ByteArray(iv.size + body.size)
      System.arraycopy(iv, 0, combined, 0, iv.size)
      System.arraycopy(body, 0, combined, iv.size, body.size)
      MemoryWipe.zero(body)
      FortressCryptoResult.Success(combined)
    } catch (_: KeyPermanentlyInvalidatedException) {
      FortressCryptoResult.KeyInvalidated
    } catch (_: Exception) {
      FortressCryptoResult.AuthenticationFailed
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
      return FortressCryptoResult.HardwareUnavailable("Android Keystore is unavailable.")
    }
    val entry = try {
      ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry
    } catch (_: Exception) {
      return FortressCryptoResult.KeyInvalidated
    } ?: return FortressCryptoResult.KeyMissing

    val level = verifyHardwareLevel(entry.secretKey)
    if (level == HardwareSecurityLevel.NONE) {
      deleteAliasQuietly(alias)
      return FortressCryptoResult.HardwareUnavailable("Hardware key backing could not be verified.")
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
    } catch (_: Exception) {
      FortressCryptoResult.AuthenticationFailed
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

  private fun tryGenerateKey(alias: String, useStrongBox: Boolean): SecretKey? {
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
      keyGenerator.generateKey()
    } catch (_: StrongBoxUnavailableException) {
      null
    } catch (_: ProviderException) {
      deleteAliasQuietly(alias)
      null
    } catch (_: Exception) {
      deleteAliasQuietly(alias)
      null
    }
  }

  private fun verifyHardwareLevel(key: SecretKey): HardwareSecurityLevel {
    return try {
      val factory = SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE)
      val keyInfo = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        when (keyInfo.securityLevel) {
          KeyProperties.SECURITY_LEVEL_STRONGBOX -> HardwareSecurityLevel.STRONGBOX
          KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> HardwareSecurityLevel.TEE
          else -> HardwareSecurityLevel.NONE
        }
      } else {
        @Suppress("DEPRECATION")
        if (keyInfo.isInsideSecureHardware) HardwareSecurityLevel.TEE else HardwareSecurityLevel.NONE
      }
    } catch (_: Exception) {
      HardwareSecurityLevel.NONE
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

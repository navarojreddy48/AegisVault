package com.aegisvault.app.crypto

import java.io.InputStream
import java.io.OutputStream

interface CryptoEngine {
  fun generateRandomBytes(size: Int): ByteArray

  fun generateVaultId(): ByteArray

  fun generateVmk(): ByteArray

  fun generateDek(): ByteArray

  fun generateArgon2Parameters(
    memoryKiB: Int = CryptoConstants.ARGON2_DEFAULT_MEMORY_KIB,
    iterations: Int = CryptoConstants.ARGON2_DEFAULT_ITERATIONS,
    parallelism: Int = CryptoConstants.ARGON2_DEFAULT_PARALLELISM,
  ): Argon2Parameters

  /**
   * Derives a 32-byte key from [passphrase] using Argon2id v1.3 after Unicode NFKC normalization
   * and UTF-8 encoding. Rejects out-of-range [parameters] before allocating Argon2 memory.
   *
   * Call off the main thread.
   */
  fun derivePassphraseKey(
    passphrase: CharArray,
    parameters: Argon2Parameters,
  ): ByteArray

  suspend fun derivePassphraseKeyAsync(
    passphrase: CharArray,
    parameters: Argon2Parameters,
  ): ByteArray

  fun deriveSubkey(
    masterKey: ByteArray,
    infoLabel: ByteArray,
    salt: ByteArray? = null,
    outputLength: Int = CryptoConstants.SUBKEY_SIZE_BYTES,
  ): ByteArray

  fun deriveVaultKeys(vmk: ByteArray): DerivedVaultKeys

  fun encryptSmall(
    key: ByteArray,
    plaintext: ByteArray,
    associatedData: ByteArray,
  ): ByteArray

  fun decryptSmall(
    key: ByteArray,
    ciphertext: ByteArray,
    associatedData: ByteArray,
  ): CryptoResult<ByteArray>

  fun sealVmkWithPassphrase(
    vmk: ByteArray,
    passphrase: CharArray,
    vaultId: ByteArray,
    securityMode: SecurityMode,
    parameters: Argon2Parameters = generateArgon2Parameters(),
  ): CryptoResult<PassphraseEnvelope>

  suspend fun sealVmkWithPassphraseAsync(
    vmk: ByteArray,
    passphrase: CharArray,
    vaultId: ByteArray,
    securityMode: SecurityMode,
    parameters: Argon2Parameters = generateArgon2Parameters(),
  ): CryptoResult<PassphraseEnvelope>

  fun openVmkWithPassphrase(
    envelope: PassphraseEnvelope,
    passphrase: CharArray,
  ): CryptoResult<ByteArray>

  suspend fun openVmkWithPassphraseAsync(
    envelope: PassphraseEnvelope,
    passphrase: CharArray,
  ): CryptoResult<ByteArray>

  fun wrapDek(
    dekWrapKey: ByteArray,
    dek: ByteArray,
    context: AssociatedDataContext,
  ): CryptoResult<ByteArray>

  fun unwrapDek(
    dekWrapKey: ByteArray,
    wrappedDek: ByteArray,
    context: AssociatedDataContext,
  ): CryptoResult<ByteArray>

  /**
   * Encrypts [input] into [output] using AesGcmHkdfStreaming (1 MiB ciphertext segment size,
   * first segment offset 0, HmacSha256, 32-byte key). Returns total plaintext bytes processed.
   *
   * Call off the main thread.
   */
  fun encryptStream(
    dek: ByteArray,
    input: InputStream,
    output: OutputStream,
    associatedData: ByteArray,
  ): CryptoResult<Long>

  suspend fun encryptStreamAsync(
    dek: ByteArray,
    input: InputStream,
    output: OutputStream,
    associatedData: ByteArray,
  ): CryptoResult<Long>

  /**
   * Decrypts [input] completely to its verified end and verifies no trailing bytes remain
   * before returning plaintext. Never returns partial plaintext.
   *
   * Call off the main thread.
   */
  fun decryptStream(
    dek: ByteArray,
    input: InputStream,
    associatedData: ByteArray,
  ): CryptoResult<ByteArray>

  suspend fun decryptStreamAsync(
    dek: ByteArray,
    input: InputStream,
    associatedData: ByteArray,
  ): CryptoResult<ByteArray>

  fun expectedStreamCiphertextLength(plaintextLength: Long): Long

  fun generateRecoveryCode(): CharArray

  fun decodeAndVerifyRecoveryCode(input: CharArray): CryptoResult<ByteArray>

  fun formatRecoveryCodeGroups(codeChars: CharArray): List<String>

  fun normalizeRecoveryGroup(groupInput: CharArray): CharArray?

  fun sealVmkWithRecoveryCode(
    vmk: ByteArray,
    recoverySecret: ByteArray,
    vaultId: ByteArray,
    securityMode: SecurityMode,
  ): CryptoResult<RecoveryEnvelope>

  fun openVmkWithRecoveryCode(
    envelope: RecoveryEnvelope,
    recoverySecret: ByteArray,
  ): CryptoResult<ByteArray>
}

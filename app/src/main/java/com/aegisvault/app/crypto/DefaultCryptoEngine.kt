package com.aegisvault.app.crypto

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import com.google.crypto.tink.subtle.Hkdf
import com.google.crypto.tink.subtle.XChaCha20Poly1305
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.CharBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters as BcArgon2Parameters

/**
 * Low-level Bouncy Castle Argon2id v1.3 primitive wrapper.
 * Does NOT register Bouncy Castle as a JCA security provider.
 *
 * Vault callers MUST use [CryptoEngine.derivePassphraseKey] which enforces vault parameter bounds
 * before allocating memory. This primitive exists so official RFC 9106 test vectors (whose
 * parameters lie outside vault limits) can be verified directly by unit tests and debug self-tests.
 */
internal object Argon2Primitive {
  fun hash(
    password: ByteArray,
    salt: ByteArray,
    memoryKiB: Int,
    iterations: Int,
    parallelism: Int,
    outputLength: Int,
    secret: ByteArray? = null,
    associatedData: ByteArray? = null,
  ): ByteArray {
    if (memoryKiB <= 0 || iterations <= 0 || parallelism <= 0 || outputLength <= 0) {
      throw IllegalArgumentException("Argon2 primitive parameters must be positive.")
    }
    val builder = BcArgon2Parameters.Builder(BcArgon2Parameters.ARGON2_id)
      .withVersion(BcArgon2Parameters.ARGON2_VERSION_13)
      .withMemoryAsKB(memoryKiB)
      .withIterations(iterations)
      .withParallelism(parallelism)
      .withSalt(salt)

    if (secret != null && secret.isNotEmpty()) {
      builder.withSecret(secret)
    }
    if (associatedData != null && associatedData.isNotEmpty()) {
      builder.withAdditional(associatedData)
    }

    val generator = Argon2BytesGenerator()
    val output = ByteArray(outputLength)
    generator.init(builder.build())
    generator.generateBytes(password, output, 0, output.size)
    return output
  }
}

class DefaultCryptoEngine(
  private val secureRandom: SecureRandom = SecureRandom(),
) : CryptoEngine {

  override fun generateRandomBytes(size: Int): ByteArray {
    if (size < 0) {
      throw IllegalArgumentException("Random byte length must be non-negative.")
    }
    return ByteArray(size).also { secureRandom.nextBytes(it) }
  }

  override fun generateVaultId(): ByteArray = generateRandomBytes(CryptoConstants.VAULT_ID_SIZE_BYTES)

  override fun generateVmk(): ByteArray = generateRandomBytes(CryptoConstants.VMK_SIZE_BYTES)

  override fun generateDek(): ByteArray = generateRandomBytes(CryptoConstants.DEK_SIZE_BYTES)

  override fun generateArgon2Parameters(
    memoryKiB: Int,
    iterations: Int,
    parallelism: Int,
  ): Argon2Parameters {
    val salt = generateRandomBytes(CryptoConstants.ARGON2_SALT_SIZE_BYTES)
    val params = Argon2Parameters(
      memoryKiB = memoryKiB,
      iterations = iterations,
      parallelism = parallelism,
      salt = salt,
    )
    MemoryWipe.zero(salt)
    params.requireValidVaultBounds()
    return params
  }

  override fun derivePassphraseKey(
    passphrase: CharArray,
    parameters: Argon2Parameters,
  ): ByteArray {
    // Validate bounds BEFORE allocating any Argon2 memory.
    parameters.requireValidVaultBounds()

    val normalizedBytes = normalizePassphraseToUtf8(passphrase)
    val saltCopy = parameters.copySalt()
    return try {
      Argon2Primitive.hash(
        password = normalizedBytes,
        salt = saltCopy,
        memoryKiB = parameters.memoryKiB,
        iterations = parameters.iterations,
        parallelism = parameters.parallelism,
        outputLength = CryptoConstants.ARGON2_OUTPUT_SIZE_BYTES,
      )
    } finally {
      MemoryWipe.zero(normalizedBytes, saltCopy)
    }
  }

  override suspend fun derivePassphraseKeyAsync(
    passphrase: CharArray,
    parameters: Argon2Parameters,
  ): ByteArray = withContext(Dispatchers.Default) {
    derivePassphraseKey(passphrase, parameters)
  }

  override fun deriveSubkey(
    masterKey: ByteArray,
    infoLabel: ByteArray,
    salt: ByteArray?,
    outputLength: Int,
  ): ByteArray {
    if (masterKey.isEmpty() || outputLength <= 0) {
      throw IllegalArgumentException("Invalid HKDF input parameters.")
    }
    return Hkdf.computeHkdf(
      CryptoConstants.HKDF_MAC_ALGORITHM,
      masterKey,
      salt ?: ByteArray(0),
      infoLabel,
      outputLength,
    )
  }

  override fun deriveVaultKeys(vmk: ByteArray): DerivedVaultKeys {
    if (vmk.size != CryptoConstants.VMK_SIZE_BYTES) {
      throw IllegalArgumentException("VMK must be 32 bytes.")
    }
    val indexKey = deriveSubkey(vmk, CryptoConstants.INFO_INDEX)
    val dekWrapKey = deriveSubkey(vmk, CryptoConstants.INFO_DEK_WRAP)
    val backupManifestKey = deriveSubkey(vmk, CryptoConstants.INFO_BACKUP_MANIFEST)
    return DerivedVaultKeys(
      indexKey = indexKey,
      dekWrapKey = dekWrapKey,
      backupManifestKey = backupManifestKey,
    )
  }

  override fun encryptSmall(
    key: ByteArray,
    plaintext: ByteArray,
    associatedData: ByteArray,
  ): ByteArray {
    requireKeySize(key, CryptoConstants.SUBKEY_SIZE_BYTES)
    val cipher = XChaCha20Poly1305(key)
    return cipher.encrypt(plaintext, associatedData)
  }

  override fun decryptSmall(
    key: ByteArray,
    ciphertext: ByteArray,
    associatedData: ByteArray,
  ): CryptoResult<ByteArray> {
    if (key.size != CryptoConstants.SUBKEY_SIZE_BYTES) {
      return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    }
    return try {
      val cipher = XChaCha20Poly1305(key)
      CryptoResult.Success(cipher.decrypt(ciphertext, associatedData))
    } catch (_: GeneralSecurityException) {
      CryptoResult.Failure(CryptoErrorReason.AUTHENTICATION_FAILED)
    } catch (_: IllegalArgumentException) {
      CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
    }
  }

  override fun sealVmkWithPassphrase(
    vmk: ByteArray,
    passphrase: CharArray,
    vaultId: ByteArray,
    securityMode: SecurityMode,
    parameters: Argon2Parameters,
  ): CryptoResult<PassphraseEnvelope> {
    if (vmk.size != CryptoConstants.VMK_SIZE_BYTES || vaultId.isEmpty() || !parameters.isWithinVaultBounds()) {
      return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    }
    var derivedKey: ByteArray? = null
    return try {
      derivedKey = derivePassphraseKey(passphrase, parameters)
      val ad = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = CryptoConstants.FORMAT_VERSION,
          purpose = AdPurpose.VMK_ENVELOPE,
          vaultId = vaultId,
          securityMode = securityMode,
          argon2Parameters = parameters,
        ),
      )
      val ciphertext = encryptSmall(derivedKey, vmk, ad)
      CryptoResult.Success(
        PassphraseEnvelope(
          formatVersion = CryptoConstants.FORMAT_VERSION,
          vaultId = vaultId,
          securityMode = securityMode,
          argon2Parameters = parameters,
          ciphertext = ciphertext,
        ),
      )
    } catch (_: IllegalArgumentException) {
      CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    } catch (_: GeneralSecurityException) {
      CryptoResult.Failure(CryptoErrorReason.CRYPTO_FAILURE)
    } finally {
      MemoryWipe.zero(derivedKey)
    }
  }

  override suspend fun sealVmkWithPassphraseAsync(
    vmk: ByteArray,
    passphrase: CharArray,
    vaultId: ByteArray,
    securityMode: SecurityMode,
    parameters: Argon2Parameters,
  ): CryptoResult<PassphraseEnvelope> = withContext(Dispatchers.Default) {
    sealVmkWithPassphrase(vmk, passphrase, vaultId, securityMode, parameters)
  }

  override fun openVmkWithPassphrase(
    envelope: PassphraseEnvelope,
    passphrase: CharArray,
  ): CryptoResult<ByteArray> {
    if (envelope.formatVersion != CryptoConstants.FORMAT_VERSION || !envelope.argon2Parameters.isWithinVaultBounds()) {
      return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    }
    var derivedKey: ByteArray? = null
    return try {
      derivedKey = derivePassphraseKey(passphrase, envelope.argon2Parameters)
      val ad = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = envelope.formatVersion,
          purpose = AdPurpose.VMK_ENVELOPE,
          vaultId = envelope.vaultId,
          securityMode = envelope.securityMode,
          argon2Parameters = envelope.argon2Parameters,
        ),
      )
      when (val result = decryptSmall(derivedKey, envelope.ciphertext, ad)) {
        is CryptoResult.Success -> {
          if (result.value.size != CryptoConstants.VMK_SIZE_BYTES) {
            MemoryWipe.zero(result.value)
            CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          } else {
            result
          }
        }
        is CryptoResult.Failure -> result
      }
    } catch (_: IllegalArgumentException) {
      CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    } catch (_: GeneralSecurityException) {
      CryptoResult.Failure(CryptoErrorReason.AUTHENTICATION_FAILED)
    } finally {
      MemoryWipe.zero(derivedKey)
    }
  }

  override suspend fun openVmkWithPassphraseAsync(
    envelope: PassphraseEnvelope,
    passphrase: CharArray,
  ): CryptoResult<ByteArray> = withContext(Dispatchers.Default) {
    openVmkWithPassphrase(envelope, passphrase)
  }

  override fun wrapDek(
    dekWrapKey: ByteArray,
    dek: ByteArray,
    context: AssociatedDataContext,
  ): CryptoResult<ByteArray> {
    if (dekWrapKey.size != CryptoConstants.SUBKEY_SIZE_BYTES ||
      dek.size != CryptoConstants.DEK_SIZE_BYTES ||
      context.purpose != AdPurpose.DEK_WRAP
    ) {
      return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    }
    return try {
      val ad = AssociatedDataBuilder.build(context)
      CryptoResult.Success(encryptSmall(dekWrapKey, dek, ad))
    } catch (_: IllegalArgumentException) {
      CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    } catch (_: GeneralSecurityException) {
      CryptoResult.Failure(CryptoErrorReason.CRYPTO_FAILURE)
    }
  }

  override fun unwrapDek(
    dekWrapKey: ByteArray,
    wrappedDek: ByteArray,
    context: AssociatedDataContext,
  ): CryptoResult<ByteArray> {
    if (dekWrapKey.size != CryptoConstants.SUBKEY_SIZE_BYTES || context.purpose != AdPurpose.DEK_WRAP) {
      return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    }
    return try {
      val ad = AssociatedDataBuilder.build(context)
      when (val result = decryptSmall(dekWrapKey, wrappedDek, ad)) {
        is CryptoResult.Success -> {
          if (result.value.size != CryptoConstants.DEK_SIZE_BYTES) {
            MemoryWipe.zero(result.value)
            CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          } else {
            result
          }
        }
        is CryptoResult.Failure -> result
      }
    } catch (_: IllegalArgumentException) {
      CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    }
  }

  override fun encryptStream(
    dek: ByteArray,
    input: InputStream,
    output: OutputStream,
    associatedData: ByteArray,
  ): CryptoResult<Long> {
    if (dek.size != CryptoConstants.DEK_SIZE_BYTES) {
      return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    }
    val buffer = ByteArray(CryptoConstants.STREAM_BUFFER_SIZE_BYTES)
    return try {
      val streaming = newStreamingAead(dek)
      var totalBytes = 0L
      streaming.newEncryptingStream(output, associatedData).use { encryptingStream ->
        while (true) {
          val read = input.read(buffer)
          if (read == -1) break
          encryptingStream.write(buffer, 0, read)
          totalBytes += read
        }
      }
      CryptoResult.Success(totalBytes)
    } catch (_: GeneralSecurityException) {
      CryptoResult.Failure(CryptoErrorReason.CRYPTO_FAILURE)
    } catch (_: IOException) {
      CryptoResult.Failure(CryptoErrorReason.CRYPTO_FAILURE)
    } catch (_: IllegalArgumentException) {
      CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    } finally {
      MemoryWipe.zero(buffer)
    }
  }

  override suspend fun encryptStreamAsync(
    dek: ByteArray,
    input: InputStream,
    output: OutputStream,
    associatedData: ByteArray,
  ): CryptoResult<Long> = withContext(Dispatchers.IO) {
    encryptStream(dek, input, output, associatedData)
  }

  override fun decryptStream(
    dek: ByteArray,
    input: InputStream,
    associatedData: ByteArray,
  ): CryptoResult<ByteArray> {
    if (dek.size != CryptoConstants.DEK_SIZE_BYTES) {
      return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    }
    val buffer = ByteArray(CryptoConstants.STREAM_BUFFER_SIZE_BYTES)
    val plaintextOut = WipeableByteArrayOutputStream()
    val countingInput = CountingInputStream(input)
    val nonClosingCountingInput = object : InputStream() {
      override fun read(): Int = countingInput.read()
      override fun read(b: ByteArray, off: Int, len: Int): Int = countingInput.read(b, off, len)
      override fun available(): Int = countingInput.available()
      override fun close() {
        // Defer closing until after trailing-byte EOF verification completes.
      }
    }
    return try {
      val streaming = newStreamingAead(dek)
      streaming.newDecryptingStream(nonClosingCountingInput, associatedData).use { decryptingStream ->
        while (true) {
          val read = decryptingStream.read(buffer)
          if (read == -1) break
          plaintextOut.write(buffer, 0, read)
        }
      }

      // Drain any unread bytes left in the underlying stream so appended garbage is rejected.
      val remainingByte = countingInput.read()
      if (remainingByte != -1) {
        return CryptoResult.Failure(CryptoErrorReason.INTEGRITY_CHECK_FAILED)
      }

      val decryptedBytes = plaintextOut.toByteArray()
      val expectedCiphertextLength = expectedStreamCiphertextLength(decryptedBytes.size.toLong())
      if (countingInput.bytesRead != expectedCiphertextLength) {
        MemoryWipe.zero(decryptedBytes)
        return CryptoResult.Failure(CryptoErrorReason.INTEGRITY_CHECK_FAILED)
      }

      CryptoResult.Success(decryptedBytes)
    } catch (_: GeneralSecurityException) {
      CryptoResult.Failure(CryptoErrorReason.AUTHENTICATION_FAILED)
    } catch (_: IOException) {
      CryptoResult.Failure(CryptoErrorReason.AUTHENTICATION_FAILED)
    } catch (_: IllegalArgumentException) {
      CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
    } finally {
      MemoryWipe.zero(buffer)
      plaintextOut.close()
    }
  }

  override suspend fun decryptStreamAsync(
    dek: ByteArray,
    input: InputStream,
    associatedData: ByteArray,
  ): CryptoResult<ByteArray> = withContext(Dispatchers.IO) {
    decryptStream(dek, input, associatedData)
  }

  override fun expectedStreamCiphertextLength(plaintextLength: Long): Long =
    Companion.expectedStreamCiphertextLength(plaintextLength)

  override fun generateRecoveryCode(): CharArray {
    val secret = generateRandomBytes(CryptoConstants.RECOVERY_SECRET_SIZE_BYTES)
    return try {
      RecoveryCodeCodec.encodeFromSecret(secret)
    } finally {
      MemoryWipe.zero(secret)
    }
  }

  override fun decodeAndVerifyRecoveryCode(input: CharArray): CryptoResult<ByteArray> {
    return RecoveryCodeCodec.decodeAndVerify(input)
  }

  override fun formatRecoveryCodeGroups(codeChars: CharArray): List<String> {
    return RecoveryCodeCodec.formatGroups(codeChars)
  }

  override fun normalizeRecoveryGroup(groupInput: CharArray): CharArray? {
    return RecoveryCodeCodec.normalizeGroupInput(groupInput)
  }

  override fun sealVmkWithRecoveryCode(
    vmk: ByteArray,
    recoverySecret: ByteArray,
    vaultId: ByteArray,
    securityMode: SecurityMode,
  ): CryptoResult<RecoveryEnvelope> {
    if (vmk.size != CryptoConstants.VMK_SIZE_BYTES ||
      recoverySecret.size != CryptoConstants.RECOVERY_SECRET_SIZE_BYTES ||
      vaultId.isEmpty()
    ) {
      return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    }
    var recoveryKey: ByteArray? = null
    return try {
      recoveryKey = deriveSubkey(
        masterKey = recoverySecret,
        infoLabel = CryptoConstants.INFO_RECOVERY,
        salt = vaultId,
        outputLength = CryptoConstants.SUBKEY_SIZE_BYTES,
      )
      val ad = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = CryptoConstants.FORMAT_VERSION,
          purpose = AdPurpose.RECOVERY_ENVELOPE,
          vaultId = vaultId,
          securityMode = securityMode,
        ),
      )
      val ciphertext = encryptSmall(recoveryKey, vmk, ad)
      CryptoResult.Success(
        RecoveryEnvelope(
          formatVersion = CryptoConstants.FORMAT_VERSION,
          vaultId = vaultId,
          securityMode = securityMode,
          ciphertext = ciphertext,
        ),
      )
    } catch (_: IllegalArgumentException) {
      CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    } catch (_: GeneralSecurityException) {
      CryptoResult.Failure(CryptoErrorReason.CRYPTO_FAILURE)
    } finally {
      MemoryWipe.zero(recoveryKey)
    }
  }

  override fun openVmkWithRecoveryCode(
    envelope: RecoveryEnvelope,
    recoverySecret: ByteArray,
  ): CryptoResult<ByteArray> {
    if (envelope.formatVersion != CryptoConstants.FORMAT_VERSION ||
      recoverySecret.size != CryptoConstants.RECOVERY_SECRET_SIZE_BYTES ||
      envelope.vaultId.isEmpty()
    ) {
      return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    }
    var recoveryKey: ByteArray? = null
    return try {
      recoveryKey = deriveSubkey(
        masterKey = recoverySecret,
        infoLabel = CryptoConstants.INFO_RECOVERY,
        salt = envelope.vaultId,
        outputLength = CryptoConstants.SUBKEY_SIZE_BYTES,
      )
      val ad = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = envelope.formatVersion,
          purpose = AdPurpose.RECOVERY_ENVELOPE,
          vaultId = envelope.vaultId,
          securityMode = envelope.securityMode,
        ),
      )
      when (val result = decryptSmall(recoveryKey, envelope.ciphertext, ad)) {
        is CryptoResult.Success -> {
          if (result.value.size != CryptoConstants.VMK_SIZE_BYTES) {
            MemoryWipe.zero(result.value)
            CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          } else {
            result
          }
        }
        is CryptoResult.Failure -> result
      }
    } catch (_: IllegalArgumentException) {
      CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
    } catch (_: GeneralSecurityException) {
      CryptoResult.Failure(CryptoErrorReason.AUTHENTICATION_FAILED)
    } finally {
      MemoryWipe.zero(recoveryKey)
    }
  }

  private fun newStreamingAead(dek: ByteArray): AesGcmHkdfStreaming {
    return AesGcmHkdfStreaming(
      dek,
      CryptoConstants.STREAM_HKDF_ALGORITHM,
      CryptoConstants.STREAM_KEY_SIZE_BYTES,
      CryptoConstants.STREAM_CIPHERTEXT_SEGMENT_SIZE,
      CryptoConstants.STREAM_FIRST_SEGMENT_OFFSET,
    )
  }

  private fun requireKeySize(key: ByteArray, expected: Int) {
    if (key.size != expected) {
      throw IllegalArgumentException("Key length mismatch.")
    }
  }

  /**
   * Normalizes passphrase to Unicode NFKC and encodes to UTF-8 bytes.
   * Note: java.text.Normalizer allocates a transient immutable String; JVM zeroing is best effort.
   */
  private fun normalizePassphraseToUtf8(passphrase: CharArray): ByteArray {
    val normalized = Normalizer.normalize(CharBuffer.wrap(passphrase), Normalizer.Form.NFKC)
    val charBuffer = CharBuffer.wrap(normalized)
    val byteBuffer = Charsets.UTF_8.encode(charBuffer)
    val result = ByteArray(byteBuffer.remaining())
    byteBuffer.get(result)
    if (byteBuffer.hasArray()) {
      MemoryWipe.zero(byteBuffer.array())
    }
    return result
  }

  internal companion object {
    fun expectedStreamCiphertextLength(plaintextLength: Long): Long {
      require(plaintextLength >= 0L) { "Plaintext length must be non-negative." }
      val header = CryptoConstants.STREAM_HEADER_SIZE_BYTES.toLong()
      val segment = CryptoConstants.STREAM_CIPHERTEXT_SEGMENT_SIZE.toLong()
      val tag = CryptoConstants.STREAM_TAG_SIZE_BYTES.toLong()
      val firstSegmentPlaintext = segment - header - tag
      val subsequentSegmentPlaintext = segment - tag

      return if (plaintextLength <= firstSegmentPlaintext) {
        Math.addExact(Math.addExact(header, plaintextLength), tag)
      } else {
        val remaining = plaintextLength - firstSegmentPlaintext
        val fullExtraSegments = remaining / subsequentSegmentPlaintext
        val tailPlaintext = remaining % subsequentSegmentPlaintext
        val extraBytes = Math.multiplyExact(fullExtraSegments, segment)
        if (tailPlaintext == 0L) {
          Math.addExact(segment, extraBytes)
        } else {
          Math.addExact(
            Math.addExact(Math.addExact(segment, extraBytes), tailPlaintext),
            tag,
          )
        }
      }
    }
  }

  private class CountingInputStream(private val delegate: InputStream) : InputStream() {
    var bytesRead: Long = 0L
      private set

    override fun read(): Int {
      val value = delegate.read()
      if (value != -1) bytesRead += 1L
      return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
      val read = delegate.read(b, off, len)
      if (read > 0) bytesRead += read.toLong()
      return read
    }

    override fun close() {
      delegate.close()
    }
  }
}

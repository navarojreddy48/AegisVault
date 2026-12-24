package com.aegisvault.app.crypto

internal object CryptoConstants {
  const val FORMAT_VERSION: Int = 1
  const val AD_DOMAIN: String = "AegisVault"

  val ENVELOPE_MAGIC: ByteArray = byteArrayOf(0x41, 0x45, 0x47, 0x56) // "AEGV"
  const val MAX_VAULT_ID_BYTES: Int = 64
  const val MAX_ENVELOPE_CIPHERTEXT_BYTES: Int = 1024

  const val VAULT_ID_SIZE_BYTES: Int = 16
  const val VMK_SIZE_BYTES: Int = 32
  const val DEK_SIZE_BYTES: Int = 32
  const val SUBKEY_SIZE_BYTES: Int = 32

  const val HKDF_MAC_ALGORITHM: String = "HMACSHA256"
  const val STREAM_HKDF_ALGORITHM: String = "HmacSha256"
  const val STREAM_KEY_SIZE_BYTES: Int = 32
  const val STREAM_CIPHERTEXT_SEGMENT_SIZE: Int = 1_048_576
  const val STREAM_FIRST_SEGMENT_OFFSET: Int = 0
  const val STREAM_HEADER_SIZE_BYTES: Int = 40 // 1 len byte + 32 salt + 7 nonce prefix
  const val STREAM_TAG_SIZE_BYTES: Int = 16
  const val STREAM_BUFFER_SIZE_BYTES: Int = 64 * 1024

  const val ARGON2_VERSION_13: Int = 0x13
  const val ARGON2_DEFAULT_MEMORY_KIB: Int = 65_536
  const val ARGON2_DEFAULT_ITERATIONS: Int = 3
  const val ARGON2_DEFAULT_PARALLELISM: Int = 4
  const val ARGON2_OUTPUT_SIZE_BYTES: Int = 32
  const val ARGON2_SALT_SIZE_BYTES: Int = 16

  const val ARGON2_MIN_MEMORY_KIB: Int = 65_536
  const val ARGON2_MAX_MEMORY_KIB: Int = 262_144
  const val ARGON2_MIN_ITERATIONS: Int = 3
  const val ARGON2_MAX_ITERATIONS: Int = 10
  const val ARGON2_MIN_PARALLELISM: Int = 1
  const val ARGON2_MAX_PARALLELISM: Int = 4

  val INFO_INDEX: ByteArray = "aegisvault/v1/index".toByteArray(Charsets.UTF_8)
  val INFO_DEK_WRAP: ByteArray = "aegisvault/v1/dek-wrap".toByteArray(Charsets.UTF_8)
  val INFO_BACKUP_MANIFEST: ByteArray = "aegisvault/v1/backup-manifest".toByteArray(Charsets.UTF_8)
  val INFO_RECOVERY: ByteArray = "aegisvault/v1/recovery".toByteArray(Charsets.UTF_8)

  val RECOVERY_ENVELOPE_MAGIC: ByteArray = byteArrayOf(0x41, 0x45, 0x47, 0x52) // "AEGR"
  const val RECOVERY_SECRET_SIZE_BYTES: Int = 20
  const val RECOVERY_DATA_CHARS: Int = 32
  const val RECOVERY_CHECKSUM_CHARS: Int = 4
  const val RECOVERY_TOTAL_CHARS: Int = 36
  const val RECOVERY_GROUP_SIZE: Int = 4
  const val RECOVERY_GROUP_COUNT: Int = 9

  val BIOMETRIC_ENVELOPE_MAGIC: ByteArray = byteArrayOf(0x41, 0x45, 0x47, 0x42) // "AEGB"
  const val BIOMETRIC_GCM_IV_SIZE_BYTES: Int = 12
  const val BIOMETRIC_GCM_TAG_BITS: Int = 128
  const val BIOMETRIC_GCM_TAG_BYTES: Int = 16
  const val MAX_BIOMETRIC_CIPHERTEXT_BYTES: Int = 256
  const val MAX_BIOMETRIC_ENVELOPE_FILE_BYTES: Int = 2048

  const val FORTRESS_GCM_IV_SIZE_BYTES: Int = 12
  const val FORTRESS_GCM_TAG_BITS: Int = 128
  const val FORTRESS_GCM_TAG_BYTES: Int = 16
}

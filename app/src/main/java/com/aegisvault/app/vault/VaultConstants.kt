package com.aegisvault.app.vault

object VaultConstants {
  const val VAULT_DIR_NAME = "vault"
  const val VAULT_DIR_NAME_2 = "vault2"
  val VAULT_SLOT_DIR_NAMES: List<String> = listOf(VAULT_DIR_NAME, VAULT_DIR_NAME_2)
  const val HEADER_FILE_NAME = "header"
  const val INDEX_FILE_NAME = "index"

  // Identical second copies of the two small files that a vault cannot open without.
  const val HEADER_COPY_FILE_NAME = "header.copy"
  const val INDEX_COPY_FILE_NAME = "index.copy"

  // Present after the item list was rescued from its copy: files missing from the list are then kept.
  const val KEEP_UNLISTED_FILE_NAME = "keep_unlisted"
  const val OBJECTS_DIR_NAME = "objects"

  const val FORMAT_VERSION: Int = 1

  // Version 2 of the index and backup manifest *plaintext* only: adds folders, favourites, Trash.
  const val EXTENDED_LIST_VERSION: Int = 2

  // Version 3 is version 2 plus pinned items. Written only while something is pinned.
  const val PINNED_LIST_VERSION: Int = 3
  const val MAX_FOLDER_COUNT: Int = 500
  const val MAX_FOLDER_NAME_BYTES: Int = 256
  const val TRASH_RETENTION_MS: Long = 30L * 24L * 60L * 60L * 1000L

  const val MAX_SHARED_TEXT_CHARS: Int = 500_000

  const val THUMBS_DIR_NAME: String = "thumbs"
  const val THUMBNAIL_SIZE_PX: Int = 256
  const val MAX_THUMBNAIL_FILE_BYTES: Int = 256 * 1024
  val HEADER_MAGIC: ByteArray = byteArrayOf(0x41, 0x56, 0x48, 0x44) // "AVHD"
  val INDEX_MAGIC: ByteArray = byteArrayOf(0x41, 0x56, 0x49, 0x58) // "AVIX"

  const val VAULT_ID_BYTES: Int = 16
  const val OBJECT_ID_BYTES: Int = 16

  const val MAX_HEADER_FILE_BYTES: Int = 8 * 1024
  const val MAX_ENVELOPE_BYTES: Int = 2 * 1024
  const val MAX_INDEX_FILE_BYTES: Int = 16 * 1024 * 1024
  const val MAX_ITEM_COUNT: Int = 100_000
  const val MAX_ITEM_NAME_BYTES: Int = 1024
  const val MAX_ITEM_MIME_BYTES: Int = 256
  const val MAX_WRAPPED_DEK_BYTES: Int = 256

  const val MIN_PASSPHRASE_LENGTH: Int = 8
  const val PICKER_EXCEPTION_MAX_MS: Long = 2L * 60L * 1000L // 2 minutes max

  const val MAX_IMPORT_FILE_BYTES: Long = 50L * 1024L * 1024L // 50 MiB exact
  const val PARTIAL_SUFFIX: String = ".partial"
  const val IMPORT_SNIFF_BYTES: Int = 8192

  val ALLOWED_IMPORT_MIME_TYPES: Array<String> = arrayOf(
    "application/pdf",
    "image/jpeg",
    "image/png",
    "image/webp",
    "image/heic",
    "image/heif",
    "text/plain",
    "video/mp4",
    "video/quicktime",
    "video/3gpp",
    "video/webm",
  )
  val IMAGE_IMPORT_MIME_TYPES: Array<String> = arrayOf(
    "image/jpeg",
    "image/png",
    "image/webp",
    "image/heic",
    "image/heif",
  )
  val DOCUMENT_IMPORT_MIME_TYPES: Array<String> = arrayOf(
    "application/pdf",
    "text/plain",
  )
  val VIDEO_IMPORT_MIME_TYPES: Array<String> = arrayOf(
    "video/mp4",
    "video/quicktime",
    "video/3gpp",
    "video/webm",
  )

  const val USAGE_FILE_NAME: String = "usage"
  val USAGE_MAGIC: ByteArray = byteArrayOf(0x41, 0x56, 0x55, 0x53) // "AVUS"
  const val MAX_USAGE_FILE_BYTES: Int = 4 * 1024 * 1024

  const val MAX_TEXT_DISPLAY_BYTES: Int = 512 * 1024 // 512 KiB max rendered in text viewer
  const val MAX_NOTE_BODY_BYTES: Int = 2 * 1024 * 1024 // 2 MiB max per note
  const val MAX_IMAGE_DECODE_DIMENSION_PX: Int = 2048
  const val MAX_PDF_RENDER_DIMENSION_PX: Int = 1600

  val BACKUP_MAGIC: ByteArray = byteArrayOf(0x41, 0x56, 0x42, 0x4B) // "AVBK"
  val BACKUP_MANIFEST_MAGIC: ByteArray = byteArrayOf(0x41, 0x56, 0x42, 0x4D) // "AVBM"
  const val BACKUP_SHA256_BYTES: Int = 32
  const val MAX_BACKUP_HEADER_BYTES: Int = 8 * 1024
  const val MAX_BACKUP_MANIFEST_BYTES: Int = 32 * 1024 * 1024 // 32 MiB
  const val MAX_BACKUP_OBJECT_BYTES: Long = 64L * 1024L * 1024L // 64 MiB (50 MiB plaintext + overhead)
  const val BACKUP_STAGING_PREFIX: String = "vault.staging-"
  const val BACKUP_TEST_TS_FILE_NAME: String = "backup_test"
  const val BACKUP_RECORD_FILE_NAME: String = "backup_record"
  const val MAX_BACKUP_RECORD_FILE_BYTES: Int = 1024 * 1024
  const val BACKUP_MIME_TYPE: String = "application/octet-stream"
  const val BACKUP_FILE_EXTENSION: String = ".aegisbackup"

  const val BIOMETRIC_FILE_NAME: String = "biometric"
  const val MAX_BIOMETRIC_FILE_BYTES: Int = 2048
  // Memory aid only (helps the user remember their passphrase); NOT a security control.
  const val PASSPHRASE_CHECK_FILE_NAME: String = "passphrase_check"
  const val PASSPHRASE_MEMORY_AID_INTERVAL_MS: Long = 7L * 24L * 60L * 60L * 1000L
}

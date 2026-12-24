package com.aegisvault.app.vault

object VaultConstants {
  const val VAULT_DIR_NAME = "vault"
  const val HEADER_FILE_NAME = "header"
  const val INDEX_FILE_NAME = "index"
  const val OBJECTS_DIR_NAME = "objects"

  const val FORMAT_VERSION: Int = 1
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

  const val MIN_PASSPHRASE_LENGTH: Int = 12
  const val PICKER_EXCEPTION_MAX_MS: Long = 2L * 60L * 1000L // 2 minutes max

  const val MAX_IMPORT_FILE_BYTES: Long = 50L * 1024L * 1024L // 50 MiB exact
  const val PARTIAL_SUFFIX: String = ".partial"
  const val IMPORT_SNIFF_BYTES: Int = 8192

  val ALLOWED_IMPORT_MIME_TYPES: Array<String> = arrayOf(
    "application/pdf",
    "image/jpeg",
    "image/png",
    "image/webp",
    "text/plain",
  )

  const val MAX_TEXT_DISPLAY_BYTES: Int = 512 * 1024 // 512 KiB max rendered in text viewer
  const val MAX_NOTE_BODY_BYTES: Int = 2 * 1024 * 1024 // 2 MiB max per note
  const val MAX_IMAGE_DECODE_DIMENSION_PX: Int = 2048
  const val MAX_PDF_RENDER_DIMENSION_PX: Int = 1600
}

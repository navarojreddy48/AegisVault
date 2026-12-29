package com.aegisvault.app.vault

import com.aegisvault.app.crypto.CryptoErrorReason
import com.aegisvault.app.crypto.CryptoResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

enum class VaultItemType(val wireValue: Byte) {
  DOCUMENT(0x01),
  IMAGE(0x02),
  NOTE(0x03),
  VIDEO(0x04);

  companion object {
    fun fromWireValue(value: Byte): VaultItemType? = entries.firstOrNull { it.wireValue == value }
  }
}

class VaultItemMetadata(
  objectId: ByteArray,
  wrappedDek: ByteArray,
  val name: String,
  val type: VaultItemType,
  val mimeType: String,
  val plaintextSizeBytes: Long,
  val createdAtEpochMs: Long,
  val updatedAtEpochMs: Long,
  val ciphertextLengthBytes: Long,
  val folder: String = "",
  val isFavourite: Boolean = false,
  val trashedAtEpochMs: Long = 0L,
  val isPinned: Boolean = false,
) {
  val objectId: ByteArray = objectId.copyOf()
  val wrappedDek: ByteArray = wrappedDek.copyOf()
  val isTrashed: Boolean get() = trashedAtEpochMs > 0L

  /** Copies this entry with new list fields. The object, its key, and its content are unchanged. */
  fun withDetails(
    name: String = this.name,
    updatedAtEpochMs: Long = this.updatedAtEpochMs,
    folder: String = this.folder,
    isFavourite: Boolean = this.isFavourite,
    trashedAtEpochMs: Long = this.trashedAtEpochMs,
    isPinned: Boolean = this.isPinned,
  ): VaultItemMetadata = VaultItemMetadata(
    objectId = objectId,
    wrappedDek = wrappedDek,
    name = name,
    type = type,
    mimeType = mimeType,
    plaintextSizeBytes = plaintextSizeBytes,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
    ciphertextLengthBytes = ciphertextLengthBytes,
    folder = folder,
    isFavourite = isFavourite,
    trashedAtEpochMs = trashedAtEpochMs,
    isPinned = isPinned,
  )

  fun objectFileName(): String {
    val sb = StringBuilder(objectId.size * 2)
    for (byte in objectId) {
      val v = byte.toInt() and 0xFF
      sb.append(HEX_CHARS[v ushr 4])
      sb.append(HEX_CHARS[v and 0x0F])
    }
    return sb.toString()
  }

  private companion object {
    const val HEX_CHARS = "0123456789abcdef"
  }
}

data class VaultIndex(
  val revision: Long,
  val items: List<VaultItemMetadata>,
  val folders: List<String> = emptyList(),
) {
  fun encode(): ByteArray {
    if (revision < 0L || items.size > VaultConstants.MAX_ITEM_COUNT) {
      throw IllegalArgumentException("Invalid vault index metadata.")
    }
    val version = VaultItemExtrasCodec.requiredVersion(folders, items)
    val extended = VaultItemExtrasCodec.hasExtras(version)
    val folderSet = folders.toHashSet()
    val baos = ByteArrayOutputStream()
    DataOutputStream(baos).use { out ->
      out.write(VaultConstants.INDEX_MAGIC)
      out.writeInt(version)
      out.writeLong(revision)
      if (extended) VaultItemExtrasCodec.writeFolders(out, folders)
      out.writeInt(items.size)
      for (item in items) {
        val nameBytes = item.name.toByteArray(Charsets.UTF_8)
        val mimeBytes = item.mimeType.toByteArray(Charsets.UTF_8)
        if (item.objectId.size != VaultConstants.OBJECT_ID_BYTES ||
          item.wrappedDek.isEmpty() || item.wrappedDek.size > VaultConstants.MAX_WRAPPED_DEK_BYTES ||
          nameBytes.size > VaultConstants.MAX_ITEM_NAME_BYTES ||
          mimeBytes.size > VaultConstants.MAX_ITEM_MIME_BYTES ||
          item.plaintextSizeBytes < 0L ||
          item.ciphertextLengthBytes < 0L
        ) {
          throw IllegalArgumentException("Item exceeds vault index limits.")
        }
        out.writeInt(item.objectId.size)
        out.write(item.objectId)
        out.writeInt(item.wrappedDek.size)
        out.write(item.wrappedDek)
        out.writeInt(nameBytes.size)
        out.write(nameBytes)
        out.writeByte(item.type.wireValue.toInt())
        out.writeInt(mimeBytes.size)
        out.write(mimeBytes)
        out.writeLong(item.plaintextSizeBytes)
        out.writeLong(item.createdAtEpochMs)
        out.writeLong(item.updatedAtEpochMs)
        out.writeLong(item.ciphertextLengthBytes)
        if (extended) VaultItemExtrasCodec.writeExtras(out, item, folderSet)
      }
    }
    return baos.toByteArray()
  }

  companion object {
    fun decode(bytes: ByteArray): CryptoResult<VaultIndex> {
      if (bytes.isEmpty() || bytes.size > VaultConstants.MAX_INDEX_FILE_BYTES) {
        return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
      return try {
        val stream = ByteArrayInputStream(bytes)
        DataInputStream(stream).use { input ->
          val magic = ByteArray(VaultConstants.INDEX_MAGIC.size)
          input.readFully(magic)
          if (!magic.contentEquals(VaultConstants.INDEX_MAGIC)) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val version = input.readInt()
          if (!VaultItemExtrasCodec.isKnownVersion(version)) {
            return CryptoResult.Failure(VaultItemExtrasCodec.unknownVersionReason(version))
          }
          val revision = input.readLong()
          if (revision < 0L) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val folders = if (VaultItemExtrasCodec.hasExtras(version)) {
            VaultItemExtrasCodec.readFolders(input)
              ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          } else {
            emptyList()
          }
          val folderSet = folders.toHashSet()
          val itemCount = input.readInt()
          if (itemCount < 0 || itemCount > VaultConstants.MAX_ITEM_COUNT) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          // Avoid large pre-allocations when declared count cannot fit in remaining bytes.
          if (itemCount.toLong() * MIN_INDEX_ITEM_BYTES > stream.available().toLong()) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val seenIds = HashSet<String>(itemCount)
          val items = ArrayList<VaultItemMetadata>(itemCount)
          for (i in 0 until itemCount) {
            val objectIdLen = input.readInt()
            if (objectIdLen != VaultConstants.OBJECT_ID_BYTES) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            val objectId = ByteArray(objectIdLen)
            input.readFully(objectId)

            val wrappedDekLen = input.readInt()
            if (wrappedDekLen <= 0 || wrappedDekLen > VaultConstants.MAX_WRAPPED_DEK_BYTES) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            val wrappedDek = ByteArray(wrappedDekLen)
            input.readFully(wrappedDek)

            val nameLen = input.readInt()
            if (nameLen < 0 || nameLen > VaultConstants.MAX_ITEM_NAME_BYTES) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            val nameBytes = ByteArray(nameLen)
            input.readFully(nameBytes)
            val name = decodeStrictUtf8(nameBytes)
              ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)

            val itemType = VaultItemType.fromWireValue(input.readByte())
              ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)

            val mimeLen = input.readInt()
            if (mimeLen < 0 || mimeLen > VaultConstants.MAX_ITEM_MIME_BYTES) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            val mimeBytes = ByteArray(mimeLen)
            input.readFully(mimeBytes)
            val mimeType = decodeStrictUtf8(mimeBytes)
              ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)

            val plaintextSize = input.readLong()
            val createdAt = input.readLong()
            val updatedAt = input.readLong()
            val ciphertextLen = input.readLong()
            if (plaintextSize < 0L ||
              plaintextSize > VaultConstants.MAX_IMPORT_FILE_BYTES ||
              ciphertextLen < 0L ||
              ciphertextLen > VaultConstants.MAX_BACKUP_OBJECT_BYTES
            ) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }

            val extras = if (VaultItemExtrasCodec.hasExtras(version)) {
              VaultItemExtrasCodec.readExtras(input, folderSet, version)
                ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            } else {
              null
            }
            val item = VaultItemMetadata(
              objectId = objectId,
              wrappedDek = wrappedDek,
              name = name,
              type = itemType,
              mimeType = mimeType,
              plaintextSizeBytes = plaintextSize,
              createdAtEpochMs = createdAt,
              updatedAtEpochMs = updatedAt,
              ciphertextLengthBytes = ciphertextLen,
              folder = extras?.folder.orEmpty(),
              isFavourite = extras?.isFavourite ?: false,
              isPinned = extras?.isPinned ?: false,
              trashedAtEpochMs = extras?.trashedAtEpochMs ?: 0L,
            )
            if (!seenIds.add(item.objectFileName())) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            items.add(item)
          }

          if (stream.available() != 0) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          CryptoResult.Success(VaultIndex(revision = revision, items = items, folders = folders))
        }
      } catch (_: EOFException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      } catch (_: IOException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      } catch (_: IllegalArgumentException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
    }

    private const val MIN_INDEX_ITEM_BYTES = 66L

    private fun decodeStrictUtf8(bytes: ByteArray): String? {
      val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
      return try {
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
      } catch (_: CharacterCodingException) {
        null
      }
    }
  }
}

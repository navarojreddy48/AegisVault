package com.aegisvault.app.vault

import com.aegisvault.app.crypto.CryptoErrorReason
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.RecoveryEnvelope
import com.aegisvault.app.crypto.SecurityMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Unencrypted outer header of a `.aegisbackup` file.
 * Deliberately excludes the passphrase envelope so backups open only with the recovery code.
 */
class BackupHeader(
  val formatVersion: Int,
  vaultId: ByteArray,
  val securityMode: SecurityMode,
  val recoveryEnvelope: RecoveryEnvelope,
) {
  val vaultId: ByteArray = vaultId.copyOf()

  fun encode(): ByteArray {
    val recBytes = recoveryEnvelope.encode()
    if (vaultId.size != VaultConstants.VAULT_ID_BYTES ||
      recBytes.isEmpty() || recBytes.size > VaultConstants.MAX_ENVELOPE_BYTES
    ) {
      throw IllegalArgumentException("Invalid backup header fields.")
    }
    val baos = ByteArrayOutputStream()
    DataOutputStream(baos).use { out ->
      out.write(VaultConstants.BACKUP_MAGIC)
      out.writeInt(formatVersion)
      out.writeInt(vaultId.size)
      out.write(vaultId)
      out.writeByte(securityMode.wireValue.toInt())
      out.writeInt(recBytes.size)
      out.write(recBytes)
    }
    val encoded = baos.toByteArray()
    if (encoded.size > VaultConstants.MAX_BACKUP_HEADER_BYTES) {
      throw IllegalArgumentException("Backup header exceeds limit.")
    }
    return encoded
  }

  companion object {
    fun readFrom(input: InputStream): CryptoResult<BackupHeader> {
      return try {
        val data = DataInputStream(input)
        val magic = ByteArray(VaultConstants.BACKUP_MAGIC.size)
        data.readFully(magic)
        if (!magic.contentEquals(VaultConstants.BACKUP_MAGIC)) {
          return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
        }

        val formatVersion = data.readInt()
        if (formatVersion != VaultConstants.FORMAT_VERSION) {
          return CryptoResult.Failure(
            if (formatVersion in (VaultConstants.FORMAT_VERSION + 1)..99) {
              CryptoErrorReason.NEWER_VERSION
            } else {
              CryptoErrorReason.MALFORMED_FORMAT
            },
          )
        }

        val vaultIdLen = data.readInt()
        if (vaultIdLen != VaultConstants.VAULT_ID_BYTES) {
          return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
        }
        val vaultId = ByteArray(vaultIdLen)
        data.readFully(vaultId)

        val securityMode = SecurityMode.fromWireValue(data.readByte())
          ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
        if (securityMode == SecurityMode.PASSPHRASE_ONLY) {
          return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
        }

        val recEnvLen = data.readInt()
        if (recEnvLen <= 0 || recEnvLen > VaultConstants.MAX_ENVELOPE_BYTES) {
          return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
        }
        val recEnvBytes = ByteArray(recEnvLen)
        data.readFully(recEnvBytes)

        val recoveryEnvelope = when (val res = RecoveryEnvelope.decode(recEnvBytes)) {
          is CryptoResult.Success -> res.value
          is CryptoResult.Failure -> return res
        }

        val consistent =
          recoveryEnvelope.formatVersion == formatVersion &&
            recoveryEnvelope.vaultId.contentEquals(vaultId) &&
            recoveryEnvelope.securityMode == securityMode

        if (!consistent) {
          return CryptoResult.Failure(CryptoErrorReason.INTEGRITY_CHECK_FAILED)
        }

        CryptoResult.Success(
          BackupHeader(
            formatVersion = formatVersion,
            vaultId = vaultId,
            securityMode = securityMode,
            recoveryEnvelope = recoveryEnvelope,
          ),
        )
      } catch (_: EOFException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      } catch (_: IOException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      } catch (_: IllegalArgumentException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
    }
  }
}

class BackupManifestItem(
  val metadata: VaultItemMetadata,
  ciphertextSha256: ByteArray,
) {
  val ciphertextSha256: ByteArray = ciphertextSha256.copyOf()
}

class BackupManifest(
  val createdAtEpochMs: Long,
  val indexRevision: Long,
  val items: List<BackupManifestItem>,
  val folders: List<String> = emptyList(),
) {
  fun encode(): ByteArray {
    if (indexRevision < 0L || items.size > VaultConstants.MAX_ITEM_COUNT) {
      throw IllegalArgumentException("Invalid backup manifest metadata.")
    }
    val seenIds = HashSet<String>(items.size)
    val version = VaultItemExtrasCodec.requiredVersion(folders, items.map { it.metadata })
    val extended = VaultItemExtrasCodec.hasExtras(version)
    val folderSet = folders.toHashSet()
    val baos = ByteArrayOutputStream()
    DataOutputStream(baos).use { out ->
      out.write(VaultConstants.BACKUP_MANIFEST_MAGIC)
      out.writeInt(version)
      out.writeLong(createdAtEpochMs)
      out.writeLong(indexRevision)
      if (extended) VaultItemExtrasCodec.writeFolders(out, folders)
      out.writeInt(items.size)
      for (entry in items) {
        val item = entry.metadata
        val nameBytes = item.name.toByteArray(Charsets.UTF_8)
        val mimeBytes = item.mimeType.toByteArray(Charsets.UTF_8)
        if (item.objectId.size != VaultConstants.OBJECT_ID_BYTES ||
          !seenIds.add(item.objectFileName()) ||
          item.wrappedDek.isEmpty() || item.wrappedDek.size > VaultConstants.MAX_WRAPPED_DEK_BYTES ||
          nameBytes.size > VaultConstants.MAX_ITEM_NAME_BYTES ||
          mimeBytes.size > VaultConstants.MAX_ITEM_MIME_BYTES ||
          item.plaintextSizeBytes < 0L ||
          item.ciphertextLengthBytes < 0L ||
          item.ciphertextLengthBytes > VaultConstants.MAX_BACKUP_OBJECT_BYTES ||
          entry.ciphertextSha256.size != VaultConstants.BACKUP_SHA256_BYTES
        ) {
          throw IllegalArgumentException("Backup manifest item violates limits.")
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
        out.writeInt(entry.ciphertextSha256.size)
        out.write(entry.ciphertextSha256)
        if (extended) VaultItemExtrasCodec.writeExtras(out, item, folderSet)
      }
    }
    val encoded = baos.toByteArray()
    if (encoded.size > VaultConstants.MAX_BACKUP_MANIFEST_BYTES) {
      throw IllegalArgumentException("Backup manifest exceeds limit.")
    }
    return encoded
  }

  companion object {
    fun decode(
      bytes: ByteArray,
      expectedCiphertextLength: (Long) -> Long,
    ): CryptoResult<BackupManifest> {
      if (bytes.isEmpty() || bytes.size > VaultConstants.MAX_BACKUP_MANIFEST_BYTES) {
        return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
      return try {
        val stream = ByteArrayInputStream(bytes)
        DataInputStream(stream).use { input ->
          val magic = ByteArray(VaultConstants.BACKUP_MANIFEST_MAGIC.size)
          input.readFully(magic)
          if (!magic.contentEquals(VaultConstants.BACKUP_MANIFEST_MAGIC)) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val version = input.readInt()
          if (!VaultItemExtrasCodec.isKnownVersion(version)) {
            return CryptoResult.Failure(VaultItemExtrasCodec.unknownVersionReason(version))
          }

          val createdAtEpochMs = input.readLong()
          val indexRevision = input.readLong()
          if (indexRevision < 0L) {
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
          if (itemCount.toLong() * MIN_MANIFEST_ITEM_BYTES > stream.available().toLong()) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val seenIds = HashSet<String>(itemCount)
          val items = ArrayList<BackupManifestItem>(itemCount)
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

            val type = VaultItemType.fromWireValue(input.readByte())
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
            val itemCreatedAt = input.readLong()
            val itemUpdatedAt = input.readLong()
            val ciphertextLen = input.readLong()
            if (plaintextSize < 0L ||
              plaintextSize > VaultConstants.MAX_IMPORT_FILE_BYTES ||
              ciphertextLen < 0L ||
              ciphertextLen > VaultConstants.MAX_BACKUP_OBJECT_BYTES
            ) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            val expectedLen = expectedCiphertextLength(plaintextSize)
            if (ciphertextLen != expectedLen) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }

            val shaLen = input.readInt()
            if (shaLen != VaultConstants.BACKUP_SHA256_BYTES) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            val sha256 = ByteArray(shaLen)
            input.readFully(sha256)

            val extras = if (VaultItemExtrasCodec.hasExtras(version)) {
              VaultItemExtrasCodec.readExtras(input, folderSet, version)
                ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            } else {
              null
            }
            val meta = VaultItemMetadata(
              objectId = objectId,
              wrappedDek = wrappedDek,
              name = name,
              type = type,
              mimeType = mimeType,
              plaintextSizeBytes = plaintextSize,
              createdAtEpochMs = itemCreatedAt,
              updatedAtEpochMs = itemUpdatedAt,
              ciphertextLengthBytes = ciphertextLen,
              folder = extras?.folder.orEmpty(),
              isFavourite = extras?.isFavourite ?: false,
              isPinned = extras?.isPinned ?: false,
              trashedAtEpochMs = extras?.trashedAtEpochMs ?: 0L,
            )
            // Fail closed on duplicate object IDs.
            if (!seenIds.add(meta.objectFileName())) {
              return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
            }
            items.add(BackupManifestItem(metadata = meta, ciphertextSha256 = sha256))
          }

          if (stream.available() != 0) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          CryptoResult.Success(
            BackupManifest(
              createdAtEpochMs = createdAtEpochMs,
              indexRevision = indexRevision,
              items = items,
              folders = folders,
            ),
          )
        }
      } catch (_: EOFException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      } catch (_: IOException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      } catch (_: IllegalArgumentException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
    }

    private const val MIN_MANIFEST_ITEM_BYTES = 102L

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

package com.aegisvault.app.vault

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Optional organisation fields of one item: folder name, favourite and pinned flags, and Trash time. */
data class VaultItemExtras(
  val folder: String,
  val isFavourite: Boolean,
  val isPinned: Boolean,
  val trashedAtEpochMs: Long,
)

/**
 * Shared codec for the organisation fields added in format version 2 of the encrypted index and of
 * the encrypted backup manifest. Version 1 files stay readable. Version 2 is written only when a
 * vault really uses folders, favourites, or Trash, and version 3 only while an item is pinned.
 */
internal object VaultItemExtrasCodec {
  private const val FLAG_FAVOURITE = 0x01
  private const val FLAG_PINNED = 0x02

  /** The oldest format version that can hold these fields, so older app versions keep working. */
  fun requiredVersion(folders: List<String>, items: List<VaultItemMetadata>): Int = when {
    items.any { it.isPinned } -> VaultConstants.PINNED_LIST_VERSION
    folders.isNotEmpty() || items.any { it.folder.isNotEmpty() || it.isFavourite || it.isTrashed } ->
      VaultConstants.EXTENDED_LIST_VERSION
    else -> VaultConstants.FORMAT_VERSION
  }

  fun isKnownVersion(version: Int): Boolean =
    version in VaultConstants.FORMAT_VERSION..VaultConstants.PINNED_LIST_VERSION

  /** The list is decrypted and authenticated before this is read, so a higher number is genuine. */
  fun unknownVersionReason(version: Int): com.aegisvault.app.crypto.CryptoErrorReason =
    if (version > VaultConstants.PINNED_LIST_VERSION) {
      com.aegisvault.app.crypto.CryptoErrorReason.NEWER_VERSION
    } else {
      com.aegisvault.app.crypto.CryptoErrorReason.MALFORMED_FORMAT
    }

  fun hasExtras(version: Int): Boolean = version >= VaultConstants.EXTENDED_LIST_VERSION

  fun writeFolders(out: DataOutputStream, folders: List<String>) {
    if (folders.size > VaultConstants.MAX_FOLDER_COUNT || folders.toHashSet().size != folders.size) {
      throw IllegalArgumentException("Folder list exceeds vault limits.")
    }
    out.writeInt(folders.size)
    for (folder in folders) {
      val bytes = folder.toByteArray(Charsets.UTF_8)
      if (!FolderNames.isValid(folder)) throw IllegalArgumentException("Invalid folder name.")
      out.writeInt(bytes.size)
      out.write(bytes)
    }
  }

  /** Returns null if the folder list is malformed. */
  fun readFolders(input: DataInputStream): List<String>? {
    val count = input.readInt()
    if (count < 0 || count > VaultConstants.MAX_FOLDER_COUNT) return null
    val folders = LinkedHashSet<String>(count)
    repeat(count) {
      val length = input.readInt()
      if (length <= 0 || length > VaultConstants.MAX_FOLDER_NAME_BYTES) return null
      val name = readUtf8(input, length) ?: return null
      if (!FolderNames.isValid(name) || !folders.add(name)) return null
    }
    return folders.toList()
  }

  fun writeExtras(out: DataOutputStream, item: VaultItemMetadata, folders: Set<String>) {
    if (item.folder.isNotEmpty() && item.folder !in folders) {
      throw IllegalArgumentException("Item refers to a folder that does not exist.")
    }
    if (item.trashedAtEpochMs < 0L) throw IllegalArgumentException("Invalid Trash time.")
    val bytes = item.folder.toByteArray(Charsets.UTF_8)
    out.writeInt(bytes.size)
    out.write(bytes)
    out.writeByte((if (item.isFavourite) FLAG_FAVOURITE else 0) or (if (item.isPinned) FLAG_PINNED else 0))
    out.writeLong(item.trashedAtEpochMs)
  }

  /** Returns null if the fields are malformed or name a folder that is not in [folders]. */
  fun readExtras(input: DataInputStream, folders: Set<String>, version: Int): VaultItemExtras? {
    val length = input.readInt()
    if (length < 0 || length > VaultConstants.MAX_FOLDER_NAME_BYTES) return null
    val folder = readUtf8(input, length) ?: return null
    if (folder.isNotEmpty() && folder !in folders) return null
    val flags = input.readByte().toInt()
    val allowed = if (version >= VaultConstants.PINNED_LIST_VERSION) FLAG_FAVOURITE or FLAG_PINNED else FLAG_FAVOURITE
    if (flags and allowed.inv() != 0) return null
    val trashedAt = input.readLong()
    if (trashedAt < 0L) return null
    return VaultItemExtras(folder, flags and FLAG_FAVOURITE != 0, flags and FLAG_PINNED != 0, trashedAt)
  }

  private fun readUtf8(input: DataInputStream, length: Int): String? {
    val bytes = ByteArray(length)
    input.readFully(bytes)
    return try {
      Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
    } catch (_: CharacterCodingException) {
      null
    }
  }
}

object FolderNames {
  const val MAX_LENGTH = 60

  fun isValid(name: String): Boolean =
    name.isNotBlank() &&
      name == name.trim() &&
      name.length <= MAX_LENGTH &&
      name.none { it.isISOControl() } &&
      name.toByteArray(Charsets.UTF_8).size <= VaultConstants.MAX_FOLDER_NAME_BYTES
}

/** Notes have no file extension in the vault, but other apps need one to open them. */
fun VaultItemMetadata.fileNameWithExtension(): String =
  if (type == VaultItemType.NOTE && !name.endsWith(".txt", ignoreCase = true)) "${name.take(200)}.txt" else name

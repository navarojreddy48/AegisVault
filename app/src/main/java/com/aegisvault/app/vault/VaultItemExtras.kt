package com.aegisvault.app.vault

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Optional organisation fields of one item: folder name, favourite flag, and Trash time. */
data class VaultItemExtras(
  val folder: String,
  val isFavourite: Boolean,
  val trashedAtEpochMs: Long,
)

/**
 * Shared codec for the organisation fields added in format version 2 of the encrypted index and of
 * the encrypted backup manifest. Version 1 files stay readable. Version 2 is written only when a
 * vault really uses folders, favourites, or Trash.
 */
internal object VaultItemExtrasCodec {
  fun needsExtendedFormat(folders: List<String>, items: List<VaultItemMetadata>): Boolean =
    folders.isNotEmpty() || items.any { it.folder.isNotEmpty() || it.isFavourite || it.isTrashed }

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
    out.writeByte(if (item.isFavourite) 1 else 0)
    out.writeLong(item.trashedAtEpochMs)
  }

  /** Returns null if the fields are malformed or name a folder that is not in [folders]. */
  fun readExtras(input: DataInputStream, folders: Set<String>): VaultItemExtras? {
    val length = input.readInt()
    if (length < 0 || length > VaultConstants.MAX_FOLDER_NAME_BYTES) return null
    val folder = readUtf8(input, length) ?: return null
    if (folder.isNotEmpty() && folder !in folders) return null
    val favourite = when (input.readByte().toInt()) {
      0 -> false
      1 -> true
      else -> return null
    }
    val trashedAt = input.readLong()
    if (trashedAt < 0L) return null
    return VaultItemExtras(folder, favourite, trashedAt)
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

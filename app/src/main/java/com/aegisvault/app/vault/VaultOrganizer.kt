package com.aegisvault.app.vault

import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.login.isLogin
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Locale

/*
 * Trash, folders, favourites, note search, and moving items between vaults.
 * These change only encrypted index entries, except for permanent deletion and moves.
 */

private fun VaultRepository.changeItems(
  session: VaultSession,
  ids: Set<String>,
  change: (VaultItemMetadata) -> VaultItemMetadata,
): VaultOperationResult<Unit> {
  val result = updateIndex(session) { index ->
    if (index.items.none { it.objectFileName() in ids }) {
      VaultOperationResult.Failure(VaultError.ITEM_NOT_FOUND)
    } else {
      VaultOperationResult.Success(
        index.copy(items = index.items.map { if (it.objectFileName() in ids) change(it) else it }),
      )
    }
  }
  return result.toUnit()
}

private fun VaultOperationResult<*>.toUnit(): VaultOperationResult<Unit> = when (this) {
  is VaultOperationResult.Success -> VaultOperationResult.Success(Unit)
  is VaultOperationResult.Failure -> this
}

/** Moves items to Trash. Their ciphertext stays in the vault until it is deleted for good. */
fun VaultRepository.moveToTrash(
  session: VaultSession,
  ids: Set<String>,
  nowEpochMs: Long = System.currentTimeMillis(),
): VaultOperationResult<Unit> =
  changeItems(session, ids) { it.withDetails(trashedAtEpochMs = nowEpochMs.coerceAtLeast(1L)) }

fun VaultRepository.restoreFromTrash(session: VaultSession, ids: Set<String>): VaultOperationResult<Unit> =
  changeItems(session, ids) { it.withDetails(trashedAtEpochMs = 0L) }

/** Deletes only items that are in Trash, so a stale screen can never delete a live item. */
fun VaultRepository.deleteFromTrash(session: VaultSession, ids: Set<String>): VaultOperationResult<Int> =
  removePermanently(session) { it.isTrashed && it.objectFileName() in ids }

fun VaultRepository.emptyTrash(session: VaultSession): VaultOperationResult<Int> =
  removePermanently(session) { it.isTrashed }

/**
 * True when an item has been in Trash for 30 days, by the phone's clock. The clock can be wrong, so
 * this is only used to suggest items. Nothing is ever deleted without the user confirming it.
 */
fun VaultItemMetadata.isTrashExpired(nowEpochMs: Long): Boolean =
  isTrashed && nowEpochMs - trashedAtEpochMs >= VaultConstants.TRASH_RETENTION_MS

fun VaultRepository.setFavourite(
  session: VaultSession,
  ids: Set<String>,
  favourite: Boolean,
): VaultOperationResult<Unit> = changeItems(session, ids) { it.withDetails(isFavourite = favourite) }

fun VaultRepository.setPinned(
  session: VaultSession,
  ids: Set<String>,
  pinned: Boolean,
): VaultOperationResult<Unit> = changeItems(session, ids) { it.withDetails(isPinned = pinned) }

fun VaultRepository.listFolders(session: VaultSession): VaultOperationResult<List<String>> =
  when (val index = loadIndex(session)) {
    is VaultOperationResult.Success ->
      VaultOperationResult.Success(index.value.folders.sortedBy { it.lowercase(Locale.ROOT) })
    is VaultOperationResult.Failure -> index
  }

fun VaultRepository.createFolder(session: VaultSession, rawName: String): VaultOperationResult<String> {
  val name = rawName.trim()
  if (!FolderNames.isValid(name)) return VaultOperationResult.Failure(VaultError.INVALID_NAME)
  val result = updateIndex(session) { index ->
    when {
      index.folders.any { it.equals(name, ignoreCase = true) } ->
        VaultOperationResult.Failure(VaultError.INVALID_NAME)
      index.folders.size >= VaultConstants.MAX_FOLDER_COUNT ->
        VaultOperationResult.Failure(VaultError.VAULT_FULL)
      else -> VaultOperationResult.Success(index.copy(folders = index.folders + name))
    }
  }
  return when (result) {
    is VaultOperationResult.Success -> VaultOperationResult.Success(name)
    is VaultOperationResult.Failure -> result
  }
}

fun VaultRepository.renameFolder(
  session: VaultSession,
  oldName: String,
  rawNewName: String,
): VaultOperationResult<Unit> {
  val newName = rawNewName.trim()
  if (!FolderNames.isValid(newName)) return VaultOperationResult.Failure(VaultError.INVALID_NAME)
  return updateIndex(session) { index ->
    when {
      oldName !in index.folders -> VaultOperationResult.Failure(VaultError.ITEM_NOT_FOUND)
      index.folders.any { it != oldName && it.equals(newName, ignoreCase = true) } ->
        VaultOperationResult.Failure(VaultError.INVALID_NAME)
      else -> VaultOperationResult.Success(
        index.copy(
          folders = index.folders.map { if (it == oldName) newName else it },
          items = index.items.map { if (it.folder == oldName) it.withDetails(folder = newName) else it },
        ),
      )
    }
  }.toUnit()
}

/** Removes the folder only. The items in it stay in the vault without a folder. */
fun VaultRepository.deleteFolder(session: VaultSession, name: String): VaultOperationResult<Unit> =
  updateIndex(session) { index ->
    VaultOperationResult.Success(
      index.copy(
        folders = index.folders - name,
        items = index.items.map { if (it.folder == name) it.withDetails(folder = "") else it },
      ),
    )
  }.toUnit()

/** An empty [folder] takes the items out of their folder. */
fun VaultRepository.moveToFolder(
  session: VaultSession,
  ids: Set<String>,
  folder: String,
): VaultOperationResult<Unit> = updateIndex(session) { index ->
  if (folder.isNotEmpty() && folder !in index.folders) {
    VaultOperationResult.Failure(VaultError.ITEM_NOT_FOUND)
  } else {
    VaultOperationResult.Success(
      index.copy(items = index.items.map { if (it.objectFileName() in ids) it.withDetails(folder = folder) else it }),
    )
  }
}.toUnit()

/**
 * Returns the IDs of notes whose text contains [query]. Each note is decrypted in memory, checked,
 * and wiped before the next one. No text or search index is kept.
 */
fun VaultRepository.findNotesContaining(
  session: VaultSession,
  query: String,
  isCancelled: () -> Boolean,
): Set<String> {
  val needle = query.trim().toCharArray()
  if (needle.isEmpty()) return emptySet()
  val items = when (val listed = listDashboardItems(session)) {
    is VaultOperationResult.Success -> listed.value
    is VaultOperationResult.Failure -> return emptySet()
  }
  val matches = LinkedHashSet<String>()
  for (item in items) {
    if (isCancelled() || !session.isActive) return emptySet()
    // Logins are left out, so a search never reveals which one holds a password.
    if (item.metadata.type != VaultItemType.NOTE || item.metadata.isLogin || item.isDamaged) continue
    val bytes = when (val read = readDecryptedItemBytes(session, item.metadata)) {
      is VaultOperationResult.Success -> read.value
      is VaultOperationResult.Failure -> continue
    }
    try {
      if (utf8ContainsIgnoreCase(bytes, needle)) matches.add(item.id)
    } finally {
      MemoryWipe.zero(bytes)
    }
  }
  return matches
}

internal fun utf8ContainsIgnoreCase(bytes: ByteArray, needle: CharArray): Boolean {
  // UTF-8 never decodes to more UTF-16 units than it has bytes.
  val chars = CharArray(bytes.size)
  try {
    val decoded = CharBuffer.wrap(chars)
    Charsets.UTF_8.newDecoder()
      .onMalformedInput(CodingErrorAction.REPLACE)
      .onUnmappableCharacter(CodingErrorAction.REPLACE)
      .decode(ByteBuffer.wrap(bytes), decoded, true)
    val length = decoded.position()
    for (start in 0..(length - needle.size)) {
      var i = 0
      while (i < needle.size && chars[start + i].equals(needle[i], ignoreCase = true)) i++
      if (i == needle.size) return true
    }
    return false
  } finally {
    chars.fill('\u0000')
  }
}

data class VaultMoveResult(val moved: Int, val failed: Int, val error: VaultError?)

/**
 * Moves items to the other vault. Each item is decrypted in memory, encrypted again with a new key
 * for [target], read back and compared, and only then removed from this vault. An interruption can
 * leave an item in both vaults, but never in neither.
 */
fun VaultRepository.moveItemsToVault(
  session: VaultSession,
  ids: List<String>,
  target: VaultRepository,
  targetSession: VaultSession,
  isCancelled: () -> Boolean,
  onProgress: (Int) -> Unit = {},
): VaultMoveResult {
  if (target === this) return VaultMoveResult(0, ids.size, VaultError.SESSION_VAULT_MISMATCH)
  val items = when (val listed = listDashboardItems(session)) {
    is VaultOperationResult.Success -> listed.value.associateBy { it.id }
    is VaultOperationResult.Failure -> return VaultMoveResult(0, ids.size, listed.error)
  }
  var moved = 0
  var failed = 0
  var lastError: VaultError? = null
  for (id in ids) {
    if (isCancelled() || !session.isActive || !targetSession.isActive) {
      return VaultMoveResult(moved, ids.size - moved, VaultError.IMPORT_CANCELLED)
    }
    val item = items[id]?.metadata
    val error = if (item == null) VaultError.ITEM_NOT_FOUND else moveOne(session, item, target, targetSession)
    if (error == null) moved++ else { failed++; lastError = error }
    onProgress(moved + failed)
    if (error == VaultError.LOW_STORAGE || error == VaultError.VAULT_FULL || error == VaultError.UNLOCK_FAILED) {
      return VaultMoveResult(moved, ids.size - moved, error)
    }
  }
  return VaultMoveResult(moved, failed, lastError)
}

private fun VaultRepository.moveOne(
  session: VaultSession,
  item: VaultItemMetadata,
  target: VaultRepository,
  targetSession: VaultSession,
): VaultError? {
  val plaintext = when (val read = readDecryptedItemBytes(session, item)) {
    is VaultOperationResult.Success -> read.value
    is VaultOperationResult.Failure -> return read.error
  }
  val expectedHash: ByteArray
  val copy = try {
    expectedHash = MessageDigest.getInstance("SHA-256").digest(plaintext)
    when (
      val added = target.addItemFromMemory(
        session = targetSession,
        plaintext = plaintext,
        name = item.name,
        type = item.type,
        mimeType = item.mimeType,
        createdAtEpochMs = item.createdAtEpochMs,
        updatedAtEpochMs = item.updatedAtEpochMs,
        isFavourite = item.isFavourite,
        isPinned = item.isPinned,
      )
    ) {
      is VaultOperationResult.Success -> added.value
      is VaultOperationResult.Failure -> return added.error
    }
  } finally {
    MemoryWipe.zero(plaintext)
  }

  val copyIsGood = when (val check = target.readDecryptedItemBytes(targetSession, copy)) {
    is VaultOperationResult.Success -> try {
      MessageDigest.isEqual(expectedHash, MessageDigest.getInstance("SHA-256").digest(check.value))
    } finally {
      MemoryWipe.zero(check.value)
    }
    is VaultOperationResult.Failure -> false
  }
  MemoryWipe.zero(expectedHash)
  val id = item.objectFileName()
  val removed = if (copyIsGood) removePermanently(session) { it.objectFileName() == id } else null
  if (removed is VaultOperationResult.Success && removed.value == 1) return null
  // Keep the original as the only copy.
  target.removePermanently(targetSession) { it.objectFileName() == copy.objectFileName() }
  return (removed as? VaultOperationResult.Failure)?.error ?: VaultError.IO_ERROR
}

package com.aegisvault.app.vault

import com.aegisvault.app.crypto.AdPurpose
import com.aegisvault.app.crypto.AssociatedDataBuilder
import com.aegisvault.app.crypto.AssociatedDataContext
import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.MemoryWipe
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest

/** What the last complete, verified backup contained. [marks] identify each item as it was then. */
class BackupRecord(val createdAtEpochMs: Long, private val marks: Set<Long>) {
  /** Items that were added, edited, renamed, or moved to another folder since that backup. */
  fun countNotBackedUp(items: List<VaultItemMetadata>): Int = items.count { markOf(it) !in marks }

  companion object {
    /** Favourites, pins, and Trash are left out: changing them puts nothing at risk. */
    fun markOf(item: VaultItemMetadata): Long {
      val digest = MessageDigest.getInstance("SHA-256")
      digest.update(item.objectId)
      digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(item.updatedAtEpochMs).array())
      digest.update(item.name.toByteArray(Charsets.UTF_8))
      digest.update(0)
      digest.update(item.folder.toByteArray(Charsets.UTF_8))
      return ByteBuffer.wrap(digest.digest()).long
    }
  }
}

/**
 * Keeps the [BackupRecord] of one vault in a small encrypted file. It is only a memory aid: it is
 * never part of a backup, and a missing or damaged file just means "no backup recorded".
 */
class BackupRecordStore(private val engine: CryptoEngine = DefaultCryptoEngine()) {
  fun save(session: VaultSession, vaultDir: File, items: List<VaultItemMetadata>, epochMs: Long): Boolean {
    if (!isUsable(session, vaultDir)) return false
    val payload = ByteBuffer.allocate(HEADER_BYTES + items.size * Long.SIZE_BYTES)
      .put(MAGIC).putLong(epochMs).putInt(items.size)
      .apply { items.forEach { putLong(BackupRecord.markOf(it)) } }
      .array()
    return try {
      val encrypted = session.useBackupManifestKey { key -> engine.encryptSmall(key, payload, associatedData(session)) }
      AtomicFileWriter.writeAtomically(File(vaultDir, VaultConstants.BACKUP_RECORD_FILE_NAME), encrypted)
      true
    } catch (_: IOException) {
      false
    } catch (_: IllegalArgumentException) {
      false
    } catch (_: IllegalStateException) {
      false
    } finally {
      MemoryWipe.zero(payload)
    }
  }

  fun load(session: VaultSession, vaultDir: File): BackupRecord? {
    val file = File(vaultDir, VaultConstants.BACKUP_RECORD_FILE_NAME)
    if (!isUsable(session, vaultDir) || !file.isFile) return null
    return try {
      val encrypted = AtomicFileWriter.readBounded(file, VaultConstants.MAX_BACKUP_RECORD_FILE_BYTES) ?: return null
      val decrypted = session.useBackupManifestKey { key -> engine.decryptSmall(key, encrypted, associatedData(session)) }
      val plain = (decrypted as? CryptoResult.Success)?.value ?: return null
      try {
        decode(plain)
      } finally {
        MemoryWipe.zero(plain)
      }
    } catch (_: IOException) {
      null
    } catch (_: IllegalStateException) {
      null
    }
  }

  private fun decode(plain: ByteArray): BackupRecord? {
    if (plain.size < HEADER_BYTES) return null
    val buffer = ByteBuffer.wrap(plain)
    val magic = ByteArray(MAGIC.size).also { buffer.get(it) }
    val createdAt = buffer.long
    val count = buffer.int
    if (!magic.contentEquals(MAGIC) || count < 0 || buffer.remaining().toLong() != count.toLong() * Long.SIZE_BYTES) return null
    return BackupRecord(createdAt, HashSet<Long>(count * 2).apply { repeat(count) { add(buffer.long) } })
  }

  private fun isUsable(session: VaultSession, vaultDir: File): Boolean =
    session.isActive && VaultRepository(vaultDir, engine).verifySessionMatchesRepository(session) == null

  private fun associatedData(session: VaultSession): ByteArray = AssociatedDataBuilder.build(
    AssociatedDataContext(
      formatVersion = VaultConstants.FORMAT_VERSION,
      purpose = AdPurpose.SMALL_DATA,
      vaultId = session.copyVaultId(),
      securityMode = session.securityMode,
    ),
  )

  private companion object {
    // Also keeps this file apart from the 8-byte test-restore date, which uses the same key.
    val MAGIC: ByteArray = byteArrayOf(0x41, 0x56, 0x42, 0x52) // "AVBR"
    const val HEADER_BYTES = 4 + Long.SIZE_BYTES + Int.SIZE_BYTES
  }
}

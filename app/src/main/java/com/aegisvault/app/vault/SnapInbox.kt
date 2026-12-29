package com.aegisvault.app.vault

import com.aegisvault.app.crypto.AdPurpose
import com.aegisvault.app.crypto.AssociatedDataBuilder
import com.aegisvault.app.crypto.AssociatedDataContext
import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.hpke.HPKE

enum class SnapResult { SAVED, FULL, LOW_STORAGE, FAILED }

data class SnapImport(val imported: Int, val remaining: Int)

/**
 * Photos taken while Blackbox is locked. Each one is encrypted to a public key, so the locked app
 * can add photos but can't read them. The private key is itself encrypted with the vault's keys.
 * On unlock every photo becomes an ordinary item, and its inbox copy is deleted only after the
 * vault copy has been read back and compared.
 */
class SnapInbox(private val vaultDir: File, private val engine: CryptoEngine) {
  private val keyFile get() = File(vaultDir, KEY_FILE)
  private val inboxDir get() = File(vaultDir, INBOX_DIR)
  private val lock = Any()
  private val random = SecureRandom()

  fun isEnabled(): Boolean = readKeyFile() != null

  fun waitingCount(): Int = waitingFiles().size

  private fun waitingFiles(): List<File> =
    inboxDir.listFiles()?.filter { it.isFile && NAME.matches(it.name) }?.sortedBy { it.name }.orEmpty()

  /** Does nothing if it is already on, so waiting photos always stay readable. */
  fun enable(session: VaultSession): Boolean = synchronized(lock) {
    if (session.securityMode != SecurityMode.STANDARD) return false
    if (openPrivateKey(session) != null) return true
    // A key file that can't be opened may still belong to waiting photos, so never replace it.
    if (keyFile.exists() || waitingFiles().isNotEmpty()) return false
    val hpke = newHpke()
    val pair = hpke.generatePrivateKey()
    val publicKey = hpke.serializePublicKey(pair.public)
    val privateKey = hpke.serializePrivateKey(pair.private)
    try {
      val sealed = session.useIndexKey { engine.encryptSmall(it, privateKey, keyAd(session)) }
      AtomicFileWriter.writeAtomically(keyFile, MAGIC + publicKey + sealed)
      openPrivateKey(session) != null
    } catch (_: IOException) {
      false
    } catch (_: IllegalStateException) {
      false
    } finally {
      MemoryWipe.zero(privateKey)
    }
  }

  /** Refuses while photos are waiting, because they could never be opened again. */
  fun disable(): Boolean = synchronized(lock) {
    if (waitingFiles().isNotEmpty()) return false
    keyFile.delete()
    !keyFile.exists()
  }

  /** Works while the vault is locked. Doesn't change [jpeg]. */
  fun add(jpeg: ByteArray, takenAtEpochMs: Long): SnapResult = synchronized(lock) {
    val stored = readKeyFile() ?: return SnapResult.FAILED
    if (jpeg.isEmpty() || jpeg.size > VaultConstants.MAX_IMPORT_FILE_BYTES) return SnapResult.FAILED
    if (waitingFiles().size >= MAX_WAITING) return SnapResult.FULL
    val plain = ByteBuffer.allocate(8 + jpeg.size).putLong(takenAtEpochMs).put(jpeg).array()
    try {
      if (!inboxDir.exists() && !inboxDir.mkdirs()) return SnapResult.FAILED
      if (inboxDir.usableSpace in 1..MIN_FREE_BYTES + plain.size) return SnapResult.LOW_STORAGE
      val hpke = newHpke()
      val name = newName()
      val sealed = hpke.seal(
        hpke.deserializePublicKey(stored.publicKey), INFO, name.toByteArray(Charsets.US_ASCII), plain, null, null, null,
      )
      AtomicFileWriter.writeAtomically(File(inboxDir, name), MAGIC + sealed[1] + sealed[0])
      return SnapResult.SAVED
    } catch (_: IOException) {
      return SnapResult.FAILED
    } catch (_: InvalidCipherTextException) {
      return SnapResult.FAILED
    } catch (_: RuntimeException) {
      return SnapResult.FAILED
    } finally {
      MemoryWipe.zero(plain)
    }
  }

  /** Moves waiting photos into the vault. Anything that fails stays in the inbox for next time. */
  fun importAll(repository: VaultRepository, session: VaultSession): SnapImport = synchronized(lock) {
    val files = waitingFiles()
    if (files.isEmpty()) return SnapImport(0, 0)
    val keys = openPrivateKey(session) ?: return SnapImport(0, files.size)
    var imported = 0
    try {
      for (file in files) {
        if (!session.isActive) break
        val plain = open(file, keys) ?: continue
        val jpeg = plain.copyOfRange(8, plain.size)
        try {
          if (!importOne(repository, session, jpeg, ByteBuffer.wrap(plain).long)) break
        } finally {
          MemoryWipe.zero(plain)
          MemoryWipe.zero(jpeg)
        }
        file.delete()
        imported++
      }
    } catch (_: OutOfMemoryError) {
      // The remaining photos are untouched.
    } finally {
      MemoryWipe.zero(keys.privateKey)
    }
    SnapImport(imported, waitingFiles().size)
  }

  private fun importOne(repository: VaultRepository, session: VaultSession, jpeg: ByteArray, takenAt: Long): Boolean {
    val name = "Photo ${SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date(takenAt))}.jpg"
    val added = repository.addItemFromMemory(session, jpeg, name, VaultItemType.IMAGE, "image/jpeg", takenAt, takenAt)
    if (added !is VaultOperationResult.Success) return false
    val copy = repository.readDecryptedItemBytes(session, added.value)
    if (copy !is VaultOperationResult.Success) return false
    return try {
      copy.value.contentEquals(jpeg)
    } finally {
      MemoryWipe.zero(copy.value)
    }
  }

  private fun open(file: File, keys: KeyPair): ByteArray? {
    return try {
      val bytes = AtomicFileWriter.readBounded(file, MAX_FILE_BYTES.toInt()) ?: return null
      val start = MAGIC.size + KEY_SIZE
      if (bytes.size <= start || !bytes.copyOf(MAGIC.size).contentEquals(MAGIC)) return null
      val hpke = newHpke()
      val plain = hpke.open(
        bytes.copyOfRange(MAGIC.size, start),
        hpke.deserializePrivateKey(keys.privateKey, keys.publicKey),
        INFO,
        file.name.toByteArray(Charsets.US_ASCII),
        bytes.copyOfRange(start, bytes.size),
        null, null, null,
      )
      plain.takeIf { it.size > 8 }
    } catch (_: IOException) {
      null
    } catch (_: InvalidCipherTextException) {
      null
    } catch (_: RuntimeException) {
      null
    }
  }

  private class StoredKey(val publicKey: ByteArray, val sealedPrivateKey: ByteArray)

  private class KeyPair(val publicKey: ByteArray, val privateKey: ByteArray)

  private fun readKeyFile(): StoredKey? {
    val bytes = try {
      if (!keyFile.isFile) return null
      AtomicFileWriter.readBounded(keyFile, MAX_KEY_FILE_BYTES) ?: return null
    } catch (_: IOException) {
      return null
    }
    val start = MAGIC.size + KEY_SIZE
    if (bytes.size <= start || !bytes.copyOf(MAGIC.size).contentEquals(MAGIC)) return null
    return StoredKey(bytes.copyOfRange(MAGIC.size, start), bytes.copyOfRange(start, bytes.size))
  }

  private fun openPrivateKey(session: VaultSession): KeyPair? {
    val stored = readKeyFile() ?: return null
    val opened = try {
      session.useIndexKey { engine.decryptSmall(it, stored.sealedPrivateKey, keyAd(session)) }
    } catch (_: IllegalStateException) {
      return null
    }
    val privateKey = (opened as? CryptoResult.Success)?.value ?: return null
    // Photos encrypted to a swapped public key would belong to someone else.
    val expected = org.bouncycastle.crypto.params.X25519PrivateKeyParameters(privateKey, 0).generatePublicKey().encoded
    if (!expected.contentEquals(stored.publicKey)) {
      MemoryWipe.zero(privateKey)
      return null
    }
    return KeyPair(stored.publicKey, privateKey)
  }

  private fun keyAd(session: VaultSession): ByteArray = AssociatedDataBuilder.build(
    AssociatedDataContext(
      formatVersion = VaultConstants.FORMAT_VERSION,
      purpose = AdPurpose.SNAP_KEY,
      vaultId = session.copyVaultId(),
      securityMode = session.securityMode,
    ),
  )

  private fun newName(): String {
    // Starts with the time, so photos are added to the vault in the order they were taken.
    val tail = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(Locale.US, it) }
    return "%016x".format(Locale.US, System.currentTimeMillis()) + tail
  }

  private fun newHpke() = HPKE(HPKE.mode_base, HPKE.kem_X25519_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM256)

  companion object {
    const val MAX_WAITING = 50
    const val KEY_FILE = "snap_key"
    const val INBOX_DIR = "snaps"
    private const val KEY_SIZE = 32
    private const val MIN_FREE_BYTES = 50L * 1024 * 1024
    private const val MAX_KEY_FILE_BYTES = 1024
    private const val MAX_FILE_BYTES = VaultConstants.MAX_IMPORT_FILE_BYTES + 1024
    private val MAGIC = "AEGS".toByteArray(Charsets.US_ASCII) + 1
    private val INFO = "AegisVault snap v1".toByteArray(Charsets.US_ASCII)
    private val NAME = Regex("[0-9a-f]{32}")
  }
}

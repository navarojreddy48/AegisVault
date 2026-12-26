package com.aegisvault.app.vault

import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.DerivedVaultKeys
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The vault can lock on another thread at any point while a storage operation is running. */
class VaultLockRaceUnitTest {
  private val real = DefaultCryptoEngine()
  private var afterDecrypt: (() -> Unit)? = null
  private var onKeysDerived: ((DerivedVaultKeys) -> Unit)? = null
  private val engine = object : CryptoEngine by real {
    override fun decryptSmall(
      key: ByteArray,
      ciphertext: ByteArray,
      associatedData: ByteArray,
    ): CryptoResult<ByteArray> = real.decryptSmall(key, ciphertext, associatedData).also { afterDecrypt?.invoke() }

    override fun deriveVaultKeys(vmk: ByteArray): DerivedVaultKeys =
      real.deriveVaultKeys(vmk).also { onKeysDerived?.invoke(it) }
  }
  private val passphrase get() = "maple river stone".toCharArray()

  private lateinit var root: File
  private lateinit var repo: VaultRepository
  private lateinit var session: VaultSession

  private fun <T> VaultOperationResult<T>.ok(): T = (this as VaultOperationResult.Success<T>).value

  @Before
  fun setUp() {
    root = Files.createTempDirectory("aegis-lock-race").toFile()
    repo = VaultRepository(File(root, "vault"), engine)
    session = repo.createStandardVault(passphrase).ok().session
  }

  @After
  fun tearDown() {
    session.lock()
    root.deleteRecursively()
  }

  private fun assertLockedWithoutChange(operation: (String) -> VaultOperationResult<*>) {
    val id = repo.saveNote(session, null, "Title", "body".toByteArray()).ok().objectFileName()
    val before = repo.indexFileForTest().readBytes()
    afterDecrypt = { session.lock() }
    val result = operation(id)
    afterDecrypt = null
    assertEquals(VaultError.UNLOCK_FAILED, (result as VaultOperationResult.Failure).error)
    assertArrayEquals(before, repo.indexFileForTest().readBytes())
    assertTrue(File(repo.objectsDirForTest(), id).exists())
  }

  @Test
  fun lockingDuringRenameFailsSafely() = assertLockedWithoutChange { repo.renameItem(session, it, "New") }

  @Test
  fun lockingDuringDeleteFailsSafely() = assertLockedWithoutChange { repo.deleteItem(session, it) }

  @Test
  fun cancellingAnUnlockWipesItsKeys() = runBlocking {
    session.lock()
    var keys: DerivedVaultKeys? = null
    lateinit var job: Job
    onKeysDerived = {
      keys = it
      job.cancel()
    }
    job = launch(Dispatchers.Default, start = CoroutineStart.LAZY) { repo.unlockWithPassphraseAsync(passphrase) }
    job.start()
    job.join()
    onKeysDerived = null

    assertTrue(job.isCancelled)
    assertNotNull(keys)
    for (key in listOf(keys!!.indexKey, keys!!.dekWrapKey, keys!!.backupManifestKey)) {
      assertFalse("A key was left in memory", key.any { it != 0.toByte() })
    }
    // The vault itself still opens normally.
    repo.unlockWithPassphrase(passphrase).ok().lock()
  }
}

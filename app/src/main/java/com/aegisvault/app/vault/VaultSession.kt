package com.aegisvault.app.vault

import com.aegisvault.app.crypto.DerivedVaultKeys
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import java.io.Closeable

/**
 * Holds the unlocked VMK and HKDF-derived vault keys in memory for one active session.
 * Calling [lock] or [close] overwrites all key arrays with zeros (best effort on the JVM).
 *
 * Never serialize, log, or persist this object.
 */
class VaultSession(
  vaultId: ByteArray,
  val securityMode: SecurityMode,
  vmk: ByteArray,
  private val derivedKeys: DerivedVaultKeys,
) : Closeable {
  private val lockObj = Any()
  private val vaultIdBytes: ByteArray = vaultId.copyOf()
  private val vmkBytes: ByteArray = vmk.copyOf()

  @Volatile
  var isActive: Boolean = true
    private set

  fun copyVaultId(): ByteArray = synchronized(lockObj) {
    checkActive()
    vaultIdBytes.copyOf()
  }

  fun <T> useVmk(block: (ByteArray) -> T): T = synchronized(lockObj) {
    checkActive()
    block(vmkBytes)
  }

  fun <T> useIndexKey(block: (ByteArray) -> T): T = synchronized(lockObj) {
    checkActive()
    block(derivedKeys.indexKey)
  }

  fun <T> useDekWrapKey(block: (ByteArray) -> T): T = synchronized(lockObj) {
    checkActive()
    block(derivedKeys.dekWrapKey)
  }

  fun <T> useBackupManifestKey(block: (ByteArray) -> T): T = synchronized(lockObj) {
    checkActive()
    block(derivedKeys.backupManifestKey)
  }

  fun lock() {
    synchronized(lockObj) {
      if (!isActive) return
      isActive = false
      MemoryWipe.zero(vmkBytes)
      derivedKeys.close()
    }
  }

  override fun close() {
    lock()
  }

  private fun checkActive() {
    if (!isActive) {
      throw IllegalStateException("Vault session is locked.")
    }
  }
}

package com.aegisvault.app.vault

import com.aegisvault.app.crypto.PinVerifier
import com.aegisvault.app.crypto.SecurityMode
import java.io.File
import java.io.IOException

/**
 * Remembers that Fortress should not be shown in the app until its 4-digit code is entered.
 *
 * This hides Fortress from someone looking at the app, not from someone who inspects the phone's
 * storage. A missing or damaged file means "not hidden", so nobody can lose access through it.
 */
class HiddenFortressStore(filesDir: File) {
  private val file = File(filesDir, FILE_NAME)

  fun isEnabled(): Boolean = read() != null

  @Throws(IOException::class)
  fun enable(pin: CharArray) {
    require(PinVerifier.isPinFormat(String(pin)))
    val salt = PinVerifier.newSalt()
    AtomicFileWriter.writeAtomically(file, MAGIC + VERSION + salt + PinVerifier.hash(pin, salt))
  }

  fun disable(): Boolean = !file.exists() || file.delete()

  /** Slow on purpose. Call off the main thread. */
  fun matches(pin: CharArray): Boolean {
    val bytes = read() ?: return false
    val saltStart = MAGIC.size + 1
    val hashStart = saltStart + PinVerifier.SALT_BYTES
    return PinVerifier.matches(pin, bytes.copyOfRange(saltStart, hashStart), bytes.copyOfRange(hashStart, bytes.size))
  }

  private fun read(): ByteArray? {
    if (!file.isFile) return null
    val bytes = try {
      AtomicFileWriter.readBounded(file, FILE_BYTES)
    } catch (_: IOException) {
      null
    } ?: return null
    val valid = bytes.size == FILE_BYTES &&
      bytes.copyOf(MAGIC.size).contentEquals(MAGIC) &&
      bytes[MAGIC.size] == VERSION
    return if (valid) bytes else null
  }

  companion object {
    const val FILE_NAME = "fortress_visibility"
    private val MAGIC = byteArrayOf(0x41, 0x56, 0x48, 0x50) // "AVHP"
    private const val VERSION: Byte = 1
    private val FILE_BYTES = MAGIC.size + 1 + PinVerifier.SALT_BYTES + PinVerifier.HASH_BYTES
  }
}

/**
 * What the app may show while Fortress is hidden. Fortress stays visible when there is no healthy
 * Standard vault to show instead, because its code is entered on that vault's Unlock screen.
 */
fun VaultRegistrySnapshot.withFortressHidden(): VaultRegistrySnapshot =
  if (hasStandardVault() && hasFortressVault()) {
    copy(slots = slots.filterNot { it is VaultSlotInfo.Valid && it.securityMode == SecurityMode.HARDWARE_BOUND })
  } else {
    this
  }

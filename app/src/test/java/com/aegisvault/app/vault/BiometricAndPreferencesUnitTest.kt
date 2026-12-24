package com.aegisvault.app.vault

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.BiometricEnvelope
import com.aegisvault.app.crypto.BiometricKeyDeleter
import com.aegisvault.app.crypto.CryptoConstants
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BiometricAndPreferencesUnitTest {

  private class RecordingKeyDeleter : BiometricKeyDeleter {
    val deletedVaultIds = mutableListOf<ByteArray>()
    override fun deleteKey(vaultId: ByteArray) {
      deletedVaultIds.add(vaultId.copyOf())
    }
  }

  private fun validEnvelopeBytes(vaultId: ByteArray): ByteArray {
    return BiometricEnvelope(
      formatVersion = CryptoConstants.FORMAT_VERSION,
      vaultId = vaultId,
      securityMode = SecurityMode.STANDARD,
      iv = ByteArray(CryptoConstants.BIOMETRIC_GCM_IV_SIZE_BYTES) { 0x11 },
      ciphertext = ByteArray(BiometricEnvelope.EXPECTED_CIPHERTEXT_SIZE_BYTES) { 0x22 },
    ).encode()
  }

  @Test
  fun malformedOrModifiedBiometricFileIsRejected() {
    val tempDir = Files.createTempDirectory("aegis-bio-parse").toFile()
    val repo = VaultRepository(tempDir)
    val vaultId = ByteArray(VaultConstants.VAULT_ID_BYTES) { it.toByte() }
    try {
      val validBytes = validEnvelopeBytes(vaultId)
      assertTrue(BiometricEnvelope.decode(validBytes) is CryptoResult.Success)

      // Magic flip
      val badMagic = validBytes.copyOf().apply { this[0] = 'X'.code.toByte() }
      assertTrue(BiometricEnvelope.decode(badMagic) is CryptoResult.Failure)

      // Wrong format version
      val badVersion = validBytes.copyOf().apply { this[7] = 2 }
      assertTrue(BiometricEnvelope.decode(badVersion) is CryptoResult.Failure)

      // Non-standard mode rejected
      val badMode = validBytes.copyOf().apply { this[4 + 4 + 4 + 16] = SecurityMode.PASSPHRASE_ONLY.wireValue }
      assertTrue(BiometricEnvelope.decode(badMode) is CryptoResult.Failure)

      // Truncated bytes
      assertTrue(BiometricEnvelope.decode(validBytes.copyOf(validBytes.size - 1)) is CryptoResult.Failure)

      // Trailing extra byte
      assertTrue(BiometricEnvelope.decode(validBytes + byteArrayOf(0x00)) is CryptoResult.Failure)

      // Oversized file rejected by VaultRepository
      val bioFile = repo.biometricFileForTest()
      bioFile.parentFile?.mkdirs()
      bioFile.writeBytes(ByteArray(VaultConstants.MAX_BIOMETRIC_FILE_BYTES + 1) { 0x01 })
      assertTrue(repo.readBiometricEnvelope(vaultId) is VaultOperationResult.Failure)

      // Mismatched vault ID rejected
      bioFile.writeBytes(validBytes)
      val wrongVaultId = ByteArray(VaultConstants.VAULT_ID_BYTES) { 0x7F }
      assertTrue(repo.readBiometricEnvelope(wrongVaultId) is VaultOperationResult.Failure)

      // Matching vault ID parses cleanly
      assertTrue(repo.readBiometricEnvelope(vaultId) is VaultOperationResult.Success)
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun passphraseChangeAndRecoveryResetAndRestoreDeleteBiometricFileAndKey() {
    val rootDir = Files.createTempDirectory("aegis-bio-delete").toFile()
    val vaultDir = File(rootDir, "vault")
    val restoredDir = File(rootDir, "restored-vault")
    val engine = DefaultCryptoEngine()
    val deleter = RecordingKeyDeleter()
    val repo = VaultRepository(vaultDir, engine, biometricKeyDeleter = deleter)
    val pass1 = "cedar lantern harbor granite meadow".toCharArray()
    val pass2 = "willow compass timber orchard valley".toCharArray()
    val pass3 = "marble beacon forest river canyon".toCharArray()
    try {
      val created = (repo.createStandardVault(pass1) as VaultOperationResult.Success).value
      val vaultId = created.session.copyVaultId()
      val recoveryCode = created.recoveryCodeChars
      val env = (BiometricEnvelope.decode(validEnvelopeBytes(vaultId)) as CryptoResult.Success).value

      try {
        // 1. Passphrase change deletes both file and Keystore key.
        assertTrue(repo.saveBiometricEnvelope(env) is VaultOperationResult.Success)
        assertTrue(repo.hasBiometricEnvelope())
        assertTrue(repo.changePassphrase(pass1, pass2) is VaultOperationResult.Success)
        assertFalse(repo.hasBiometricEnvelope())
        assertEquals(1, deleter.deletedVaultIds.size)
        assertTrue(deleter.deletedVaultIds.last().contentEquals(vaultId))

        // 2. Recovery reset deletes both file and Keystore key.
        assertTrue(repo.saveBiometricEnvelope(env) is VaultOperationResult.Success)
        assertTrue(repo.hasBiometricEnvelope())
        val unlocked = (repo.unlockWithRecoveryCode(recoveryCode) as VaultOperationResult.Success).value
        try {
          assertTrue(repo.setNewPassphraseForSession(unlocked, pass3) is VaultOperationResult.Success)
          assertFalse(repo.hasBiometricEnvelope())
          assertEquals(2, deleter.deletedVaultIds.size)
          assertTrue(deleter.deletedVaultIds.last().contentEquals(vaultId))
        } finally {
          unlocked.lock()
        }

        // 3. Backup excludes vault/biometric and restore deletes stale biometric key for vaultId.
        assertTrue(repo.saveBiometricEnvelope(env) is VaultOperationResult.Success)
        val backupManager = VaultBackupManager(engine, biometricKeyDeleter = deleter)
        val backupOut = ByteArrayOutputStream()
        val backupRes = backupManager.createAndVerifyBackup(
          repository = repo,
          session = created.session,
          outputStreamProvider = { backupOut },
          verifyInputStreamProvider = { ByteArrayInputStream(backupOut.toByteArray()) },
        )
        assertTrue(backupRes is BackupResult.Success)

        val restoreRes = backupManager.restoreBackup(
          input = ByteArrayInputStream(backupOut.toByteArray()),
          recoveryCodeInput = recoveryCode,
          newPassphrase = pass1,
          targetVaultDir = restoredDir,
        )
        assertTrue(restoreRes is BackupResult.Success)
        assertFalse(File(restoredDir, VaultConstants.BIOMETRIC_FILE_NAME).exists())
        assertEquals(3, deleter.deletedVaultIds.size)
        assertTrue(deleter.deletedVaultIds.last().contentEquals(vaultId))
      } finally {
        created.session.lock()
        MemoryWipe.zero(recoveryCode)
      }
    } finally {
      MemoryWipe.zero(pass1)
      MemoryWipe.zero(pass2)
      MemoryWipe.zero(pass3)
      rootDir.deleteRecursively()
    }
  }

  @Test
  fun passphraseReminderAndSharedPrefsAndManualLockFlag() {
    val tempDir = Files.createTempDirectory("aegis-reminder").toFile()
    var nowMs = 1_760_000_000_000L
    val repo = VaultRepository(tempDir, wallClockMs = { nowMs })
    try {
      // Missing reminder file -> due
      assertTrue(repo.isPassphraseReminderDue())
      repo.recordPassphraseTypedNow()
      assertFalse(repo.isPassphraseReminderDue())
      nowMs += VaultConstants.PASSPHRASE_MEMORY_AID_INTERVAL_MS - 1_000L
      assertFalse(repo.isPassphraseReminderDue())
      nowMs += 1_000L
      assertTrue(repo.isPassphraseReminderDue())

      // SharedPreferences holds ONLY note_autosave_enabled boolean (on by default).
      val app = ApplicationProvider.getApplicationContext<Application>()
      val prefs = AppPreferences(app)
      assertTrue(prefs.isNoteAutosaveEnabled())
      prefs.setNoteAutosaveEnabled(false)
      assertFalse(prefs.isNoteAutosaveEnabled())
      val rawPrefs = app.getSharedPreferences(AppPreferences.PREFS_NAME, Context.MODE_PRIVATE)
      assertEquals(setOf(AppPreferences.KEY_NOTE_AUTOSAVE_ENABLED), rawPrefs.all.keys)

      // Manual lock flag prevents immediate biometric auto-prompt once.
      val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
      try {
        val manager = VaultSessionManager(scope = scope)
        manager.lock(isManual = true)
        assertTrue(manager.consumeLastLockWasManual())
        assertFalse(manager.consumeLastLockWasManual())
        manager.lock(isManual = false)
        assertFalse(manager.consumeLastLockWasManual())
      } finally {
        scope.cancel()
      }
    } finally {
      tempDir.deleteRecursively()
    }
  }
}

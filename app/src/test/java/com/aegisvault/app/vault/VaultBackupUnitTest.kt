package com.aegisvault.app.vault

import com.aegisvault.app.crypto.CryptoConstants
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.MemoryWipe
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultBackupUnitTest {

  @Test
  fun backupExcludesPassphraseEnvelopeAndRestoresWithNewPassphrase() {
    val rootDir = Files.createTempDirectory("aegis-backup-unit").toFile()
    val sourceDir = File(rootDir, "source-vault")
    val restoredDir = File(rootDir, "restored-vault")
    val engine = DefaultCryptoEngine()
    val repo = VaultRepository(sourceDir, engine)
    val backupManager = VaultBackupManager(engine)
    val oldPass = "cedar lantern harbor granite meadow".toCharArray()
    val newPass = "willow compass timber orchard valley".toCharArray()

    try {
      val created = (repo.createStandardVault(oldPass) as VaultOperationResult.Success).value
      val recoveryCode = created.recoveryCodeChars
      val session = created.session
      val noteBytes = "Confidential backup verification note.".toByteArray(Charsets.UTF_8)
      val pdfBytes = ("%PDF-1.7\n% Backup test PDF\n" + "ABCDEF0123456789\n".repeat(128))
        .toByteArray(Charsets.UTF_8)

      val backupOut = ByteArrayOutputStream()
      try {
        val noteMeta = (repo.saveNote(
          session = session,
          existingObjectIdHex = null,
          title = "Recovery Note",
          bodyBytes = noteBytes,
          nowEpochMs = 10_000L,
        ) as VaultOperationResult.Success).value
        val pdfMeta = (repo.importDocumentStream(
          session = session,
          inputStream = ByteArrayInputStream(pdfBytes),
          rawDisplayName = "statement.pdf",
          reportedMimeType = "application/pdf",
          nowEpochMs = 11_000L,
        ) as VaultOperationResult.Success).value

        val backupRes = backupManager.createAndVerifyBackup(
          repository = repo,
          session = session,
          outputStreamProvider = { backupOut },
          verifyInputStreamProvider = { ByteArrayInputStream(backupOut.toByteArray()) },
          nowEpochMs = 1_760_000_000_000L,
        )
        assertTrue(backupRes is BackupResult.Success)
        val preview = (backupRes as BackupResult.Success).value
        assertEquals(2, preview.itemCount)
        assertEquals(1_760_000_000_000L, preview.createdAtEpochMs)

        val backupBytes = backupOut.toByteArray()
        val parsedHeader = (BackupHeader.readFrom(ByteArrayInputStream(backupBytes)) as CryptoResult.Success).value
        val headerBytes = backupBytes.copyOf(parsedHeader.encode().size)
        assertFalse(containsSubArray(headerBytes, CryptoConstants.ENVELOPE_MAGIC))
        assertTrue(containsSubArray(headerBytes, CryptoConstants.RECOVERY_ENVELOPE_MAGIC))

        // Restore must refuse to overwrite an existing vault.
        val overwriteRes = backupManager.restoreBackup(
          input = ByteArrayInputStream(backupBytes),
          recoveryCodeInput = recoveryCode,
          newPassphrase = newPass,
          targetVaultDir = sourceDir,
        )
        assertEquals(BackupResult.Failure(BackupError.VAULT_ALREADY_EXISTS), overwriteRes)

        // Restore into a fresh directory succeeds with new passphrase only.
        val restoreRes = backupManager.restoreBackup(
          input = ByteArrayInputStream(backupBytes),
          recoveryCodeInput = recoveryCode,
          newPassphrase = newPass,
          targetVaultDir = restoredDir,
        )
        assertTrue(restoreRes is BackupResult.Success)
        assertTrue(
          rootDir.listFiles().orEmpty().none { it.name.startsWith(VaultConstants.BACKUP_STAGING_PREFIX) },
        )

        val restoredRepo = VaultRepository(restoredDir, engine)
        assertTrue(restoredRepo.unlockWithPassphrase(oldPass) is VaultOperationResult.Failure)
        val restoredSession = (restoredRepo.unlockWithPassphrase(newPass) as VaultOperationResult.Success).value
        try {
          val restoredIndex = (restoredRepo.loadIndex(restoredSession) as VaultOperationResult.Success).value
          assertEquals(2, restoredIndex.items.size)
          val restoredNote = restoredIndex.items.first { it.objectFileName() == noteMeta.objectFileName() }
          val restoredPdf = restoredIndex.items.first { it.objectFileName() == pdfMeta.objectFileName() }
          assertArrayEquals(
            noteBytes,
            (restoredRepo.readDecryptedItemBytes(restoredSession, restoredNote) as VaultOperationResult.Success).value,
          )
          assertArrayEquals(
            pdfBytes,
            (restoredRepo.readDecryptedItemBytes(restoredSession, restoredPdf) as VaultOperationResult.Success).value,
          )
        } finally {
          restoredSession.lock()
        }
      } finally {
        session.lock()
        MemoryWipe.zero(recoveryCode)
      }
    } finally {
      MemoryWipe.zero(oldPass)
      MemoryWipe.zero(newPass)
      rootDir.deleteRecursively()
    }
  }

  @Test
  fun testRestoreWritesNothingAndEncryptedTimestampRoundTrips() {
    val rootDir = Files.createTempDirectory("aegis-test-restore-unit").toFile()
    val vaultDir = File(rootDir, "vault")
    val engine = DefaultCryptoEngine()
    val repo = VaultRepository(vaultDir, engine)
    val backupManager = VaultBackupManager(engine)
    val pass = "cedar lantern harbor granite meadow".toCharArray()

    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val recoveryCode = created.recoveryCodeChars
      val session = created.session
      val backupOut = ByteArrayOutputStream()
      try {
        assertNull(backupManager.loadLastTestRestoreTimestamp(session, vaultDir))
        val backupRes = backupManager.createAndVerifyBackup(
          repository = repo,
          session = session,
          outputStreamProvider = { backupOut },
          verifyInputStreamProvider = { ByteArrayInputStream(backupOut.toByteArray()) },
          nowEpochMs = 1_760_100_000_000L,
        )
        assertTrue(backupRes is BackupResult.Success)

        val beforeFiles = vaultDir.walkTopDown().filter { it.isFile }.map { it.relativeTo(vaultDir).path to it.readBytes().toList() }.toMap()
        val verifyRes = backupManager.verifyBackupForTestRestore(
          input = ByteArrayInputStream(backupOut.toByteArray()),
          recoveryCodeInput = recoveryCode,
        )
        assertTrue(verifyRes is BackupResult.Success)
        val afterFiles = vaultDir.walkTopDown().filter { it.isFile }.map { it.relativeTo(vaultDir).path to it.readBytes().toList() }.toMap()
        assertEquals(beforeFiles, afterFiles)

        val testTs = 1_760_200_300_400L
        backupManager.saveLastTestRestoreTimestamp(session, vaultDir, testTs)
        assertEquals(testTs, backupManager.loadLastTestRestoreTimestamp(session, vaultDir))
        assertNotNull(backupManager.loadLastTestRestoreTimestamp(session, vaultDir))
      } finally {
        session.lock()
        MemoryWipe.zero(recoveryCode)
      }
    } finally {
      MemoryWipe.zero(pass)
      rootDir.deleteRecursively()
    }
  }

  @Test
  fun rotateRecoveryCodeRequiresPassphraseAndPreservesOldBackupCompatibility() {
    val rootDir = Files.createTempDirectory("aegis-rotate-recovery-unit").toFile()
    val vaultDir = File(rootDir, "vault")
    val engine = DefaultCryptoEngine()
    val repo = VaultRepository(vaultDir, engine)
    val backupManager = VaultBackupManager(engine)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    val wrongPass = "wrong passphrase twelve plus chars".toCharArray()

    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val oldRecoveryCode = created.recoveryCodeChars
      val oldVmk = created.session.useVmk { it.copyOf() }
      val oldBackupOut = ByteArrayOutputStream()
      try {
        val backupRes = backupManager.createAndVerifyBackup(
          repository = repo,
          session = created.session,
          outputStreamProvider = { oldBackupOut },
          verifyInputStreamProvider = { ByteArrayInputStream(oldBackupOut.toByteArray()) },
        )
        assertTrue(backupRes is BackupResult.Success)
      } finally {
        created.session.lock()
      }

      // Wrong passphrase must fail closed.
      assertTrue(repo.rotateRecoveryCode(wrongPass) is VaultOperationResult.Failure)

      val newRecoveryCode = (repo.rotateRecoveryCode(pass) as VaultOperationResult.Success).value
      try {
        assertFalse(oldRecoveryCode.contentEquals(newRecoveryCode))
        assertTrue(repo.unlockWithRecoveryCode(oldRecoveryCode) is VaultOperationResult.Failure)
        val newUnlocked = (repo.unlockWithRecoveryCode(newRecoveryCode) as VaultOperationResult.Success).value
        try {
          assertTrue(newUnlocked.useVmk { it.contentEquals(oldVmk) })
        } finally {
          newUnlocked.lock()
        }

        // Old backup still opens with old recovery code, not new recovery code.
        assertTrue(
          backupManager.inspectBackup(ByteArrayInputStream(oldBackupOut.toByteArray()), oldRecoveryCode)
            is BackupResult.Success,
        )
        assertTrue(
          backupManager.inspectBackup(ByteArrayInputStream(oldBackupOut.toByteArray()), newRecoveryCode)
            is BackupResult.Failure,
        )
      } finally {
        MemoryWipe.zero(oldRecoveryCode)
        MemoryWipe.zero(newRecoveryCode)
        MemoryWipe.zero(oldVmk)
      }
    } finally {
      MemoryWipe.zero(pass)
      MemoryWipe.zero(wrongPass)
      rootDir.deleteRecursively()
    }
  }

  @Test
  fun backupInProgressPausesInactivityLockButNotBackgroundOrScreenOff() {
    var fakeClockMs = 1_000L
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val repoDir = Files.createTempDirectory("aegis-session-backup-unit").toFile()
    val repo = VaultRepository(repoDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()

    try {
      val manager = VaultSessionManager(scope = scope, clockMs = { fakeClockMs })
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      manager.startSession(created.session)
      manager.setAutoLockTimeout(AutoLockTimeout.ONE_MINUTE)

      manager.setBackupInProgress(true)
      fakeClockMs += 5L * 60L * 1000L // past auto-lock timeout while active foreground backup runs
      manager.onAppForegrounded()
      assertTrue(manager.state.value.isUnlocked)

      // Backgrounding still locks immediately (no picker exception active).
      manager.onAppBackgrounded()
      assertFalse(manager.state.value.isUnlocked)

      // Re-unlock and verify screen off also locks immediately during backup.
      val unlocked = (repo.unlockWithPassphrase(pass) as VaultOperationResult.Success).value
      manager.startSession(unlocked)
      manager.setBackupInProgress(true)
      manager.onScreenOff()
      assertFalse(manager.state.value.isUnlocked)
    } finally {
      MemoryWipe.zero(pass)
      scope.cancel()
      repoDir.deleteRecursively()
    }
  }

  @Test
  fun stagedRecoveryRotationKeepsOldCodeUntilCommitted() {
    val rootDir = Files.createTempDirectory("aegis-staged-rotate-unit").toFile()
    val vaultDir = File(rootDir, "vault")
    val repo = VaultRepository(vaultDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()

    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val oldCode = created.recoveryCodeChars
      val session = created.session
      try {
        val pending = (repo.prepareRecoveryCodeRotation(pass) as VaultOperationResult.Success).value
        try {
          // Before commit, old recovery code still works and new code does not.
          val oldAttempt = repo.unlockWithRecoveryCode(oldCode)
          assertTrue(oldAttempt is VaultOperationResult.Success)
          (oldAttempt as VaultOperationResult.Success).value.lock()
          assertTrue(repo.unlockWithRecoveryCode(pending.recoveryCodeChars) is VaultOperationResult.Failure)

          // Commit with active session replaces recovery envelope atomically.
          assertTrue(repo.commitRecoveryCodeRotation(session, pending) is VaultOperationResult.Success)
          assertTrue(repo.unlockWithRecoveryCode(oldCode) is VaultOperationResult.Failure)
          val newAttempt = repo.unlockWithRecoveryCode(pending.recoveryCodeChars)
          assertTrue(newAttempt is VaultOperationResult.Success)
          (newAttempt as VaultOperationResult.Success).value.lock()
        } finally {
          pending.wipe()
        }
      } finally {
        session.lock()
        MemoryWipe.zero(oldCode)
      }
    } finally {
      MemoryWipe.zero(pass)
      rootDir.deleteRecursively()
    }
  }

  @Test
  fun indexDecoderRejectsImpossibleItemCountAndInvalidUtf8AndOversize() {
    // Declared itemCount = 10000 with 0 trailing item bytes must fail closed immediately.
    val bogusCountOut = ByteArrayOutputStream()
    java.io.DataOutputStream(bogusCountOut).use { out ->
      out.write(VaultConstants.INDEX_MAGIC)
      out.writeInt(VaultConstants.FORMAT_VERSION)
      out.writeLong(1L)
      out.writeInt(10_000)
    }
    assertTrue(VaultIndex.decode(bogusCountOut.toByteArray()) is CryptoResult.Failure)

    // Invalid UTF-8 in item name must fail closed.
    val badUtf8Out = ByteArrayOutputStream()
    java.io.DataOutputStream(badUtf8Out).use { out ->
      out.write(VaultConstants.INDEX_MAGIC)
      out.writeInt(VaultConstants.FORMAT_VERSION)
      out.writeLong(1L)
      out.writeInt(1)
      out.writeInt(VaultConstants.OBJECT_ID_BYTES)
      out.write(ByteArray(VaultConstants.OBJECT_ID_BYTES) { 1 })
      out.writeInt(40)
      out.write(ByteArray(40) { 2 })
      out.writeInt(2)
      out.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
      out.writeByte(VaultItemType.NOTE.wireValue.toInt())
      out.writeInt(10)
      out.write("text/plain".toByteArray(Charsets.UTF_8))
      out.writeLong(0L)
      out.writeLong(1L)
      out.writeLong(1L)
      out.writeLong(56L)
    }
    assertTrue(VaultIndex.decode(badUtf8Out.toByteArray()) is CryptoResult.Failure)

    // Plaintext size above 50 MiB limit must fail closed.
    val oversizeOut = ByteArrayOutputStream()
    java.io.DataOutputStream(oversizeOut).use { out ->
      out.write(VaultConstants.INDEX_MAGIC)
      out.writeInt(VaultConstants.FORMAT_VERSION)
      out.writeLong(1L)
      out.writeInt(1)
      out.writeInt(VaultConstants.OBJECT_ID_BYTES)
      out.write(ByteArray(VaultConstants.OBJECT_ID_BYTES) { 1 })
      out.writeInt(40)
      out.write(ByteArray(40) { 2 })
      out.writeInt(4)
      out.write("note".toByteArray(Charsets.UTF_8))
      out.writeByte(VaultItemType.NOTE.wireValue.toInt())
      out.writeInt(10)
      out.write("text/plain".toByteArray(Charsets.UTF_8))
      out.writeLong(VaultConstants.MAX_IMPORT_FILE_BYTES + 1L)
      out.writeLong(1L)
      out.writeLong(1L)
      out.writeLong(56L)
    }
    assertTrue(VaultIndex.decode(oversizeOut.toByteArray()) is CryptoResult.Failure)
  }

  @Test
  fun restoreRefusesToOverwriteDirectoryWithPartialVaultArtifacts() {
    val rootDir = Files.createTempDirectory("aegis-partial-vault-guard").toFile()
    val sourceDir = File(rootDir, "source-vault")
    val existingIndexOnlyDir = File(rootDir, "index-only-vault")
    val existingObjectOnlyDir = File(rootDir, "object-only-vault")
    val engine = DefaultCryptoEngine()
    val repo = VaultRepository(sourceDir, engine)
    val backupManager = VaultBackupManager(engine)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    val newPass = "willow compass timber orchard valley".toCharArray()

    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val recoveryCode = created.recoveryCodeChars
      val session = created.session
      val backupOut = ByteArrayOutputStream()
      try {
        val backupRes = backupManager.createAndVerifyBackup(
          repository = repo,
          session = session,
          outputStreamProvider = { backupOut },
          verifyInputStreamProvider = { ByteArrayInputStream(backupOut.toByteArray()) },
        )
        assertTrue(backupRes is BackupResult.Success)
        val backupBytes = backupOut.toByteArray()

        // Existing directory containing only an index file (no header) must never be deleted.
        assertTrue(existingIndexOnlyDir.mkdirs())
        val indexSentinel = byteArrayOf(0x41, 0x56, 0x49, 0x58, 0x01, 0x02, 0x03)
        val sentinelIndexFile = File(existingIndexOnlyDir, VaultConstants.INDEX_FILE_NAME)
        sentinelIndexFile.writeBytes(indexSentinel)

        val indexOnlyRes = backupManager.restoreBackup(
          input = ByteArrayInputStream(backupBytes),
          recoveryCodeInput = recoveryCode,
          newPassphrase = newPass,
          targetVaultDir = existingIndexOnlyDir,
        )
        assertEquals(BackupResult.Failure(BackupError.VAULT_ALREADY_EXISTS), indexOnlyRes)
        assertTrue(sentinelIndexFile.exists())
        assertArrayEquals(indexSentinel, sentinelIndexFile.readBytes())

        // Existing directory containing only an object file (no header) must never be deleted.
        val objectsDir = File(existingObjectOnlyDir, VaultConstants.OBJECTS_DIR_NAME)
        assertTrue(objectsDir.mkdirs())
        val objSentinel = byteArrayOf(0x0A, 0x0B, 0x0C, 0x0D)
        val sentinelObjFile = File(objectsDir, "0123456789abcdef0123456789abcdef")
        sentinelObjFile.writeBytes(objSentinel)

        val objOnlyRes = backupManager.restoreBackup(
          input = ByteArrayInputStream(backupBytes),
          recoveryCodeInput = recoveryCode,
          newPassphrase = newPass,
          targetVaultDir = existingObjectOnlyDir,
        )
        assertEquals(BackupResult.Failure(BackupError.VAULT_ALREADY_EXISTS), objOnlyRes)
        assertTrue(sentinelObjFile.exists())
        assertArrayEquals(objSentinel, sentinelObjFile.readBytes())
      } finally {
        session.lock()
        MemoryWipe.zero(recoveryCode)
      }
    } finally {
      MemoryWipe.zero(pass)
      MemoryWipe.zero(newPass)
      rootDir.deleteRecursively()
    }
  }

  private fun containsSubArray(haystack: ByteArray, needle: ByteArray): Boolean {
    if (needle.isEmpty() || needle.size > haystack.size) return false
    outer@ for (i in 0..(haystack.size - needle.size)) {
      for (j in needle.indices) {
        if (haystack[i + j] != needle[j]) continue@outer
      }
      return true
    }
    return false
  }
}

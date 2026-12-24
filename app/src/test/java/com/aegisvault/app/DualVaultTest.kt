package com.aegisvault.app

import com.aegisvault.app.crypto.BiometricKeyDeleter
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressCryptoResult
import com.aegisvault.app.crypto.FortressKeyProvider
import com.aegisvault.app.crypto.HardwareLevelCheckResult
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.viewmodel.UnlockViewModel
import com.aegisvault.app.vault.BackupError
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.SystemPickerKind
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRegistry
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSessionManager
import com.aegisvault.app.vault.VaultSlot
import com.aegisvault.app.vault.VaultSlotInfo
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DualVaultTest {

  private lateinit var tempFilesDir: File
  private lateinit var engine: DefaultCryptoEngine
  private lateinit var keyProvider: TrackingFortressKeyProvider
  private lateinit var bioDeleter: TrackingBiometricKeyDeleter
  private lateinit var scope: CoroutineScope

  @Before
  fun setUp() {
    tempFilesDir = kotlin.io.path.createTempDirectory("aegis-dual-vault-test").toFile()
    engine = DefaultCryptoEngine()
    keyProvider = TrackingFortressKeyProvider()
    bioDeleter = TrackingBiometricKeyDeleter()
    scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
  }

  @After
  fun tearDown() {
    scope.cancel()
    tempFilesDir.deleteRecursively()
  }

  @Test
  fun existingSingleVaultOpensWithFilesUnchangedByteForByte_standardAndFortress() {
    // Standard single vault in filesDir/vault
    val fixedClockMs = 1_700_000_000_000L
    val stdDir = File(tempFilesDir, "std_root").apply { mkdirs() }
    val legacyStdRepo = VaultRepository(
      vaultDir = File(stdDir, VaultConstants.VAULT_DIR_NAME),
      engine = engine,
      biometricKeyDeleter = bioDeleter,
      fortressKeyProvider = keyProvider,
      wallClockMs = { fixedClockMs },
    )
    val stdPass = "everyday-correct-horse-battery".toCharArray()
    val stdPrepared = (legacyStdRepo.prepareVault(stdPass, SecurityMode.STANDARD) as VaultOperationResult.Success).value
    val stdSession = (legacyStdRepo.commitPreparedVault(stdPrepared) as VaultOperationResult.Success).value
    val stdNote = (legacyStdRepo.saveNote(stdSession, null, "Legacy note", "Hello world".toByteArray()) as VaultOperationResult.Success).value
    stdSession.lock()
    val stdSnapshotBefore = snapshotDirectoryBytes(File(stdDir, VaultConstants.VAULT_DIR_NAME))

    val stdRegistry = VaultRegistry(stdDir, engine, bioDeleter, keyProvider, wallClockMs = { fixedClockMs })
    val stdSnap = stdRegistry.snapshot()
    assertDirectoryBytesEqual(stdSnapshotBefore, snapshotDirectoryBytes(File(stdDir, VaultConstants.VAULT_DIR_NAME)))
    assertEquals(1, stdSnap.existingVaults.size)
    assertTrue(stdSnap.infoFor(VaultSlot.SLOT_1) is VaultSlotInfo.Valid)
    assertEquals(SecurityMode.STANDARD, (stdSnap.infoFor(VaultSlot.SLOT_1) as VaultSlotInfo.Valid).securityMode)
    assertTrue(stdSnap.infoFor(VaultSlot.SLOT_2) is VaultSlotInfo.Empty)
    assertEquals(VaultSlot.SLOT_2, stdRegistry.findFreeSlot())

    val reopenedStd = (stdRegistry.repositoryFor(VaultSlot.SLOT_1).unlockWithPassphrase(stdPass.copyOf()) as VaultOperationResult.Success).value
    val stdRead = (stdRegistry.repositoryFor(VaultSlot.SLOT_1).readDecryptedItemBytes(reopenedStd, stdNote) as VaultOperationResult.Success).value
    assertEquals("Hello world", String(stdRead))
    reopenedStd.lock()
    assertDirectoryBytesEqual(stdSnapshotBefore, snapshotDirectoryBytes(File(stdDir, VaultConstants.VAULT_DIR_NAME)))

    // Fortress single vault in filesDir/vault
    val fortDir = File(tempFilesDir, "fort_root").apply { mkdirs() }
    val fortKeys = TrackingFortressKeyProvider()
    val legacyFortRepo = VaultRepository(
      vaultDir = File(fortDir, VaultConstants.VAULT_DIR_NAME),
      engine = engine,
      biometricKeyDeleter = bioDeleter,
      fortressKeyProvider = fortKeys,
      wallClockMs = { fixedClockMs },
    )
    val fortPass = "private-fortress-maple-river".toCharArray()
    val fortPrepared = (legacyFortRepo.prepareVault(fortPass, SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
    val fortSession = (legacyFortRepo.commitPreparedVault(fortPrepared) as VaultOperationResult.Success).value
    val fortNote = (legacyFortRepo.saveNote(fortSession, null, "Secret note", "Top secret".toByteArray()) as VaultOperationResult.Success).value
    fortSession.lock()
    val fortSnapshotBefore = snapshotDirectoryBytes(File(fortDir, VaultConstants.VAULT_DIR_NAME))

    val fortRegistry = VaultRegistry(fortDir, engine, bioDeleter, fortKeys, wallClockMs = { fixedClockMs })
    val fortSnap = fortRegistry.snapshot()
    assertDirectoryBytesEqual(fortSnapshotBefore, snapshotDirectoryBytes(File(fortDir, VaultConstants.VAULT_DIR_NAME)))
    assertEquals(1, fortSnap.existingVaults.size)
    assertEquals(SecurityMode.HARDWARE_BOUND, (fortSnap.infoFor(VaultSlot.SLOT_1) as VaultSlotInfo.Valid).securityMode)
    assertEquals(VaultSlot.SLOT_2, fortRegistry.findFreeSlot())

    val reopenedFort = (fortRegistry.repositoryFor(VaultSlot.SLOT_1).unlockWithPassphrase(fortPass.copyOf()) as VaultOperationResult.Success).value
    val fortRead = (fortRegistry.repositoryFor(VaultSlot.SLOT_1).readDecryptedItemBytes(reopenedFort, fortNote) as VaultOperationResult.Success).value
    assertEquals("Top secret", String(fortRead))
    reopenedFort.lock()
    assertDirectoryBytesEqual(fortSnapshotBefore, snapshotDirectoryBytes(File(fortDir, VaultConstants.VAULT_DIR_NAME)))
  }

  @Test
  fun createSecondVaultInBothOrdersAndRefuseDuplicateTypeIncludingConcurrent() {
    // Order 1: Standard first, Fortress second
    val root1 = File(tempFilesDir, "order_std_fort").apply { mkdirs() }
    val keys1 = TrackingFortressKeyProvider()
    val reg1 = VaultRegistry(root1, engine, bioDeleter, keys1)
    val s1 = createVaultInSlot(reg1, VaultSlot.SLOT_1, "everyday-vault-one-pass", SecurityMode.STANDARD)
    s1.session.lock()
    // Duplicate Standard in free slot 2 must be refused by storage code
    val dupStd = reg1.repositoryFor(VaultSlot.SLOT_2).prepareVault("another-everyday-pass-2".toCharArray(), SecurityMode.STANDARD)
    assertTrue(dupStd is VaultOperationResult.Failure && dupStd.error == VaultError.VAULT_TYPE_ALREADY_EXISTS)
    val f1 = createVaultInSlot(reg1, VaultSlot.SLOT_2, "private-vault-two-pass", SecurityMode.HARDWARE_BOUND)
    f1.session.lock()
    assertEquals(setOf(SecurityMode.STANDARD, SecurityMode.HARDWARE_BOUND), reg1.existingSecurityModes())
    assertNull(reg1.findFreeSlot())

    // Order 2: Fortress first, Standard second
    val root2 = File(tempFilesDir, "order_fort_std").apply { mkdirs() }
    val keys2 = TrackingFortressKeyProvider()
    val reg2 = VaultRegistry(root2, engine, bioDeleter, keys2)
    val f2 = createVaultInSlot(reg2, VaultSlot.SLOT_1, "private-vault-first-pass", SecurityMode.HARDWARE_BOUND)
    f2.session.lock()
    val dupFort = reg2.repositoryFor(VaultSlot.SLOT_2).prepareVault("another-private-pass-2".toCharArray(), SecurityMode.HARDWARE_BOUND)
    assertTrue(dupFort is VaultOperationResult.Failure && dupFort.error == VaultError.VAULT_TYPE_ALREADY_EXISTS)
    val s2 = createVaultInSlot(reg2, VaultSlot.SLOT_2, "everyday-vault-second-pass", SecurityMode.STANDARD)
    s2.session.lock()
    assertEquals(SecurityMode.HARDWARE_BOUND, (reg2.snapshot().infoFor(VaultSlot.SLOT_1) as VaultSlotInfo.Valid).securityMode)
    assertEquals(SecurityMode.STANDARD, (reg2.snapshot().infoFor(VaultSlot.SLOT_2) as VaultSlotInfo.Valid).securityMode)

    // Concurrent creation of two STANDARD vaults across slot 1 and slot 2: exactly ONE must win
    val rootRace = File(tempFilesDir, "concurrent_same_type").apply { mkdirs() }
    val keysRace = TrackingFortressKeyProvider()
    val regRace = VaultRegistry(rootRace, engine, bioDeleter, keysRace)
    val startLatch = CountDownLatch(1)
    val executor = Executors.newFixedThreadPool(2)
    try {
      val future1 = executor.submit<VaultOperationResult<VaultSession>> {
        startLatch.await()
        val p = regRace.repositoryFor(VaultSlot.SLOT_1).prepareVault("race-passphrase-alpha-1".toCharArray(), SecurityMode.STANDARD)
        when (p) {
          is VaultOperationResult.Success -> regRace.repositoryFor(VaultSlot.SLOT_1).commitPreparedVault(p.value)
          is VaultOperationResult.Failure -> p
        }
      }
      val future2 = executor.submit<VaultOperationResult<VaultSession>> {
        startLatch.await()
        val p = regRace.repositoryFor(VaultSlot.SLOT_2).prepareVault("race-passphrase-bravo-2".toCharArray(), SecurityMode.STANDARD)
        when (p) {
          is VaultOperationResult.Success -> regRace.repositoryFor(VaultSlot.SLOT_2).commitPreparedVault(p.value)
          is VaultOperationResult.Failure -> p
        }
      }
      startLatch.countDown()
      val r1 = future1.get(15, TimeUnit.SECONDS)
      val r2 = future2.get(15, TimeUnit.SECONDS)
      val successes = listOf(r1, r2).filterIsInstance<VaultOperationResult.Success<VaultSession>>()
      val failures = listOf(r1, r2).filterIsInstance<VaultOperationResult.Failure>()
      assertEquals("Exactly one concurrent same-type creation must succeed", 1, successes.size)
      assertEquals("Exactly one concurrent same-type creation must fail", 1, failures.size)
      assertEquals(VaultError.VAULT_TYPE_ALREADY_EXISTS, failures.first().error)
      successes.forEach { it.value.lock() }
      assertEquals(1, regRace.snapshot().validVaults.size)
    } finally {
      executor.shutdownNow()
    }
  }

  @Test
  fun eachPassphraseAndRecoveryCodeOpensOnlyItsOwnVault() {
    val registry = VaultRegistry(tempFilesDir, engine, bioDeleter, keyProvider)
    val passStd = "everyday-unique-pass-one".toCharArray()
    val passFort = "private-unique-pass-two".toCharArray()
    val createdStd = createVaultInSlot(registry, VaultSlot.SLOT_1, String(passStd), SecurityMode.STANDARD)
    val createdFort = createVaultInSlot(registry, VaultSlot.SLOT_2, String(passFort), SecurityMode.HARDWARE_BOUND)
    createdStd.session.lock()
    createdFort.session.lock()

    val repoStd = registry.repositoryFor(VaultSlot.SLOT_1)
    val repoFort = registry.repositoryFor(VaultSlot.SLOT_2)

    // Passphrases
    assertTrue(repoStd.unlockWithPassphrase(passStd.copyOf()) is VaultOperationResult.Success)
    assertTrue(repoStd.unlockWithPassphrase(passFort.copyOf()) is VaultOperationResult.Failure)
    assertTrue(repoFort.unlockWithPassphrase(passFort.copyOf()) is VaultOperationResult.Success)
    assertTrue(repoFort.unlockWithPassphrase(passStd.copyOf()) is VaultOperationResult.Failure)

    // Recovery codes
    assertTrue(repoStd.unlockWithRecoveryCode(createdStd.recoveryCode.copyOf()) is VaultOperationResult.Success)
    assertTrue(repoStd.unlockWithRecoveryCode(createdFort.recoveryCode.copyOf()) is VaultOperationResult.Failure)
    assertTrue(repoFort.unlockWithRecoveryCode(createdFort.recoveryCode.copyOf()) is VaultOperationResult.Success)
    assertTrue(repoFort.unlockWithRecoveryCode(createdStd.recoveryCode.copyOf()) is VaultOperationResult.Failure)
  }

  @Test
  fun mismatchedSessionRefusedForEveryReadAndWriteAndFoldersStayUnchanged() = runBlocking {
    val registry = VaultRegistry(tempFilesDir, engine, bioDeleter, keyProvider)
    val backupManager = VaultBackupManager(engine, bioDeleter, keyProvider)
    val createdA = createVaultInSlot(registry, VaultSlot.SLOT_1, "everyday-session-alpha-1", SecurityMode.STANDARD)
    val createdB = createVaultInSlot(registry, VaultSlot.SLOT_2, "private-session-bravo-2", SecurityMode.HARDWARE_BOUND)
    val repoA = registry.repositoryFor(VaultSlot.SLOT_1)
    val repoB = registry.repositoryFor(VaultSlot.SLOT_2)
    val sessionA = createdA.session
    val sessionB = createdB.session

    val itemA = (repoA.saveNote(sessionA, null, "Note A", "Alpha data".toByteArray()) as VaultOperationResult.Success).value
    val itemB = (repoB.saveNote(sessionB, null, "Note B", "Bravo data".toByteArray()) as VaultOperationResult.Success).value
    val indexB = (repoB.loadIndex(sessionB) as VaultOperationResult.Success).value
    val pendingRotationA = (repoA.prepareRecoveryCodeRotation("everyday-session-alpha-1".toCharArray()) as VaultOperationResult.Success).value

    val snapABefore = snapshotDirectoryBytes(repoA.vaultDirForBackup())
    val snapBBefore = snapshotDirectoryBytes(repoB.vaultDirForBackup())

    // Every repository read/write with sessionA against repoB MUST fail with SESSION_VAULT_MISMATCH
    assertMismatch(repoB.loadIndex(sessionA))
    assertMismatch(repoB.saveIndex(sessionA, indexB))
    assertMismatch(repoB.listDashboardItems(sessionA))
    assertMismatch(repoB.findDashboardItemById(sessionA, itemB.objectFileName()))
    assertMismatch(
      repoB.importDocumentStream(
        session = sessionA,
        inputStream = ByteArrayInputStream("hi".toByteArray()),
        rawDisplayName = "x.txt",
        reportedMimeType = "text/plain",
      ),
    )
    assertMismatch(repoB.renameItem(sessionA, itemB.objectFileName(), "Hacked"))
    assertMismatch(repoB.deleteItem(sessionA, itemB.objectFileName()))
    assertMismatch(repoB.readDecryptedItemBytes(sessionA, itemB))
    assertMismatch(repoB.saveNote(sessionA, null, "Wrong", "Should not save".toByteArray()))
    assertMismatch(repoB.writeVerifiedExportAsync(sessionA, itemA, ByteArrayOutputStream()))
    assertMismatch(repoB.setNewPassphraseForSession(sessionA, "new-wrong-passphrase-123".toCharArray()))
    assertMismatch(repoB.commitRecoveryCodeRotation(sessionA, pendingRotationA))

    // VaultBackupManager operations with mismatched session
    val backupOut = ByteArrayOutputStream()
    val backupRes = backupManager.createAndVerifyBackup(
      repository = repoB,
      session = sessionA,
      outputStreamProvider = { backupOut },
      verifyInputStreamProvider = { ByteArrayInputStream(backupOut.toByteArray()) },
    )
    assertTrue(backupRes is BackupResult.Failure && backupRes.error == BackupError.SESSION_VAULT_MISMATCH)
    assertFalse(backupManager.saveLastTestRestoreTimestamp(sessionA, repoB.vaultDirForBackup(), 123456L))
    assertNull(backupManager.loadLastTestRestoreTimestamp(sessionA, repoB.vaultDirForBackup()))

    // Neither folder changed byte-for-byte
    assertDirectoryBytesEqual(snapABefore, snapshotDirectoryBytes(repoA.vaultDirForBackup()))
    assertDirectoryBytesEqual(snapBBefore, snapshotDirectoryBytes(repoB.vaultDirForBackup()))

    pendingRotationA.wipe()
    sessionA.lock()
    sessionB.lock()
  }

  @Test
  fun switchingVaultsDuringAutosaveImportAndBackupNeverWritesToWrongVault() {
    val registry = VaultRegistry(tempFilesDir, engine, bioDeleter, keyProvider)
    val backupManager = VaultBackupManager(engine, bioDeleter, keyProvider)
    val manager = VaultSessionManager(scope)
    val repoA = registry.repositoryFor(VaultSlot.SLOT_1)
    val repoB = registry.repositoryFor(VaultSlot.SLOT_2)
    val createdA = createVaultInSlot(registry, VaultSlot.SLOT_1, "everyday-switch-test-1", SecurityMode.STANDARD)
    val createdB = createVaultInSlot(registry, VaultSlot.SLOT_2, "private-switch-test-2", SecurityMode.HARDWARE_BOUND)
    createdA.session.lock()
    createdB.session.lock()

    val sessionA = (repoA.unlockWithPassphrase("everyday-switch-test-1".toCharArray()) as VaultOperationResult.Success).value
    val beforeLockSaved = mutableListOf<String>()
    manager.setBeforeLockHookWithRepository { closingSession, closingRepo ->
      val res = closingRepo?.saveNote(closingSession, null, "Dirty note A", "Saved into A only".toByteArray())
      if (res is VaultOperationResult.Success) {
        beforeLockSaved.add(closingRepo.slotId)
      }
    }
    assertTrue(manager.startSession(sessionA, repository = repoA))

    // Start an import picker while A is open
    manager.beginSystemFilePickerException(SystemPickerKind.IMPORT, session = sessionA, repository = repoA)
    // User switches vault: lock A (runs before-lock hook using A's session & repo) and unlock B
    manager.lock(isManual = true)
    assertEquals(listOf(VaultSlot.SLOT_1.dirName), beforeLockSaved)
    assertFalse(sessionA.isActive)

    val sessionB = (repoB.unlockWithPassphrase("private-switch-test-2".toCharArray()) as VaultOperationResult.Success).value
    assertTrue(manager.startSession(sessionB, repository = repoB))

    // Picker returns AFTER switching to B — must NOT report stillMatchesActiveSession and must NOT write to B
    val importReturn = manager.endSystemFilePickerExceptionWithContext()
    assertFalse(importReturn.stillMatchesActiveSession)
    val itemsB = (repoB.listDashboardItems(sessionB) as VaultOperationResult.Success).value
    assertEquals("Dirty note A must never appear in vault B", 0, itemsB.size)

    // Backup started on A but executed after switching to B must cancel/refuse
    val snapBBefore = snapshotDirectoryBytes(repoB.vaultDirForBackup())
    val staleOut = ByteArrayOutputStream()
    val staleBackup = backupManager.createAndVerifyBackup(
      repository = repoB,
      session = sessionA,
      outputStreamProvider = { staleOut },
      verifyInputStreamProvider = { ByteArrayInputStream(staleOut.toByteArray()) },
    )
    assertTrue(staleBackup is BackupResult.Failure)
    assertEquals(0, staleOut.size())
    assertDirectoryBytesEqual(snapBBefore, snapshotDirectoryBytes(repoB.vaultDirForBackup()))

    // Confirm vault A actually got its dirty note
    val reopenedA = (repoA.unlockWithPassphrase("everyday-switch-test-1".toCharArray()) as VaultOperationResult.Success).value
    val itemsA = (repoA.listDashboardItems(reopenedA) as VaultOperationResult.Success).value
    assertEquals(1, itemsA.size)
    assertEquals("Dirty note A", itemsA.first().metadata.name)
    reopenedA.lock()
    sessionB.lock()
  }

  @Test
  fun restoringBackupMatchingInstalledVaultIdRefusedBeforeAnyKeystoreCall() {
    val registry = VaultRegistry(tempFilesDir, engine, bioDeleter, keyProvider)
    val backupManager = VaultBackupManager(engine, bioDeleter, keyProvider)

    // Create Standard in slot 1 and Fortress in slot 2
    val stdPass = "everyday-backup-id-check".toCharArray()
    val fortPass = "private-backup-id-check".toCharArray()
    val createdStd = createVaultInSlot(registry, VaultSlot.SLOT_1, String(stdPass), SecurityMode.STANDARD)
    val createdFort = createVaultInSlot(registry, VaultSlot.SLOT_2, String(fortPass), SecurityMode.HARDWARE_BOUND)
    val repoStd = registry.repositoryFor(VaultSlot.SLOT_1)
    val repoFort = registry.repositoryFor(VaultSlot.SLOT_2)

    val stdBackupBytes = createBackupBytes(backupManager, repoStd, createdStd.session)
    val fortBackupBytes = createBackupBytes(backupManager, repoFort, createdFort.session)
    createdStd.session.lock()
    createdFort.session.lock()

    val stdSnapBefore = snapshotDirectoryBytes(repoStd.vaultDirForBackup())
    val fortSnapBefore = snapshotDirectoryBytes(repoFort.vaultDirForBackup())

    // Reset counters and make Keystore fail hard if called at all!
    keyProvider.resetCounters()
    bioDeleter.resetCounters()

    // Attempt to restore Standard backup into a fresh directory while Standard vault is installed
    val targetDir1 = File(tempFilesDir, "restore_dup_std")
    val stdRestore = backupManager.restoreBackup(
      input = ByteArrayInputStream(stdBackupBytes),
      recoveryCodeInput = createdStd.recoveryCode.copyOf(),
      newPassphrase = "fresh-restore-passphrase-1".toCharArray(),
      targetVaultDir = targetDir1,
      allowFortressDowngradeToStandard = false,
      registry = registry,
    )
    assertTrue(stdRestore is BackupResult.Failure && stdRestore.error == BackupError.VAULT_ID_ALREADY_INSTALLED)
    assertEquals(0, keyProvider.generateCalls)
    assertEquals(0, keyProvider.deleteCalls)
    assertEquals(0, bioDeleter.deleteCalls)
    assertFalse(targetDir1.exists())

    // Attempt to restore Fortress backup WITH allowFortressDowngradeToStandard = true
    val targetDir2 = File(tempFilesDir, "restore_dup_fort")
    val fortRestore = backupManager.restoreBackup(
      input = ByteArrayInputStream(fortBackupBytes),
      recoveryCodeInput = createdFort.recoveryCode.copyOf(),
      newPassphrase = "fresh-restore-passphrase-2".toCharArray(),
      targetVaultDir = targetDir2,
      allowFortressDowngradeToStandard = true,
      registry = registry,
    )
    assertTrue(fortRestore is BackupResult.Failure && fortRestore.error == BackupError.VAULT_ID_ALREADY_INSTALLED)
    assertEquals("Zero generateKey calls allowed on matching vault ID", 0, keyProvider.generateCalls)
    assertEquals("Zero deleteKey calls allowed on matching vault ID", 0, keyProvider.deleteCalls)
    assertEquals("Zero biometric key deletes allowed on matching vault ID", 0, bioDeleter.deleteCalls)
    assertFalse(targetDir2.exists())

    // Both installed vaults are untouched and still unlock normally
    assertDirectoryBytesEqual(stdSnapBefore, snapshotDirectoryBytes(repoStd.vaultDirForBackup()))
    assertDirectoryBytesEqual(fortSnapBefore, snapshotDirectoryBytes(repoFort.vaultDirForBackup()))
    assertTrue(repoStd.unlockWithPassphrase(stdPass.copyOf()) is VaultOperationResult.Success)
    assertTrue(repoFort.unlockWithPassphrase(fortPass.copyOf()) is VaultOperationResult.Success)
  }

  @Test
  fun failedRestoreAndBlockedConversionLeaveExistingVaultAndKeysUntouched() {
    val registry = VaultRegistry(tempFilesDir, engine, bioDeleter, keyProvider)
    val backupManager = VaultBackupManager(engine, bioDeleter, keyProvider)

    // First create a Fortress vault in a separate temp folder, back it up, then remove that source
    val otherRoot = File(tempFilesDir, "other_device_root").apply { mkdirs() }
    val otherKeys = TrackingFortressKeyProvider()
    val otherRepo = VaultRepository(File(otherRoot, VaultConstants.VAULT_DIR_NAME), engine, bioDeleter, otherKeys)
    val otherPrep = (otherRepo.prepareVault("other-fortress-backup-pass".toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
    val otherRecovery = otherPrep.recoveryCodeChars.copyOf()
    val otherSession = (otherRepo.commitPreparedVault(otherPrep) as VaultOperationResult.Success).value
    val foreignFortBackup = createBackupBytes(backupManager, otherRepo, otherSession)
    otherSession.lock()
    otherRoot.deleteRecursively()

    // Install a Standard vault in slot 1 of our registry
    val stdPass = "everyday-survivor-pass".toCharArray()
    val createdStd = createVaultInSlot(registry, VaultSlot.SLOT_1, String(stdPass), SecurityMode.STANDARD)
    val repoStd = registry.repositoryFor(VaultSlot.SLOT_1)
    createdStd.session.lock()
    val stdSnapBefore = snapshotDirectoryBytes(repoStd.vaultDirForBackup())

    // 1. Corrupt backup into free slot 2 fails cleanly
    val slot2Dir = registry.repositoryFor(VaultSlot.SLOT_2).vaultDirForBackup()
    val corruptBytes = foreignFortBackup.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0xFF).toByte() }
    val corruptRes = backupManager.restoreBackup(
      input = ByteArrayInputStream(corruptBytes),
      recoveryCodeInput = otherRecovery.copyOf(),
      newPassphrase = "new-restored-fortress-pass".toCharArray(),
      targetVaultDir = slot2Dir,
      registry = registry,
    )
    assertTrue(corruptRes is BackupResult.Failure)
    assertEquals(VaultSlot.SLOT_2, registry.findFreeSlot())
    assertDirectoryBytesEqual(stdSnapBefore, snapshotDirectoryBytes(repoStd.vaultDirForBackup()))

    // 2. Hardware unavailable + allowFortressDowngradeToStandard = true while Standard exists is REFUSED
    keyProvider.available = false
    val blockedRes = backupManager.restoreBackup(
      input = ByteArrayInputStream(foreignFortBackup),
      recoveryCodeInput = otherRecovery.copyOf(),
      newPassphrase = "new-restored-fortress-pass".toCharArray(),
      targetVaultDir = slot2Dir,
      allowFortressDowngradeToStandard = true,
      registry = registry,
    )
    assertTrue(blockedRes is BackupResult.Failure && blockedRes.error == BackupError.CONVERSION_BLOCKED_STANDARD_EXISTS)
    assertEquals(VaultSlot.SLOT_2, registry.findFreeSlot())
    assertDirectoryBytesEqual(stdSnapBefore, snapshotDirectoryBytes(repoStd.vaultDirForBackup()))
    assertTrue(repoStd.unlockWithPassphrase(stdPass.copyOf()) is VaultOperationResult.Success)
  }

  @Test
  fun wrongPassphraseDelaysAreSeparatePerVaultAndSurviveSwitching() {
    var fakeClockMs = 1_000L
    val tracker1 = UnlockBackoffTracker { fakeClockMs }
    val tracker2 = UnlockBackoffTracker { fakeClockMs }
    val registry = VaultRegistry(tempFilesDir, engine, bioDeleter, keyProvider)
    val repo1 = registry.repositoryFor(VaultSlot.SLOT_1)
    val repo2 = registry.repositoryFor(VaultSlot.SLOT_2)
    createVaultInSlot(registry, VaultSlot.SLOT_1, "everyday-backoff-pass-1", SecurityMode.STANDARD).session.lock()
    createVaultInSlot(registry, VaultSlot.SLOT_2, "private-backoff-pass-2", SecurityMode.HARDWARE_BOUND).session.lock()

    val manager = VaultSessionManager(scope)
    val vm = UnlockViewModel()

    // Bind to slot 1 and trigger enough wrong attempts (> FREE_ATTEMPTS = 5) to activate a delay
    vm.bindToVault(VaultSlot.SLOT_1.dirName, tracker1)
    repeat(6) {
      tracker1.recordFailure()
    }
    val delaySlot1BeforeSwitch = tracker1.remainingDelayMs()
    assertTrue("Slot 1 should now be delayed after repeated failures", delaySlot1BeforeSwitch > 0L)

    // Switch to slot 2 — slot 2 must have zero delay
    vm.bindToVault(VaultSlot.SLOT_2.dirName, tracker2)
    assertEquals("Slot 2 delay must be independent of Slot 1", 0L, tracker2.remainingDelayMs())
    assertEquals(0, vm.uiState.value.cooldownSeconds)

    // Switch back to slot 1 — slot 1 delay must still be active
    vm.bindToVault(VaultSlot.SLOT_1.dirName, tracker1)
    assertTrue("Slot 1 delay must survive switching away and back", tracker1.remainingDelayMs() > 0L)
    assertTrue("UnlockViewModel should display slot 1 cooldown after switching back", vm.uiState.value.cooldownSeconds > 0)
    assertTrue(repo1.vaultExists() && repo2.vaultExists())
  }

  @Test
  fun damagedHeaderShowsAsDamagedKeepsFilesAndIsNeverFree() {
    val slot1Dir = File(tempFilesDir, VaultConstants.VAULT_DIR_NAME).apply { mkdirs() }
    val corruptHeader = File(slot1Dir, VaultConstants.HEADER_FILE_NAME)
    val junkBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05)
    corruptHeader.writeBytes(junkBytes)

    val registry = VaultRegistry(tempFilesDir, engine, bioDeleter, keyProvider)
    val snap = registry.snapshot()
    assertTrue(snap.infoFor(VaultSlot.SLOT_1) is VaultSlotInfo.Damaged)
    assertEquals(VaultSlot.SLOT_2, registry.findFreeSlot())
    assertArrayEquals("Damaged header bytes must be preserved untouched", junkBytes, corruptHeader.readBytes())
  }

  private data class CreatedInfo(val session: VaultSession, val recoveryCode: CharArray)

  private fun createVaultInSlot(
    registry: VaultRegistry,
    slot: VaultSlot,
    passphrase: String,
    mode: SecurityMode,
  ): CreatedInfo {
    val repo = registry.repositoryFor(slot)
    val prepared = (repo.prepareVault(passphrase.toCharArray(), mode) as VaultOperationResult.Success).value
    val recovery = prepared.recoveryCodeChars.copyOf()
    val session = (repo.commitPreparedVault(prepared) as VaultOperationResult.Success).value
    return CreatedInfo(session, recovery)
  }

  private fun createBackupBytes(
    backupManager: VaultBackupManager,
    repository: VaultRepository,
    session: VaultSession,
  ): ByteArray {
    val out = ByteArrayOutputStream()
    val res = backupManager.createAndVerifyBackup(
      repository = repository,
      session = session,
      outputStreamProvider = { out },
      verifyInputStreamProvider = { ByteArrayInputStream(out.toByteArray()) },
    )
    assertTrue("Backup creation should succeed, was $res", res is BackupResult.Success)
    return out.toByteArray()
  }

  private fun assertMismatch(result: VaultOperationResult<*>) {
    assertTrue("Expected SESSION_VAULT_MISMATCH failure, got $result", result is VaultOperationResult.Failure)
    assertEquals(VaultError.SESSION_VAULT_MISMATCH, (result as VaultOperationResult.Failure).error)
  }

  private fun snapshotDirectoryBytes(dir: File): Map<String, ByteArray> {
    if (!dir.exists()) return emptyMap()
    return dir.walkTopDown()
      .filter { it.isFile }
      .associate { it.relativeTo(dir).path to it.readBytes() }
  }

  private fun assertDirectoryBytesEqual(expected: Map<String, ByteArray>, actual: Map<String, ByteArray>) {
    assertEquals("File set changed", expected.keys, actual.keys)
    expected.forEach { (path, bytes) ->
      assertArrayEquals("File bytes changed at $path", bytes, actual[path])
    }
  }

  private class TrackingBiometricKeyDeleter : BiometricKeyDeleter {
    private val _deleteCalls = AtomicInteger(0)
    val deleteCalls: Int get() = _deleteCalls.get()
    fun resetCounters() = _deleteCalls.set(0)
    override fun deleteKey(vaultId: ByteArray) {
      _deleteCalls.incrementAndGet()
    }
  }

  private class TrackingFortressKeyProvider(
    @Volatile var available: Boolean = true,
    @Volatile var level: HardwareSecurityLevel = HardwareSecurityLevel.TEE,
  ) : FortressKeyProvider {
    private val keys = ConcurrentHashMap<String, SecretKey>()
    private val rng = SecureRandom()
    private val _generateCalls = AtomicInteger(0)
    private val _deleteCalls = AtomicInteger(0)

    val generateCalls: Int get() = _generateCalls.get()
    val deleteCalls: Int get() = _deleteCalls.get()

    fun resetCounters() {
      _generateCalls.set(0)
      _deleteCalls.set(0)
    }

    private fun keyId(vaultId: ByteArray): String = vaultId.joinToString("") { "%02x".format(it) }

    override fun generateVerifiedKey(vaultId: ByteArray): FortressCryptoResult<HardwareSecurityLevel> {
      _generateCalls.incrementAndGet()
      if (!available || level == HardwareSecurityLevel.NONE) {
        return FortressCryptoResult.HardwareUnavailable("Hardware unavailable in test fake.")
      }
      val gen = KeyGenerator.getInstance("AES").apply { init(256, rng) }
      keys[keyId(vaultId)] = gen.generateKey()
      return FortressCryptoResult.Success(level)
    }

    override fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel =
      when (val check = checkKeyLevel(vaultId)) {
        is HardwareLevelCheckResult.VerifiedHardware -> check.level
        else -> HardwareSecurityLevel.NONE
      }

    override fun checkKeyLevel(vaultId: ByteArray): HardwareLevelCheckResult {
      if (!available) return HardwareLevelCheckResult.CouldNotCheck("Unavailable")
      if (!keys.containsKey(keyId(vaultId))) return HardwareLevelCheckResult.KeyMissing
      return if (level == HardwareSecurityLevel.NONE) {
        HardwareLevelCheckResult.ConfirmedSoftware
      } else {
        HardwareLevelCheckResult.VerifiedHardware(level)
      }
    }

    override fun hasKey(vaultId: ByteArray): Boolean = keys.containsKey(keyId(vaultId))

    override fun deleteKey(vaultId: ByteArray) {
      _deleteCalls.incrementAndGet()
      keys.remove(keyId(vaultId))
    }

    override fun encryptOuter(
      vaultId: ByteArray,
      plaintext: ByteArray,
      associatedData: ByteArray,
    ): FortressCryptoResult<ByteArray> {
      val key = keys[keyId(vaultId)] ?: return FortressCryptoResult.KeyMissing
      val iv = ByteArray(12).also { rng.nextBytes(it) }
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
      cipher.updateAAD(associatedData)
      val ct = cipher.doFinal(plaintext)
      return FortressCryptoResult.Success(iv + ct)
    }

    override fun decryptOuter(
      vaultId: ByteArray,
      outerCiphertext: ByteArray,
      associatedData: ByteArray,
    ): FortressCryptoResult<ByteArray> {
      val key = keys[keyId(vaultId)] ?: return FortressCryptoResult.KeyMissing
      if (outerCiphertext.size < 28) return FortressCryptoResult.AuthenticationFailed
      val iv = outerCiphertext.copyOfRange(0, 12)
      val body = outerCiphertext.copyOfRange(12, outerCiphertext.size)
      return try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(associatedData)
        FortressCryptoResult.Success(cipher.doFinal(body))
      } catch (_: AEADBadTagException) {
        FortressCryptoResult.AuthenticationFailed
      }
    }
  }
}

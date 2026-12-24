package com.aegisvault.app

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.BiometricEnvelope
import com.aegisvault.app.crypto.CryptoConstants
import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressCryptoResult
import com.aegisvault.app.crypto.FortressKeyGenerationFlow
import com.aegisvault.app.crypto.FortressKeyProvider
import com.aegisvault.app.crypto.HardwareLevelCheckResult
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.KeyGenerationAttempt
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.PassphraseEnvelope
import com.aegisvault.app.crypto.RecoveryEnvelope
import com.aegisvault.app.crypto.RoundTripCheckResult
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.viewmodel.CreateVaultError
import com.aegisvault.app.ui.viewmodel.CreateVaultStep
import com.aegisvault.app.ui.viewmodel.CreateVaultViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateError
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateViewModel
import com.aegisvault.app.ui.viewmodel.RestoreStep
import com.aegisvault.app.ui.viewmodel.RestoreVaultViewModel
import com.aegisvault.app.ui.viewmodel.UnlockErrorType
import com.aegisvault.app.ui.viewmodel.UnlockMode
import com.aegisvault.app.ui.viewmodel.UnlockViewModel
import com.aegisvault.app.vault.BackupError
import com.aegisvault.app.vault.BackupHeader
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.SystemPickerKind
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultHeader
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSessionManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FortressAndPartAFixesTest {

  private val mainDispatcher = StandardTestDispatcher()
  private val engine = DefaultCryptoEngine()

  @Before
  fun setUp() {
    Dispatchers.setMain(mainDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun waitUntil(timeoutMs: Long = 10_000L, predicate: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      mainDispatcher.scheduler.runCurrent()
      if (predicate()) return
      Thread.sleep(15L)
    }
    mainDispatcher.scheduler.runCurrent()
    assertTrue("Timed out waiting for condition", predicate())
  }

  private fun createBackupBytes(
    manager: VaultBackupManager,
    repo: VaultRepository,
    session: VaultSession,
  ): ByteArray {
    val out = ByteArrayOutputStream()
    val res = manager.createAndVerifyBackup(
      repository = repo,
      session = session,
      outputStreamProvider = { out },
      verifyInputStreamProvider = { ByteArrayInputStream(out.toByteArray()) },
    )
    assertTrue("Backup creation should succeed: $res", res is BackupResult.Success)
    return out.toByteArray()
  }

  // ──────────────────────────────────────────────────────────────────────────
  // PART A: Three small fixes
  // ──────────────────────────────────────────────────────────────────────────

  @Test
  fun partA1_doubleBackDuringSlowSaveInvokesLeaveCallbackOnlyOnce() {
    val tempDir = Files.createTempDirectory("aegis-parta1").toFile()
    val saveEntered = CountDownLatch(1)
    val allowSaveFinish = CountDownLatch(1)
    val blockingEngine = BlockingStreamEncryptEngine(engine, saveEntered, allowSaveFinish)
    val repo = VaultRepository(tempDir, engine = blockingEngine)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    val created = repo.createStandardVault(pass) as VaultOperationResult.Success
    val session = created.value.session
    MemoryWipe.zero(pass)
    MemoryWipe.zero(created.value.recoveryCodeChars)

    try {
      val vm = NoteEditorViewModel(autosaveDebounceMs = 60_000L, autosaveMaxIntervalMs = 60_000L)
      vm.setAutosaveEnabled(true)
      vm.openNewNote("slow-back-session")
      vm.updateTitle("Slow Note")
      vm.updateBody("Body saved while pressing back twice")

      val leaveCount = AtomicInteger(0)
      val onLeave: () -> Unit = { leaveCount.incrementAndGet() }

      // First Back starts the slow save.
      vm.requestBack(repo, session, onLeave)
      mainDispatcher.scheduler.runCurrent()
      assertTrue("Save must enter encryptStream", saveEntered.await(5, TimeUnit.SECONDS))

      // Second rapid Back while the first save is still blocked in saveLock must return immediately.
      val backStartNs = System.nanoTime()
      vm.requestBack(repo, session, onLeave)
      val backElapsedMs = (System.nanoTime() - backStartNs) / 1_000_000L
      assertTrue("Second Back must not wait on blocked saveLock (took ${backElapsedMs}ms)", backElapsedMs < 500L)

      allowSaveFinish.countDown()
      waitUntil { !vm.uiState.value.isSaving && leaveCount.get() >= 1 }
      mainDispatcher.scheduler.advanceTimeBy(300L)
      mainDispatcher.scheduler.runCurrent()

      assertEquals("Leave callback must fire exactly once across double Back", 1, leaveCount.get())

      // A third Back after leaving this editing session must still be ignored.
      vm.requestBack(repo, session, onLeave)
      assertEquals(1, leaveCount.get())
    } finally {
      allowSaveFinish.countDown()
      session.lock()
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun fix6_beforeLockHookWaitsForRunningSaveWithoutCreatingDuplicateNote() {
    val tempDir = Files.createTempDirectory("aegis-fix6-lockhook").toFile()
    val saveEntered = CountDownLatch(1)
    val allowSaveFinish = CountDownLatch(1)
    val blockingEngine = BlockingStreamEncryptEngine(engine, saveEntered, allowSaveFinish)
    val repo = VaultRepository(tempDir, engine = blockingEngine)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    val created = repo.createStandardVault(pass) as VaultOperationResult.Success
    val session = created.value.session
    MemoryWipe.zero(pass)
    MemoryWipe.zero(created.value.recoveryCodeChars)

    try {
      val vm = NoteEditorViewModel(autosaveDebounceMs = 60_000L, autosaveMaxIntervalMs = 60_000L)
      vm.setAutosaveEnabled(true)
      vm.openNewNote("hook-wait-session")
      vm.updateTitle("First Title")
      vm.updateBody("First Body")
      vm.saveNote(repo, session)
      mainDispatcher.scheduler.runCurrent()
      assertTrue("In-flight save must enter encryptStream", saveEntered.await(5, TimeUnit.SECONDS))

      // Edit while the first save is blocked; then trigger the before-lock hook on a background thread.
      vm.updateBody("Second Body While Saving")
      val hookFinished = CountDownLatch(1)
      val hookThread = Thread {
        vm.saveDirtyNoteSynchronouslyBeforeLock(repo, session)
        hookFinished.countDown()
      }
      hookThread.start()
      assertFalse("Before-lock hook must wait for the running save", hookFinished.await(200, TimeUnit.MILLISECONDS))

      allowSaveFinish.countDown()
      assertTrue("Before-lock hook must finish after save releases", hookFinished.await(10, TimeUnit.SECONDS))

      val items = (repo.listDashboardItems(session) as VaultOperationResult.Success).value
      assertEquals("Must update the single note instead of creating a duplicate", 1, items.size)
      val text = String((repo.readDecryptedItemBytes(session, items.single().metadata) as VaultOperationResult.Success).value)
      assertEquals("Second Body While Saving", text)
    } finally {
      allowSaveFinish.countDown()
      session.lock()
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun partA2_leavingCreateVaultDuringCommitAlwaysLocksPreparedSession() {
    val pass = "cedar lantern harbor granite meadow"

    // Direct PreparedVault contract: wipe(lockSession = true) while commit is in progress
    // MUST lock the session even if finishCommit(succeeded = true) runs afterwards.
    val tempDir = Files.createTempDirectory("aegis-parta2-unit").toFile()
    val repo = VaultRepository(tempDir)
    try {
      val prepared = (repo.prepareStandardVault(pass.toCharArray()) as VaultOperationResult.Success).value
      val encoded = prepared.beginCommit()
      assertNotNull(encoded)
      // Simulate ViewModel clearing / user leaving while write is in flight.
      prepared.wipe(lockSession = true)
      assertTrue("Wipe must be deferred until commit finishes", prepared.session.isActive)
      // Commit finishes successfully; deferred wipe MUST still lock the session!
      prepared.finishCommit(succeeded = true)
      assertFalse("Nobody took over session; it must be locked after commit", prepared.session.isActive)
    } finally {
      tempDir.deleteRecursively()
    }

    // ViewModel integration: onSetupInterrupted during commit leaves session locked and
    // sets CREATED_LOCKED_AFTER_BACKGROUND when vault exists on disk.
    val tempDir2 = Files.createTempDirectory("aegis-parta2-vm").toFile()
    val repo2 = VaultRepository(tempDir2)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val sessionManager = VaultSessionManager(scope = scope)
    val vm = CreateVaultViewModel()
    try {
      vm.updatePassphrase(pass)
      vm.updateConfirmPassphrase(pass)
      vm.createVault(repo2, sessionManager)
      waitUntil { vm.uiState.value.step == CreateVaultStep.SHOW_RECOVERY_CODE }

      val groups = vm.uiState.value.recoveryGroups
      val indices = vm.uiState.value.challengeGroupIndices
      vm.proceedToVerification()
      indices.forEachIndexed { pos, idx -> vm.updateChallengeInput(pos, groups[idx]) }

      val completed = AtomicBoolean(false)
      vm.verifyRecoveryAndFinish(repo2, sessionManager) { completed.set(true) }
      vm.onSetupInterrupted()

      waitUntil { !vm.uiState.value.isWorking && vm.uiState.value.step == CreateVaultStep.ENTER_PASSPHRASE }
      assertFalse(sessionManager.state.value.isUnlocked)
      if (repo2.vaultExists()) {
        assertFalse(completed.get())
        assertEquals(CreateVaultError.CREATED_LOCKED_AFTER_BACKGROUND, vm.uiState.value.errorType)
      } else {
        assertEquals(CreateVaultError.INTERRUPTED_RESTART, vm.uiState.value.errorType)
      }
    } finally {
      scope.cancel()
      tempDir2.deleteRecursively()
    }
  }

  @Test
  fun partA3_exportLockedWhilePickerOpenShowsNoticeOnUnlockWithoutFilename() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val noticeText = app.getString(R.string.unlock_export_locked_notice)
    assertFalse("Notice string must not accept a filename format argument", noticeText.contains("%"))

    val tempDir = Files.createTempDirectory("aegis-parta3").toFile()
    val repo = VaultRepository(tempDir)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var nowMs = 1_000L
    val sessionManager = VaultSessionManager(scope = scope, clockMs = { nowMs })
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    try {
      val created = repo.createStandardVault(pass) as VaultOperationResult.Success
      MemoryWipe.zero(created.value.recoveryCodeChars)
      assertTrue(sessionManager.startSession(created.value.session))

      // Case 1: manual/screen-off lock while export picker is open.
      sessionManager.beginSystemFilePickerException(SystemPickerKind.EXPORT)
      sessionManager.onScreenOff()
      assertTrue(sessionManager.state.value.exportLockedWhilePickerOpen)
      assertFalse(sessionManager.state.value.isUnlocked)
      sessionManager.consumeExportLockedNotice()
      assertFalse(sessionManager.state.value.exportLockedWhilePickerOpen)

      // Case 2: export picker timeout expired before returning.
      val unlocked = repo.unlockWithPassphrase(pass) as VaultOperationResult.Success
      sessionManager.onAppForegrounded()
      assertTrue(sessionManager.startSession(unlocked.value))
      sessionManager.beginSystemFilePickerException(SystemPickerKind.EXPORT)
      nowMs += 180_000L
      sessionManager.endSystemFilePickerException()
      assertTrue(sessionManager.state.value.exportLockedWhilePickerOpen)
      assertFalse(sessionManager.state.value.isUnlocked)

      val unlockVm = UnlockViewModel()
      unlockVm.showExportLockedNotice()
      assertTrue(unlockVm.uiState.value.exportLockedWhilePickerOpen)
      unlockVm.dismissExportLockedNotice()
      assertFalse(unlockVm.uiState.value.exportLockedWhilePickerOpen)
    } finally {
      MemoryWipe.zero(pass)
      scope.cancel()
      tempDir.deleteRecursively()
    }
  }

  // ──────────────────────────────────────────────────────────────────────────
  // PART B: Fortress Mode (`SecurityMode.HARDWARE_BOUND`)
  // ──────────────────────────────────────────────────────────────────────────

  @Test
  fun fortress_createUnlockNestedEnvelopeAndSecurityChecks() {
    val tempDir = Files.createTempDirectory("aegis-fortress-core").toFile()
    val fakeHw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.STRONGBOX)
    val repo = VaultRepository(tempDir, engine = engine, fortressKeyProvider = fakeHw)
    val pass = "cedar lantern harbor granite meadow"

    try {
      // 1. Prepare and commit a Fortress vault.
      val prepared = (repo.prepareVault(pass.toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
      val recoveryCode = String(prepared.recoveryCodeChars)
      val commitRes = repo.commitPreparedVault(prepared)
      assertTrue("Fortress commit should succeed: $commitRes", commitRes is VaultOperationResult.Success)
      val session = (commitRes as VaultOperationResult.Success).value

      val header = (repo.readHeaderForInspection() as VaultOperationResult.Success).value
      assertEquals(SecurityMode.HARDWARE_BOUND, header.securityMode)
      assertEquals(HardwareSecurityLevel.STRONGBOX, repo.measureHardwareSecurityLevel(header.vaultId))
      assertTrue(repo.hasFortressKey(header.vaultId))

      // 2. Stored outer passphrase envelope MUST NOT decrypt directly as single-layer XChaCha20-Poly1305.
      val directOpenAttempt = engine.openVmkWithPassphrase(header.passphraseEnvelope, pass.toCharArray())
      assertTrue(
        "Outer Fortress envelope must require hardware key and not open as single-layer envelope",
        directOpenAttempt is CryptoResult.Failure,
      )

      // 3. Biometric unlock MUST be refused on Fortress vaults.
      val bioEnv = BiometricEnvelope(
        vaultId = header.vaultId,
        securityMode = SecurityMode.STANDARD,
        iv = ByteArray(CryptoConstants.BIOMETRIC_GCM_IV_SIZE_BYTES) { 1 },
        ciphertext = ByteArray(CryptoConstants.VMK_SIZE_BYTES + CryptoConstants.BIOMETRIC_GCM_TAG_BYTES) { 2 },
      )
      assertTrue(
        "saveBiometricEnvelope must reject Fortress vault",
        repo.saveBiometricEnvelope(bioEnv) is VaultOperationResult.Failure,
      )
      assertFalse(repo.hasBiometricEnvelope())

      // Save a note inside the Fortress vault to verify full end-to-end encryption.
      val savedNote = repo.saveNote(session, null, "Fortress Secret", "Hardware bound body".toByteArray())
      assertTrue(savedNote is VaultOperationResult.Success)
      val noteMeta = (savedNote as VaultOperationResult.Success).value
      session.lock()

      // 4. Normal unlock succeeds with BOTH passphrase and hardware key.
      val okUnlock = repo.unlockWithPassphrase(pass.toCharArray())
      assertTrue("Fortress unlock should succeed: $okUnlock", okUnlock is VaultOperationResult.Success)
      val okSession = (okUnlock as VaultOperationResult.Success).value
      val noteText = String((repo.readDecryptedItemBytes(okSession, noteMeta) as VaultOperationResult.Success).value)
      assertEquals("Hardware bound body", noteText)
      okSession.lock()

      // 5. Wrong passphrase fails with UNLOCK_FAILED.
      val wrongPass = repo.unlockWithPassphrase("wrong passphrase with enough words here".toCharArray())
      assertEquals(VaultOperationResult.Failure(VaultError.UNLOCK_FAILED), wrongPass)

      // 6. Relabeling header from HARDWARE_BOUND to STANDARD fails unlock.
      val headerFile = repo.headerFileForTest()
      val originalHeaderBytes = headerFile.readBytes()
      val relabeledPassEnv = PassphraseEnvelope(
        formatVersion = header.passphraseEnvelope.formatVersion,
        vaultId = header.passphraseEnvelope.vaultId,
        securityMode = SecurityMode.STANDARD,
        argon2Parameters = header.passphraseEnvelope.argon2Parameters,
        ciphertext = header.passphraseEnvelope.ciphertext,
      )
      val relabeledRecEnv = RecoveryEnvelope(
        formatVersion = header.recoveryEnvelope.formatVersion,
        vaultId = header.recoveryEnvelope.vaultId,
        securityMode = SecurityMode.STANDARD,
        ciphertext = header.recoveryEnvelope.ciphertext,
      )
      val relabeledHeader = VaultHeader(
        formatVersion = header.formatVersion,
        vaultId = header.vaultId,
        securityMode = SecurityMode.STANDARD,
        argon2Parameters = header.argon2Parameters,
        passphraseEnvelope = relabeledPassEnv,
        recoveryEnvelope = relabeledRecEnv,
      )
      headerFile.writeBytes(relabeledHeader.encode())
      val relabelUnlock = repo.unlockWithPassphrase(pass.toCharArray())
      assertTrue("Relabeled FORTRESS -> STANDARD header must fail unlock", relabelUnlock is VaultOperationResult.Failure)
      // Restore valid header bytes.
      headerFile.writeBytes(originalHeaderBytes)

      // 7. Deleting hardware key fails unlock with HARDWARE_KEY_UNAVAILABLE.
      val keyBeforeDelete = fakeHw.keyCount()
      assertEquals(1, keyBeforeDelete)
      fakeHw.deleteKey(header.vaultId)
      val missingKeyUnlock = repo.unlockWithPassphrase(pass.toCharArray())
      assertEquals(VaultOperationResult.Failure(VaultError.HARDWARE_KEY_UNAVAILABLE), missingKeyUnlock)

      // 8. Recovery code unlock + setNewPassphraseForSession creates a NEW hardware key and restores unlock.
      val recUnlock = repo.unlockWithRecoveryCode(recoveryCode.toCharArray())
      assertTrue("Recovery unlock must work even without hardware key: $recUnlock", recUnlock is VaultOperationResult.Success)
      val recSession = (recUnlock as VaultOperationResult.Success).value
      val newPass = "amber river falcon summit willow"
      val resetRes = repo.setNewPassphraseForSession(recSession, newPass.toCharArray())
      assertTrue("Recovery passphrase reset must recreate hardware key: $resetRes", resetRes is VaultOperationResult.Success)
      assertTrue(fakeHw.hasKey(header.vaultId))
      recSession.lock()

      val postRecoveryUnlock = repo.unlockWithPassphrase(newPass.toCharArray())
      assertTrue("Post-recovery Fortress unlock should succeed: $postRecoveryUnlock", postRecoveryUnlock is VaultOperationResult.Success)
      val postSession = (postRecoveryUnlock as VaultOperationResult.Success).value
      val afterText = String((repo.readDecryptedItemBytes(postSession, noteMeta) as VaultOperationResult.Success).value)
      assertEquals("Hardware bound body", afterText)
      postSession.lock()
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun fortress_unavailableHardwareRefusesCreationAndPassphraseOnlyHeadersRejected() {
    val tempDir = Files.createTempDirectory("aegis-fortress-unavail").toFile()
    val noHw = FakeFortressKeyProvider(available = false, level = HardwareSecurityLevel.NONE)
    val repo = VaultRepository(tempDir, engine = engine, fortressKeyProvider = noHw)
    val pass = "cedar lantern harbor granite meadow"

    try {
      // Hardware unavailable -> FORTRESS_HARDWARE_UNAVAILABLE and NO vault files written.
      val prep = repo.prepareVault(pass.toCharArray(), SecurityMode.HARDWARE_BOUND)
      assertEquals(VaultError.FORTRESS_HARDWARE_UNAVAILABLE, (prep as VaultOperationResult.Failure).error)
      assertFalse(repo.vaultExists())
      assertEquals(0, noHw.keyCount())

      // PASSPHRASE_ONLY header rejected by VaultHeader.decode and BackupHeader.readFrom.
      val vaultId = engine.generateVaultId()
      val vmk = engine.generateVmk()
      val params = engine.generateArgon2Parameters()
      val passEnv = (engine.sealVmkWithPassphrase(vmk, pass.toCharArray(), vaultId, SecurityMode.PASSPHRASE_ONLY, params) as CryptoResult.Success).value
      val recCode = engine.generateRecoveryCode()
      val recSecret = (engine.decodeAndVerifyRecoveryCode(recCode) as CryptoResult.Success).value
      val recEnv = (engine.sealVmkWithRecoveryCode(vmk, recSecret, vaultId, SecurityMode.PASSPHRASE_ONLY) as CryptoResult.Success).value

      val legacyHeaderBytes = VaultHeader(
        formatVersion = CryptoConstants.FORMAT_VERSION,
        vaultId = vaultId,
        securityMode = SecurityMode.PASSPHRASE_ONLY,
        argon2Parameters = params,
        passphraseEnvelope = passEnv,
        recoveryEnvelope = recEnv,
      ).encode()
      assertTrue(
        "VaultHeader.decode must reject PASSPHRASE_ONLY",
        VaultHeader.decode(legacyHeaderBytes) is CryptoResult.Failure,
      )

      val legacyBackupBytes = BackupHeader(
        formatVersion = CryptoConstants.FORMAT_VERSION,
        vaultId = vaultId,
        securityMode = SecurityMode.PASSPHRASE_ONLY,
        recoveryEnvelope = recEnv,
      ).encode()
      assertTrue(
        "BackupHeader.readFrom must reject PASSPHRASE_ONLY",
        BackupHeader.readFrom(legacyBackupBytes.inputStream()) is CryptoResult.Failure,
      )

      MemoryWipe.zero(vmk)
      MemoryWipe.zero(recCode)
      MemoryWipe.zero(recSecret)
      params.wipeSalt()

      // Real UnlockViewModel flow with a Fortress vault whose hardware key is missing.
      val missingDir = Files.createTempDirectory("aegis-fortress-missing-vm").toFile()
      val hw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.TEE)
      val hwRepo = VaultRepository(missingDir, engine = engine, fortressKeyProvider = hw)
      val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
      val sessionManager = VaultSessionManager(scope = scope)
      try {
        val prepared = (hwRepo.prepareVault(pass.toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
        val session = (hwRepo.commitPreparedVault(prepared) as VaultOperationResult.Success).value
        val vaultId = session.copyVaultId()
        session.lock()
        hw.deleteKey(vaultId)

        val unlockVm = UnlockViewModel()
        unlockVm.updateInput(pass)
        unlockVm.unlock(hwRepo, sessionManager) { _, _ -> }
        waitUntil { !unlockVm.uiState.value.isWorking && unlockVm.uiState.value.errorType != null }
        assertEquals(UnlockErrorType.HARDWARE_KEY_MISSING, unlockVm.uiState.value.errorType)
        assertEquals(0, unlockVm.uiState.value.cooldownSeconds)
      } finally {
        scope.cancel()
        missingDir.deleteRecursively()
      }
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun fortress_backupRestoreKeepsFortressOrExplicitlyDowngradesWithReencryption() {
    val srcDir = Files.createTempDirectory("aegis-fortress-src").toFile()
    val restoreHwDir = Files.createTempDirectory("aegis-fortress-rest-hw").toFile()
    val restoreStdDir = Files.createTempDirectory("aegis-fortress-rest-std").toFile()
    val srcHw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.TEE)
    val srcRepo = VaultRepository(srcDir, engine = engine, fortressKeyProvider = srcHw)
    val pass = "cedar lantern harbor granite meadow"
    val newPass = "amber river falcon summit willow"

    try {
      val prepared = (srcRepo.prepareVault(pass.toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
      val recoveryCode = String(prepared.recoveryCodeChars)
      val srcSession = (srcRepo.commitPreparedVault(prepared) as VaultOperationResult.Success).value
      val savedNote = (srcRepo.saveNote(srcSession, null, "Important Note", "Re-encrypt me cleanly!".toByteArray()) as VaultOperationResult.Success).value
      val srcNoteDek = savedNote.wrappedDek

      val srcBackupMgr = VaultBackupManager(engine = engine, fortressKeyProvider = srcHw)
      val backupBytes = createBackupBytes(srcBackupMgr, srcRepo, srcSession)
      srcSession.lock()

      // A. Restore to a device WITH hardware backing -> stays HARDWARE_BOUND and decrypts cleanly.
      val dstHw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.STRONGBOX)
      val dstHwMgr = VaultBackupManager(engine = engine, fortressKeyProvider = dstHw)
      val preview = (dstHwMgr.inspectBackup(backupBytes.inputStream(), recoveryCode.toCharArray()) as BackupResult.Success).value
      assertEquals(SecurityMode.HARDWARE_BOUND, preview.securityMode)
      assertEquals(1, preview.itemCount)

      val hwRestoreRes = dstHwMgr.restoreBackup(
        input = backupBytes.inputStream(),
        recoveryCodeInput = recoveryCode.toCharArray(),
        newPassphrase = newPass.toCharArray(),
        targetVaultDir = restoreHwDir,
        allowFortressDowngradeToStandard = false,
      )
      assertTrue("Fortress restore with hardware should succeed: $hwRestoreRes", hwRestoreRes is BackupResult.Success)
      val dstHwRepo = VaultRepository(restoreHwDir, engine = engine, fortressKeyProvider = dstHw)
      assertEquals(SecurityMode.HARDWARE_BOUND, (dstHwRepo.readHeaderForInspection() as VaultOperationResult.Success).value.securityMode)
      val dstHwSession = (dstHwRepo.unlockWithPassphrase(newPass.toCharArray()) as VaultOperationResult.Success).value
      val hwItems = (dstHwRepo.listDashboardItems(dstHwSession) as VaultOperationResult.Success).value
      assertEquals(1, hwItems.size)
      val hwBody = String((dstHwRepo.readDecryptedItemBytes(dstHwSession, hwItems.single().metadata) as VaultOperationResult.Success).value)
      assertEquals("Re-encrypt me cleanly!", hwBody)
      dstHwSession.lock()

      // B. Restore to a device WITHOUT hardware backing:
      val noHw = FakeFortressKeyProvider(available = false, level = HardwareSecurityLevel.NONE)
      val noHwMgr = VaultBackupManager(engine = engine, fortressKeyProvider = noHw)

      // Without explicit confirmation -> REFUSED with FORTRESS_HARDWARE_UNAVAILABLE, no vault created.
      val refusedRes = noHwMgr.restoreBackup(
        input = backupBytes.inputStream(),
        recoveryCodeInput = recoveryCode.toCharArray(),
        newPassphrase = newPass.toCharArray(),
        targetVaultDir = restoreStdDir,
        allowFortressDowngradeToStandard = false,
      )
      assertEquals(BackupResult.Failure(BackupError.FORTRESS_HARDWARE_UNAVAILABLE), refusedRes)
      assertFalse(File(restoreStdDir, "header").exists())

      // With explicit confirmation -> re-encrypts objects in memory under STANDARD with fresh DEKs!
      val downgradeRes = noHwMgr.restoreBackup(
        input = backupBytes.inputStream(),
        recoveryCodeInput = recoveryCode.toCharArray(),
        newPassphrase = newPass.toCharArray(),
        targetVaultDir = restoreStdDir,
        allowFortressDowngradeToStandard = true,
      )
      assertTrue("Confirmed downgrade restore should succeed: $downgradeRes", downgradeRes is BackupResult.Success)

      val dstStdRepo = VaultRepository(restoreStdDir, engine = engine, fortressKeyProvider = noHw)
      assertEquals(SecurityMode.STANDARD, (dstStdRepo.readHeaderForInspection() as VaultOperationResult.Success).value.securityMode)
      val dstStdSession = (dstStdRepo.unlockWithPassphrase(newPass.toCharArray()) as VaultOperationResult.Success).value
      val stdItems = (dstStdRepo.listDashboardItems(dstStdSession) as VaultOperationResult.Success).value
      assertEquals(1, stdItems.size)
      assertFalse(
        "Downgrade must re-wrap with a fresh DEK under STANDARD",
        stdItems.single().metadata.wrappedDek.contentEquals(srcNoteDek),
      )
      val stdBody = String((dstStdRepo.readDecryptedItemBytes(dstStdSession, stdItems.single().metadata) as VaultOperationResult.Success).value)
      assertEquals("Re-encrypt me cleanly!", stdBody)
      dstStdSession.lock()

      // Recovery code must ALSO still open the downgraded STANDARD vault!
      val recStdSession = (dstStdRepo.unlockWithRecoveryCode(recoveryCode.toCharArray()) as VaultOperationResult.Success).value
      recStdSession.lock()
    } finally {
      srcDir.deleteRecursively()
      restoreHwDir.deleteRecursively()
      restoreStdDir.deleteRecursively()
    }
  }

  // ──────────────────────────────────────────────────────────────────────────
  // Fortress Keystore Hardening Regression Tests (Fixes 1–5)
  // ──────────────────────────────────────────────────────────────────────────

  @Test
  fun fix1_temporaryLevelCheckErrorKeepsKeyAndNextUnlockSucceeds() {
    val tempDir = Files.createTempDirectory("aegis-fix1-temp").toFile()
    val fakeHw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.STRONGBOX)
    val repo = VaultRepository(tempDir, engine = engine, fortressKeyProvider = fakeHw)
    val pass = "cedar lantern harbor granite meadow"

    try {
      val prepared = (repo.prepareVault(pass.toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
      val session = (repo.commitPreparedVault(prepared) as VaultOperationResult.Success).value
      val vaultId = session.copyVaultId()
      session.lock()

      // Level check fails once with CouldNotCheck; key must remain intact.
      fakeHw.failNextCheckKeyLevel = HardwareLevelCheckResult.CouldNotCheck("Simulated keystore error")
      val levelCheck = repo.checkHardwareSecurityLevel(vaultId)
      assertTrue("Expected CouldNotCheck, got $levelCheck", levelCheck is HardwareLevelCheckResult.CouldNotCheck)
      assertTrue("Temporary level check error must never delete the Fortress key", fakeHw.hasKey(vaultId))

      // Temporary error inside decryptOuter (e.g., level check or getEntry throwing) fails unlock without deleting key.
      fakeHw.failNextDecrypt = FortressCryptoResult.TemporaryFailure("Simulated getEntry failure")
      val failedUnlock = repo.unlockWithPassphrase(pass.toCharArray())
      assertEquals(VaultOperationResult.Failure(VaultError.HARDWARE_KEY_TEMPORARY_ERROR), failedUnlock)
      assertTrue("Temporary decrypt error must never delete the Fortress key", fakeHw.hasKey(vaultId))
      assertEquals(0, fakeHw.deleteCalls)

      // Next unlock succeeds cleanly.
      val nextUnlock = repo.unlockWithPassphrase(pass.toCharArray())
      assertTrue("Next unlock after temporary failure must succeed: $nextUnlock", nextUnlock is VaultOperationResult.Success)
      (nextUnlock as VaultOperationResult.Success).value.lock()
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun fix2_unlockErrorMappingAndHardwareFailuresNeverTriggerBackoff() {
    val tempDir = Files.createTempDirectory("aegis-fix2-backoff").toFile()
    val fakeHw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.TEE)
    val repo = VaultRepository(tempDir, engine = engine, fortressKeyProvider = fakeHw)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val sessionManager = VaultSessionManager(scope = scope)
    val pass = "cedar lantern harbor granite meadow"

    try {
      val prepared = (repo.prepareVault(pass.toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
      val session = (repo.commitPreparedVault(prepared) as VaultOperationResult.Success).value
      val vaultId = session.copyVaultId()
      session.lock()

      val vm = UnlockViewModel()
      vm.updateInput(pass)

      // 6 temporary errors: distinct error type, NO cooldown.
      repeat(6) {
        fakeHw.failNextDecrypt = FortressCryptoResult.TemporaryFailure("Keystore busy")
        vm.unlock(repo, sessionManager) { _, _ -> }
        waitUntil { !vm.uiState.value.isWorking }
        assertEquals(UnlockErrorType.HARDWARE_KEY_TEMPORARY_ERROR, vm.uiState.value.errorType)
        assertEquals(0, vm.uiState.value.cooldownSeconds)
      }

      // 6 outer auth mismatches: distinct error type (NOT wrong-passphrase GENERIC), NO cooldown.
      repeat(6) {
        fakeHw.failNextDecrypt = FortressCryptoResult.AuthenticationFailed
        vm.unlock(repo, sessionManager) { _, _ -> }
        waitUntil { !vm.uiState.value.isWorking }
        assertEquals(UnlockErrorType.HARDWARE_KEY_MISMATCH, vm.uiState.value.errorType)
        assertEquals(0, vm.uiState.value.cooldownSeconds)
      }

      // Missing key: HARDWARE_KEY_MISSING, NO cooldown.
      val savedKey = fakeHw.keyInstance(vaultId)!!
      fakeHw.deleteKey(vaultId)
      vm.unlock(repo, sessionManager) { _, _ -> }
      waitUntil { !vm.uiState.value.isWorking }
      assertEquals(UnlockErrorType.HARDWARE_KEY_MISSING, vm.uiState.value.errorType)
      assertEquals(0, vm.uiState.value.cooldownSeconds)
      fakeHw.restoreKey(vaultId, savedKey)

      // First wrong passphrase after 13 hardware failures must STILL have 0 cooldown (counter was not incremented).
      vm.updateInput("wrong passphrase with enough words here")
      vm.unlock(repo, sessionManager) { _, _ -> }
      waitUntil { !vm.uiState.value.isWorking }
      assertEquals(UnlockErrorType.GENERIC, vm.uiState.value.errorType)
      assertEquals(0, vm.uiState.value.cooldownSeconds)

      // 5 more wrong passphrases (total 6 inner-layer failures) must trigger backoff delay.
      repeat(5) {
        vm.unlock(repo, sessionManager) { _, _ -> }
        waitUntil { !vm.uiState.value.isWorking }
        assertEquals(UnlockErrorType.GENERIC, vm.uiState.value.errorType)
      }
      assertTrue("Inner-layer failures must trigger backoff delay", vm.uiState.value.cooldownSeconds > 0)
    } finally {
      scope.cancel()
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun fix3_recoveryDeadEndCanContinueWithoutNewPassphraseAndCreateBackup() {
    val tempDir = Files.createTempDirectory("aegis-fix3-recovery").toFile()
    val fakeHw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.TEE)
    val repo = VaultRepository(tempDir, engine = engine, fortressKeyProvider = fakeHw)
    val backupMgr = VaultBackupManager(engine = engine, fortressKeyProvider = fakeHw)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val sessionManager = VaultSessionManager(scope = scope)
    val pass = "cedar lantern harbor granite meadow"

    try {
      val prepared = (repo.prepareVault(pass.toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
      val recoveryCode = String(prepared.recoveryCodeChars)
      val initialSession = (repo.commitPreparedVault(prepared) as VaultOperationResult.Success).value
      val vaultId = initialSession.copyVaultId()
      assertTrue(repo.saveNote(initialSession, null, "Keep Safe", "Backup me!".toByteArray()) is VaultOperationResult.Success)
      initialSession.lock()

      val headerBytesBefore = repo.headerFileForTest().readBytes()

      // Key disappears and cannot be recreated.
      fakeHw.deleteKey(vaultId)
      fakeHw.available = false

      val recUnlock = repo.unlockWithRecoveryCode(recoveryCode.toCharArray()) as VaultOperationResult.Success
      assertTrue(sessionManager.startSession(recUnlock.value, requireNewPassphrase = true))
      assertTrue(sessionManager.state.value.requireNewPassphrase)

      val updateVm = PassphraseUpdateViewModel()
      val newPass = "amber river falcon summit willow"
      updateVm.updateNewPassphrase(newPass)
      updateVm.updateConfirmPassphrase(newPass)
      updateVm.saveAfterRecovery(repo, recUnlock.value) {}
      waitUntil { !updateVm.uiState.value.isWorking && updateVm.uiState.value.error != null }

      assertEquals(PassphraseUpdateError.HARDWARE_UNAVAILABLE, updateVm.uiState.value.error)
      assertTrue("Blocked Fortress recovery must expose recovery choices", updateVm.uiState.value.isFortressRecoveryBlocked)

      var continued = false
      updateVm.continueWithoutNewPassphrase(sessionManager) { continued = true }
      assertTrue(continued)
      assertFalse(sessionManager.state.value.requireNewPassphrase)
      assertTrue(sessionManager.state.value.recoveryWithoutPassphraseNotice)

      // Header untouched and vault stays in Fortress mode.
      assertArrayEquals(headerBytesBefore, repo.headerFileForTest().readBytes())
      assertEquals(
        SecurityMode.HARDWARE_BOUND,
        (repo.readHeaderForInspection() as VaultOperationResult.Success).value.securityMode,
      )

      // Creating a verified backup works in this session.
      val backupBytes = createBackupBytes(backupMgr, repo, sessionManager.currentSession()!!)
      assertTrue(backupBytes.isNotEmpty())

      // Locking clears the session-only notice.
      sessionManager.lock()
      assertFalse(sessionManager.state.value.recoveryWithoutPassphraseNotice)
    } finally {
      scope.cancel()
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun fix4_recoveryResetReusesVerifiedKeyAndLeavesOldStateOnTemporaryError() {
    val tempDir = Files.createTempDirectory("aegis-fix4-reuse").toFile()
    val fakeHw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.STRONGBOX)
    val repo = VaultRepository(tempDir, engine = engine, fortressKeyProvider = fakeHw)
    val pass = "cedar lantern harbor granite meadow"
    val newPass = "amber river falcon summit willow"
    val thirdPass = "copper canyon timber orchid breeze"

    try {
      val prepared = (repo.prepareVault(pass.toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
      val recoveryCode = String(prepared.recoveryCodeChars)
      val initialSession = (repo.commitPreparedVault(prepared) as VaultOperationResult.Success).value
      val vaultId = initialSession.copyVaultId()
      initialSession.lock()

      val origHeader = (repo.readHeaderForInspection() as VaultOperationResult.Success).value
      val origHeaderBytes = repo.headerFileForTest().readBytes()
      val origKey = fakeHw.keyInstance(vaultId)!!
      val origSalt = origHeader.argon2Parameters.salt.copyOf()
      val origNonce = origHeader.passphraseEnvelope.ciphertext.copyOfRange(0, CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES)
      val genCallsBefore = fakeHw.generateCalls

      val recSession = (repo.unlockWithRecoveryCode(recoveryCode.toCharArray()) as VaultOperationResult.Success).value

      // A. Temporary level-check error leaves old key, header, and old passphrase working.
      fakeHw.failNextCheckKeyLevel = HardwareLevelCheckResult.CouldNotCheck("Temp level failure")
      assertEquals(
        VaultOperationResult.Failure(VaultError.HARDWARE_KEY_TEMPORARY_ERROR),
        repo.setNewPassphraseForSession(recSession, newPass.toCharArray()),
      )
      assertTrue(origKey === fakeHw.keyInstance(vaultId))
      assertArrayEquals(origHeaderBytes, repo.headerFileForTest().readBytes())
      assertEquals(genCallsBefore, fakeHw.generateCalls)
      (repo.unlockWithPassphrase(pass.toCharArray()) as VaultOperationResult.Success).value.lock()

      // B. Verified working key is reused with fresh Argon2 salt and fresh GCM nonce.
      assertTrue(repo.setNewPassphraseForSession(recSession, newPass.toCharArray()) is VaultOperationResult.Success)
      assertEquals("Must reuse verified key without generating a new one", genCallsBefore, fakeHw.generateCalls)
      assertTrue("Key instance must be reused", origKey === fakeHw.keyInstance(vaultId))
      val updatedHeader = (repo.readHeaderForInspection() as VaultOperationResult.Success).value
      val newNonce = updatedHeader.passphraseEnvelope.ciphertext.copyOfRange(0, CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES)
      assertFalse("Argon2 salt must be fresh", updatedHeader.argon2Parameters.salt.contentEquals(origSalt))
      assertFalse("Outer GCM nonce must be fresh", newNonce.contentEquals(origNonce))
      (repo.unlockWithPassphrase(newPass.toCharArray()) as VaultOperationResult.Success).value.lock()
      assertEquals(VaultOperationResult.Failure(VaultError.UNLOCK_FAILED), repo.unlockWithPassphrase(pass.toCharArray()))

      // C. Confirmed unusable key triggers generating a new verified key.
      fakeHw.failNextRoundTripDecrypt = FortressCryptoResult.AuthenticationFailed
      assertTrue(repo.setNewPassphraseForSession(recSession, thirdPass.toCharArray()) is VaultOperationResult.Success)
      assertEquals(genCallsBefore + 1, fakeHw.generateCalls)
      assertTrue("New key must replace unusable key", origKey !== fakeHw.keyInstance(vaultId))
      (repo.unlockWithPassphrase(thirdPass.toCharArray()) as VaultOperationResult.Success).value.lock()

      recSession.lock()
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun fix5_strongBoxToTeeFallbackRoundTripAndRestoreRetryDowngrade() {
    // A. StrongBox fails level check -> deleted, TEE tried once -> succeeds.
    val deletedCalls = AtomicInteger(0)
    val attemptedStrongBox = mutableListOf<Boolean>()
    val levelFallback = FortressKeyGenerationFlow.generateVerifiedKeyWithFallback(
      tryGenerate = { useStrongBox ->
        attemptedStrongBox.add(useStrongBox)
        KeyGenerationAttempt.Created(useStrongBox)
      },
      checkLevel = { isStrongBox ->
        if (isStrongBox) HardwareLevelCheckResult.ConfirmedSoftware
        else HardwareLevelCheckResult.VerifiedHardware(HardwareSecurityLevel.TEE)
      },
      verifyRoundTrip = { RoundTripCheckResult.Passed },
      deleteNewlyCreatedKey = { deletedCalls.incrementAndGet() },
    )
    assertEquals(listOf(true, false), attemptedStrongBox)
    assertEquals(1, deletedCalls.get())
    assertEquals(FortressCryptoResult.Success(HardwareSecurityLevel.TEE), levelFallback)

    // B. StrongBox fails round-trip -> deleted, TEE tried once -> succeeds.
    deletedCalls.set(0)
    attemptedStrongBox.clear()
    val rtFallback = FortressKeyGenerationFlow.generateVerifiedKeyWithFallback(
      tryGenerate = { useStrongBox ->
        attemptedStrongBox.add(useStrongBox)
        KeyGenerationAttempt.Created(useStrongBox)
      },
      checkLevel = { isStrongBox ->
        HardwareLevelCheckResult.VerifiedHardware(
          if (isStrongBox) HardwareSecurityLevel.STRONGBOX else HardwareSecurityLevel.TEE,
        )
      },
      verifyRoundTrip = { isStrongBox ->
        if (isStrongBox) RoundTripCheckResult.Failed(temporary = false, reason = "Bad tag")
        else RoundTripCheckResult.Passed
      },
      deleteNewlyCreatedKey = { deletedCalls.incrementAndGet() },
    )
    assertEquals(listOf(true, false), attemptedStrongBox)
    assertEquals(1, deletedCalls.get())
    assertEquals(FortressCryptoResult.Success(HardwareSecurityLevel.TEE), rtFallback)

    // C. prepareVault rejects a newly created key that fails round-trip verification.
    val createDir = Files.createTempDirectory("aegis-fix5-create").toFile()
    val badKeyHw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.STRONGBOX)
    val createRepo = VaultRepository(createDir, engine = engine, fortressKeyProvider = badKeyHw)
    val pass = "cedar lantern harbor granite meadow"
    val newPass = "amber river falcon summit willow"
    try {
      badKeyHw.failNextEncrypt = FortressCryptoResult.AuthenticationFailed
      val prep = createRepo.prepareVault(pass.toCharArray(), SecurityMode.HARDWARE_BOUND)
      assertEquals(VaultOperationResult.Failure(VaultError.FORTRESS_HARDWARE_UNAVAILABLE), prep)
      assertEquals(0, badKeyHw.keyCount())
    } finally {
      createDir.deleteRecursively()
    }

    // D. Restore dialog offers Try again on temporary error and never reopens after confirmed Standard downgrade.
    val srcDir = Files.createTempDirectory("aegis-fix5-src").toFile()
    val dstDir = Files.createTempDirectory("aegis-fix5-dst").toFile()
    val backupFile = Files.createTempFile("aegis-fix5-bak", ".aegisbackup").toFile()
    val srcHw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.TEE)
    val srcRepo = VaultRepository(srcDir, engine = engine, fortressKeyProvider = srcHw)
    val srcBackupMgr = VaultBackupManager(engine = engine, fortressKeyProvider = srcHw)
    val app = ApplicationProvider.getApplicationContext<Application>()
    try {
      val prepared = (srcRepo.prepareVault(pass.toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
      val recoveryCode = String(prepared.recoveryCodeChars)
      val srcSession = (srcRepo.commitPreparedVault(prepared) as VaultOperationResult.Success).value
      assertTrue(srcRepo.saveNote(srcSession, null, "Note", "Payload".toByteArray()) is VaultOperationResult.Success)
      backupFile.writeBytes(createBackupBytes(srcBackupMgr, srcRepo, srcSession))
      srcSession.lock()

      // D1. Temporary error opens dialog with fortressDialogIsTemporary = true; retry succeeds once cleared.
      val retryHw = FakeFortressKeyProvider(available = true, level = HardwareSecurityLevel.TEE)
      retryHw.failNextGenerate = FortressCryptoResult.TemporaryFailure("Busy")
      val retryMgr = VaultBackupManager(engine = engine, fortressKeyProvider = retryHw)
      val restoreVm = RestoreVaultViewModel(retryMgr)
      val dstRepo = VaultRepository(dstDir, engine = engine, fortressKeyProvider = retryHw)
      restoreVm.onBackupFileSelected(Uri.fromFile(backupFile))
      restoreVm.updateRecoveryCodeInput(recoveryCode)
      restoreVm.updateNewPassphrase(newPass)
      restoreVm.updateConfirmPassphrase(newPass)
      restoreVm.startRestore(app.contentResolver, dstRepo)
      waitUntil { restoreVm.uiState.value.step != RestoreStep.RESTORING }
      assertTrue(restoreVm.uiState.value.showFortressDowngradeDialog)
      assertTrue(restoreVm.uiState.value.fortressDialogIsTemporary)

      // Retry succeeds when Keystore recovers.
      restoreVm.retryFortressRestore(app.contentResolver, dstRepo)
      waitUntil { restoreVm.uiState.value.step == RestoreStep.SUCCESS }
      assertEquals(
        SecurityMode.HARDWARE_BOUND,
        (dstRepo.readHeaderForInspection() as VaultOperationResult.Success).value.securityMode,
      )

      // D2. Confirmed Standard mode skips all hardware steps and never reopens the dialog.
      val dstStdDir = Files.createTempDirectory("aegis-fix5-dst-std").toFile()
      try {
        val failingHw = FakeFortressKeyProvider(available = false, level = HardwareSecurityLevel.NONE)
        failingHw.failNextGenerate = FortressCryptoResult.TemporaryFailure("Always failing")
        val stdMgr = VaultBackupManager(engine = engine, fortressKeyProvider = failingHw)
        val stdVm = RestoreVaultViewModel(stdMgr)
        val stdRepo = VaultRepository(dstStdDir, engine = engine, fortressKeyProvider = failingHw)
        stdVm.onBackupFileSelected(Uri.fromFile(backupFile))
        stdVm.updateRecoveryCodeInput(recoveryCode)
        stdVm.updateNewPassphrase(newPass)
        stdVm.updateConfirmPassphrase(newPass)
        stdVm.confirmDowngradeAndRestore(app.contentResolver, stdRepo)
        waitUntil { stdVm.uiState.value.step == RestoreStep.SUCCESS }
        assertFalse(stdVm.uiState.value.showFortressDowngradeDialog)
        assertEquals(0, failingHw.generateCalls)
        assertEquals(
          SecurityMode.STANDARD,
          (stdRepo.readHeaderForInspection() as VaultOperationResult.Success).value.securityMode,
        )
      } finally {
        dstStdDir.deleteRecursively()
      }
    } finally {
      srcDir.deleteRecursively()
      dstDir.deleteRecursively()
      backupFile.delete()
    }
  }

  /**
   * Test-only CryptoEngine wrapper that blocks the first encryptStream call on a latch so tests
   * can deterministically simulate rapid double-Back during one slow note save.
   */
  private class BlockingStreamEncryptEngine(
    private val delegate: CryptoEngine,
    private val entered: CountDownLatch,
    private val release: CountDownLatch,
  ) : CryptoEngine by delegate {
    private val blockedOnce = AtomicBoolean(false)

    override fun encryptStream(
      dek: ByteArray,
      input: InputStream,
      output: OutputStream,
      associatedData: ByteArray,
    ): CryptoResult<Long> {
      if (blockedOnce.compareAndSet(false, true)) {
        entered.countDown()
        release.await(5, TimeUnit.SECONDS)
      }
      return delegate.encryptStream(dek, input, output, associatedData)
    }
  }

  /**
   * Test-only in-memory AES-256-GCM FortressKeyProvider strictly for JVM unit tests.
   * Supports scripted failures on demand so every error path can be exercised.
   */
  private class FakeFortressKeyProvider(
    @Volatile var available: Boolean,
    @Volatile var level: HardwareSecurityLevel,
  ) : FortressKeyProvider {
    private val keys = ConcurrentHashMap<String, SecretKey>()
    private val rng = SecureRandom()
    private val _generateCalls = AtomicInteger(0)
    private val _deleteCalls = AtomicInteger(0)

    @Volatile var failNextGenerate: FortressCryptoResult<HardwareSecurityLevel>? = null
    @Volatile var failNextCheckKeyLevel: HardwareLevelCheckResult? = null
    @Volatile var failNextEncrypt: FortressCryptoResult<ByteArray>? = null
    @Volatile var failNextDecrypt: FortressCryptoResult<ByteArray>? = null
    @Volatile var failNextRoundTripDecrypt: FortressCryptoResult<ByteArray>? = null

    val generateCalls: Int get() = _generateCalls.get()
    val deleteCalls: Int get() = _deleteCalls.get()

    private fun keyId(vaultId: ByteArray): String = vaultId.joinToString("") { "%02x".format(it) }

    fun keyCount(): Int = keys.size
    fun keyInstance(vaultId: ByteArray): SecretKey? = keys[keyId(vaultId)]
    fun restoreKey(vaultId: ByteArray, key: SecretKey) {
      keys[keyId(vaultId)] = key
    }

    override fun generateVerifiedKey(vaultId: ByteArray): FortressCryptoResult<HardwareSecurityLevel> {
      _generateCalls.incrementAndGet()
      failNextGenerate?.let {
        failNextGenerate = null
        return it
      }
      if (!available || level == HardwareSecurityLevel.NONE) {
        return FortressCryptoResult.HardwareUnavailable("No hardware keystore in fake test provider.")
      }
      val gen = KeyGenerator.getInstance("AES").apply { init(256, rng) }
      keys[keyId(vaultId)] = gen.generateKey()
      return FortressCryptoResult.Success(level)
    }

    override fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel {
      return when (val check = checkKeyLevel(vaultId)) {
        is HardwareLevelCheckResult.VerifiedHardware -> check.level
        else -> HardwareSecurityLevel.NONE
      }
    }

    override fun checkKeyLevel(vaultId: ByteArray): HardwareLevelCheckResult {
      failNextCheckKeyLevel?.let {
        failNextCheckKeyLevel = null
        return it
      }
      if (!keys.containsKey(keyId(vaultId))) return HardwareLevelCheckResult.KeyMissing
      if (!available) return HardwareLevelCheckResult.CouldNotCheck("Fake keystore temporarily unavailable.")
      return when (level) {
        HardwareSecurityLevel.STRONGBOX,
        HardwareSecurityLevel.TEE,
        -> HardwareLevelCheckResult.VerifiedHardware(level)
        HardwareSecurityLevel.NONE -> HardwareLevelCheckResult.ConfirmedSoftware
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
      failNextEncrypt?.let {
        failNextEncrypt = null
        return it
      }
      if (!available) return FortressCryptoResult.HardwareUnavailable("Unavailable")
      val key = keys[keyId(vaultId)] ?: return FortressCryptoResult.KeyMissing
      val iv = ByteArray(CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES).also { rng.nextBytes(it) }
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(CryptoConstants.FORTRESS_GCM_TAG_BITS, iv))
      cipher.updateAAD(associatedData)
      val body = cipher.doFinal(plaintext)
      return FortressCryptoResult.Success(iv + body)
    }

    override fun decryptOuter(
      vaultId: ByteArray,
      outerCiphertext: ByteArray,
      associatedData: ByteArray,
    ): FortressCryptoResult<ByteArray> {
      failNextRoundTripDecrypt?.let {
        failNextRoundTripDecrypt = null
        return it
      }
      failNextDecrypt?.let {
        failNextDecrypt = null
        return it
      }
      if (!available) return FortressCryptoResult.HardwareUnavailable("Unavailable")
      val key = keys[keyId(vaultId)] ?: return FortressCryptoResult.KeyMissing
      val minSize = CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES + CryptoConstants.FORTRESS_GCM_TAG_BYTES + 1
      if (outerCiphertext.size < minSize) return FortressCryptoResult.AuthenticationFailed
      val iv = outerCiphertext.copyOfRange(0, CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES)
      val body = outerCiphertext.copyOfRange(CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES, outerCiphertext.size)
      return try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(CryptoConstants.FORTRESS_GCM_TAG_BITS, iv))
        cipher.updateAAD(associatedData)
        FortressCryptoResult.Success(cipher.doFinal(body))
      } catch (_: AEADBadTagException) {
        FortressCryptoResult.AuthenticationFailed
      }
    }
  }
}

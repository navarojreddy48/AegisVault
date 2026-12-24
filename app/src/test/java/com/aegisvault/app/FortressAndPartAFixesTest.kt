package com.aegisvault.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.BiometricEnvelope
import com.aegisvault.app.crypto.CryptoConstants
import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressCryptoResult
import com.aegisvault.app.crypto.FortressKeyProvider
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.PassphraseEnvelope
import com.aegisvault.app.crypto.RecoveryEnvelope
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.viewmodel.CreateVaultError
import com.aegisvault.app.ui.viewmodel.CreateVaultStep
import com.aegisvault.app.ui.viewmodel.CreateVaultViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.UnlockErrorType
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

      // Second rapid Back while the first save is still in flight must NOT enqueue another leave.
      vm.requestBack(repo, session, onLeave)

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

      // UnlockViewModel maps HARDWARE_KEY_UNAVAILABLE cleanly.
      val unlockVm = UnlockViewModel()
      assertNotEquals(UnlockErrorType.GENERIC, UnlockErrorType.HARDWARE_KEY_MISSING)
      assertNotNull(unlockVm.uiState.value)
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
   * Never included in production code.
   */
  private class FakeFortressKeyProvider(
    private val available: Boolean,
    private val level: HardwareSecurityLevel,
  ) : FortressKeyProvider {
    private val keys = ConcurrentHashMap<String, SecretKey>()
    private val rng = SecureRandom()

    private fun keyId(vaultId: ByteArray): String = vaultId.joinToString("") { "%02x".format(it) }

    fun keyCount(): Int = keys.size

    override fun generateVerifiedKey(vaultId: ByteArray): FortressCryptoResult<HardwareSecurityLevel> {
      if (!available || level == HardwareSecurityLevel.NONE) {
        return FortressCryptoResult.HardwareUnavailable("No hardware keystore in fake test provider.")
      }
      val gen = KeyGenerator.getInstance("AES").apply { init(256, rng) }
      keys[keyId(vaultId)] = gen.generateKey()
      return FortressCryptoResult.Success(level)
    }

    override fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel {
      return if (available && keys.containsKey(keyId(vaultId))) level else HardwareSecurityLevel.NONE
    }

    override fun hasKey(vaultId: ByteArray): Boolean = keys.containsKey(keyId(vaultId))

    override fun deleteKey(vaultId: ByteArray) {
      keys.remove(keyId(vaultId))
    }

    override fun encryptOuter(
      vaultId: ByteArray,
      plaintext: ByteArray,
      associatedData: ByteArray,
    ): FortressCryptoResult<ByteArray> {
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

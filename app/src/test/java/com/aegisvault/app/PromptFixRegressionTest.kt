package com.aegisvault.app

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.security.keystore.UserNotAuthenticatedException
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.BiometricKeyManager
import com.aegisvault.app.crypto.BiometricSelfTestProbeResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.platform.openTruncatingOutputStream
import com.aegisvault.app.ui.viewmodel.BackupRecoveryViewModel
import com.aegisvault.app.ui.viewmodel.CreateVaultError
import com.aegisvault.app.ui.viewmodel.CreateVaultStep
import com.aegisvault.app.ui.viewmodel.CreateVaultViewModel
import com.aegisvault.app.ui.viewmodel.ExportDialogStep
import com.aegisvault.app.ui.viewmodel.ItemViewerViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.NoteSaveStatus
import com.aegisvault.app.ui.viewmodel.RestoreStep
import com.aegisvault.app.ui.viewmodel.RestoreVaultViewModel
import com.aegisvault.app.ui.viewmodel.SecuritySettingsViewModel
import com.aegisvault.app.ui.viewmodel.TestRestoreStep
import com.aegisvault.app.vault.BackupError
import com.aegisvault.app.vault.BackupHeader
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.ItemNameSanitizer
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSessionManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.IllegalBlockSizeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PromptFixRegressionTest {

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

  private fun createVaultAndSession(
    dir: File,
    passphrase: String = "cedar lantern harbor granite meadow",
  ): Triple<VaultRepository, VaultSession, String> {
    val repo = VaultRepository(dir)
    val pass = passphrase.toCharArray()
    val created = try {
      repo.createStandardVault(pass)
    } finally {
      MemoryWipe.zero(pass)
    }
    assertTrue("Vault creation should succeed: $created", created is VaultOperationResult.Success)
    val result = (created as VaultOperationResult.Success).value
    val recoveryCode = String(result.recoveryCodeChars)
    MemoryWipe.zero(result.recoveryCodeChars)
    return Triple(repo, result.session, recoveryCode)
  }

  private fun createBackupBytes(repo: VaultRepository, session: VaultSession): ByteArray {
    val manager = VaultBackupManager(engine)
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

  // Fix 1: Blank title, trailing space, and slash title finish in exactly 1 save (autosave on & off).
  @Test
  fun fix1_noteDirtyCheckUsesRawTitleAndSanitizesNoteSlashes() {
    // Imports keep stricter path-stripping sanitizer.
    assertEquals("c.pdf", ItemNameSanitizer.sanitize("a/b/c.pdf", "doc"))
    // Note titles replace / and \ with - instead of dropping text before /.
    assertEquals("25-12 plan", ItemNameSanitizer.sanitizeNoteTitle("25/12 plan", "Untitled note"))
    assertEquals("a-b-c", ItemNameSanitizer.sanitizeNoteTitle("a\\b/c", "Untitled note"))
    assertEquals("Untitled note", ItemNameSanitizer.sanitizeNoteTitle("   ", "Untitled note"))

    val cases = listOf(
      Triple("", "Body for blank title", "Untitled note"),
      Triple("Hello ", "Body with trailing space title", "Hello"),
      Triple("25/12 plan", "Holiday schedule body", "25-12 plan"),
    )

    for (autosave in listOf(true, false)) {
      for ((rawTitle, rawBody, expectedDisplayName) in cases) {
        val tempDir = Files.createTempDirectory("aegis-pfix1").toFile()
        val (repo, session, _) = createVaultAndSession(tempDir)
        try {
          val initialRev = (repo.loadIndex(session) as VaultOperationResult.Success).value.revision
          val vm = NoteEditorViewModel(autosaveDebounceMs = 50L, autosaveMaxIntervalMs = 200L)
          vm.setAutosaveEnabled(autosave)
          vm.openNewNote("session-1")
          vm.updateTitle(rawTitle)
          vm.updateBody(rawBody)

          val saved = AtomicBoolean(false)
          vm.saveNote(repo, session, onSaved = { saved.set(true) })
          waitUntil { saved.get() && !vm.uiState.value.isSaving }

          // Give scheduler a moment to ensure no runaway re-save loop occurs.
          mainDispatcher.scheduler.advanceTimeBy(500L)
          mainDispatcher.scheduler.runCurrent()

          val afterIndex = (repo.loadIndex(session) as VaultOperationResult.Success).value
          assertEquals(
            "autosave=$autosave title='$rawTitle' must perform exactly 1 save",
            initialRev + 1L,
            afterIndex.revision,
          )
          assertEquals(1, afterIndex.items.size)
          assertEquals(expectedDisplayName, afterIndex.items.single().name)
          assertEquals(NoteSaveStatus.SAVED, vm.uiState.value.saveStatus)
          assertFalse("Note must not stay dirty after save", vm.uiState.value.isDirty)
          assertEquals(rawTitle, vm.uiState.value.savedTitle)
          assertEquals(rawBody, vm.uiState.value.savedBody)

          val leftImmediately = AtomicBoolean(false)
          vm.requestBack(repo, session) { leftImmediately.set(true) }
          assertTrue("Back must leave immediately after save", leftImmediately.get())
          assertFalse(vm.uiState.value.showUnsavedDialog)
          assertFalse(vm.uiState.value.showLeaveFailedDialog)
        } finally {
          session.lock()
          tempDir.deleteRecursively()
        }
      }
    }
  }

  // Fix 2: Lock clears biometric-enable dialog state and typed passphrase.
  @Test
  fun fix2_securitySettingsClearSecretsWipesBiometricPassphraseAndDialog() {
    val vm = SecuritySettingsViewModel()
    vm.openEnableBiometricDialog()
    vm.updateBiometricPassphraseInput("my secret unlock passphrase")
    vm.toggleShowBiometricPassphrase()
    assertTrue(vm.uiState.value.showBiometricEnableDialog)
    assertTrue(vm.uiState.value.showBiometricPassphrase)
    assertEquals("my secret unlock passphrase", vm.uiState.value.biometricPassphraseInput)

    vm.clearSecrets()

    assertFalse(vm.uiState.value.showBiometricEnableDialog)
    assertFalse(vm.uiState.value.showBiometricPassphrase)
    assertEquals("", vm.uiState.value.biometricPassphraseInput)
    assertNull(vm.uiState.value.biometricDialogErrorRes)
  }

  // Fix 3: Export saves dirty note first, pauses autosave until finished/cancelled, and reports refusal.
  @Test
  fun fix3_noteExportSavesDirtyPausesAutosaveAndReportsRefusal() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val tempDir = Files.createTempDirectory("aegis-pfix3").toFile()
    val (repo, session, _) = createVaultAndSession(tempDir)
    try {
      val vm = NoteEditorViewModel(autosaveDebounceMs = 50L, autosaveMaxIntervalMs = 100L)
      vm.setAutosaveEnabled(true)
      vm.openNewNote("note-export-1")
      vm.updateTitle("Draft Title")
      vm.updateBody("Draft Body")

      vm.requestExport(repo, session)
      waitUntil { vm.uiState.value.export.step == ExportDialogStep.WARNING }
      assertTrue("Autosave must be paused during export flow", vm.isAutosavePausedForExport())
      val revAfterPreExportSave = (repo.loadIndex(session) as VaultOperationResult.Success).value.revision
      assertNotNull(vm.uiState.value.savedMetadata)

      // Typing while export is open must not trigger autosave or change object ID.
      vm.updateBody("Edited while export dialog open")
      mainDispatcher.scheduler.advanceTimeBy(500L)
      mainDispatcher.scheduler.runCurrent()
      val revDuringPause = (repo.loadIndex(session) as VaultOperationResult.Success).value.revision
      assertEquals(revAfterPreExportSave, revDuringPause)

      // Cancel resumes autosave.
      vm.onExportPickerCancelled()
      assertFalse(vm.isAutosavePausedForExport())

      // Refused export (no authorized item ID) must NOT be silent.
      vm.performExportWrite(
        uri = Uri.parse("content://example.aegis.test/refused"),
        contentResolver = app.contentResolver,
        repository = repo,
        session = session,
      )
      waitUntil { vm.uiState.value.export.statusMessageRes != null }
      assertTrue(vm.uiState.value.export.statusIsError)
      assertTrue(
        vm.uiState.value.export.statusMessageRes == R.string.export_refused_deleted ||
          vm.uiState.value.export.statusMessageRes == R.string.export_refused_manual_delete,
      )
    } finally {
      session.lock()
      tempDir.deleteRecursively()
    }
  }

  // Fix 4: Biometric self-test probe treats IllegalBlockSizeException caused by "key user not authenticated" as PASS.
  @Test
  fun fix4_biometricProbeClassifiesUnauthenticatedIllegalBlockSizeAsPass() {
    val direct = BiometricKeyManager.classifyProbeException(
      UserNotAuthenticatedException("not authenticated"),
      "StrongBox",
    )
    assertTrue(direct is BiometricSelfTestProbeResult.Passed)
    assertEquals("StrongBox", (direct as BiometricSelfTestProbeResult.Passed).backingLabel)

    val wrapped = IllegalBlockSizeException("Cipher failed").apply {
      initCause(RuntimeException("Key user not authenticated"))
    }
    val wrappedRes = BiometricKeyManager.classifyProbeException(wrapped, "TEE")
    assertTrue(wrappedRes is BiometricSelfTestProbeResult.Passed)
    assertEquals("TEE", (wrappedRes as BiometricSelfTestProbeResult.Passed).backingLabel)

    val unrelatedBlockSize = BiometricKeyManager.classifyProbeException(
      IllegalBlockSizeException("Input length must be multiple of 16"),
      "TEE",
    )
    assertTrue(unrelatedBlockSize is BiometricSelfTestProbeResult.Skipped)

    val other = BiometricKeyManager.classifyProbeException(
      IllegalStateException("Unexpected keystore error"),
      "TEE",
    )
    assertTrue(other is BiometricSelfTestProbeResult.Skipped)
  }

  // Fix 5: Stable editing-session ID preserves newer edits across rotation for all 3 scenarios.
  @Test
  fun fix5_noteEditingSessionSurvivesRecreationAcrossAllThreeScenarios() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val tempDir = Files.createTempDirectory("aegis-pfix5").toFile()
    val (repo, session, _) = createVaultAndSession(tempDir)
    try {
      // (a) New note -> save -> type more -> simulate recreation -> newer text stays -> next save produces 1 note.
      run {
        val holder = VaultSessionHolder(app)
        val vm = NoteEditorViewModel()
        val sessionId = holder.beginNoteEditingSession(null)
        vm.onObjectIdCommitted = { holder.selectedNoteItemId = it }
        vm.openNewNote(sessionId)
        vm.updateTitle("New Note")
        vm.updateBody("Saved body v1")

        val saved1 = AtomicBoolean(false)
        vm.saveNote(repo, session, onSaved = { saved1.set(true) })
        waitUntil { saved1.get() }
        val committedId = holder.selectedNoteItemId
        assertNotNull(committedId)

        vm.updateBody("Saved body v1 + unsaved v2")
        // Simulate Activity recreation: LaunchedEffect re-runs with updated objectId and SAME editingSessionId.
        vm.loadExistingNote(repo, session, committedId!!, editingSessionId = holder.activeNoteEditingSessionId!!)
        assertEquals("Saved body v1 + unsaved v2", vm.uiState.value.body)

        val saved2 = AtomicBoolean(false)
        vm.saveNote(repo, session, onSaved = { saved2.set(true) })
        waitUntil { saved2.get() }

        val items = (repo.listDashboardItems(session) as VaultOperationResult.Success).value
        assertEquals(1, items.size)
        val body = String((repo.readDecryptedItemBytes(session, items.single().metadata) as VaultOperationResult.Success).value)
        assertEquals("Saved body v1 + unsaved v2", body)
        repo.deleteItem(session, items.single().metadata.objectFileName())
      }

      // (b) Existing note -> save -> type more -> simulate recreation -> newer text stays -> next save produces 1 note.
      run {
        val existing = (repo.saveNote(session, null, "Existing", "Original".toByteArray()) as VaultOperationResult.Success).value
        val holder = VaultSessionHolder(app)
        val vm = NoteEditorViewModel()
        val sessionId = holder.beginNoteEditingSession(existing.objectFileName())
        vm.onObjectIdCommitted = { holder.selectedNoteItemId = it }
        vm.loadExistingNote(repo, session, existing.objectFileName(), editingSessionId = sessionId)
        waitUntil { vm.uiState.value.title == "Existing" && !vm.uiState.value.isLoading }

        vm.updateBody("Updated v1")
        val saved1 = AtomicBoolean(false)
        vm.saveNote(repo, session, onSaved = { saved1.set(true) })
        waitUntil { saved1.get() }
        val newId = holder.selectedNoteItemId!!

        vm.updateBody("Updated v2 after save")
        // Simulate recreation with rotated objectId and SAME editingSessionId.
        vm.loadExistingNote(repo, session, newId, editingSessionId = holder.activeNoteEditingSessionId!!)
        assertEquals("Updated v2 after save", vm.uiState.value.body)

        val saved2 = AtomicBoolean(false)
        vm.saveNote(repo, session, onSaved = { saved2.set(true) })
        waitUntil { saved2.get() }

        val items = (repo.listDashboardItems(session) as VaultOperationResult.Success).value
        assertEquals(1, items.size)
        val body = String((repo.readDecryptedItemBytes(session, items.single().metadata) as VaultOperationResult.Success).value)
        assertEquals("Updated v2 after save", body)
        repo.deleteItem(session, items.single().metadata.objectFileName())
      }

      // (c) New note never saved -> type text -> simulate recreation -> text stays -> first save produces 1 note.
      run {
        val holder = VaultSessionHolder(app)
        val vm = NoteEditorViewModel()
        val sessionId = holder.beginNoteEditingSession(null)
        vm.openNewNote(sessionId)
        vm.updateTitle("Unsaved New")
        vm.updateBody("Never saved yet")

        // Simulate recreation: openNewNote called again with SAME editingSessionId.
        vm.openNewNote(holder.activeNoteEditingSessionId!!)
        assertEquals("Unsaved New", vm.uiState.value.title)
        assertEquals("Never saved yet", vm.uiState.value.body)

        val saved = AtomicBoolean(false)
        vm.saveNote(repo, session, onSaved = { saved.set(true) })
        waitUntil { saved.get() }

        val items = (repo.listDashboardItems(session) as VaultOperationResult.Success).value
        assertEquals(1, items.size)
        assertEquals("Unsaved New", items.single().metadata.name)
      }
    } finally {
      session.lock()
      tempDir.deleteRecursively()
    }
  }

  // Fix 6: Concurrent wipe during commit does not corrupt header, locked session returns Failure,
  // and backgrounding during commit transitions CreateVaultViewModel to CREATED_LOCKED_AFTER_BACKGROUND.
  @Test
  fun fix6_preparedVaultCommitHandlesConcurrentWipeAndLockedSession() {
    val pass = "cedar lantern harbor granite meadow"

    // Subcase A: wipe() called concurrently with commitPreparedVault().
    run {
      val tempDir = Files.createTempDirectory("aegis-pfix6a").toFile()
      val repo = VaultRepository(tempDir)
      try {
        val prepared = (repo.prepareStandardVault(pass.toCharArray()) as VaultOperationResult.Success).value
        val started = CountDownLatch(1)
        val commitResult = AtomicReference<VaultOperationResult<VaultSession>>()
        val worker = Thread {
          started.countDown()
          commitResult.set(repo.commitPreparedVault(prepared))
        }
        worker.start()
        started.await(2, TimeUnit.SECONDS)
        // Call wipe right as commit may be running (must never throw or corrupt header).
        prepared.wipe(lockSession = true)
        worker.join(10_000)

        when (val res = commitResult.get()) {
          is VaultOperationResult.Success -> {
            assertTrue(repo.vaultExists())
            res.value.lock()
            // Re-unlocking proves the written header & Argon2 salt were NOT corrupted.
            val reopen = repo.unlockWithPassphrase(pass.toCharArray())
            assertTrue("Committed vault must still unlock cleanly", reopen is VaultOperationResult.Success)
            (reopen as VaultOperationResult.Success).value.lock()
          }
          is VaultOperationResult.Failure -> {
            assertFalse("Failed commit must not leave a header behind", repo.vaultExists())
          }
        }
      } finally {
        tempDir.deleteRecursively()
      }
    }

    // Subcase B: session already locked before commit -> returns Failure(UNLOCK_FAILED), no exception or leftovers.
    run {
      val tempDir = Files.createTempDirectory("aegis-pfix6b").toFile()
      val repo = VaultRepository(tempDir)
      try {
        val prepared = (repo.prepareStandardVault(pass.toCharArray()) as VaultOperationResult.Success).value
        prepared.session.lock()
        val res = repo.commitPreparedVault(prepared)
        assertTrue(res is VaultOperationResult.Failure)
        assertEquals(VaultError.UNLOCK_FAILED, (res as VaultOperationResult.Failure).error)
        assertFalse(repo.vaultExists())
        assertFalse(repo.indexFileForTest().exists())
      } finally {
        tempDir.deleteRecursively()
      }
    }

    // Subcase C: CreateVaultViewModel.onSetupInterrupted() during commit keeps vault locked with CREATED_LOCKED_AFTER_BACKGROUND.
    run {
      val tempDir = Files.createTempDirectory("aegis-pfix6c").toFile()
      val repo = VaultRepository(tempDir)
      val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
      val sessionManager = VaultSessionManager(scope = scope)
      val vm = CreateVaultViewModel()
      try {
        vm.updatePassphrase(pass)
        vm.updateConfirmPassphrase(pass)
        vm.createVault(repo, sessionManager)
        waitUntil { vm.uiState.value.step == CreateVaultStep.SHOW_RECOVERY_CODE }

        val groups = vm.uiState.value.recoveryGroups
        val indices = vm.uiState.value.challengeGroupIndices
        vm.proceedToVerification()
        indices.forEachIndexed { pos, groupIndex -> vm.updateChallengeInput(pos, groups[groupIndex]) }

        val finished = AtomicBoolean(false)
        vm.verifyRecoveryAndFinish(repo, sessionManager) { finished.set(true) }
        vm.onSetupInterrupted()

        waitUntil {
          !vm.uiState.value.isWorking &&
            vm.uiState.value.step == CreateVaultStep.ENTER_PASSPHRASE
        }
        assertFalse("Vault session must be locked after backgrounding during commit", sessionManager.state.value.isUnlocked)
        if (repo.vaultExists()) {
          assertEquals(CreateVaultError.CREATED_LOCKED_AFTER_BACKGROUND, vm.uiState.value.errorType)
          assertFalse(finished.get())
        } else {
          assertEquals(CreateVaultError.INTERRUPTED_RESTART, vm.uiState.value.errorType)
        }
      } finally {
        scope.cancel()
        tempDir.deleteRecursively()
      }
    }
  }

  // Fix 7: Backup IO errors (IOException, SecurityException, IllegalArgumentException, IllegalStateException, OOM)
  // become BackupError.IO_ERROR; CancellationException is rethrown; ViewModels exit busy states cleanly.
  @Test
  fun fix7_backupOpenErrorsFailSafelyAndRethrowCancellation() = runBlocking {
    val manager = VaultBackupManager(engine)
    val tempDir = Files.createTempDirectory("aegis-pfix7").toFile()
    try {
      val throwables: List<Throwable> = listOf(
        IOException("disk error"),
        SecurityException("permission revoked"),
        IllegalArgumentException("bad uri"),
        IllegalStateException("provider died"),
        OutOfMemoryError("oom"),
      )
      for (t in throwables) {
        val code = "AAAA-BBBB-CCCC".toCharArray()
        val inspectRes = manager.inspectBackupAsync({ throw t }, code.copyOf())
        assertEquals(BackupResult.Failure(BackupError.IO_ERROR), inspectRes)

        val verifyRes = manager.verifyBackupForTestRestoreAsync({ throw t }, code.copyOf())
        assertEquals(BackupResult.Failure(BackupError.IO_ERROR), verifyRes)

        val restoreRes = manager.restoreBackupAsync(
          inputStreamProvider = { throw t },
          recoveryCodeInput = code.copyOf(),
          newPassphrase = "cedar lantern harbor granite meadow".toCharArray(),
          targetVaultDir = File(tempDir, "vault"),
        )
        assertEquals(BackupResult.Failure(BackupError.IO_ERROR), restoreRes)
      }

      // CancellationException must be rethrown, never swallowed.
      var cancelledCaught = false
      try {
        manager.inspectBackupAsync({ throw CancellationException("cancelled") }, "AAAA".toCharArray())
      } catch (_: CancellationException) {
        cancelledCaught = true
      }
      assertTrue("CancellationException must propagate", cancelledCaught)

      // RestoreVaultViewModel exits isInspecting on provider failure.
      val restoreVm = RestoreVaultViewModel()
      val restoreRepo = VaultRepository(File(tempDir, "restore-target"))
      val badUri = Uri.parse("content://example.aegis.missing/backup")
      val app = ApplicationProvider.getApplicationContext<Application>()
      restoreVm.onBackupFileSelected(badUri)
      restoreVm.updateRecoveryCodeInput("AAAA-BBBB")
      restoreVm.inspectBackup(app.contentResolver, restoreRepo)
      waitUntil { !restoreVm.uiState.value.isInspecting }
      assertNotNull(restoreVm.uiState.value.errorRes)

      // BackupRecoveryViewModel exits VERIFYING on provider failure.
      val (repo, session, _) = createVaultAndSession(File(tempDir, "v1"))
      try {
        val backupVm = BackupRecoveryViewModel(manager)
        backupVm.onTestRestoreFilePicked(badUri)
        backupVm.updateTestRecoveryInput("AAAA-BBBB")
        backupVm.runTestRestore(app.contentResolver, repo, session)
        waitUntil { backupVm.uiState.value.testRestoreStep != TestRestoreStep.VERIFYING }
        assertNotNull(backupVm.uiState.value.testRestoreErrorRes)
      } finally {
        session.lock()
      }
    } finally {
      tempDir.deleteRecursively()
    }
  }

  // Fix 8: Backup verification fails if 1 byte of recovery envelope OR encrypted manifest is altered on readback.
  @Test
  fun fix8_backupVerificationDetectsMutatedRecoveryEnvelopeOrManifestBytes() {
    val tempDir = Files.createTempDirectory("aegis-pfix8").toFile()
    val (repo, session, _) = createVaultAndSession(tempDir)
    try {
      repo.saveNote(session, null, "Note", "Secret body".toByteArray())
      val manager = VaultBackupManager(engine)

      // Determine exact header size cleanly using BackupHeader.readFrom.
      val cleanBytes = createBackupBytes(repo, session)
      val headerRes = BackupHeader.readFrom(cleanBytes.inputStream())
      assertTrue(headerRes is com.aegisvault.app.crypto.CryptoResult.Success)
      val headerLen = (headerRes as com.aegisvault.app.crypto.CryptoResult.Success).value.encode().size

      // Mutate 1 byte inside the recovery envelope (last byte of header).
      val out1 = ByteArrayOutputStream()
      val res1 = manager.createAndVerifyBackup(
        repository = repo,
        session = session,
        outputStreamProvider = { out1 },
        verifyInputStreamProvider = {
          val mutated = out1.toByteArray()
          mutated[headerLen - 1] = (mutated[headerLen - 1].toInt() xor 0x01).toByte()
          ByteArrayInputStream(mutated)
        },
      )
      assertEquals(BackupResult.Failure(BackupError.VERIFICATION_FAILED), res1)

      // Mutate 1 byte inside the encrypted manifest (first byte after 4-byte manifest length prefix).
      val out2 = ByteArrayOutputStream()
      val res2 = manager.createAndVerifyBackup(
        repository = repo,
        session = session,
        outputStreamProvider = { out2 },
        verifyInputStreamProvider = {
          val mutated = out2.toByteArray()
          val manifestFirstByte = headerLen + 4
          mutated[manifestFirstByte] = (mutated[manifestFirstByte].toInt() xor 0x01).toByte()
          ByteArrayInputStream(mutated)
        },
      )
      assertEquals(BackupResult.Failure(BackupError.VERIFICATION_FAILED), res2)
    } finally {
      session.lock()
      tempDir.deleteRecursively()
    }
  }

  // Fix 9: openTruncatingOutputStream uses "wt" and falls back to "w" + ftruncate without leaving trailing bytes.
  @Test
  fun fix9_openTruncatingOutputStreamTruncatesLongerExistingFileInBothModes() {
    val tempDir = Files.createTempDirectory("aegis-pfix9").toFile()
    try {
      // Provider A: accepts "wt".
      val fileWt = File(tempDir, "wt.bin").apply { writeBytes(ByteArray(1024) { 0x41 }) }
      TruncatingTestProvider.targetFile = fileWt
      TruncatingTestProvider.rejectWt = false
      TruncatingTestProvider.requestedModes.clear()
      Robolectric.setupContentProvider(TruncatingTestProvider::class.java, TruncatingTestProvider.AUTHORITY)
      val app = ApplicationProvider.getApplicationContext<Application>()
      val uri = Uri.parse("content://${TruncatingTestProvider.AUTHORITY}/file")

      openTruncatingOutputStream(app.contentResolver, uri).use { out ->
        out.write("short".toByteArray())
      }
      assertEquals(listOf("wt"), TruncatingTestProvider.requestedModes)
      assertArrayEquals("short".toByteArray(), fileWt.readBytes())

      // Provider B: rejects "wt", falls back to openFileDescriptor("w") + Os.ftruncate(fd, 0).
      val fileFallback = File(tempDir, "fallback.bin").apply { writeBytes(ByteArray(1024) { 0x42 }) }
      TruncatingTestProvider.targetFile = fileFallback
      TruncatingTestProvider.rejectWt = true
      TruncatingTestProvider.requestedModes.clear()

      openTruncatingOutputStream(app.contentResolver, uri).use { out ->
        out.write("tiny".toByteArray())
      }
      assertEquals(listOf("wt", "w"), TruncatingTestProvider.requestedModes)
      assertArrayEquals("tiny".toByteArray(), fileFallback.readBytes())
    } finally {
      tempDir.deleteRecursively()
    }
  }

  // Fix 10: Test restore of another vault's valid backup reports belongsToOtherVault and does NOT save test date.
  @Test
  fun fix10_testRestoreOfAnotherVaultDoesNotUpdateLastTestDate() {
    val dirA = Files.createTempDirectory("aegis-pfix10-a").toFile()
    val dirB = Files.createTempDirectory("aegis-pfix10-b").toFile()
    val (repoA, sessionA, _) = createVaultAndSession(dirA)
    val (repoB, sessionB, recoveryB) = createVaultAndSession(dirB)
    try {
      repoB.saveNote(sessionB, null, "Vault B Note", "hello".toByteArray())
      val backupB = createBackupBytes(repoB, sessionB)

      // Register content provider serving backupB.
      val backupFile = File(dirB, "vaultB.aegisbackup").apply { writeBytes(backupB) }
      TruncatingTestProvider.targetFile = backupFile
      TruncatingTestProvider.rejectWt = false
      Robolectric.setupContentProvider(TruncatingTestProvider::class.java, TruncatingTestProvider.AUTHORITY)
      val app = ApplicationProvider.getApplicationContext<Application>()
      val uri = Uri.parse("content://${TruncatingTestProvider.AUTHORITY}/backupB")

      val backupManager = VaultBackupManager(engine)
      val vm = BackupRecoveryViewModel(backupManager)
      vm.onTestRestoreFilePicked(uri)
      vm.updateTestRecoveryInput(recoveryB)
      vm.runTestRestore(app.contentResolver, repoA, sessionA)
      waitUntil { vm.uiState.value.testRestoreStep == TestRestoreStep.NONE }

      assertTrue("Must flag belongs-to-other-vault", vm.uiState.value.testRestoreOtherVault)
      assertFalse("Must NOT mark test restore as current-vault success", vm.uiState.value.testRestoreSucceeded)
      assertNull("Last test restore timestamp must remain unset", vm.uiState.value.lastTestRestoreEpochMs)
      assertNull(backupManager.loadLastTestRestoreTimestamp(sessionA, repoA.vaultDirForBackup()))
      assertFalse(File(repoA.vaultDirForBackup(), VaultConstants.BACKUP_TEST_TS_FILE_NAME).exists())
    } finally {
      sessionA.lock()
      sessionB.lock()
      dirA.deleteRecursively()
      dirB.deleteRecursively()
    }
  }

  // Fix 11: Leaving app during restore clears URI/code; when restore then fails, step resets to PICK_FILE with error.
  @Test
  fun fix11_failedRestoreAfterBackgroundingResetsToPickFileWithError() {
    val tempDir = Files.createTempDirectory("aegis-pfix11").toFile()
    val repo = VaultRepository(tempDir)
    try {
      val vm = RestoreVaultViewModel()
      val badUri = Uri.parse("content://example.aegis.missing/corrupt")
      val app = ApplicationProvider.getApplicationContext<Application>()
      vm.onBackupFileSelected(badUri)
      vm.updateRecoveryCodeInput("AAAA-BBBB")
      vm.proceedToSetPassphrase()
      vm.updateNewPassphrase("cedar lantern harbor granite meadow")
      vm.updateConfirmPassphrase("cedar lantern harbor granite meadow")
      vm.startRestore(app.contentResolver, repo)
      // Simulate leaving app while RESTORING -> clears selectedBackupUri & recovery code.
      vm.clearSensitiveInputs()

      waitUntil { vm.uiState.value.step != RestoreStep.RESTORING }
      assertEquals(RestoreStep.PICK_FILE, vm.uiState.value.step)
      assertFalse(vm.uiState.value.hasSelectedFile)
      assertNotNull(vm.uiState.value.errorRes)
    } finally {
      tempDir.deleteRecursively()
    }
  }

  // Fix 12: Retained pendingExportTarget survives configuration change; showExportLostMessage sets error.
  @Test
  fun fix12_pendingExportTargetRetainedAndLostExportReportsError() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val holder = VaultSessionHolder(app)
    assertNull(holder.pendingExportTarget)
    holder.pendingExportTarget = ExportTarget.NOTE_EDITOR
    assertEquals(ExportTarget.NOTE_EDITOR, holder.pendingExportTarget)
    holder.clearInMemorySelection()
    assertNull(holder.pendingExportTarget)

    val viewerVm = ItemViewerViewModel()
    viewerVm.showExportLostMessage(deletedEmptyDocument = true)
    assertEquals(R.string.export_refused_deleted, viewerVm.uiState.value.export.statusMessageRes)
    assertTrue(viewerVm.uiState.value.export.statusIsError)

    val noteVm = NoteEditorViewModel()
    noteVm.showExportLostMessage(deletedEmptyDocument = false)
    assertEquals(R.string.export_refused_manual_delete, noteVm.uiState.value.export.statusMessageRes)
    assertTrue(noteVm.uiState.value.export.statusIsError)
  }

  // Fix 13: Abandoned staging cleanup + unfinished setup detection & safe removal guards.
  @Test
  fun fix13_leftoverStagingCleanupAndUnfinishedSetupGuards() {
    val tempDir = Files.createTempDirectory("aegis-pfix13").toFile()
    try {
      // Abandoned vault.staging-* directories are removed while vault/ is untouched.
      val staging1 = File(tempDir, "vault.staging-123").apply { mkdirs() }
      File(staging1, "temp").writeText("partial")
      val vaultDir = File(tempDir, "vault").apply { mkdirs() }
      VaultBackupManager(engine).cleanupAbandonedStagingDirs(tempDir)
      assertFalse("Abandoned staging dir must be removed", staging1.exists())
      assertTrue("Real vault dir must stay", vaultDir.exists())

      // Unfinished setup (index exists, NO header, empty objects/) -> detected and removable.
      val repo = VaultRepository(vaultDir)
      val indexFile = repo.indexFileForTest().apply { writeText("partial-index") }
      File(vaultDir, "index.tmp").writeText("partial-tmp")
      assertTrue(repo.hasUnfinishedSetupArtifacts())
      assertTrue(repo.removeUnfinishedSetup())
      assertFalse(indexFile.exists())
      assertFalse(repo.hasUnfinishedSetupArtifacts())

      // If header exists -> NOT unfinished and removeUnfinishedSetup MUST refuse.
      vaultDir.mkdirs()
      val headerFile = repo.headerFileForTest().apply { writeText("real-header") }
      val indexFile2 = repo.indexFileForTest().apply { writeText("real-index") }
      assertFalse(repo.hasUnfinishedSetupArtifacts())
      assertFalse(repo.removeUnfinishedSetup())
      assertTrue(headerFile.exists())
      assertTrue(indexFile2.exists())

      // If NO header, but ANY object file exists -> NOT unfinished and removeUnfinishedSetup MUST refuse.
      headerFile.delete()
      val objectsDir = repo.objectsDirForTest().apply { mkdirs() }
      val objFile = File(objectsDir, "00112233445566778899aabbccddeeff").apply { writeText("encrypted-data") }
      assertFalse(repo.hasUnfinishedSetupArtifacts())
      assertFalse(repo.removeUnfinishedSetup())
      assertTrue(objFile.exists())
      assertTrue(indexFile2.exists())
    } finally {
      tempDir.deleteRecursively()
    }
  }

  /** Test ContentProvider supporting both "wt" truncation and "w" fallback via ParcelFileDescriptor. */
  class TruncatingTestProvider : ContentProvider() {
    override fun onCreate(): Boolean = true
    override fun query(
      uri: Uri,
      projection: Array<out String>?,
      selection: String?,
      selectionArgs: Array<out String>?,
      sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String = "application/octet-stream"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
      uri: Uri,
      values: ContentValues?,
      selection: String?,
      selectionArgs: Array<out String>?,
    ): Int = 0

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
      requestedModes.add(mode)
      if (rejectWt && mode == "wt") {
        throw IllegalArgumentException("wt not supported")
      }
      val file = targetFile ?: throw FileNotFoundException("No target file")
      val pfdMode = when (mode) {
        "r" -> ParcelFileDescriptor.MODE_READ_ONLY
        "wt" -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        else -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE
      }
      return ParcelFileDescriptor.open(file, pfdMode)
    }

    companion object {
      const val AUTHORITY = "com.aegisvault.test.truncating"
      @Volatile
      var targetFile: File? = null
      @Volatile
      var rejectWt: Boolean = false
      val requestedModes: MutableList<String> = mutableListOf()
    }
  }
}

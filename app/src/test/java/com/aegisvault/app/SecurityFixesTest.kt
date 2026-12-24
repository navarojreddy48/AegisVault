package com.aegisvault.app

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.navigation.AegisRoute
import com.aegisvault.app.ui.viewmodel.BackupRecoveryViewModel
import com.aegisvault.app.ui.viewmodel.CreateVaultError
import com.aegisvault.app.ui.viewmodel.CreateVaultStep
import com.aegisvault.app.ui.viewmodel.CreateVaultViewModel
import com.aegisvault.app.ui.viewmodel.ItemViewerViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateViewModel
import com.aegisvault.app.ui.viewmodel.RestoreVaultViewModel
import com.aegisvault.app.ui.viewmodel.UnlockViewModel
import com.aegisvault.app.vault.SystemPickerKind
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultIndex
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSessionManager
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityFixesTest {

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

  private fun newSession(): VaultSession {
    val vmk = engine.generateVmk()
    val vaultId = engine.generateVaultId()
    val keys = engine.deriveVaultKeys(vmk)
    return VaultSession(vaultId, SecurityMode.STANDARD, vmk, keys).also {
      MemoryWipe.zero(vmk)
    }
  }

  private fun waitUntil(timeoutMs: Long = 10_000L, predicate: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      mainDispatcher.scheduler.runCurrent()
      if (predicate()) return
      Thread.sleep(20L)
    }
    mainDispatcher.scheduler.runCurrent()
    assertTrue("Timed out waiting for condition", predicate())
  }

  // Fix 1: Protected route guard + retained VaultSessionHolder keeps session and selection in memory.
  @Test
  fun fix1_protectedRouteClassificationAndSessionHolderRetention() {
    assertFalse(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_WELCOME))
    assertFalse(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_CREATE_VAULT))
    assertFalse(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_UNLOCK))
    assertFalse(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_RESTORE_VAULT))

    assertTrue(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_DASHBOARD))
    assertTrue(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_ITEM_VIEWER))
    assertTrue(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_NOTE_EDITOR))
    assertTrue(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_BACKUP_RECOVERY))
    assertTrue(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_SECURITY_SETTINGS))
    assertTrue(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_CHANGE_PASSPHRASE))
    assertTrue(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_RECOVERY_NEW_PASSPHRASE))
    assertTrue(AegisRoute.isProtectedRoute("debug_security_self_test"))

    val app = ApplicationProvider.getApplicationContext<Application>()
    val holder = VaultSessionHolder(app)
    val session = newSession()
    assertTrue(holder.sessionManager.startSession(session))
    holder.selectedViewerItemId = "abcdef"
    holder.selectedNoteItemId = "123456"

    assertTrue(holder.sessionManager.state.value.isUnlocked)
    assertEquals("abcdef", holder.selectedViewerItemId)
    assertEquals("123456", holder.selectedNoteItemId)

    holder.clearInMemorySelection()
    assertNull(holder.selectedViewerItemId)
    assertNull(holder.selectedNoteItemId)
    holder.sessionManager.lock()
    assertFalse(session.isActive)
    assertFalse(holder.sessionManager.state.value.isUnlocked)
  }

  // Fix 2: startSession rejects sessions completing after backgrounding or screen-off.
  @Test
  fun fix2_startSessionRejectsLateSessionAfterBackgroundOrScreenOff() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var nowMs = 1_000L
    val manager = VaultSessionManager(scope = scope, clockMs = { nowMs })
    try {
      // Backgrounded while unlock was running, then returned to foreground before finishing.
      val epoch1 = manager.beginUnlockAttempt()
      assertTrue(epoch1 >= 0L)
      manager.onAppBackgrounded()
      val bgSession = newSession()
      assertFalse("Must reject while in background", manager.startSession(bgSession, attemptEpoch = epoch1))
      assertFalse(bgSession.isActive)
      assertNull(manager.currentSession())

      manager.onAppForegrounded()
      val lateSession = newSession()
      assertFalse(
        "Must reject stale epoch after background+foreground",
        manager.startSession(lateSession, attemptEpoch = epoch1),
      )
      assertFalse(lateSession.isActive)
      assertNull(manager.currentSession())

      // Screen turned off since unlock started (without backgrounding).
      val epoch2 = manager.beginUnlockAttempt()
      manager.onScreenOff()
      val screenOffSession = newSession()
      assertFalse(
        "Must reject stale epoch after screen off",
        manager.startSession(screenOffSession, attemptEpoch = epoch2),
      )
      assertFalse(screenOffSession.isActive)
      assertNull(manager.currentSession())

      // Fresh foreground attempt succeeds.
      val epoch3 = manager.beginUnlockAttempt()
      val freshSession = newSession()
      assertTrue(manager.startSession(freshSession, attemptEpoch = epoch3))
      assertTrue(freshSession.isActive)
      assertNotNull(manager.currentSession())
      manager.lock()
    } finally {
      scope.cancel()
    }
  }

  // Fix 3: Vault creation holds vault in memory until recovery verified and wipes on interruption.
  @Test
  fun fix3_createVaultWritesNothingBeforeVerificationAndRestartsOnInterrupt() {
    val tempDir = Files.createTempDirectory("aegis-fix3").toFile()
    val repo = VaultRepository(tempDir)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val sessionManager = VaultSessionManager(scope = scope)
    val vm = CreateVaultViewModel()

    try {
      vm.updatePassphrase("cedar lantern harbor granite meadow")
      vm.updateConfirmPassphrase("cedar lantern harbor granite meadow")
      vm.createVault(repo, sessionManager)

      waitUntil { vm.uiState.value.step == CreateVaultStep.SHOW_RECOVERY_CODE }
      assertFalse("Vault header must NOT exist before verification", repo.vaultExists())
      assertFalse("Vault index must NOT exist before verification", repo.indexFileForTest().exists())

      // Interrupt via backgrounding / setup interruption.
      vm.onSetupInterrupted()
      assertEquals(CreateVaultStep.ENTER_PASSPHRASE, vm.uiState.value.step)
      assertEquals(CreateVaultError.INTERRUPTED_RESTART, vm.uiState.value.errorType)
      assertTrue(vm.uiState.value.passphrase.isEmpty())
      assertTrue(vm.uiState.value.confirmPassphrase.isEmpty())
      assertTrue(vm.uiState.value.recoveryGroups.isEmpty())
      assertFalse(repo.vaultExists())
      assertFalse(repo.indexFileForTest().exists())

      // Now run through full creation + recovery verification and confirm unlock works afterwards.
      val pass = "cedar lantern harbor granite meadow"
      vm.updatePassphrase(pass)
      vm.updateConfirmPassphrase(pass)
      vm.createVault(repo, sessionManager)
      waitUntil { vm.uiState.value.step == CreateVaultStep.SHOW_RECOVERY_CODE }
      assertFalse(repo.vaultExists())

      val groups = vm.uiState.value.recoveryGroups
      val indices = vm.uiState.value.challengeGroupIndices
      vm.proceedToVerification()
      indices.forEachIndexed { pos, groupIndex ->
        vm.updateChallengeInput(pos, groups[groupIndex])
      }

      val completed = AtomicBoolean(false)
      vm.verifyRecoveryAndFinish(repo, sessionManager) { completed.set(true) }
      waitUntil { completed.get() }
      assertTrue(repo.vaultExists())
      assertTrue(repo.indexFileForTest().exists())

      // Verify the committed header contains the real Argon2 salt (not zeroed by prepare).
      sessionManager.lock()
      val reopen = repo.unlockWithPassphrase(pass.toCharArray())
      assertTrue("Re-unlock with passphrase must succeed", reopen is VaultOperationResult.Success)
      (reopen as VaultOperationResult.Success).value.lock()
    } finally {
      scope.cancel()
      tempDir.deleteRecursively()
    }
  }

  // Fix 4: createStandardVault refuses to overwrite existing header, index, or object file.
  @Test
  fun fix4_createStandardVaultRefusesToOverwriteExistingArtifacts() {
    val pass = "cedar lantern harbor granite meadow".toCharArray()

    fun checkRefusesAndPreserves(setup: (VaultRepository) -> Pair<File, ByteArray>) {
      val tempDir = Files.createTempDirectory("aegis-fix4").toFile()
      val repo = VaultRepository(tempDir)
      try {
        val (existingFile, sentinel) = setup(repo)
        val res = repo.createStandardVault(pass.copyOf())
        assertTrue(res is VaultOperationResult.Failure)
        assertEquals(VaultError.VAULT_ALREADY_EXISTS, (res as VaultOperationResult.Failure).error)
        assertTrue(existingFile.exists())
        assertArrayEquals(sentinel, existingFile.readBytes())
      } finally {
        tempDir.deleteRecursively()
      }
    }

    try {
      checkRefusesAndPreserves { repo ->
        repo.headerFileForTest().parentFile?.mkdirs()
        val data = "existing-header".toByteArray()
        repo.headerFileForTest().writeBytes(data)
        repo.headerFileForTest() to data
      }
      checkRefusesAndPreserves { repo ->
        repo.indexFileForTest().parentFile?.mkdirs()
        val data = "existing-index".toByteArray()
        repo.indexFileForTest().writeBytes(data)
        repo.indexFileForTest() to data
      }
      checkRefusesAndPreserves { repo ->
        repo.objectsDirForTest().mkdirs()
        val obj = File(repo.objectsDirForTest(), "00112233445566778899aabbccddeeff")
        val data = "existing-object".toByteArray()
        obj.writeBytes(data)
        obj to data
      }
    } finally {
      MemoryWipe.zero(pass)
    }
  }

  // Fix 5: Background / screen-off emits clear event even when already locked; ViewModels clear typed secrets.
  @Test
  fun fix5_backgroundEventsClearSecretsEvenWhenLocked() = runBlocking {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val manager = VaultSessionManager(scope = scope)
    try {
      assertFalse(manager.state.value.isUnlocked)
      val bgDeferred = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        manager.backgroundEvents.first()
      }
      manager.onAppBackgrounded()
      withTimeout(2_000L) { bgDeferred.await() }

      manager.onAppForegrounded()
      val screenOffDeferred = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
        manager.backgroundEvents.first()
      }
      manager.onScreenOff()
      withTimeout(2_000L) { screenOffDeferred.await() }

      val unlockVm = UnlockViewModel()
      unlockVm.updateInput("typed secret passphrase")
      unlockVm.toggleShowInput()
      unlockVm.clearInput()
      assertEquals("", unlockVm.uiState.value.input)
      assertFalse(unlockVm.uiState.value.showInput)

      val createVm = CreateVaultViewModel()
      createVm.updatePassphrase("typed create passphrase")
      createVm.updateConfirmPassphrase("typed create passphrase")
      createVm.toggleShowPassphrase()
      createVm.onAppBackgrounded()
      assertEquals("", createVm.uiState.value.passphrase)
      assertEquals("", createVm.uiState.value.confirmPassphrase)
      assertFalse(createVm.uiState.value.showPassphrase)

      val passUpdateVm = PassphraseUpdateViewModel()
      passUpdateVm.updateCurrentPassphrase("old-pass-123456")
      passUpdateVm.updateNewPassphrase("new-pass-123456")
      passUpdateVm.updateConfirmPassphrase("new-pass-123456")
      passUpdateVm.clear()
      assertEquals("", passUpdateVm.uiState.value.currentPassphrase)
      assertEquals("", passUpdateVm.uiState.value.newPassphrase)
      assertEquals("", passUpdateVm.uiState.value.confirmPassphrase)

      val restoreVm = RestoreVaultViewModel()
      restoreVm.onBackupFileSelected(Uri.parse("content://example/backup"))
      restoreVm.updateRecoveryCodeInput("ABCD-EFGH")
      restoreVm.updateNewPassphrase("restore-pass-1234")
      restoreVm.updateConfirmPassphrase("restore-pass-1234")
      restoreVm.clearSensitiveInputs()
      assertEquals("", restoreVm.uiState.value.recoveryCodeInput)
      assertEquals("", restoreVm.uiState.value.newPassphrase)
      assertEquals("", restoreVm.uiState.value.confirmPassphrase)

      val viewerVm = ItemViewerViewModel()
      viewerVm.updateExportPassphrase("export-pass-1234")
      viewerVm.toggleExportPassphraseVisibility()
      viewerVm.clearExportPassphraseInput()
      assertEquals("", viewerVm.uiState.value.export.passphraseInput)
      assertFalse(viewerVm.uiState.value.export.showPassphrase)

      val noteVm = NoteEditorViewModel()
      noteVm.updateExportPassphrase("note-export-1234")
      noteVm.toggleExportPassphraseVisibility()
      noteVm.clearExportPassphraseInput()
      assertEquals("", noteVm.uiState.value.export.passphraseInput)
      assertFalse(noteVm.uiState.value.export.showPassphrase)

      val backupVm = BackupRecoveryViewModel()
      backupVm.updateRotatePassphrase("rotate-pass-1234")
      backupVm.updateTestRecoveryInput("TEST-CODE")
      backupVm.clearTypedSecrets()
      assertEquals("", backupVm.uiState.value.rotatePassphraseInput)
      assertEquals("", backupVm.uiState.value.testRecoveryInput)
    } finally {
      scope.cancel()
    }
  }

  // Fix 6: writeEncryptedIndex refuses oversized index, returns VAULT_FULL, leaves old index untouched.
  @Test
  fun fix6_writeEncryptedIndexRejectsOversizedIndexAndPreservesOldIndex() {
    val tempDir = Files.createTempDirectory("aegis-fix6").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val session = created.session
      try {
        val note = (repo.saveNote(
          session = session,
          existingObjectIdHex = null,
          title = "Keep Me",
          bodyBytes = "important".toByteArray(Charsets.UTF_8),
        ) as VaultOperationResult.Success).value
        val originalIndexBytes = repo.indexFileForTest().readBytes()

        // 1. Exceed MAX_ITEM_NAME_BYTES so encode() throws IllegalArgumentException -> VAULT_FULL.
        val invalidItem = VaultItemMetadata(
          objectId = ByteArray(VaultConstants.OBJECT_ID_BYTES) { 1 },
          wrappedDek = ByteArray(72),
          name = "A".repeat(VaultConstants.MAX_ITEM_NAME_BYTES + 1),
          type = VaultItemType.NOTE,
          mimeType = "text/plain",
          plaintextSizeBytes = 1L,
          ciphertextLengthBytes = 100L,
          createdAtEpochMs = 1L,
          updatedAtEpochMs = 1L,
        )
        val invalidRes = repo.writeEncryptedIndex(session, VaultIndex(revision = 2L, items = listOf(invalidItem)), revision = 3L)
        assertTrue(invalidRes is VaultOperationResult.Failure)
        assertEquals(VaultError.VAULT_FULL, (invalidRes as VaultOperationResult.Failure).error)
        assertArrayEquals(originalIndexBytes, repo.indexFileForTest().readBytes())

        // 2. Valid items under MAX_ITEM_COUNT whose encoded+encrypted size exceeds MAX_INDEX_FILE_BYTES -> VAULT_FULL.
        val largeName = "B".repeat(VaultConstants.MAX_ITEM_NAME_BYTES)
        val dummyItems = (0 until 16_000).map { i ->
          VaultItemMetadata(
            objectId = ByteArray(VaultConstants.OBJECT_ID_BYTES) { b -> ((i ushr (b % 4 * 8)) and 0xFF).toByte() },
            wrappedDek = ByteArray(72),
            name = largeName,
            type = VaultItemType.NOTE,
            mimeType = "text/plain",
            plaintextSizeBytes = 1L,
            ciphertextLengthBytes = 100L,
            createdAtEpochMs = 1L,
            updatedAtEpochMs = 1L,
          )
        }
        val hugeIndex = VaultIndex(revision = 2L, items = dummyItems)
        val res = repo.writeEncryptedIndex(session, hugeIndex, revision = 3L)
        assertTrue(res is VaultOperationResult.Failure)
        assertEquals(VaultError.VAULT_FULL, (res as VaultOperationResult.Failure).error)
        assertArrayEquals(originalIndexBytes, repo.indexFileForTest().readBytes())

        val reloaded = (repo.loadIndex(session) as VaultOperationResult.Success).value
        assertEquals(1, reloaded.items.size)
        assertEquals(note.objectFileName(), reloaded.items.single().objectFileName())
      } finally {
        session.lock()
      }
    } finally {
      MemoryWipe.zero(pass)
      tempDir.deleteRecursively()
    }
  }

  // Fix 7: Serialized note saves avoid duplicate entries on lock and preserve mid-save edits.
  @Test
  fun fix7_noteSavesSerializeWithoutDuplicatesAndDoNotClobberTitle() {
    val tempDir = Files.createTempDirectory("aegis-fix7").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val session = created.session
      try {
        val vm = NoteEditorViewModel()
        vm.openNewNote()
        vm.updateTitle("First Title")
        vm.updateBody("First Body")

        val savedLatch = CountDownLatch(1)
        vm.saveNote(repo, session, onSaved = { savedLatch.countDown() })
        // Simulate typing a newer title while the save coroutine is in flight.
        vm.updateTitle("Second Title")
        vm.updateBody("Second Body")

        waitUntil { savedLatch.count == 0L }
        assertEquals("Second Title", vm.uiState.value.title)
        assertEquals("Second Body", vm.uiState.value.body)
        if (!vm.uiState.value.isDirty) {
          assertEquals("Second Title", vm.uiState.value.savedTitle)
          assertEquals("Second Body", vm.uiState.value.savedBody)
        }

        // Now trigger lock-time synchronous save: must UPDATE the existing note, not create a duplicate.
        vm.saveDirtyNoteSynchronouslyBeforeLock(repo, session)

        val items = (repo.listDashboardItems(session) as VaultOperationResult.Success).value
        assertEquals("Must have exactly 1 note, never a duplicate", 1, items.size)
        assertEquals("Second Title", items.single().metadata.name)
        val body = String(
          (repo.readDecryptedItemBytes(session, items.single().metadata) as VaultOperationResult.Success).value,
          Charsets.UTF_8,
        )
        assertEquals("Second Body", body)
      } finally {
        session.lock()
      }
    } finally {
      MemoryWipe.zero(pass)
      tempDir.deleteRecursively()
    }
  }

  // Fix 8: Locking while IMPORT picker is open sets importLockedWhilePickerOpen notice.
  @Test
  fun fix8_lockingDuringImportPickerSetsNoticeUntilConsumed() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var nowMs = 1_000L
    val manager = VaultSessionManager(scope = scope, clockMs = { nowMs })
    try {
      // Case A: IMPORT picker expires -> notice MUST be set.
      val s1 = newSession()
      assertTrue(manager.startSession(s1))
      manager.beginSystemFilePickerException(SystemPickerKind.IMPORT)
      nowMs += VaultConstants.PICKER_EXCEPTION_MAX_MS
      manager.endSystemFilePickerException()
      assertFalse(s1.isActive)
      assertTrue(manager.state.value.importLockedWhilePickerOpen)
      manager.consumeImportLockedNotice()
      assertFalse(manager.state.value.importLockedWhilePickerOpen)

      // Case B: Screen off while IMPORT picker is open -> notice MUST be set.
      manager.onAppForegrounded()
      val s2 = newSession()
      assertTrue(manager.startSession(s2))
      manager.beginSystemFilePickerException(SystemPickerKind.IMPORT)
      manager.onScreenOff()
      assertFalse(s2.isActive)
      assertTrue(manager.state.value.importLockedWhilePickerOpen)
      manager.consumeImportLockedNotice()
      assertFalse(manager.state.value.importLockedWhilePickerOpen)

      // Case C: Locking while EXPORT picker is open -> import notice must NOT be set.
      manager.onAppForegrounded()
      val s3 = newSession()
      assertTrue(manager.startSession(s3))
      manager.beginSystemFilePickerException(SystemPickerKind.EXPORT)
      manager.onScreenOff()
      assertFalse(s3.isActive)
      assertFalse(manager.state.value.importLockedWhilePickerOpen)
    } finally {
      scope.cancel()
    }
  }
}

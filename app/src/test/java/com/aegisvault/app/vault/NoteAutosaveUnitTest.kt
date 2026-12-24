package com.aegisvault.app.vault

import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.NoteSaveStatus
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class NoteAutosaveUnitTest {

  private val mainDispatcher = StandardTestDispatcher()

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
      Thread.sleep(20L)
    }
    mainDispatcher.scheduler.runCurrent()
    assertTrue("Timed out waiting for condition", predicate())
  }

  @Test
  fun rapidEditsDebounceIntoSingleNoteWithLatestText() {
    val tempDir = Files.createTempDirectory("aegis-autosave-rapid").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val session = created.session
      try {
        val vm = NoteEditorViewModel(autosaveDebounceMs = 2_000L, autosaveMaxIntervalMs = 15_000L)
        vm.setAutosaveEnabled(true)
        vm.openNewNote()

        vm.updateTitle("Draft", repo, session)
        vm.updateBody("v1", repo, session)
        mainDispatcher.scheduler.advanceTimeBy(1_000L)
        vm.updateBody("v2", repo, session)
        mainDispatcher.scheduler.advanceTimeBy(1_000L)
        vm.updateTitle("Final Title", repo, session)
        vm.updateBody("Final Body", repo, session)

        // Not saved yet before 2s quiet window ends.
        mainDispatcher.scheduler.advanceTimeBy(1_500L)
        mainDispatcher.scheduler.runCurrent()
        assertEquals(0, (repo.listDashboardItems(session) as VaultOperationResult.Success).value.size)

        // After 2s quiet window completes, exactly one note is saved with latest text.
        mainDispatcher.scheduler.advanceTimeBy(600L)
        waitUntil { vm.uiState.value.saveStatus == NoteSaveStatus.SAVED }

        val items = (repo.listDashboardItems(session) as VaultOperationResult.Success).value
        assertEquals(1, items.size)
        assertEquals("Final Title", items.single().metadata.name)
        val body = String(
          (repo.readDecryptedItemBytes(session, items.single().metadata) as VaultOperationResult.Success).value,
          Charsets.UTF_8,
        )
        assertEquals("Final Body", body)
      } finally {
        session.lock()
      }
    } finally {
      MemoryWipe.zero(pass)
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun editsDuringInFlightSaveAreKeptAndSavedAfterwards() {
    val tempDir = Files.createTempDirectory("aegis-autosave-mid").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val session = created.session
      try {
        val vm = NoteEditorViewModel(autosaveDebounceMs = 2_000L, autosaveMaxIntervalMs = 15_000L)
        vm.setAutosaveEnabled(true)
        vm.openNewNote()
        vm.updateTitle("T1", repo, session)
        vm.updateBody("B1", repo, session)

        val done = CountDownLatch(1)
        vm.saveNote(repo, session, onSaved = { done.countDown() })
        // Immediately type newer edits while save is running.
        vm.updateTitle("T2", repo, session)
        vm.updateBody("B2", repo, session)

        waitUntil { done.count == 0L && !vm.uiState.value.isDirty }
        assertEquals("T2", vm.uiState.value.title)
        assertEquals("B2", vm.uiState.value.body)

        val items = (repo.listDashboardItems(session) as VaultOperationResult.Success).value
        assertEquals(1, items.size)
        assertEquals("T2", items.single().metadata.name)
        val body = String(
          (repo.readDecryptedItemBytes(session, items.single().metadata) as VaultOperationResult.Success).value,
          Charsets.UTF_8,
        )
        assertEquals("B2", body)
      } finally {
        session.lock()
      }
    } finally {
      MemoryWipe.zero(pass)
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun failedSaveKeepsEditorTextAndNeverShowsSaved() {
    val tempDir = Files.createTempDirectory("aegis-autosave-fail").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val session = created.session
      try {
        val vm = NoteEditorViewModel(autosaveDebounceMs = 2_000L, autosaveMaxIntervalMs = 15_000L)
        vm.setAutosaveEnabled(true)
        vm.openNewNote()
        vm.updateTitle("Keep This Title", repo, session)
        // Exceed MAX_NOTE_BODY_BYTES so saveNote fails deterministically without writing index.
        val oversizedBody = "X".repeat(VaultConstants.MAX_NOTE_BODY_BYTES + 16)
        vm.updateBody(oversizedBody, repo, session)

        val failed = CountDownLatch(1)
        vm.saveNote(repo, session, onFailed = { failed.countDown() })
        waitUntil { failed.count == 0L }

        assertEquals(NoteSaveStatus.FAILED, vm.uiState.value.saveStatus)
        assertEquals("Keep This Title", vm.uiState.value.title)
        assertEquals(oversizedBody, vm.uiState.value.body)
        assertEquals(0, (repo.listDashboardItems(session) as VaultOperationResult.Success).value.size)
      } finally {
        session.lock()
      }
    } finally {
      MemoryWipe.zero(pass)
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun emptyNewNoteCreatesNothingAndExistingEmptiedNotePrompts() {
    val tempDir = Files.createTempDirectory("aegis-autosave-empty").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val session = created.session
      try {
        val vm = NoteEditorViewModel(autosaveDebounceMs = 2_000L, autosaveMaxIntervalMs = 15_000L)
        vm.setAutosaveEnabled(true)
        vm.openNewNote()
        vm.updateBody("   ", repo, session)
        mainDispatcher.scheduler.advanceTimeBy(20_000L)
        mainDispatcher.scheduler.runCurrent()

        var left = false
        vm.requestBack(repo, session) { left = true }
        assertTrue(left)
        assertEquals(0, (repo.listDashboardItems(session) as VaultOperationResult.Success).value.size)

        // Now save an existing note, delete all its text, verify autosave does NOT overwrite empty,
        // and Back asks with showEmptyExistingNoteDialog.
        val savedMeta = (repo.saveNote(
          session = session,
          existingObjectIdHex = null,
          title = "Original",
          bodyBytes = "Original body".toByteArray(Charsets.UTF_8),
        ) as VaultOperationResult.Success).value

        vm.loadExistingNote(repo, session, savedMeta.objectFileName())
        waitUntil { !vm.uiState.value.isLoading }

        vm.updateTitle("", repo, session)
        vm.updateBody("", repo, session)
        mainDispatcher.scheduler.advanceTimeBy(20_000L)
        mainDispatcher.scheduler.runCurrent()

        // Stored version must remain untouched.
        val persisted = (repo.readDecryptedItemBytes(session, savedMeta) as VaultOperationResult.Success).value
        assertEquals("Original body", String(persisted, Charsets.UTF_8))

        // Back must show empty-existing-note dialog instead of silently saving empty.
        var leftEmpty = false
        vm.requestBack(repo, session) { leftEmpty = true }
        assertFalse(leftEmpty)
        assertTrue(vm.uiState.value.showEmptyExistingNoteDialog)

        // Restore version from when opened works in memory, then clears on clearAll().
        vm.dismissEmptyExistingNoteDialog()
        vm.requestRestoreOpenedVersion()
        assertTrue(vm.uiState.value.showRestoreVersionDialog)
        vm.confirmRestoreOpenedVersion(repo, session)
        assertEquals("Original", vm.uiState.value.title)
        assertEquals("Original body", vm.uiState.value.body)

        vm.clearAll()
        assertFalse(vm.uiState.value.canRestoreOpenedVersion)
        assertNull(vm.uiState.value.currentObjectIdHex)
      } finally {
        session.lock()
      }
    } finally {
      MemoryWipe.zero(pass)
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun typingPostponesAutoLockWhileAutosaveDoesNot() {
    val tempDir = Files.createTempDirectory("aegis-autosave-autolock").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    var fakeClockMs = 1_000L
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    try {
      val manager = VaultSessionManager(scope = scope, clockMs = { fakeClockMs })
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val session = created.session
      assertTrue(manager.startSession(session))
      manager.setAutoLockTimeout(AutoLockTimeout.ONE_MINUTE)

      val vm = NoteEditorViewModel(autosaveDebounceMs = 2_000L, autosaveMaxIntervalMs = 15_000L)
      vm.setAutosaveEnabled(true)
      vm.openNewNote()

      // Simulate user typing at 50s -> postpones auto-lock.
      fakeClockMs += 50_000L
      manager.recordUserInteraction()
      vm.updateTitle("Typed Title", repo, session)
      vm.updateBody("Typed Body", repo, session)

      // Advance 50s more (100s total, 50s since last keystroke) -> still unlocked!
      fakeClockMs += 50_000L
      manager.onAppForegrounded()
      assertTrue(manager.state.value.isUnlocked)

      // Trigger autosave explicitly; it must NOT call recordUserInteraction().
      val savedLatch = CountDownLatch(1)
      vm.saveNote(repo, session, onSaved = { savedLatch.countDown() })
      waitUntil { savedLatch.count == 0L }

      // Advance 15s more (65s since last user keystroke, even though autosave just ran) -> locks!
      fakeClockMs += 15_000L
      manager.onAppForegrounded()
      assertFalse(manager.state.value.isUnlocked)
      assertFalse(session.isActive)
    } finally {
      MemoryWipe.zero(pass)
      scope.cancel()
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun continuousTypingSavesAtFifteenSecondMaxInterval() {
    val tempDir = Files.createTempDirectory("aegis-autosave-maxinterval").toFile()
    val repo = VaultRepository(tempDir)
    val pass = "cedar lantern harbor granite meadow".toCharArray()
    var fakeClockMs = 1_000L
    try {
      val created = (repo.createStandardVault(pass) as VaultOperationResult.Success).value
      val session = created.session
      try {
        val vm = NoteEditorViewModel(
          autosaveDebounceMs = 2_000L,
          autosaveMaxIntervalMs = 15_000L,
          clockMs = { fakeClockMs },
        )
        vm.setAutosaveEnabled(true)
        vm.openNewNote()
        vm.updateTitle("Live", repo, session)

        // Keep typing every 1 second for 14 seconds (never pausing for the 2s debounce).
        for (i in 1..14) {
          vm.updateBody("step-$i", repo, session)
          fakeClockMs += 1_000L
          mainDispatcher.scheduler.advanceTimeBy(1_000L)
          mainDispatcher.scheduler.runCurrent()
        }
        assertEquals(0, (repo.listDashboardItems(session) as VaultOperationResult.Success).value.size)

        // One more second hits the 15s max-interval cap and saves even without a 2s pause.
        vm.updateBody("step-15", repo, session)
        fakeClockMs += 1_000L
        mainDispatcher.scheduler.advanceTimeBy(1_000L)
        waitUntil { vm.uiState.value.saveStatus == NoteSaveStatus.SAVED }

        val items = (repo.listDashboardItems(session) as VaultOperationResult.Success).value
        assertEquals(1, items.size)
        val body = String(
          (repo.readDecryptedItemBytes(session, items.single().metadata) as VaultOperationResult.Success).value,
          Charsets.UTF_8,
        )
        assertEquals("step-15", body)
      } finally {
        session.lock()
      }
    } finally {
      MemoryWipe.zero(pass)
      tempDir.deleteRecursively()
    }
  }
}

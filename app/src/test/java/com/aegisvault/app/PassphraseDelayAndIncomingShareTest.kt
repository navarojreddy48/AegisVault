package com.aegisvault.app

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.ui.viewmodel.BackupRecoveryViewModel
import com.aegisvault.app.ui.viewmodel.ItemViewerViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateError
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateViewModel
import com.aegisvault.app.ui.viewmodel.SecuritySettingsViewModel
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSlot
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.After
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PassphraseDelayAndIncomingShareTest {
  private val app: Application = ApplicationProvider.getApplicationContext()
  private lateinit var root: File
  private lateinit var repo: VaultRepository
  private lateinit var session: VaultSession
  private lateinit var note: VaultItemMetadata
  private val passphrase = "maple river stone"

  private fun <T> VaultOperationResult<T>.ok(): T = (this as VaultOperationResult.Success<T>).value

  @Before
  fun setUp() {
    root = Files.createTempDirectory("aegis-delay").toFile()
    repo = VaultRepository(File(root, "vault"))
    session = repo.createStandardVault(passphrase.toCharArray()).ok().session
    note = repo.saveNote(session, null, "Plan", "body".toByteArray()).ok()
  }

  @After
  fun tearDown() {
    session.lock()
    root.deleteRecursively()
  }

  private fun waitUntil(condition: () -> Boolean) {
    val end = System.nanoTime() + 20_000_000_000L
    while (!condition()) {
      check(System.nanoTime() < end) { "Timed out" }
      shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(10)
    }
  }

  @Test
  fun delaySurvivesClosingTheApp() {
    val file = File(root, "wrong_attempts")
    val before = UnlockBackoffTracker(file) { 500_000L }
    repeat(7) { before.recordFailure() }
    assertEquals(4_000L, before.remainingDelayMs())

    // A new process, even after a phone restart that sets the clock back to zero.
    var now = 0L
    val after = UnlockBackoffTracker(file) { now }
    assertEquals(7, after.failedAttempts)
    assertEquals(4_000L, after.remainingDelayMs())
    now = 4_000L
    assertFalse(after.isCoolingDown())
    assertEquals(8_000L, after.recordFailure())

    after.reset()
    val fresh = UnlockBackoffTracker(file) { now }
    assertEquals(0, fresh.failedAttempts)
    assertFalse(fresh.isCoolingDown())
  }

  @Test
  fun aDamagedCountNeverLocksTheOwnerOut() {
    val file = File(root, "wrong_attempts")
    for (bytes in listOf(ByteArray(0), ByteArray(3) { 1 }, ByteArray(9) { 1 }, ByteArray(4) { -1 })) {
      file.writeBytes(bytes)
      assertFalse(UnlockBackoffTracker(file) { 0L }.isCoolingDown())
    }
    file.writeBytes(ByteArray(4) { 0x7F })
    assertEquals(60_000L, UnlockBackoffTracker(file) { 0L }.remainingDelayMs())
  }

  @Test
  fun appKeepsASeparateStoredDelayForEachVault() {
    val first = VaultSessionHolder(app)
    repeat(6) { first.backoffTrackerFor(VaultSlot.SLOT_1).recordFailure() }
    val reopened = VaultSessionHolder(app)
    assertTrue(reopened.backoffTrackerFor(VaultSlot.SLOT_1).isCoolingDown())
    assertFalse(reopened.backoffTrackerFor(VaultSlot.SLOT_2).isCoolingDown())
  }

  /** Checks one screen: a wrong passphrase counts, and during a delay even the right one is refused. */
  private fun assertUsesDelay(submit: (String, UnlockBackoffTracker) -> Unit, error: () -> Any?, wait: Any) {
    val tracker = UnlockBackoffTracker { 0L }
    submit("wrong words here", tracker)
    waitUntil { error() != null }
    assertEquals(1, tracker.failedAttempts)
    repeat(5) { tracker.recordFailure() }
    submit(passphrase, tracker)
    waitUntil { error() == wait }
    assertEquals(6, tracker.failedAttempts)
  }

  @Test
  fun everyPassphraseCheckInsideAnOpenVaultUsesTheDelay() {
    val waitText = R.string.passphrase_wait_error

    val viewer = ItemViewerViewModel()
    viewer.loadItem(repo, session, note.objectFileName())
    waitUntil { viewer.uiState.value.item != null }
    viewer.requestExport()
    viewer.proceedToExportReauth()
    assertUsesDelay({ text, tracker ->
      viewer.updateExportPassphrase(text)
      viewer.verifyPassphraseForExport(repo, tracker) { fail("Must not be authorized") }
    }, { viewer.uiState.value.export.errorRes }, waitText)
    viewer.clearAll()

    val backup = BackupRecoveryViewModel()
    backup.openRotateRecoveryDialog()
    assertUsesDelay({ text, tracker ->
      backup.updateRotatePassphrase(text)
      backup.submitRotateReauth(repo, session, tracker)
    }, { backup.uiState.value.rotateErrorRes }, waitText)

    val settings = SecuritySettingsViewModel()
    assertUsesDelay({ text, tracker ->
      settings.updateBiometricPassphraseInput(text)
      settings.submitEnableBiometric(app, repo, session, tracker)
    }, { settings.uiState.value.biometricDialogErrorRes }, waitText)

    val change = PassphraseUpdateViewModel()
    assertUsesDelay({ text, tracker ->
      change.updateCurrentPassphrase(text)
      change.updateNewPassphrase("amber falcon willow")
      change.updateConfirmPassphrase("amber falcon willow")
      change.changePassphrase(repo, tracker)
    }, { change.uiState.value.error }, PassphraseUpdateError.WAIT)
    assertNull("The passphrase must not have changed", repo.checkPassphrase(passphrase.toCharArray()))
  }

  @Test
  fun noteExportUsesTheDelay() {
    val editor = NoteEditorViewModel()
    editor.loadExistingNote(repository = repo, session = session, objectIdHex = note.objectFileName())
    waitUntil { editor.uiState.value.savedMetadata != null }
    assertUsesDelay({ text, tracker ->
      editor.updateExportPassphrase(text)
      editor.verifyPassphraseForExport(repo, tracker) { fail("Must not be authorized") }
    }, { editor.uiState.value.export.errorRes }, R.string.passphrase_wait_error)
  }

  @Test
  fun sharedContentIsDroppedAfterFiveMinutes() {
    val holder = VaultSessionHolder(app)
    val looper = shadowOf(Looper.getMainLooper())
    holder.offerIncomingShare(IncomingShare(emptyList(), "first", null))
    looper.idleFor(4, TimeUnit.MINUTES)
    // A second share gets its own full time.
    holder.offerIncomingShare(IncomingShare(emptyList(), "second", null))
    looper.idleFor(4, TimeUnit.MINUTES)
    assertEquals("second", holder.incomingShare.value?.text)
    looper.idleFor(61, TimeUnit.SECONDS)
    assertNull(holder.incomingShare.value)
    assertTrue(holder.incomingShareDropped.value)
  }

  @Test
  fun savedOrDeclinedContentShowsNoDroppedMessage() {
    val holder = VaultSessionHolder(app)
    holder.offerIncomingShare(IncomingShare(emptyList(), "text", null))
    holder.clearIncomingShare()
    shadowOf(Looper.getMainLooper()).idleFor(6, TimeUnit.MINUTES)
    holder.dropIncomingShare()
    assertFalse(holder.incomingShareDropped.value)
  }

  @Test
  fun screenOffDropsSharedContentAndTheActivityKeepsNoCopy() {
    val send = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND)
      .setType("text/plain").putExtra(Intent.EXTRA_TEXT, "private words")
    val controller = Robolectric.buildActivity(MainActivity::class.java, send).create()
    val activity = controller.get()
    val holder = ViewModelProvider(activity)[VaultSessionHolder::class.java]
    assertNotNull(holder.incomingShare.value)
    assertNull(activity.intent.extras)

    app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
    shadowOf(Looper.getMainLooper()).idle()
    assertNull(holder.incomingShare.value)
    controller.destroy()
  }
}

package com.aegisvault.app

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.CancellationSignal
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintTestCallbacks
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.RecoveryCodeSplitter
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.login.LoginEntry
import com.aegisvault.app.login.TotpConfig
import com.aegisvault.app.login.isLogin
import com.aegisvault.app.navigation.AegisRoute
import com.aegisvault.app.platform.PrintContent
import com.aegisvault.app.platform.SecretClipboard
import com.aegisvault.app.platform.VaultPrintAdapter
import com.aegisvault.app.share.ShareGrantStore
import com.aegisvault.app.ui.components.CombineRecoveryPartsButton
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.screens.ItemViewerScreen
import com.aegisvault.app.ui.viewer.PageSource
import com.aegisvault.app.ui.viewer.PageDrawing
import com.aegisvault.app.ui.viewmodel.ItemViewerUiState
import com.aegisvault.app.ui.viewmodel.LoginViewModel
import com.aegisvault.app.ui.viewmodel.ShareFlowViewModel
import com.aegisvault.app.ui.viewmodel.ShareOutput
import com.aegisvault.app.ui.viewmodel.SplitRecoveryViewModel
import com.aegisvault.app.ui.viewmodel.ViewerContent
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.JpegPage
import com.aegisvault.app.vault.JpegPdfWriter
import com.aegisvault.app.vault.PdfEncryption
import com.aegisvault.app.vault.SessionBinding
import com.aegisvault.app.vault.SnapImport
import com.aegisvault.app.vault.SnapInbox
import com.aegisvault.app.vault.SnapResult
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.findNotesContaining
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class PasswordsPrintAndSnapTest {
  @get:Rule
  val compose = createComposeRule()

  private val app = ApplicationProvider.getApplicationContext<Application>()
  private val passphrase = "amber falcon quartz lumen"
  private lateinit var root: File
  private lateinit var dir: File
  private lateinit var repo: VaultRepository
  private lateinit var session: VaultSession
  private lateinit var recoveryCode: String

  @Before
  fun setUp() {
    root = File(app.cacheDir, "passwords-${System.nanoTime()}").apply { mkdirs() }
    dir = File(root, "vault")
    repo = VaultRepository(dir)
    val prepared = repo.prepareVault(passphrase.toCharArray(), SecurityMode.STANDARD).ok()
    recoveryCode = String(prepared.recoveryCodeChars)
    session = repo.commitPreparedVault(prepared).ok()
  }

  @After
  fun tearDown() {
    ShareGrantStore.endGrant(null)
    session.lock()
    root.deleteRecursively()
  }

  private fun <T> VaultOperationResult<T>.ok(): T = (this as VaultOperationResult.Success<T>).value

  private fun import(name: String, bytes: ByteArray, mime: String): VaultItemMetadata =
    repo.importDocumentStream(session, ByteArrayInputStream(bytes), name, mime).ok()

  private fun items() = repo.listDashboardItems(session).ok().map { it.metadata }

  private fun read(item: VaultItemMetadata) = repo.readDecryptedItemBytes(session, item).ok()

  private fun waitUntil(condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 30_000
    while (!condition()) {
      assertTrue("Timed out", System.currentTimeMillis() < end)
      shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(10)
    }
  }

  private fun picture(color: Int = Color.RED, width: Int = 300, height: Int = 200): ByteArray {
    val out = ByteArrayOutputStream()
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
    return out.toByteArray()
  }

  // Logins

  @Test
  fun loginsAreSavedEditedAndKeptApartFromNotes() {
    val binding = SessionBinding(session, repo)
    val vm = LoginViewModel()
    vm.openNew()
    vm.edit { it.copy(title = "Shop", username = "me", password = "s3cret-Pass", codeKey = "GEZDGNBVGY3TQOJQ") }
    var saved = false
    vm.save(binding) { saved = true }
    waitUntil { saved }
    val item = items().single()
    assertTrue(item.isLogin)
    assertEquals(listOf(VaultCategory.LOGINS), VaultCategory.entries.filter { it.matches(item) })
    val expected = LoginEntry("me", "s3cret-Pass", totp = TotpConfig("GEZDGNBVGY3TQOJQ"))
    assertEquals(expected, LoginEntry.fromText(String(read(item))))
    // Searching inside notes must not become a way to look up passwords.
    repo.saveNote(session, null, "Plain", "s3cret-Pass".toByteArray()).ok()
    val plain = items().single { !it.isLogin }
    assertEquals(setOf(plain.objectFileName()), repo.findNotesContaining(session, "s3cret") { false }.toSet())

    vm.clearAll()
    vm.open(binding, item.objectFileName())
    waitUntil { vm.uiState.value.form.password == "s3cret-Pass" }
    vm.startEditing()
    vm.edit { it.copy(username = "you") }
    saved = false
    vm.save(binding) { saved = true }
    waitUntil { saved }
    val edited = items().single { it.isLogin }
    assertEquals(expected.copy(username = "you"), LoginEntry.fromText(String(read(edited))))
  }

  @Test
  fun aWrongCodeKeyIsNotSaved() {
    val vm = LoginViewModel()
    vm.openNew()
    vm.edit { it.copy(title = "Shop", codeKey = "not a key!") }
    vm.save(SessionBinding(session, repo)) { throw AssertionError("saved") }
    waitUntil { vm.uiState.value.errorRes != null }
    assertTrue(items().isEmpty())
  }

  @Test
  fun scanningFillsTheFormButNeverReplacesWhatWasTyped() {
    val link = "otpauth://totp/Shop:me%2Bx@example.com?secret=GEZDGNBVGY3TQOJQ&issuer=My%20Shop"
    val vm = LoginViewModel()
    vm.openNew()
    vm.onScanned(link)
    assertEquals("", vm.uiState.value.form.codeKey)
    vm.startScan()
    vm.onScanned("https://example.com")
    assertTrue(vm.uiState.value.isScanning && vm.uiState.value.scannedWrongCode)
    vm.onScanned(link)
    assertFalse(vm.uiState.value.isScanning)
    val form = vm.uiState.value.form
    assertEquals(listOf("My Shop", "me+x@example.com", "GEZDGNBVGY3TQOJQ"), listOf(form.title, form.username, form.codeKey))
    assertTrue(items().isEmpty())

    vm.openNew()
    vm.edit { it.copy(title = "Mine", username = "typed") }
    vm.startScan()
    vm.onScanned(link)
    assertEquals(listOf("Mine", "typed"), vm.uiState.value.form.let { listOf(it.title, it.username) })
    var saved = false
    vm.save(SessionBinding(session, repo)) { saved = true }
    waitUntil { saved }
    assertEquals(TotpConfig("GEZDGNBVGY3TQOJQ"), LoginEntry.fromText(String(read(items().single())))?.totp)
  }

  @Test
  fun copiedSecretsAreClearedButOtherTextIsNot() {
    val clipboard = app.getSystemService(ClipboardManager::class.java)
    fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    assertTrue(SecretClipboard.copy(app, "one"))
    assertTrue(checkNotNull(clipboard.primaryClipDescription).extras.getBoolean(SecretClipboard.SENSITIVE_FLAG))
    pass(20_000)
    // A second copy gets its own full 30 seconds.
    SecretClipboard.copy(app, "two")
    pass(20_000)
    assertEquals("two", clipboard.primaryClip?.getItemAt(0)?.text)
    pass(11_000)
    assertFalse(clipboard.hasPrimaryClip())
    SecretClipboard.copy(app, "three")
    clipboard.setPrimaryClip(ClipData.newPlainText("other", "shopping list"))
    pass(31_000)
    assertEquals("shopping list", clipboard.primaryClip?.getItemAt(0)?.text)
  }

  // Password PDF and printing

  private fun share(item: VaultItemMetadata, output: ShareOutput): ShareFlowViewModel {
    val vm = ShareFlowViewModel()
    var ready = false
    vm.requestShare(item, repo, session, UnlockBackoffTracker { 0L }, "Blackbox", canOfferBiometric = false, output = output)
    vm.proceedToReauth()
    vm.updatePassphrase(passphrase)
    vm.verifyPassphraseAndShare(ShareGrantStore.providerAuthority(app), app) { ready = true }
    waitUntil { ready || vm.uiState.value.printReady || vm.uiState.value.statusMessageRes != null }
    return vm
  }

  @Test
  fun passwordPdfIsEncryptedAndTheOriginalStays() {
    val original = picture()
    val item = import("Card.jpg", original, "image/jpeg")
    share(item, ShareOutput.PasswordPdf("open sesame 42"))
    val pdf = checkNotNull(ShareGrantStore.snapshotRawBytesForTesting())
    val text = String(pdf, Charsets.ISO_8859_1)
    assertTrue(text.startsWith("%PDF-2.0"))
    assertTrue(text.contains("/Encrypt"))
    // The JPEG marker and the drawing commands would both show in an unencrypted PDF.
    assertFalse(text.contains("JFIF"))
    assertFalse(text.contains("/Im0 Do"))
    assertArrayEquals(original, read(item))
    // Opened with other PDF readers when this is set.
    System.getenv("AEGIS_PDF_OUT")?.let { out ->
      File(out, "photo.pdf").writeBytes(pdf)
      val pages = listOf(Color.RED, Color.GREEN, Color.BLUE).map { JpegPage(picture(it), 300, 200) }
      File(out, "three.pdf").writeBytes(JpegPdfWriter.write(pages, PdfEncryption("~".repeat(127))))
    }
  }

  @Test
  fun onlyPasswordsEveryReaderUnderstandsAreAllowed() {
    assertTrue(PdfEncryption.isAllowed("abcd 123"))
    for (bad in listOf("", "short12", "pässword", "tab\tinside", "x".repeat(128))) assertFalse(bad, PdfEncryption.isAllowed(bad))
  }

  @Test
  fun unreadablePhotosAreNotSharedAsPdf() {
    val header = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    val vm = share(import("broken.png", header + ByteArray(50), "image/png"), ShareOutput.PasswordPdf("password1"))
    assertEquals(R.string.pdf_password_failed, vm.uiState.value.statusMessageRes)
    assertNull(ShareGrantStore.snapshotRawBytesForTesting())
  }

  @Test
  fun printingHandsOverTheContentOnceAndLockingWipesIt() {
    val item = import("Card.jpg", picture(), "image/jpeg")
    val vm = share(item, ShareOutput.Print)
    assertNull(ShareGrantStore.snapshotRawBytesForTesting())
    assertNotNull(checkNotNull(vm.takePrintContent()).use { it })
    assertNull(vm.takePrintContent())
    val locked = share(item, ShareOutput.Print)
    locked.clearOnLock()
    assertNull(locked.takePrintContent())
  }

  @Test
  fun everyLineOfANoteIsPrintedOnce() {
    fun pages(lines: Int, usable: Int, height: (Int) -> Int = { 10 }): List<IntRange> {
      val tops = (0..lines).runningFold(0) { sum, i -> sum + height(i) }
      return PageDrawing.pageLines(lines, usable, { tops[it] }, { tops[it + 1] })
    }
    assertEquals(listOf(0..9, 10..19, 20..24), pages(25, 100))
    assertEquals(listOf(0..0), pages(1, 100))
    // A line taller than the page still moves on instead of looping forever.
    assertEquals(listOf(0..0, 1..1, 2..3), pages(4, 100) { if (it == 1) 500 else 10 })
  }

  // Robolectric can't create PDF pages, so photos and notes are printed on a real phone instead.
  @Test
  fun printingWritesTheDocumentAndThenWipesIt() {
    val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    val attributes = PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4)
      .setResolution(PrintAttributes.Resolution("r", "r", 300, 300)).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build()
    val pdf = "%PDF-1.4 sample".toByteArray()
    for ((source, bytes) in listOf(PageSource.PDF to pdf.copyOf())) {
      val content = PrintContent(bytes, source)
      val adapter = VaultPrintAdapter(activity, content)
      val layout = PrintTestCallbacks.Layout()
      adapter.onLayout(null, attributes, CancellationSignal(), layout, null)
      assertEquals("document.pdf", layout.info.name)
      val file = File(root, "$source.pdf")
      val write = PrintTestCallbacks.Write()
      ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE).use {
        adapter.onWrite(arrayOf(PageRange.ALL_PAGES), it, CancellationSignal(), write)
        waitUntil { write.result != null }
      }
      assertEquals("$source", true, write.result)
      assertArrayEquals(pdf, file.readBytes())
      adapter.onFinish()
      waitUntil { content.use { true } == null }
      assertTrue(bytes.all { it == 0.toByte() })
    }
  }

  // Show one item only

  @Test
  fun showingOneItemHidesEverythingElseAndLeavingLocks() {
    val item = import("Passport.jpg", picture(), "image/jpeg")
    val bitmap = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888)
    var showing by mutableStateOf(false)
    var left = 0
    var locked = 0
    compose.setContent {
      ItemViewerScreen(
        uiState = ItemViewerUiState(item = item, content = ViewerContent.ImageContent(bitmap)),
        onNavigateBack = { left++ }, onLockVault = { locked++ }, onSelectPdfPage = {}, onEditNoteClick = {}, onRequestExport = {},
        onContinueExportWarning = {}, onExportPassphraseChange = {}, onToggleExportPassphraseVisibility = {},
        onSubmitExportReauth = {}, onDismissExportDialog = {}, onDismissExportStatus = {},
        photoIndex = 1, photoCount = 3, onSelectPhoto = { throw AssertionError("swiped") },
        isShowingOnly = showing, onStartShowingOnly = { showing = true },
      )
    }
    compose.onNodeWithText("2 of 3").assertIsDisplayed()
    compose.onNodeWithTag("viewer_more_menu_button").performClick()
    compose.onNodeWithTag("viewer_show_only_action").performClick()
    compose.onNodeWithText("Start").performClick()
    compose.onNodeWithTag("viewer_more_menu_button").assertDoesNotExist()
    compose.onNodeWithText("2 of 3").assertDoesNotExist()
    compose.onNodeWithText("Passport", substring = true).assertDoesNotExist()
    compose.onNodeWithContentDescription(app.getString(R.string.action_back)).performClick()
    compose.runOnIdle { assertEquals(0, left + locked) }
    compose.onNodeWithText("Finish and lock").performClick()
    compose.runOnIdle {
      assertEquals(0, left)
      assertEquals(1, locked)
    }
  }

  // Split recovery code

  @Test
  fun onlyThisVaultsRecoveryCodeIsSplit() {
    val binding = SessionBinding(session, repo)
    val vm = SplitRecoveryViewModel()
    vm.open()
    vm.updateInput(String(DefaultCryptoEngine().generateRecoveryCode()))
    vm.split(binding)
    waitUntil { vm.uiState.value.errorRes != null }
    assertTrue(vm.uiState.value.parts.isEmpty())
    vm.updateInput(recoveryCode)
    vm.split(binding)
    waitUntil { vm.uiState.value.parts.size == 3 }
    assertEquals("", vm.uiState.value.input)
    val parts = vm.uiState.value.parts
    vm.close()
    assertTrue(vm.uiState.value.parts.isEmpty())

    var joined: String? = null
    compose.setContent { CombineRecoveryPartsButton(enabled = true) { joined = it } }
    compose.onNodeWithTag("combine_open").performClick()
    compose.onNodeWithTag("combine_first").performTextInput(parts[2])
    compose.onNodeWithTag("combine_second").performTextInput(parts[2])
    compose.onNodeWithText("Join").performClick()
    compose.onNodeWithTag("combine_error").assertExists()
    compose.onNodeWithTag("combine_second").performTextInput("")
    compose.runOnIdle { assertNull(joined) }
    val code = (RecoveryCodeSplitter.combine(parts[2].toCharArray(), parts[0].toCharArray()) as RecoveryCodeSplitter.CombineResult.Code).chars
    VaultRepository(dir).unlockWithRecoveryCode(code).ok().lock()
  }

  // Photos while locked

  private fun relock(): VaultRepository {
    session.lock()
    repo = VaultRepository(dir)
    return repo
  }

  private fun unlock() {
    session = repo.unlockWithPassphrase(passphrase.toCharArray()).ok()
  }

  private fun waiting() = File(dir, SnapInbox.INBOX_DIR).listFiles().orEmpty().toList()

  @Test
  fun lockedPhotosAreUnreadableUntilTheVaultOpens() {
    val photo = picture()
    assertEquals(SnapResult.FAILED, repo.snapInbox.add(photo, 1L))
    assertTrue(repo.snapInbox.enable(session))
    assertTrue(relock().snapInbox.isEnabled())
    assertEquals(SnapResult.SAVED, repo.snapInbox.add(photo, 1_700_000_000_000))
    assertEquals(SnapResult.SAVED, repo.snapInbox.add(picture(Color.BLUE), 1_700_000_060_000))
    for (file in dir.walk().filter { it.isFile }) {
      val text = String(file.readBytes(), Charsets.ISO_8859_1)
      assertFalse(file.name, text.contains("JFIF"))
    }
    unlock()
    assertEquals(SnapImport(2, 0), repo.snapInbox.importAll(repo, session))
    assertTrue(waiting().isEmpty())
    val added = items().sortedBy { it.createdAtEpochMs }
    assertEquals(listOf(1_700_000_000_000, 1_700_000_060_000), added.map { it.createdAtEpochMs })
    assertArrayEquals(photo, read(added[0]))
    assertEquals(SnapImport(0, 0), repo.snapInbox.importAll(repo, session))
    assertEquals(2, items().size)
  }

  @Test
  fun damagedOrMovedPhotosAreKeptAndTheRestAreAdded() {
    repo.snapInbox.enable(session)
    repeat(3) { repo.snapInbox.add(picture(), it + 1L) }
    val files = waiting().sortedBy { it.name }
    files[0].writeBytes(files[0].readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
    // The name is part of what is protected, so a renamed file is refused too.
    val renamed = File(files[1].parentFile, "f".repeat(32))
    assertTrue(files[1].renameTo(renamed))
    assertEquals(SnapImport(1, 2), repo.snapInbox.importAll(repo, session))
    assertEquals(setOf(files[0], renamed), waiting().toSet())
    assertFalse(repo.snapInbox.disable())
    assertTrue(repo.snapInbox.isEnabled())
  }

  @Test
  fun aLockedSessionImportsNothingAndLosesNothing() {
    repo.snapInbox.enable(session)
    repo.snapInbox.add(picture(), 1L)
    val old = session
    relock()
    assertEquals(SnapImport(0, 1), repo.snapInbox.importAll(repo, old))
    unlock()
    assertEquals(SnapImport(1, 0), repo.snapInbox.importAll(repo, session))
  }

  @Test
  fun aSwappedPublicKeyIsRefused() {
    repo.snapInbox.enable(session)
    val key = File(dir, SnapInbox.KEY_FILE)
    val good = key.readBytes()
    key.writeBytes(good.copyOf().also { it[10] = (it[10] + 1).toByte() })
    assertFalse(repo.snapInbox.enable(session))
    repo.snapInbox.add(picture(), 1L)
    assertEquals(SnapImport(0, 1), repo.snapInbox.importAll(repo, session))
  }

  @Test
  fun theInboxHasALimitAndCanBeTurnedOff() {
    repo.snapInbox.enable(session)
    val key = File(dir, SnapInbox.KEY_FILE).readBytes()
    assertTrue(repo.snapInbox.enable(session))
    assertArrayEquals(key, File(dir, SnapInbox.KEY_FILE).readBytes())
    repeat(SnapInbox.MAX_WAITING) { assertEquals(SnapResult.SAVED, repo.snapInbox.add(byteArrayOf(1, 2, 3), 1L)) }
    assertEquals(SnapResult.FULL, repo.snapInbox.add(byteArrayOf(1), 1L))
    waiting().forEach { it.delete() }
    assertTrue(repo.snapInbox.disable())
    assertFalse(repo.snapInbox.isEnabled())
  }

  @Test
  fun photosKeepWorkingAfterThePassphraseChangesAndStayOutOfBackups() {
    repo.snapInbox.enable(session)
    repo.snapInbox.add(picture(), 1L)
    val out = ByteArrayOutputStream()
    val made = VaultBackupManager().createAndVerifyBackup(repo, session, { out }, { ByteArrayInputStream(out.toByteArray()) })
    assertTrue(made is BackupResult.Success)
    val target = File(root, "restored")
    val back = VaultBackupManager().restoreBackup(
      ByteArrayInputStream(out.toByteArray()), recoveryCode.toCharArray(), "silver cloud lake".toCharArray(), target,
    )
    assertTrue(back is BackupResult.Success)
    assertFalse(VaultRepository(target).snapInbox.isEnabled())
    repo.changePassphrase(passphrase.toCharArray(), "silver cloud lake".toCharArray()).ok()
    session.lock()
    session = repo.unlockWithPassphrase("silver cloud lake".toCharArray()).ok()
    assertEquals(SnapImport(1, 0), repo.snapInbox.importAll(repo, session))
  }

  @Test
  fun onlyTheLockedCameraWorksWithoutUnlocking() {
    assertFalse(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_SNAP))
    assertTrue(AegisRoute.isProtectedRoute(AegisRoute.ROUTE_LOGIN))
  }
}

package com.aegisvault.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.platform.OriginalRemover
import com.aegisvault.app.share.ShareGrantStore
import com.aegisvault.app.ui.components.BackupReminderRow
import com.aegisvault.app.ui.components.ImportBatchDialog
import com.aegisvault.app.ui.components.PassphraseSuggestButton
import com.aegisvault.app.ui.model.CropRect
import com.aegisvault.app.ui.screens.HideDetailsActions
import com.aegisvault.app.ui.screens.HideDetailsScreen
import com.aegisvault.app.ui.viewer.PhotoCopyEdit
import com.aegisvault.app.ui.viewer.PhotoCopyMaker
import com.aegisvault.app.ui.viewmodel.ImportBatchState
import com.aegisvault.app.ui.viewmodel.ImportFileProgress
import com.aegisvault.app.ui.viewmodel.ImportFileStatus
import com.aegisvault.app.ui.viewmodel.ShareFlowViewModel
import com.aegisvault.app.ui.viewmodel.VaultDashboardViewModel
import com.aegisvault.app.vault.BackupRecord
import com.aegisvault.app.vault.BackupRecordStore
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.FileSignatureValidator
import com.aegisvault.app.vault.PassphraseStrength
import com.aegisvault.app.vault.PassphraseValidationResult
import com.aegisvault.app.vault.PassphraseValidator
import com.aegisvault.app.vault.PassphraseWords
import com.aegisvault.app.vault.SupportedImportType
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.setFavourite
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class EverydayFeaturesTest {
  @get:Rule
  val compose = createComposeRule()

  private val app = ApplicationProvider.getApplicationContext<Application>()
  private val passphrase = "amber falcon quartz lumen"
  private lateinit var root: File
  private lateinit var repo: VaultRepository
  private lateinit var session: VaultSession

  @Before
  fun setUp() {
    root = File(app.cacheDir, "everyday-${System.nanoTime()}").apply { mkdirs() }
    openVault("vault").let { (r, s) -> repo = r; session = s }
  }

  @After
  fun tearDown() {
    ShareGrantStore.endGrant(null)
    session.lock()
    root.deleteRecursively()
  }

  private fun <T> VaultOperationResult<T>.ok(): T = (this as VaultOperationResult.Success<T>).value

  private fun openVault(name: String): Pair<VaultRepository, VaultSession> {
    val r = VaultRepository(File(root, name))
    return r to r.commitPreparedVault(r.prepareVault(passphrase.toCharArray(), SecurityMode.STANDARD).ok()).ok()
  }

  private fun import(name: String, bytes: ByteArray, mime: String): VaultItemMetadata =
    repo.importDocumentStream(session, ByteArrayInputStream(bytes), name, mime).ok()

  private fun items() = repo.listDashboardItems(session).ok()

  private fun waitUntil(condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 20_000
    while (!condition()) {
      assertTrue("Timed out", System.currentTimeMillis() < end)
      shadowOf(Looper.getMainLooper()).idle()
      Thread.sleep(10)
    }
  }

  // Passphrase suggestions

  @Test
  fun suggestedPassphrasesAreStrongAndRandom() {
    val words = PassphraseWords.WORDS
    assertTrue(words.size >= 900)
    assertEquals(words.size, words.toSet().size)
    assertTrue(words.all { word -> word.length in 4..10 && word.all { it in 'a'..'z' } })
    val many = List(200) { PassphraseWords.suggest() }
    assertEquals(200, many.toSet().size)
    for (suggestion in many) {
      assertEquals(5, suggestion.split(" ").size)
      assertEquals(PassphraseValidationResult.Valid(PassphraseStrength.STRONG), PassphraseValidator.validate(suggestion))
    }
  }

  @Test
  fun suggestButtonHandsOverExactlyTheWordsShown() {
    var used: String? = null
    compose.setContent { PassphraseSuggestButton { used = it } }
    compose.onNodeWithTag("passphrase_suggest_button").performClick()
    assertNull(used)
    compose.onNodeWithTag("passphrase_suggest_use").performClick()
    assertEquals(5, checkNotNull(used).split(" ").size)
  }

  // HEIC photos

  private fun ftyp(major: String, vararg brands: String): ByteArray =
    ByteBuffer.allocate(16 + brands.size * 4 + 8)
      .putInt(16 + brands.size * 4).put("ftyp".toByteArray()).put(major.toByteArray()).putInt(0)
      .apply { brands.forEach { put(it.toByteArray()) } }.array()

  private fun detect(bytes: ByteArray, mime: String?) = FileSignatureValidator.verify(bytes, bytes.size, mime)

  @Test
  fun heicPhotosAreRecognisedByTheirContent() {
    val iphone = ftyp("heic", "mif1", "MiHE", "miaf", "heic")
    for (mime in listOf("image/heic", "image/heif", "application/octet-stream", null)) {
      assertEquals(SupportedImportType.HEIC, detect(iphone, mime))
    }
    assertEquals(SupportedImportType.HEIC, detect(ftyp("mif1", "mif1", "heic"), "image/heif"))
    assertNull(detect(iphone, "video/mp4"))
    assertNull(detect(iphone, "image/jpeg"))
    assertNull(detect(ftyp("mif1", "mif1", "avif"), "image/heif"))
    assertNull(detect(ftyp("mif1", "mif1"), "image/heif"))
    assertNull(detect(ftyp("avif", "avif", "mif1"), "image/avif"))
    assertNull(detect("just some text".toByteArray(), "image/heic"))
    assertNull(detect(ftyp("mp42", "isom", "mp42"), "image/heic"))
  }

  @Test
  fun heicIsStoredUnchanged() {
    val bytes = ftyp("heic", "mif1", "heic") + ByteArray(5_000) { (it * 3).toByte() }
    val item = import("IMG_1.HEIC", bytes, "image/heif")
    assertEquals("image/heic", item.mimeType)
    assertArrayEquals(bytes, repo.readDecryptedItemBytes(session, item).ok())
  }

  // Backup reminder

  private fun backUp(at: Long, skipDamaged: Boolean = false): BackupResult<*> {
    val out = ByteArrayOutputStream()
    return VaultBackupManager().createAndVerifyBackup(
      repo, session, { out }, { ByteArrayInputStream(out.toByteArray()) }, nowEpochMs = at, skipDamagedItems = skipDamaged,
    )
  }

  private fun record() = BackupRecordStore().load(session, repo.vaultDirForBackup())

  private fun missing() = checkNotNull(record()).countNotBackedUp(items().map { it.metadata })

  @Test
  fun reminderCountsOnlyWhatTheLastBackupIsMissing() {
    val first = import("a.txt", "one".toByteArray(), "text/plain")
    assertNull(record())
    assertTrue(backUp(at = 5_000L) is BackupResult.Success)
    assertEquals(5_000L, checkNotNull(record()).createdAtEpochMs)
    assertEquals(0, missing())

    repo.setFavourite(session, setOf(first.objectFileName()), true).ok()
    assertEquals(0, missing())
    import("b.txt", "two".toByteArray(), "text/plain")
    import("c.txt", "three".toByteArray(), "text/plain")
    assertEquals(2, missing())
    assertTrue(backUp(at = 6_000L) is BackupResult.Success)
    assertEquals(0, missing())
  }

  @Test
  fun incompleteBackupOrDamagedRecordNeverSaysEverythingIsSafe() {
    val broken = import("a.txt", "one".toByteArray(), "text/plain")
    import("b.txt", "two".toByteArray(), "text/plain")
    File(repo.objectsDirForTest(), broken.objectFileName()).let { it.writeBytes(it.readBytes().copyOf(20)) }
    assertTrue(backUp(at = 5_000L, skipDamaged = true) is BackupResult.Success)
    assertNull(record())

    val dir = repo.vaultDirForBackup()
    assertTrue(BackupRecordStore().save(session, dir, items().map { it.metadata }, 7_000L))
    assertNotNull(record())
    val file = File(dir, VaultConstants.BACKUP_RECORD_FILE_NAME)
    val (otherRepo, otherSession) = openVault("other")
    file.copyTo(File(otherRepo.vaultDirForBackup(), file.name))
    assertNull(BackupRecordStore().load(otherSession, otherRepo.vaultDirForBackup()))
    otherSession.lock()
    file.writeBytes(file.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
    assertNull(record())
  }

  @Test
  fun homeRowTellsHowManyItemsAreMissing() {
    import("a.txt", "one".toByteArray(), "text/plain")
    import("b.txt", "two".toByteArray(), "text/plain")
    val shown: List<DashboardVaultItem> = items()
    val nineDaysAgo = System.currentTimeMillis() - 9L * 24 * 60 * 60 * 1000
    var opened = 0
    compose.setContent {
      BackupReminderRow(shown, BackupRecord(nineDaysAgo, setOf(BackupRecord.markOf(shown[0].metadata)))) { opened++ }
    }
    compose.onNodeWithText("1 item was added or changed since your last backup, made 9 days ago.").assertIsDisplayed().performClick()
    assertEquals(1, opened)
  }

  // Hiding details

  private fun photo(): ByteArray {
    val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
    return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
  }

  private fun assertHidden(jpeg: ByteArray) {
    assertEquals(0xFFD8, ByteBuffer.wrap(jpeg).short.toInt() and 0xFFFF)
    val copy = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
    assertEquals(200, copy.width)
    for (x in 52..98 step 2) for (y in 27..48) {
      val pixel = copy.getPixel(x, y)
      assertTrue("Pixel $x,$y is still visible", Color.red(pixel) < 45 && Color.green(pixel) < 45 && Color.blue(pixel) < 45)
    }
    assertTrue(Color.red(copy.getPixel(180, 90)) > 200)
  }

  private val edit = PhotoCopyEdit(listOf(CropRect(0.25f, 0.25f, 0.5f, 0.5f)), "")

  @Test
  fun hiddenPartsAreReallyBlackInTheCopy() {
    val original = photo()
    val before = original.copyOf()
    assertHidden(checkNotNull(PhotoCopyMaker.make(original, edit)))
    assertArrayEquals(before, original)
    assertHidden(checkNotNull(PhotoCopyMaker.make(original, edit.copy(watermark = ""))))
    val plain = checkNotNull(PhotoCopyMaker.make(original, PhotoCopyEdit(emptyList(), "")))
    val marked = checkNotNull(PhotoCopyMaker.make(original, PhotoCopyEdit(emptyList(), "For SIM purchase only")))
    fun pixels(jpeg: ByteArray) = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).let { b ->
      IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }.count { Color.green(it) > 60 }
    }
    assertEquals(0, pixels(plain))
    assertNotEquals(0, pixels(marked))
    assertNull(PhotoCopyMaker.make("not a photo".toByteArray(), edit))
  }

  @Test
  fun aDraggedBoxReachesTheFinger() {
    val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
    val boxes = mutableListOf<CropRect>()
    compose.setContent {
      HideDetailsScreen(bitmap, PhotoCopyEdit(emptyList(), ""), HideDetailsActions(onAddBox = { boxes += it }), onLockVault = {})
    }
    compose.onNodeWithTag("hide_details_canvas").performTouchInput {
      val side = minOf(width, height).toFloat()
      val from = Offset((width - side) / 2, (height - side) / 2)
      down(from + Offset(side * 0.8f, side * 0.6f))
      moveTo(from + Offset(side * 0.4f, side * 0.4f))
      moveTo(from + Offset(side * 0.2f, side * 0.1f))
      up()
    }
    val box = boxes.single()
    assertEquals(0.2f, box.left, 0.01f)
    assertEquals(0.1f, box.top, 0.01f)
    assertEquals(0.8f, box.right, 0.01f)
    assertEquals(0.6f, box.bottom, 0.01f)
  }

  private fun share(item: VaultItemMetadata, edit: PhotoCopyEdit?): ShareFlowViewModel {
    val vm = ShareFlowViewModel()
    var ready = false
    vm.requestShare(item, repo, session, UnlockBackoffTracker { 0L }, "Blackbox", canOfferBiometric = false, edit = edit)
    vm.proceedToReauth()
    vm.updatePassphrase(passphrase)
    vm.verifyPassphraseAndShare(ShareGrantStore.providerAuthority(app), app) { ready = true }
    waitUntil { ready || vm.uiState.value.statusMessageRes != null }
    return vm
  }

  @Test
  fun onlyTheEditedCopyIsShared() {
    val original = photo()
    val item = import("Card 1234 5678.png", original, "image/png")
    share(item, edit)
    assertHidden(checkNotNull(ShareGrantStore.snapshotRawBytesForTesting()))
    assertArrayEquals(original, repo.readDecryptedItemBytes(session, item).ok())
    // The edit must not leak into the next, ordinary share.
    share(item, null)
    assertArrayEquals(original, ShareGrantStore.snapshotRawBytesForTesting())
  }

  @Test
  fun nothingIsSharedWhenTheCopyCannotBeMade() {
    val header = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    val item = import("broken.png", header + ByteArray(50), "image/png")
    val vm = share(item, edit)
    assertEquals(R.string.share_error_copy, vm.uiState.value.statusMessageRes)
    assertFalse(ShareGrantStore.isGrantActive.value)
    assertNull(ShareGrantStore.snapshotRawBytesForTesting())
  }

  // Removing originals

  private class Import(val vm: VaultDashboardViewModel, val files: List<File>)

  private fun importOriginals(offer: Boolean = true, delete: (File) -> Boolean = { it.delete() }): Import {
    val files = listOf("one", "two").map { File(root, "$it.txt").apply { writeText("content of $it") } }
    val vm = VaultDashboardViewModel(OriginalRemover { _, uri -> delete(File(checkNotNull(uri.path))) })
    vm.startImport(files.map { Uri.fromFile(it) }, app.contentResolver, repo, session, offerRemovingOriginals = offer)
    waitUntil { vm.uiState.value.importBatch?.isCompleted == true }
    assertEquals(2, vm.uiState.value.importBatch!!.importedCount)
    assertTrue("Importing alone must not delete anything", files.all { it.exists() })
    return Import(vm, files)
  }

  private fun remove(vm: VaultDashboardViewModel): Pair<Int, Int> {
    vm.removeOriginals(app.contentResolver, repo, session)
    waitUntil { vm.uiState.value.importBatch?.removal?.isRunning == false }
    return vm.uiState.value.importBatch!!.removal!!.let { it.removedCount to it.keptCount }
  }

  @Test
  fun originalsAreRemovedOnlyAfterTheVaultCopyMatches() {
    val done = importOriginals()
    assertEquals(2, done.vm.uiState.value.importBatch!!.removableCount)
    assertEquals(2 to 0, remove(done.vm))
    assertTrue(done.files.none { it.exists() })
    assertEquals(
      setOf("content of one", "content of two"),
      items().map { String(repo.readDecryptedItemBytes(session, it.metadata).ok()) }.toSet(),
    )
  }

  @Test
  fun anOriginalThatChangedAfterImportIsKept() {
    val done = importOriginals()
    done.files[0].appendText("!")
    done.files[1].writeText("content of twO")
    assertEquals(0 to 2, remove(done.vm))
    assertTrue(done.files.all { it.exists() })
  }

  @Test
  fun anOriginalIsKeptWhenItsVaultCopyIsDamagedOrGone() {
    val done = importOriginals()
    val one = items().map { it.metadata }.single {
      String(repo.readDecryptedItemBytes(session, it).ok()) == "content of one"
    }
    File(repo.objectsDirForTest(), one.objectFileName()).let { file ->
      file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
    }
    assertEquals(1 to 1, remove(done.vm))
    assertTrue(done.files[0].exists())
    assertFalse(done.files[1].exists())
  }

  @Test
  fun aFailedDeleteIsReportedAsStillOnThePhone() {
    var calls = 0
    val done = importOriginals { if (calls++ == 0) false else throw SecurityException("not allowed") }
    assertEquals(0 to 2, remove(done.vm))
    assertEquals(2, calls)
    assertTrue(done.files.all { it.exists() })
  }

  @Test
  fun originalsAreNotTouchedWithoutAnOfferOrAfterLocking() {
    val shared = importOriginals(offer = false)
    assertEquals(0, shared.vm.uiState.value.importBatch!!.removableCount)
    shared.vm.removeOriginals(app.contentResolver, repo, session)
    assertNull(shared.vm.uiState.value.importBatch!!.removal)

    val locked = importOriginals()
    session.lock()
    locked.vm.removeOriginals(app.contentResolver, repo, session)
    shadowOf(Looper.getMainLooper()).idle()
    assertTrue(locked.files.all { it.exists() })
  }

  @Test
  fun removingAsksASecondTime() {
    var removed = 0
    val batch = ImportBatchState(
      isCompleted = true,
      files = listOf(ImportFileProgress(0, "one.jpg", status = ImportFileStatus.IMPORTED)),
      removableCount = 1,
    )
    compose.setContent { ImportBatchDialog(batch, onCancel = {}, onDismiss = {}, onRemoveOriginals = { removed++ }) }
    compose.onNodeWithTag("import_remove_originals_button").performClick()
    compose.onNodeWithTag("originals_keep_button").performClick()
    assertEquals(0, removed)
    compose.onNodeWithTag("import_remove_originals_button").performClick()
    assertEquals(0, removed)
    compose.onNodeWithTag("originals_confirm_button").performClick()
    assertEquals(1, removed)
  }
}

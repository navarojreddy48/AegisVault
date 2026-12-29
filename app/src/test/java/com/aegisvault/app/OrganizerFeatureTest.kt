package com.aegisvault.app

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.platform.IncomingShareParser
import com.aegisvault.app.ui.components.OrganizerActions
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.screens.CategoryScreen
import com.aegisvault.app.ui.screens.daysLeftInTrash
import com.aegisvault.app.ui.viewmodel.DashboardContentState
import com.aegisvault.app.ui.viewmodel.ItemFilter
import com.aegisvault.app.ui.viewmodel.OrganizerDialog
import com.aegisvault.app.ui.viewmodel.OrganizerUiState
import com.aegisvault.app.ui.viewmodel.OrganizerViewModel
import com.aegisvault.app.ui.viewmodel.VaultDashboardUiState
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.JpegPage
import com.aegisvault.app.vault.JpegPdfWriter
import com.aegisvault.app.vault.SessionBinding
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.moveToTrash
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrganizerFeatureTest {
  @get:Rule
  val compose = createComposeRule()

  private lateinit var root: File
  private lateinit var repo: VaultRepository
  private lateinit var session: VaultSession
  private lateinit var binding: SessionBinding

  private fun <T> VaultOperationResult<T>.ok(): T = (this as VaultOperationResult.Success<T>).value

  @Before
  fun setUp() {
    root = Files.createTempDirectory("aegis-organizer-ui").toFile()
    repo = VaultRepository(File(root, "vault"))
    session = repo.createStandardVault("maple river stone".toCharArray()).ok().session
    binding = SessionBinding(session, repo)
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

  private fun jpeg(width: Int, height: Int): ByteArray {
    val out = ByteArrayOutputStream()
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366CC.toInt()) }
      .compress(Bitmap.CompressFormat.JPEG, 90, out)
    return out.toByteArray()
  }

  @Test
  fun incomingShareAcceptsOnlyForeignContentUris() {
    val own = "com.aegisvault.app.share"
    fun send(uri: String) = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Uri.parse(uri))
    assertEquals(1, IncomingShareParser.parse(send("content://media/1"), own)!!.uris.size)
    assertNull(IncomingShareParser.parse(send("file:///data/data/com.aegisvault.app/files/vault/header"), own))
    assertNull(IncomingShareParser.parse(send("content://$own/token"), own))
    assertNull(IncomingShareParser.parse(send("content://0@$own/token"), own))
    assertNull(IncomingShareParser.parse(Intent(Intent.ACTION_MAIN), own))
    assertNull(IncomingShareParser.parse(Intent(Intent.ACTION_SEND), own))
    val history = send("content://media/1").addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
    assertNull(IncomingShareParser.parse(history, own))
    val text = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "hello")
    assertEquals("hello", IncomingShareParser.parse(text, own)!!.text)
    val many = Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(
      Intent.EXTRA_STREAM,
      arrayListOf(Uri.parse("content://a/1"), Uri.parse("file:///x"), Uri.parse("content://a/2")),
    )
    assertEquals(2, IncomingShareParser.parse(many, own)!!.uris.size)
  }

  @Test
  fun pdfKeepsJpegBytesAndHasCorrectOffsets() {
    val page = jpeg(40, 60)
    val pdf = JpegPdfWriter.write(listOf(JpegPage(page, 40, 60), JpegPage(page, 40, 60)))
    val text = pdf.toString(Charsets.ISO_8859_1)
    assertTrue(text.startsWith("%PDF-1.4") && text.endsWith("%%EOF\n"))
    assertTrue(text.contains(page.toString(Charsets.ISO_8859_1)))
    val xref = text.substringAfter("startxref\n").substringBefore("\n").toInt()
    assertTrue(text.startsWith("xref", xref))
    val offsets = text.substring(xref).lines().drop(3).take(8).map { it.take(10).toInt() }
    offsets.forEachIndexed { i, offset -> assertTrue(text.startsWith("${i + 1} 0 obj", offset)) }
    System.getenv("AEGIS_PDF_OUT")?.let { File(it).writeBytes(pdf) }
  }

  @Test
  fun previewIsMadeSavedEncryptedAndClearedOnLock() {
    val saved = repo.addItemFromMemory(session, jpeg(900, 600), "p.jpg", VaultItemType.IMAGE, "image/jpeg", 1, 1).ok()
    val item = repo.listDashboardItems(session).ok().single()
    val vm = OrganizerViewModel()
    kotlinx.coroutines.runBlocking { vm.loadThumbnail(binding, item) }
    val shown = vm.uiState.value.thumbnails.getValue(saved.objectFileName())
    assertEquals(256, shown.width)
    assertNotNull(repo.readThumbnail(session, saved))
    val onDisk = repo.thumbnailFileForTest(saved.objectFileName()).readBytes()
    assertFalse(onDisk[0] == 0xFF.toByte() && onDisk[1] == 0xD8.toByte())
    vm.clearOnLock()
    assertTrue(vm.uiState.value.thumbnails.isEmpty())
  }

  @Test
  fun moveToVaultNeedsTheOtherPassphraseAndLocksItAgain() {
    val other = VaultRepository(File(root, "vault2"))
    val pass = "silver cloud lake"
    other.createStandardVault(pass.toCharArray()).ok().session.lock()
    val id = repo.saveNote(session, null, "Secret", "body".toByteArray()).ok().objectFileName()
    val tracker = UnlockBackoffTracker { 0L }
    val vm = OrganizerViewModel()
    var changed = 0
    fun attempt(typed: String) {
      vm.openDialog(OrganizerDialog.MoveToVault(setOf(id)))
      vm.updateInput(typed)
      vm.moveToVault(binding, setOf(id), other, tracker, "Fortress", {}, { changed++ })
      waitUntil { !vm.uiState.value.isBusy }
    }
    attempt("wrong passphrase")
    assertEquals(1, tracker.failedAttempts)
    assertEquals(R.string.passphrase_check_error, vm.uiState.value.inputErrorRes)
    assertEquals(1, repo.listDashboardItems(session).ok().size)
    attempt(pass)
    waitUntil { changed == 1 }
    assertTrue(repo.listDashboardItems(session).ok().isEmpty())
    val check = other.unlockWithPassphrase(pass.toCharArray()).ok()
    val moved = other.listDashboardItems(check).ok().single()
    assertArrayEquals("body".toByteArray(), other.readDecryptedItemBytes(check, moved.metadata).ok())
    check.lock()
  }

  @Test
  fun noteTextSearchAndLock() {
    val id = repo.saveNote(session, null, "Title", "find the needle here".toByteArray()).ok().objectFileName()
    val vm = OrganizerViewModel()
    vm.searchNotes(binding, "needle")
    assertTrue(vm.uiState.value.isSearchingNotes)
    waitUntil {
      shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
      !vm.uiState.value.isSearchingNotes
    }
    assertEquals(setOf(id), vm.uiState.value.contentMatchIds)
    val items = repo.listDashboardItems(session).ok()
    val ui = VaultDashboardUiState(searchQuery = "needle", contentState = DashboardContentState.Ready(items))
    assertTrue(ui.searchResults().isEmpty())
    assertEquals(1, ui.searchResults(setOf(id)).size)
    vm.clearOnLock()
    assertTrue(vm.uiState.value.contentMatchIds.isEmpty())
  }

  @Test
  fun longPressSelectsAndSelectionBarOpensTrashDialog() {
    val a = repo.saveNote(session, null, "One", "1".toByteArray()).ok().objectFileName()
    repo.saveNote(session, null, "Two", "2".toByteArray()).ok()
    val items = repo.listDashboardItems(session).ok()
    val vm = OrganizerViewModel()
    val actions = object : OrganizerActions {
      override fun setHomeFilter(filter: ItemFilter) = vm.setHomeFilter(filter)
      override fun setCategoryFilter(filter: ItemFilter) = vm.setCategoryFilter(filter)
      override fun toggleSelected(id: String) = vm.toggleSelected(id)
      override fun select(ids: Set<String>) = vm.select(ids)
      override fun clearSelection() = vm.clearSelection()
      override fun setFavourite(ids: Set<String>, favourite: Boolean) = Unit
      override fun setPinned(ids: Set<String>, pinned: Boolean) = Unit
      override fun openDialog(dialog: OrganizerDialog) = vm.openDialog(dialog)
      override fun openTrash() = Unit
      override fun openCamera() = Unit
      override fun dismissMessage() = vm.dismissMessage()
      override fun markNoticesSeen() = vm.markNoticesSeen()
      override fun dismissNotice(index: Int) = vm.dismissNotice(index)
      override suspend fun loadThumbnail(item: DashboardVaultItem) = Unit
    }
    var opened = 0
    compose.setContent {
      val state: OrganizerUiState = androidx.compose.runtime.produceState(OrganizerUiState()) {
        vm.uiState.collect { value = it }
      }.value
      CategoryScreen(
        category = VaultCategory.NOTES,
        uiState = VaultDashboardUiState(contentState = DashboardContentState.Ready(items)),
        organizer = state,
        organizerActions = actions,
        onNavigateBack = {}, onSelectSortOrder = {}, onAddClick = {}, onCancelImport = {},
        onDismissImportSummary = {}, onRetryLoad = {}, onDismissBannerError = {}, onRequestRename = {},
        onRenameInputChange = {}, onConfirmRename = {}, onDismissRename = {}, onRequestDelete = {},
        onConfirmDelete = {}, onDismissDelete = {}, onDamagedItemClick = {}, onDismissDamagedDialog = {},
        onOpenItem = { opened++ }, onLockVault = {},
      )
    }
    compose.onNodeWithTag("vault_item_card_$a").performTouchInput { longClick() }
    compose.onNodeWithTag("selection_count").assertIsDisplayed()
    compose.onAllNodesWithTag("category_add_fab").assertCountEquals(0)
    val b = items.first { it.id != a }.id
    compose.onNodeWithTag("vault_item_card_$b").performClick()
    assertEquals(setOf(a, b), vm.uiState.value.selection)
    assertEquals(0, opened)
    compose.onNodeWithTag("selection_trash").performClick()
    assertEquals(OrganizerDialog.TrashItems(setOf(a, b)), vm.uiState.value.dialog)
  }

  @Test
  fun trashRefreshNeverDeletesOldItems() {
    val id = repo.saveNote(session, null, "Old", "1".toByteArray()).ok().objectFileName()
    repo.moveToTrash(session, setOf(id), nowEpochMs = 1L).ok()
    val vm = OrganizerViewModel()
    vm.refresh(binding)
    waitUntil { vm.uiState.value.trash.isNotEmpty() }
    assertEquals(listOf(id), vm.uiState.value.trash.map { it.id })
    assertEquals(setOf(id), repo.listTrashedItems(session).ok().map { it.id }.toSet())
    assertEquals(30, daysLeftInTrash(1_000L, 1_000L))
    assertEquals(1, daysLeftInTrash(0L, VaultConstants.TRASH_RETENTION_MS - 1L))
    assertEquals(0, daysLeftInTrash(0L, VaultConstants.TRASH_RETENTION_MS + 1L))
  }
}

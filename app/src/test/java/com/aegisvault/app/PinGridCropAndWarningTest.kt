package com.aegisvault.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.ui.components.AutoLockWarningDialog
import com.aegisvault.app.ui.components.ItemDetailsDialog
import com.aegisvault.app.ui.components.OrganizerActions
import com.aegisvault.app.ui.model.CropGrab
import com.aegisvault.app.ui.model.CropRect
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.screens.CategoryScreen
import com.aegisvault.app.ui.screens.ItemViewerScreen
import com.aegisvault.app.ui.screens.PageEditorActions
import com.aegisvault.app.ui.screens.PageEditorScreen
import com.aegisvault.app.ui.viewmodel.CameraCaptureViewModel
import com.aegisvault.app.ui.viewmodel.DashboardContentState
import com.aegisvault.app.ui.viewmodel.ItemFilter
import com.aegisvault.app.ui.viewmodel.ItemViewerUiState
import com.aegisvault.app.ui.viewmodel.OrganizerDialog
import com.aegisvault.app.ui.viewmodel.OrganizerUiState
import com.aegisvault.app.ui.viewmodel.OrganizerViewModel
import com.aegisvault.app.ui.viewmodel.VaultDashboardUiState
import com.aegisvault.app.ui.viewmodel.VaultSortOrder
import com.aegisvault.app.ui.viewmodel.ViewerContent
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.SessionBinding
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultIndex
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSessionManager
import com.aegisvault.app.vault.moveItemsToVault
import com.aegisvault.app.vault.setFavourite
import com.aegisvault.app.vault.setPinned
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PinGridCropAndWarningTest {
  @get:Rule
  val compose = createComposeRule()

  private lateinit var root: File
  private lateinit var repo: VaultRepository
  private lateinit var session: VaultSession
  private lateinit var recoveryCode: CharArray

  private fun <T> VaultOperationResult<T>.ok(): T = (this as VaultOperationResult.Success<T>).value

  @Before
  fun setUp() {
    root = Files.createTempDirectory("aegis-pin-grid").toFile()
    repo = VaultRepository(File(root, "vault"))
    val created = repo.createStandardVault("maple river stone".toCharArray()).ok()
    session = created.session
    recoveryCode = created.recoveryCodeChars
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

  private fun note(title: String) = repo.saveNote(session, null, title, "x".toByteArray()).ok().objectFileName()

  private fun items() = repo.listDashboardItems(session).ok()

  // ---- Pinning ----

  @Test
  fun pinsUseVersion3OnlyWhileNeededAndSurviveEditsBackupAndMove() {
    val a = note("A")
    note("B")
    repo.setFavourite(session, setOf(a), true).ok()
    val version2 = repo.loadIndex(session).ok().encode()
    assertEquals(2, version2[7].toInt())
    // A pin flag inside a version 2 list is not valid there. Item A is first: find its flag byte.
    val flagAt = version2.indices.first { i ->
      version2[i] == 1.toByte() && i + 9 <= version2.size && i > 4 &&
        VaultIndex.decode(version2.copyOf().also { it[i] = 0 }).let {
          it is CryptoResult.Success && it.value.items.none { item -> item.isFavourite }
        }
    }
    assertTrue(VaultIndex.decode(version2.copyOf().also { it[flagAt] = 3 }) is CryptoResult.Failure)

    repo.setPinned(session, setOf(a), true).ok()
    val version3 = repo.loadIndex(session).ok().encode()
    assertEquals(3, version3[7].toInt())
    val decoded = (VaultIndex.decode(version3) as CryptoResult.Success).value.items.first { it.objectFileName() == a }
    assertTrue(decoded.isPinned && decoded.isFavourite)
    assertTrue(VaultIndex.decode(version3.copyOf().also { it[flagAt] = 4 }) is CryptoResult.Failure)
    for (n in version3.indices) assertTrue(VaultIndex.decode(version3.copyOf(n)) is CryptoResult.Failure)

    // Saving a note again gives it a new ID but keeps the pin.
    val edited = repo.saveNote(session, a, "A2", "y".toByteArray()).ok()
    assertTrue(items().first { it.id == edited.objectFileName() }.metadata.isPinned)

    val out = ByteArrayOutputStream()
    val manager = VaultBackupManager()
    val backup = manager.createAndVerifyBackup(
      repository = repo,
      session = session,
      outputStreamProvider = { out },
      verifyInputStreamProvider = { ByteArrayInputStream(out.toByteArray()) },
    )
    assertTrue(backup is BackupResult.Success)
    val restoredDir = File(root, "restored")
    val restored = manager.restoreBackup(
      input = ByteArrayInputStream(out.toByteArray()),
      recoveryCodeInput = recoveryCode,
      newPassphrase = "silver cloud lake".toCharArray(),
      targetVaultDir = restoredDir,
    )
    assertTrue(restored is BackupResult.Success)
    val restoredRepo = VaultRepository(restoredDir)
    val restoredSession = restoredRepo.unlockWithPassphrase("silver cloud lake".toCharArray()).ok()
    assertEquals(listOf("A2"), restoredRepo.listDashboardItems(restoredSession).ok().filter { it.metadata.isPinned }.map { it.metadata.name })
    restoredSession.lock()

    val other = VaultRepository(File(root, "vault2"))
    val otherSession = other.createStandardVault("green hill river".toCharArray()).ok().session
    repo.moveItemsToVault(session, listOf(edited.objectFileName()), other, otherSession, { false })
    assertTrue(other.listDashboardItems(otherSession).ok().single().metadata.isPinned)
    otherSession.lock()
    assertEquals(1, repo.loadIndex(session).ok().encode()[7].toInt())
  }

  @Test
  fun pinnedItemsComeFirstInEveryOrder() {
    listOf("A", "B", "C").forEach { note(it) }
    repo.setPinned(session, items().filter { it.metadata.name == "C" }.map { it.id }.toSet(), true).ok()
    for (order in VaultSortOrder.entries) {
      val sorted = VaultDashboardUiState.sortItems(items(), order, emptyMap()).map { it.metadata.name }
      assertEquals("C", sorted.first())
      assertEquals(3, sorted.size)
    }
    assertEquals(listOf("C", "A", "B"), VaultDashboardUiState.sortItems(items(), VaultSortOrder.NAME, emptyMap()).map { it.metadata.name })
  }

  // ---- Details, grid, and swiping ----

  @Test
  fun detailsShowEverythingInOnePlace() {
    val item = repo.addItemFromMemory(session, ByteArray(2048), "ID card.jpg", VaultItemType.IMAGE, "image/jpeg", 1_760_000_000_000L, 1_760_000_000_000L).ok()
      .withDetails(folder = "Family")
    var closed = false
    compose.setContent { ItemDetailsDialog(item) { closed = true } }
    compose.onNodeWithText("ID card.jpg").assertIsDisplayed()
    compose.onNodeWithText("Family").assertIsDisplayed()
    compose.onNodeWithText("Added").assertIsDisplayed()
    compose.onNodeWithText("Size").assertIsDisplayed()
    compose.onNodeWithTag("item_details_close").performClick()
    assertTrue(closed)
  }

  @Test
  fun photoGridOpensSelectsAndSwitchesToList() {
    repeat(4) {
      repo.addItemFromMemory(session, ByteArray(10), "p$it.jpg", VaultItemType.IMAGE, "image/jpeg", 1L + it, 1L + it).ok()
    }
    val photos = items()
    val vm = OrganizerViewModel()
    val actions = object : OrganizerActions {
      override fun setHomeFilter(filter: ItemFilter) = Unit
      override fun setCategoryFilter(filter: ItemFilter) = Unit
      override fun toggleSelected(id: String) = vm.toggleSelected(id)
      override fun select(ids: Set<String>) = vm.select(ids)
      override fun clearSelection() = vm.clearSelection()
      override fun setFavourite(ids: Set<String>, favourite: Boolean) = Unit
      override fun setPinned(ids: Set<String>, pinned: Boolean) { lastPinned = ids to pinned }
      override fun openDialog(dialog: OrganizerDialog) = vm.openDialog(dialog)
      override fun openTrash() = Unit
      override fun openCamera() = Unit
      override fun dismissMessage() = Unit
      override fun markNoticesSeen() = Unit
      override fun dismissNotice(index: Int) = Unit
      override suspend fun loadThumbnail(item: DashboardVaultItem) = Unit
    }
    var grid by mutableStateOf(true)
    var opened: String? = null
    compose.setContent {
      val state = androidx.compose.runtime.produceState(OrganizerUiState()) { vm.uiState.collect { value = it } }.value
      CategoryScreen(
        category = VaultCategory.IMAGES,
        uiState = VaultDashboardUiState(contentState = DashboardContentState.Ready(photos)),
        organizer = state,
        organizerActions = actions,
        photoGrid = grid,
        onPhotoGridChange = { grid = it },
        onNavigateBack = {}, onSelectSortOrder = {}, onAddClick = {}, onCancelImport = {},
        onDismissImportSummary = {}, onRetryLoad = {}, onDismissBannerError = {}, onRequestRename = {},
        onRenameInputChange = {}, onConfirmRename = {}, onDismissRename = {}, onRequestDelete = {},
        onConfirmDelete = {}, onDismissDelete = {}, onDamagedItemClick = {}, onDismissDamagedDialog = {},
        onOpenItem = { opened = it.id }, onLockVault = {},
      )
    }
    photos.forEach { compose.onNodeWithTag("photo_grid_cell_${it.id}").assertIsDisplayed() }
    compose.onAllNodesWithTag("vault_item_card_${photos[0].id}").assertCountEquals(0)
    compose.onNodeWithTag("photo_grid_cell_${photos[1].id}").performClick()
    assertEquals(photos[1].id, opened)

    compose.onNodeWithTag("photo_grid_cell_${photos[2].id}").performTouchInput { longClick() }
    assertEquals(setOf(photos[2].id), vm.uiState.value.selection)
    compose.onNodeWithTag("selection_menu").performClick()
    compose.onNodeWithTag("selection_pin").performClick()
    assertEquals(setOf(photos[2].id) to true, lastPinned)
    compose.onNodeWithTag("selection_menu").performClick()
    compose.onNodeWithTag("selection_details").performClick()
    assertEquals(photos[2].id, (vm.uiState.value.dialog as OrganizerDialog.Details).item.objectFileName())

    vm.clearSelection()
    compose.onNodeWithTag("category_layout_button").performClick()
    compose.onNodeWithTag("vault_item_card_${photos[0].id}").assertIsDisplayed()
    compose.onAllNodesWithTag("photo_grid_cell_${photos[0].id}").assertCountEquals(0)
  }

  private var lastPinned: Pair<Set<String>, Boolean>? = null

  @Test
  fun swipingAndArrowsMoveBetweenPhotosButNotWhileZoomedIn() {
    val item = repo.addItemFromMemory(session, ByteArray(10), "p.jpg", VaultItemType.IMAGE, "image/jpeg", 1L, 1L).ok()
    val bitmap = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888)
    var index by mutableIntStateOf(1)
    compose.setContent {
      ItemViewerScreen(
        uiState = ItemViewerUiState(item = item, content = ViewerContent.ImageContent(bitmap)),
        onNavigateBack = {}, onLockVault = {}, onSelectPdfPage = {}, onEditNoteClick = {}, onRequestExport = {},
        onContinueExportWarning = {}, onExportPassphraseChange = {}, onToggleExportPassphraseVisibility = {},
        onSubmitExportReauth = {}, onDismissExportDialog = {}, onDismissExportStatus = {},
        photoIndex = index,
        photoCount = 3,
        onSelectPhoto = { if (it in 0..2) index = it },
      )
    }
    fun target() = compose.onNodeWithTag("viewer_zoom_surface")
    compose.onNodeWithText("2 of 3").assertIsDisplayed()
    target().performTouchInput { swipeLeft() }
    compose.runOnIdle { assertEquals(2, index) }
    compose.onNodeWithTag("photo_next_page_button").assertIsNotEnabled()
    target().performTouchInput { swipeRight() }
    compose.runOnIdle { assertEquals(1, index) }
    // Up-and-down movement and tiny movements do nothing.
    target().performTouchInput { swipe(center, center + Offset(10f, 200f)) }
    target().performTouchInput { swipe(center, center + Offset(-20f, 0f)) }
    compose.runOnIdle { assertEquals(1, index) }
    target().performTouchInput {
      pinch(center - Offset(20f, 0f), center - Offset(150f, 0f), center + Offset(20f, 0f), center + Offset(150f, 0f))
    }
    compose.onNodeWithTag("viewer_reset_zoom_button").assertIsDisplayed()
    target().performTouchInput { swipeLeft() }
    compose.runOnIdle { assertEquals(1, index) }
    compose.onNodeWithTag("photo_prev_page_button").performClick()
    compose.runOnIdle { assertEquals(0, index) }
  }

  // ---- Crop and rotate ----

  @Test
  fun cropFrameTurnsDragsAndStaysInsideThePhoto() {
    val crop = CropRect(0.1f, 0.2f, 0.5f, 0.9f)
    var turned = crop
    repeat(4) { turned = turned.turned(clockwise = true) }
    fun near(a: CropRect, b: CropRect) = listOf(a.left - b.left, a.top - b.top, a.right - b.right, a.bottom - b.bottom)
      .all { kotlin.math.abs(it) < 1e-5f }
    assertTrue(near(crop, turned))
    assertTrue(near(crop, crop.turned(true).turned(false)))

    assertNull(crop.grab(0.9f, 0.5f, 0.05f, 0.05f))
    assertEquals(CropGrab(true, true, false, false), crop.grab(0.1f, 0.2f, 0.05f, 0.05f))
    val whole = crop.grab(0.3f, 0.5f, 0.05f, 0.05f)!!
    assertTrue(whole.isWholeFrame)
    assertTrue(near(CropRect(0f, 0f, 0.4f, 0.7f), crop.dragged(whole, -5f, -5f)))
    val corner = CropGrab(true, true, false, false)
    val smallest = crop.dragged(corner, 5f, 5f)
    assertTrue(smallest.right - smallest.left >= 0.099f && smallest.bottom - smallest.top >= 0.099f)
    val moved = smallest.dragged(CropGrab(false, false, true, true), -5f, -5f)
    assertTrue(moved.right > moved.left && moved.bottom > moved.top)
  }

  /** Left half red, right half blue, 400 x 200. */
  private fun halves(): ByteArray {
    val bitmap = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
    for (x in 0 until 400) for (y in 0 until 200) bitmap.setPixel(x, y, if (x < 200) 0xFFFF0000.toInt() else 0xFF0000FF.toInt())
    return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
  }

  private fun isRed(color: Int) = android.graphics.Color.red(color) > 200 && android.graphics.Color.blue(color) < 60
  private fun isBlue(color: Int) = android.graphics.Color.blue(color) > 200 && android.graphics.Color.red(color) < 60

  @Test
  fun croppedAndTurnedScanIsSavedExactlyAsShown() {
    val vm = CameraCaptureViewModel()
    vm.onCaptureStarted()
    vm.onCaptured(halves(), 0, vm.currentEpoch())
    waitUntil { vm.uiState.value.pagePreviews.size == 1 }
    val before = vm.uiState.value.pagePreviews[0]

    vm.openEditor(0)
    waitUntil { vm.uiState.value.editor != null }
    vm.rotateEditor(clockwise = true) // Red is now on top, blue at the bottom.
    vm.updateCrop(CropRect(0f, 0.25f, 1f, 1f)) // Cuts off the top half of the red part.
    vm.applyEdit()
    waitUntil { vm.uiState.value.editor == null && !vm.uiState.value.isBusy }
    assertNull(vm.uiState.value.errorRes)
    assertTrue(vm.uiState.value.pagePreviews[0] !== before)

    var saved = 0
    vm.save(SessionBinding(session, repo), asPdf = false) { saved = it }
    waitUntil { saved == 1 }
    val item = items().single().metadata
    val bytes = repo.readDecryptedItemBytes(session, item).ok()
    val result = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    assertEquals(200, result.width)
    assertEquals(300, result.height)
    assertTrue(isRed(result.getPixel(100, 20)) && isRed(result.getPixel(100, 80)))
    assertTrue(isBlue(result.getPixel(100, 120)) && isBlue(result.getPixel(100, 280)))
  }

  @Test
  fun editorCanCancelRemoveAndIsClearedOnLock() {
    val vm = CameraCaptureViewModel()
    repeat(2) { n ->
      vm.onCaptured(halves(), 0, vm.currentEpoch())
      waitUntil { vm.uiState.value.pagePreviews.size == n + 1 }
    }
    vm.openEditor(1)
    waitUntil { vm.uiState.value.editor != null }
    val before = vm.uiState.value.pagePreviews
    vm.rotateEditor(clockwise = false)
    assertEquals(3, vm.uiState.value.editor!!.quarterTurns)
    vm.closeEditor()
    assertEquals(before, vm.uiState.value.pagePreviews)
    vm.openEditor(1)
    waitUntil { vm.uiState.value.editor != null }
    vm.removeEditedPage()
    assertEquals(before.take(1), vm.uiState.value.pagePreviews)
    vm.openEditor(0)
    waitUntil { vm.uiState.value.editor != null }
    vm.rotateEditor(clockwise = true)
    vm.applyEdit()
    vm.clearAll() // The vault locks while the edit is running.
    Thread.sleep(300)
    shadowOf(Looper.getMainLooper()).idle()
    assertNull(vm.uiState.value.editor)
    assertTrue(vm.uiState.value.pagePreviews.isEmpty() && !vm.uiState.value.isBusy)
  }

  @Test
  fun draggingACornerCropsInTheEditor() {
    val vm = CameraCaptureViewModel()
    vm.onCaptured(halves(), 0, vm.currentEpoch())
    waitUntil { vm.uiState.value.pagePreviews.size == 1 }
    vm.openEditor(0)
    waitUntil { vm.uiState.value.editor != null }
    compose.setContent {
      val state = androidx.compose.runtime.produceState(vm.uiState.value) { vm.uiState.collect { value = it } }.value
      state.editor?.let {
        PageEditorScreen(it, state.isBusy, PageEditorActions(vm::updateCrop, vm::rotateEditor, vm::applyEdit, vm::removeEditedPage, vm::closeEditor), {})
      }
    }
    // The photo is as wide as the canvas, so its left edge is near the canvas edge.
    compose.onNodeWithTag("page_editor_canvas").performTouchInput {
      swipe(Offset(centerX * 0.08f, centerY), Offset(centerX, centerY), durationMillis = 400)
    }
    compose.runOnIdle {
      val crop = vm.uiState.value.editor!!.crop
      assertTrue("left was ${crop.left}", crop.left in 0.3f..0.55f)
      assertEquals(1f, crop.right, 0f)
      assertEquals(0f, crop.top, 0f)
    }
    compose.onNodeWithTag("page_editor_rotate_right").performClick()
    compose.runOnIdle { assertEquals(1, vm.uiState.value.editor!!.quarterTurns) }
  }

  // ---- Auto-lock warning ----

  @Test
  fun countdownAppearsBeforeLockAndNeverDelaysIt() = runTest {
    val now = AtomicLong(1_000L)
    fun pass(ms: Long) {
      now.addAndGet(ms)
      advanceTimeBy(ms)
      runCurrent()
    }
    val manager = VaultSessionManager(backgroundScope, clockMs = { now.get() })
    fun left() = manager.state.value.autoLockSecondsLeft
    assertTrue(manager.startSession(session, repository = repo))
    val timeout = manager.state.value.autoLockTimeout.durationMs

    pass(timeout - VaultSessionManager.AUTO_LOCK_WARNING_MS - 1_000L)
    assertNull(left())
    pass(1_000L)
    assertEquals(15, left())
    pass(5_000L)
    assertEquals(10, left())

    // Any touch hides it and starts the full time again.
    manager.recordUserInteraction()
    assertNull(left())
    pass(timeout - VaultSessionManager.AUTO_LOCK_WARNING_MS)
    assertNotNull(left())
    manager.setVideoPlaybackActive(true)
    assertNull(left())
    pass(timeout * 2)
    assertNull(left())
    assertTrue(session.isActive)
    manager.setVideoPlaybackActive(false)

    pass(timeout - 1L)
    assertEquals(1, left())
    assertTrue(session.isActive)
    pass(1L)
    assertFalse(session.isActive)
    assertNull(left())
    pass(timeout * 2)
    assertNull(left())
  }

  @Test
  fun warningButtonsWork() {
    var stay = 0
    var lock = 0
    compose.setContent { AutoLockWarningDialog(12, onStay = { stay++ }, onLockNow = { lock++ }) }
    compose.onNodeWithText("12", substring = true).assertIsDisplayed()
    compose.onNodeWithTag("auto_lock_stay").performClick()
    compose.onNodeWithTag("auto_lock_now").performClick()
    assertEquals(1 to 1, stay to lock)
  }
}

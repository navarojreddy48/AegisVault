package com.aegisvault.app

import android.app.Application
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.AdPurpose
import com.aegisvault.app.crypto.AssociatedDataBuilder
import com.aegisvault.app.crypto.AssociatedDataContext
import com.aegisvault.app.crypto.BiometricKeyDeleter
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressCryptoResult
import com.aegisvault.app.crypto.FortressKeyProvider
import com.aegisvault.app.crypto.HardwareLevelCheckResult
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.platform.WindowSecurityState
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.screens.NoteEditorScreen
import com.aegisvault.app.ui.screens.VaultDashboardScreen
import com.aegisvault.app.ui.theme.AegisVaultTheme
import com.aegisvault.app.ui.viewmodel.DashboardContentState
import com.aegisvault.app.ui.viewmodel.ImportFileStatus
import com.aegisvault.app.ui.viewmodel.NoteEditorUiState
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.NoteSaveStatus
import com.aegisvault.app.ui.viewmodel.VaultDashboardUiState
import com.aegisvault.app.ui.viewmodel.VaultDashboardViewModel
import com.aegisvault.app.ui.viewmodel.VaultSortOrder
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultItemIntegrity
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRegistry
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSlot
import com.aegisvault.app.vault.VaultUsage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-mdpi")
class HomeCategoryUsageTest {

  @get:Rule
  val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private lateinit var app: Application
  private lateinit var engine: DefaultCryptoEngine
  private lateinit var tempDir: File

  @Before
  fun setUp() {
    app = ApplicationProvider.getApplicationContext()
    engine = DefaultCryptoEngine()
    tempDir = kotlin.io.path.createTempDirectory("aegis-home-category-usage").toFile()
    cleanAppVaultDirs()
  }

  @After
  fun tearDown() {
    cleanAppVaultDirs()
    tempDir.deleteRecursively()
  }

  private fun cleanAppVaultDirs() {
    VaultSlot.entries.forEach { slot ->
      File(app.filesDir, slot.dirName).deleteRecursively()
    }
  }

  private fun createRepo(subDir: String = "vault"): VaultRepository {
    val dir = File(tempDir, subDir)
    return VaultRepository(dir, engine, NoOpBiometricKeyDeleter(), NoOpFortressKeyProvider())
  }

  private fun createAndOpenVault(repo: VaultRepository, passphrase: String = "strong-test-passphrase-1"): VaultSession {
    val prep = (repo.prepareVault(passphrase.toCharArray(), SecurityMode.STANDARD) as VaultOperationResult.Success).value
    return (repo.commitPreparedVault(prep) as VaultOperationResult.Success).value
  }

  private fun minimalPngBytes(): ByteArray = byteArrayOf(
    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
    0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
    0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(),
    0x89.toByte(), 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41,
    0x54, 0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00,
    0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4.toByte(), 0x00,
    0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(),
    0x42, 0x60, 0x82.toByte(),
  )

  private fun waitUntilTrue(timeoutMs: Long = 10_000L, predicate: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!predicate() && System.currentTimeMillis() < deadline) {
      ShadowLooper.idleMainLooper()
      Thread.sleep(20L)
    }
    ShadowLooper.idleMainLooper()
    assertTrue("Timed out waiting for condition", predicate())
  }

  private fun waitForRegistryLoaded(holder: VaultSessionHolder) {
    val deadline = System.currentTimeMillis() + 5_000L
    while (!holder.registrySnapshot.value.isLoaded && System.currentTimeMillis() < deadline) {
      Thread.sleep(20L)
    }
    assertTrue(holder.registrySnapshot.value.isLoaded)
  }

  @Test
  fun homeShowsThreeTilesWithCorrectCountsAndNoneOfRemovedControls() {
    val items = listOf(
      DashboardVaultItem(
        metadata = VaultItemMetadata(
          objectId = ByteArray(16) { 1 },
          wrappedDek = ByteArray(32),
          name = "Note 1",
          type = VaultItemType.NOTE,
          mimeType = "text/plain",
          plaintextSizeBytes = 10L,
          createdAtEpochMs = 100L,
          updatedAtEpochMs = 100L,
          ciphertextLengthBytes = 50L,
        ),
        integrity = VaultItemIntegrity.OK,
      ),
      DashboardVaultItem(
        metadata = VaultItemMetadata(
          objectId = ByteArray(16) { 2 },
          wrappedDek = ByteArray(32),
          name = "Note 2",
          type = VaultItemType.NOTE,
          mimeType = "text/plain",
          plaintextSizeBytes = 10L,
          createdAtEpochMs = 200L,
          updatedAtEpochMs = 200L,
          ciphertextLengthBytes = 50L,
        ),
        integrity = VaultItemIntegrity.OK,
      ),
      DashboardVaultItem(
        metadata = VaultItemMetadata(
          objectId = ByteArray(16) { 3 },
          wrappedDek = ByteArray(32),
          name = "Photo.png",
          type = VaultItemType.IMAGE,
          mimeType = "image/png",
          plaintextSizeBytes = 100L,
          createdAtEpochMs = 300L,
          updatedAtEpochMs = 300L,
          ciphertextLengthBytes = 150L,
        ),
        integrity = VaultItemIntegrity.OK,
      ),
    )

    composeTestRule.setContent {
      AegisVaultTheme {
        VaultDashboardScreen(
          uiState = VaultDashboardUiState(contentState = DashboardContentState.Ready(items)),
          vaultLabel = "Everyday vault",
          onSearchQueryChange = {},
          onClearSearch = {},
          onOpenCategory = {},
          onRetryLoad = {},
          onDismissBannerError = {},
          onRequestRename = {},
          onRenameInputChange = {},
          onConfirmRename = {},
          onDismissRename = {},
          onRequestDelete = {},
          onConfirmDelete = {},
          onDismissDelete = {},
          onDamagedItemClick = {},
          onDismissDamagedDialog = {},
          onOpenItem = {},
          onOpenBackupRecovery = {},
          onOpenSettings = {},
          onLockVault = {},
        )
      }
    }

    composeTestRule.onNodeWithTag("home_category_tile_notes").assertIsDisplayed()
    composeTestRule.onNodeWithTag("home_category_tile_images").assertIsDisplayed()
    composeTestRule.onNodeWithTag("home_category_tile_documents").assertIsDisplayed()
    composeTestRule.onNodeWithTag("home_category_tile_videos").assertIsDisplayed()
    composeTestRule.onNodeWithTag("home_category_tile_logins").assertExists()
    composeTestRule.onNode(hasText("2 items")).assertIsDisplayed()
    composeTestRule.onNode(hasText("1 item")).assertIsDisplayed()
    composeTestRule.onAllNodes(hasText("0 items")).fetchSemanticsNodes().let {
      assertEquals(3, it.size)
    }

    // Removed home controls must not exist
    composeTestRule.onNodeWithTag("dashboard_add_fab").assertDoesNotExist()
    composeTestRule.onNodeWithTag("dashboard_empty_import_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("dashboard_nav_note_editor").assertDoesNotExist()
    composeTestRule.onNodeWithTag("dashboard_nav_backup").assertDoesNotExist()
    composeTestRule.onNodeWithTag("dashboard_nav_settings").assertDoesNotExist()
    composeTestRule.onNodeWithTag("dashboard_switch_vault").assertDoesNotExist()
    composeTestRule.onNodeWithTag("dashboard_add_another_vault").assertDoesNotExist()
    composeTestRule.onNodeWithTag("category_chip_all").assertDoesNotExist()
    composeTestRule.onNodeWithTag("sort_chip_newest").assertDoesNotExist()
  }

  @Test
  fun searchMatchesNamesAcrossCategoriesNotNoteContentsAndBackClearsSearch() {
    val repo = createRepo("search_vault")
    val session = createAndOpenVault(repo)
    val noteMeta = (repo.saveNote(session, null, "Grocery List", "secret_body_token_xyz".toByteArray()) as VaultOperationResult.Success).value
    val imgFile = File(tempDir, "holiday_photo.png").apply { writeBytes(minimalPngBytes()) }
    val imgMeta = (repo.importDocumentStream(session, imgFile.inputStream(), "holiday_photo.png", "image/png") as VaultOperationResult.Success).value

    val vm = VaultDashboardViewModel()
    vm.loadItems(repo, session)
    waitUntilTrue { vm.uiState.value.contentState is DashboardContentState.Ready }

    // Name match across categories
    vm.updateSearchQuery("holiday")
    assertEquals(listOf(imgMeta.objectFileName()), vm.uiState.value.searchResults().map { it.id })

    // Note title match
    vm.updateSearchQuery("grocery")
    assertEquals(listOf(noteMeta.objectFileName()), vm.uiState.value.searchResults().map { it.id })

    // Note body contents must NOT match
    vm.updateSearchQuery("secret_body_token_xyz")
    assertTrue(vm.uiState.value.searchResults().isEmpty())

    // UI BackHandler clears search and restores tiles
    composeTestRule.setContent {
      AegisVaultTheme {
        VaultDashboardScreen(
          uiState = vm.uiState.value,
          vaultLabel = "Everyday vault",
          onSearchQueryChange = vm::updateSearchQuery,
          onClearSearch = vm::clearSearchQuery,
          onOpenCategory = {},
          onRetryLoad = {},
          onDismissBannerError = {},
          onRequestRename = {},
          onRenameInputChange = {},
          onConfirmRename = {},
          onDismissRename = {},
          onRequestDelete = {},
          onConfirmDelete = {},
          onDismissDelete = {},
          onDamagedItemClick = {},
          onDismissDamagedDialog = {},
          onOpenItem = {},
          onOpenBackupRecovery = {},
          onOpenSettings = {},
          onLockVault = {},
        )
      }
    }
    composeTestRule.runOnIdle {
      composeTestRule.activity.onBackPressedDispatcher.onBackPressed()
    }
    composeTestRule.waitForIdle()
    assertEquals("", vm.uiState.value.searchQuery)
    session.lock()
  }

  @Test
  fun categoryPickerMimeTypesAndRedirectedImportClassification() {
    assertEquals(
      listOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif"),
      VaultConstants.IMAGE_IMPORT_MIME_TYPES.toList(),
    )
    assertEquals(
      listOf("application/pdf", "text/plain"),
      VaultConstants.DOCUMENT_IMPORT_MIME_TYPES.toList(),
    )

    val repo = createRepo("redirect_import")
    val session = createAndOpenVault(repo)
    val vm = VaultDashboardViewModel()
    vm.loadItems(repo, session)
    waitUntilTrue { vm.uiState.value.contentState is DashboardContentState.Ready }

    // Import a valid PNG while expectedCategory = DOCUMENTS -> must land in IMAGES and flag redirection.
    val pngFile = File(tempDir, "actually_image.txt").apply { writeBytes(minimalPngBytes()) }
    vm.startImport(
      uris = listOf(Uri.fromFile(pngFile)),
      contentResolver = app.contentResolver,
      vaultRepository = repo,
      session = session,
      expectedCategory = VaultCategory.DOCUMENTS,
    )
    waitUntilTrue { vm.uiState.value.importBatch?.isCompleted == true }

    val progress = vm.uiState.value.importBatch!!.files.single()
    assertEquals(ImportFileStatus.IMPORTED, progress.status)
    assertEquals(VaultCategory.IMAGES, progress.importedToCategory)
    assertTrue(progress.importedToOtherCategory)
    assertEquals(1, vm.uiState.value.importBatch!!.redirectedCount)
    assertEquals(1, vm.uiState.value.countFor(VaultCategory.IMAGES))
    assertEquals(0, vm.uiState.value.countFor(VaultCategory.DOCUMENTS))
    session.lock()
  }

  @Test
  fun sortOrdersHandleNeverUsedAndEqualTimestampsDeterministically() {
    val itemA = DashboardVaultItem(
      metadata = VaultItemMetadata(
        objectId = ByteArray(16) { 0x0A },
        wrappedDek = ByteArray(32),
        name = "Beta",
        type = VaultItemType.NOTE,
        mimeType = "text/plain",
        plaintextSizeBytes = 10L,
        createdAtEpochMs = 100L,
        updatedAtEpochMs = 500L,
        ciphertextLengthBytes = 40L,
      ),
      integrity = VaultItemIntegrity.OK,
    )
    val itemB = DashboardVaultItem(
      metadata = VaultItemMetadata(
        objectId = ByteArray(16) { 0x0B },
        wrappedDek = ByteArray(32),
        name = "Alpha",
        type = VaultItemType.NOTE,
        mimeType = "text/plain",
        plaintextSizeBytes = 10L,
        createdAtEpochMs = 100L,
        updatedAtEpochMs = 500L,
        ciphertextLengthBytes = 40L,
      ),
      integrity = VaultItemIntegrity.OK,
    )
    val itemC = DashboardVaultItem(
      metadata = VaultItemMetadata(
        objectId = ByteArray(16) { 0x0C },
        wrappedDek = ByteArray(32),
        name = "Gamma",
        type = VaultItemType.NOTE,
        mimeType = "text/plain",
        plaintextSizeBytes = 10L,
        createdAtEpochMs = 100L,
        updatedAtEpochMs = 900L,
        ciphertextLengthBytes = 40L,
      ),
      integrity = VaultItemIntegrity.OK,
    )
    val state = VaultDashboardUiState(
      contentState = DashboardContentState.Ready(listOf(itemA, itemB, itemC)),
      usageTimes = mapOf(
        itemB.id to 1_000L,
        itemA.id to 2_000L,
        // itemC is never used
      ),
    )

    // Recently modified (default): itemC (900), then equal times itemB ("Alpha") < itemA ("Beta")
    assertEquals(
      listOf(itemC.id, itemB.id, itemA.id),
      state.itemsForCategory(VaultCategory.NOTES).map { it.id },
    )

    // Name (A to Z): Alpha, Beta, Gamma
    val byName = state.copy(categorySortOrders = mapOf(VaultCategory.NOTES to VaultSortOrder.NAME))
    assertEquals(
      listOf(itemB.id, itemA.id, itemC.id),
      byName.itemsForCategory(VaultCategory.NOTES).map { it.id },
    )

    // Recently used: itemA (2000), itemB (1000), never-used itemC last
    val byUsed = state.copy(categorySortOrders = mapOf(VaultCategory.NOTES to VaultSortOrder.RECENTLY_USED))
    assertEquals(
      listOf(itemA.id, itemB.id, itemC.id),
      byUsed.itemsForCategory(VaultCategory.NOTES).map { it.id },
    )
  }

  @Test
  fun editingNoteMovesAndAdvancesLastUsedTimeAcrossObjectIdChange() {
    val repo = createRepo("usage_move")
    val session = createAndOpenVault(repo)
    val firstMeta = (repo.saveNote(session, null, "Draft", "v1".toByteArray(), nowEpochMs = 1_000L) as VaultOperationResult.Success).value
    val firstId = firstMeta.objectFileName()
    repo.flushPendingUsageWritesForTest()
    val firstUsage = repo.loadUsage(session)
    assertEquals(1_000L, firstUsage[firstId])

    // Re-save creates a new object ID and moves the usage timestamp forward
    val secondMeta = (repo.saveNote(session, firstId, "Draft", "v2".toByteArray(), nowEpochMs = 2_500L) as VaultOperationResult.Success).value
    val secondId = secondMeta.objectFileName()
    assertNotEquals(firstId, secondId)
    repo.flushPendingUsageWritesForTest()

    val movedUsage = repo.loadUsage(session)
    assertFalse("Old object ID must be dropped from usage map", movedUsage.containsKey(firstId))
    assertEquals(2_500L, movedUsage[secondId])

    // Even if clock moves backward on next save, keep maxOf(previous, now)
    val thirdMeta = (repo.saveNote(session, secondId, "Draft", "v3".toByteArray(), nowEpochMs = 1_200L) as VaultOperationResult.Success).value
    val thirdId = thirdMeta.objectFileName()
    repo.flushPendingUsageWritesForTest()
    assertEquals(2_500L, repo.loadUsage(session)[thirdId])
    session.lock()
  }

  @Test
  fun damagedMissingOrWrongVaultUsageFileIsIgnoredAndCrossPurposeRejected() {
    val repoA = createRepo("usage_a")
    val sessionA = createAndOpenVault(repoA, "vault-a-strong-pass-1")
    val noteA = (repoA.saveNote(sessionA, null, "Alpha", "body".toByteArray(), nowEpochMs = 5_000L) as VaultOperationResult.Success).value
    repoA.flushPendingUsageWritesForTest()
    val usageFileA = repoA.usageFileForTest()
    assertTrue(usageFileA.exists())
    val validUsageBytesA = usageFileA.readBytes()

    // Missing usage file -> empty map, vault still opens normally
    usageFileA.delete()
    assertTrue(repoA.loadUsage(sessionA).isEmpty())
    assertEquals(1, (repoA.listDashboardItems(sessionA) as VaultOperationResult.Success).value.size)

    // Shortened usage file -> empty map
    usageFileA.writeBytes(validUsageBytesA.copyOf(validUsageBytesA.size / 2))
    assertTrue(repoA.loadUsage(sessionA).isEmpty())

    // Modified byte -> empty map
    val tampered = validUsageBytesA.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
    usageFileA.writeBytes(tampered)
    assertTrue(repoA.loadUsage(sessionA).isEmpty())

    // Wrong-vault usage file -> empty map
    val repoB = createRepo("usage_b")
    val sessionB = createAndOpenVault(repoB, "vault-b-strong-pass-2")
    repoB.usageFileForTest().writeBytes(validUsageBytesA)
    assertTrue(repoB.loadUsage(sessionB).isEmpty())

    // Index file cannot be read as usage file, and usage file cannot be read as index file
    val indexFileA = File(repoA.vaultDirForBackup(), VaultConstants.INDEX_FILE_NAME)
    val indexBytesA = indexFileA.readBytes()
    val wrongPurposeUsage = repoA.usageFileForTest().apply { writeBytes(indexBytesA) }
    assertTrue(repoA.loadUsage(sessionA).isEmpty())
    wrongPurposeUsage.writeBytes(validUsageBytesA)
    assertNotNull(repoA.loadUsage(sessionA)[noteA.objectFileName()])

    // Verify canonical codec itself rejects usage AAD mismatch against index AAD
    val usageAd = AssociatedDataBuilder.build(
      AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = AdPurpose.USAGE,
        vaultId = sessionA.copyVaultId(),
        securityMode = SecurityMode.STANDARD,
      ),
    )
    val indexAd = AssociatedDataBuilder.build(
      AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = AdPurpose.INDEX,
        vaultId = sessionA.copyVaultId(),
        securityMode = SecurityMode.STANDARD,
      ),
    )
    assertFalse(usageAd.contentEquals(indexAd))

    val encoded = VaultUsage(mapOf(noteA.objectFileName() to 5_000L)).encode()
    val decoded = (VaultUsage.decode(encoded) as CryptoResult.Success).value
    assertEquals(5_000L, decoded.entries[noteA.objectFileName()])

    // Verify putting valid usage bytes into index file fails to read index
    val savedIndex = indexBytesA.copyOf()
    val indexCopyA = File(repoA.vaultDirForBackup(), VaultConstants.INDEX_COPY_FILE_NAME)
    indexFileA.writeBytes(validUsageBytesA)
    indexCopyA.writeBytes(validUsageBytesA)
    assertTrue(repoA.listDashboardItems(sessionA) is VaultOperationResult.Failure)
    indexFileA.writeBytes(savedIndex)
    indexCopyA.writeBytes(savedIndex)
    assertTrue(repoA.listDashboardItems(sessionA) is VaultOperationResult.Success)

    sessionA.lock()
    sessionB.lock()
  }

  @Test
  fun backupAndRestoreWorkWithUsageFileAndBackupExcludesUsage() {
    val registry = VaultRegistry(tempDir, engine, NoOpBiometricKeyDeleter(), NoOpFortressKeyProvider())
    val repo = registry.repositoryFor(VaultSlot.SLOT_1)
    val prep = (repo.prepareVault("backup-usage-pass-1".toCharArray(), SecurityMode.STANDARD) as VaultOperationResult.Success).value
    val recovery = prep.recoveryCodeChars.copyOf()
    val session = (repo.commitPreparedVault(prep) as VaultOperationResult.Success).value
    repo.saveNote(session, null, "Keep me", "important".toByteArray(), nowEpochMs = 9_999L)
    repo.flushPendingUsageWritesForTest()
    assertTrue(repo.usageFileForTest().exists())

    val bm = VaultBackupManager(engine, NoOpBiometricKeyDeleter(), NoOpFortressKeyProvider())
    val out = ByteArrayOutputStream()
    val backupRes = bm.createAndVerifyBackup(
      repository = repo,
      session = session,
      outputStreamProvider = { out },
      verifyInputStreamProvider = { ByteArrayInputStream(out.toByteArray()) },
    )
    assertTrue(backupRes is BackupResult.Success)
    session.lock()

    val backupBytes = out.toByteArray()
    // Ensure raw backup stream never references the "usage" file name or AVUS magic
    val zipNames = mutableListOf<String>()
    runCatching {
      ZipInputStream(ByteArrayInputStream(backupBytes)).use { zis ->
        var e = zis.nextEntry
        while (e != null) {
          zipNames.add(e.name)
          e = zis.nextEntry
        }
      }
    }
    assertFalse("Backup must not contain usage entry", zipNames.any { it.contains("usage") })
    val ascii = String(backupBytes, Charsets.ISO_8859_1)
    assertFalse("Backup must not contain AVUS magic", ascii.contains(String(VaultConstants.USAGE_MAGIC, Charsets.ISO_8859_1)))

    // Restore into a fresh directory and confirm usage is absent until items are used again
    val restoreRoot = File(tempDir, "restored_usage_root").apply { mkdirs() }
    val restoreRegistry = VaultRegistry(restoreRoot, engine, NoOpBiometricKeyDeleter(), NoOpFortressKeyProvider())
    val targetDir = restoreRegistry.repositoryFor(VaultSlot.SLOT_1).vaultDirForBackup()
    val restoreRes = bm.restoreBackup(
      input = ByteArrayInputStream(backupBytes),
      recoveryCodeInput = recovery,
      newPassphrase = "restored-usage-pass-2".toCharArray(),
      targetVaultDir = targetDir,
      registry = restoreRegistry,
    )
    assertTrue("Expected restore to succeed, got $restoreRes", restoreRes is BackupResult.Success)
    assertFalse(File(targetDir, VaultConstants.USAGE_FILE_NAME).exists())
  }

  @Test
  fun noteEditorTickSavesWithAutosaveOnAndOffAndWritesNothingWhenUnchanged() {
    val repo = createRepo("note_tick")
    val session = createAndOpenVault(repo)
    val objectsDir = File(repo.vaultDirForBackup(), VaultConstants.OBJECTS_DIR_NAME)

    // 1. Autosave OFF: tick saves immediately; second press when unchanged writes nothing & shows SAVED.
    val vmOff = NoteEditorViewModel(autosaveDebounceMs = 60_000L, autosaveMaxIntervalMs = 60_000L)
    vmOff.setAutosaveEnabled(false)
    vmOff.openNewNote("s1")
    vmOff.updateTitle("Tick Note", repo, session)
    vmOff.updateBody("Body text", repo, session)
    vmOff.saveNote(repo, session)
    waitUntilTrue { vmOff.uiState.value.saveStatus == NoteSaveStatus.SAVED }
    val idAfterFirstSave = vmOff.uiState.value.currentObjectIdHex
    assertNotNull(idAfterFirstSave)
    val filesAfterFirst = objectsDir.list()?.toSet() ?: emptySet<String>()

    // Press tick again with nothing changed -> still SAVED, zero new object files written.
    vmOff.saveNote(repo, session)
    waitUntilTrue { vmOff.uiState.value.saveStatus == NoteSaveStatus.SAVED && !vmOff.uiState.value.isSaving }
    assertEquals(idAfterFirstSave, vmOff.uiState.value.currentObjectIdHex)
    assertEquals(filesAfterFirst, objectsDir.list()?.toSet() ?: emptySet<String>())

    // 2. Autosave ON: tick saves immediately without waiting for debounce.
    val vmOn = NoteEditorViewModel(autosaveDebounceMs = 60_000L, autosaveMaxIntervalMs = 60_000L)
    vmOn.setAutosaveEnabled(true)
    vmOn.openNewNote("s2")
    vmOn.updateTitle("Auto Tick", repo, session)
    vmOn.updateBody("Immediate save", repo, session)
    // Trigger two rapid save taps -> serialized, never crashes or runs concurrently.
    val savedCount = AtomicInteger(0)
    vmOn.saveNote(repo, session, onSaved = { savedCount.incrementAndGet() })
    vmOn.saveNote(repo, session, onSaved = { savedCount.incrementAndGet() })
    waitUntilTrue { vmOn.uiState.value.saveStatus == NoteSaveStatus.SAVED && savedCount.get() == 2 }
    assertNotNull(vmOn.uiState.value.currentObjectIdHex)

    // 3. UI check: tick button is disabled only while empty & new, loading, or loadError.
    composeTestRule.setContent {
      AegisVaultTheme {
        NoteEditorScreen(
          uiState = NoteEditorUiState(autosaveEnabled = true, title = "", body = ""),
          onTitleChange = {},
          onBodyChange = {},
          onSaveClick = {},
          onRetryAutosave = {},
          onBackClick = {},
          onSaveAndLeave = {},
          onDiscardAndLeave = {},
          onDismissUnsavedDialog = {},
          onRequestRestoreOpenedVersion = {},
          onConfirmRestoreOpenedVersion = {},
          onDismissRestoreVersionDialog = {},
          onKeepPreviousVersionAndLeave = {},
          onSaveEmptyNoteAndLeave = {},
          onDeleteNoteAndLeave = {},
          onDismissEmptyExistingNoteDialog = {},
          onRetrySaveAndLeave = {},
          onDismissLeaveFailedDialog = {},
          onLockVault = {},
          onRequestExport = {},
          onContinueExportWarning = {},
          onExportPassphraseChange = {},
          onToggleExportPassphraseVisibility = {},
          onSubmitExportReauth = {},
          onDismissExportDialog = {},
        )
      }
    }
    composeTestRule.onNodeWithContentDescription("Save note").assertIsNotEnabled()
    session.lock()
  }

  @Test
  fun settingsOpensBackupAndBackReturnsToSettings_andLockOnCategoryClearsMemory() {
    val registry = VaultRegistry(app.filesDir, engine, NoOpBiometricKeyDeleter(), NoOpFortressKeyProvider())
    val pass = "settings-backup-lock-pass"
    val repo = registry.repositoryFor(VaultSlot.SLOT_1)
    val prep = (repo.prepareVault(pass.toCharArray(), SecurityMode.STANDARD) as VaultOperationResult.Success).value
    val session = (repo.commitPreparedVault(prep) as VaultOperationResult.Success).value
    repo.saveNote(session, null, "TopSecretNoteName", "private body".toByteArray())
    session.lock()

    val holder = VaultSessionHolder(app)
    waitForRegistryLoaded(holder)

    composeTestRule.setContent {
      AegisVaultTheme {
        AegisVaultApp(
          windowSecurityState = WindowSecurityState(flagSecureApplied = true, skippedForDebugEmulator = false),
          sessionHolder = holder,
        )
      }
    }

    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("unlock_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("unlock_input").performTextInput(pass)
    composeTestRule.onNodeWithTag("unlock_submit_button").performClick()

    // Open Settings -> open Backup -> Back returns to Settings
    composeTestRule.waitUntil(timeoutMillis = 15_000) {
      composeTestRule.onAllNodesWithTag("top_bar_settings_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("top_bar_settings_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("settings_open_backup_row").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("settings_open_backup_row").performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("backup_create_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("top_bar_back_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("settings_open_backup_row").fetchSemanticsNodes().isNotEmpty()
    }
    // Back to Home -> open Notes category -> verify note listed -> lock vault
    composeTestRule.onNodeWithTag("top_bar_back_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("home_category_tile_notes").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("home_category_tile_notes").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("category_add_fab").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNode(hasText("TopSecretNoteName")).assertIsDisplayed()

    // Lock on category screen -> shows Unlock and removes item names from screen & memory
    composeTestRule.onNodeWithTag("top_bar_lock_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("unlock_submit_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNode(hasText("TopSecretNoteName")).assertDoesNotExist()
    assertFalse(holder.sessionManager.state.value.isUnlocked)
  }

  private class NoOpBiometricKeyDeleter : BiometricKeyDeleter {
    override fun deleteKey(vaultId: ByteArray) = Unit
  }

  private class NoOpFortressKeyProvider : FortressKeyProvider {
    override fun generateVerifiedKey(vaultId: ByteArray): FortressCryptoResult<HardwareSecurityLevel> =
      FortressCryptoResult.HardwareUnavailable("none")
    override fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel = HardwareSecurityLevel.NONE
    override fun checkKeyLevel(vaultId: ByteArray): HardwareLevelCheckResult = HardwareLevelCheckResult.KeyMissing
    override fun hasKey(vaultId: ByteArray): Boolean = false
    override fun deleteKey(vaultId: ByteArray) = Unit
    override fun encryptOuter(vaultId: ByteArray, plaintext: ByteArray, associatedData: ByteArray): FortressCryptoResult<ByteArray> =
      FortressCryptoResult.KeyMissing
    override fun decryptOuter(vaultId: ByteArray, outerCiphertext: ByteArray, associatedData: ByteArray): FortressCryptoResult<ByteArray> =
      FortressCryptoResult.KeyMissing
  }
}

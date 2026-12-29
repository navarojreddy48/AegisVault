package com.aegisvault.app

import android.app.Application
import android.media.MediaDataSource
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressCryptoResult
import com.aegisvault.app.crypto.FortressKeyProvider
import com.aegisvault.app.crypto.HardwareLevelCheckResult
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.viewer.InMemoryVideoController
import com.aegisvault.app.ui.viewer.InMemoryVideoDataSource
import com.aegisvault.app.ui.viewer.VideoPlayerAdapter
import com.aegisvault.app.ui.viewmodel.ItemViewerViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.ViewerContent
import com.aegisvault.app.ui.viewmodel.mergeOrReplaceItem
import com.aegisvault.app.vault.BackupHeader
import com.aegisvault.app.vault.BackupManifest
import com.aegisvault.app.vault.BackupManifestItem
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.crypto.BiometricKeyDeleter
import com.aegisvault.app.crypto.CryptoConstants
import com.aegisvault.app.crypto.CryptoResult
import javax.crypto.AEADBadTagException
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.FileSignatureValidator
import com.aegisvault.app.vault.SupportedImportType
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultIndex
import com.aegisvault.app.vault.VaultItemIntegrity
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSessionManager
import com.aegisvault.app.vault.VaultSlot
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VideoAndBugFixesTest {

  private val mainDispatcher = StandardTestDispatcher()
  private lateinit var app: Application
  private lateinit var engine: DefaultCryptoEngine
  private lateinit var tempDir: File

  @Before
  fun setUp() {
    Dispatchers.setMain(mainDispatcher)
    app = ApplicationProvider.getApplicationContext()
    engine = DefaultCryptoEngine()
    tempDir = kotlin.io.path.createTempDirectory("aegis-video-tests").toFile()
    VaultSlot.entries.forEach { File(app.filesDir, it.dirName).deleteRecursively() }
  }

  @After
  fun tearDown() {
    VaultSlot.entries.forEach { File(app.filesDir, it.dirName).deleteRecursively() }
    tempDir.deleteRecursively()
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

  private fun createRepo(
    name: String,
    fortressProvider: FortressKeyProvider = FakeFortressKeyProvider(),
  ): VaultRepository = VaultRepository(File(tempDir, name), engine, NoOpBiometricKeyDeleter(), fortressProvider)

  private fun createAndOpenVault(
    repo: VaultRepository,
    mode: SecurityMode = SecurityMode.STANDARD,
    passphrase: String = "amber-falcon-quartz-lumen-73",
  ): Pair<VaultSession, CharArray> {
    val prep = (repo.prepareVault(passphrase.toCharArray(), mode) as VaultOperationResult.Success).value
    val recoveryChars = prep.recoveryCodeChars.copyOf()
    val session = (repo.commitPreparedVault(prep) as VaultOperationResult.Success).value
    return session to recoveryChars
  }

  // --- Minimal valid/invalid media headers ---

  private fun ftypBox(majorBrand: String, vararg compatibleBrands: String, payloadSuffix: ByteArray = byteArrayOf()): ByteArray {
    val totalSize = 16 + compatibleBrands.size * 4
    val out = ByteArrayOutputStream()
    out.write(intBe(totalSize))
    out.write("ftyp".toByteArray(Charsets.US_ASCII))
    out.write(majorBrand.toByteArray(Charsets.US_ASCII))
    out.write(intBe(0))
    compatibleBrands.forEach { out.write(it.toByteArray(Charsets.US_ASCII)) }
    out.write(payloadSuffix)
    return out.toByteArray()
  }

  private fun ebmlHeader(docType: String): ByteArray {
    val docTypeBytes = docType.toByteArray(Charsets.US_ASCII)
    val body = ByteArrayOutputStream()
    // EBMLVersion = 1
    body.write(byteArrayOf(0x42, 0x86.toByte(), 0x81.toByte(), 0x01))
    // DocType element (0x4282) + 1-byte VINT length + ASCII string
    body.write(byteArrayOf(0x42, 0x82.toByte(), (0x80 or docTypeBytes.size).toByte()))
    body.write(docTypeBytes)
    val bodyBytes = body.toByteArray()

    val out = ByteArrayOutputStream()
    // EBML header ID (0x1A45DFA3) + 1-byte VINT size + body
    out.write(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()))
    out.write((0x80 or bodyBytes.size).toByte().toInt())
    out.write(bodyBytes)
    return out.toByteArray()
  }

  private fun intBe(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

  // --- Part 0: Bug fix regression tests ---

  @Test
  fun mergeOrReplaceItem_replacesDuplicateIdInsteadOfAppending() {
    val id = ByteArray(16) { it.toByte() }
    val older = DashboardVaultItem(
      metadata = VaultItemMetadata(
        objectId = id,
        wrappedDek = byteArrayOf(1),
        name = "old.mp4",
        type = VaultItemType.VIDEO,
        mimeType = "video/mp4",
        plaintextSizeBytes = 100L,
        createdAtEpochMs = 1L,
        updatedAtEpochMs = 1L,
        ciphertextLengthBytes = 156L,
      ),
      integrity = VaultItemIntegrity.OK,
    )
    val newer = DashboardVaultItem(
      metadata = VaultItemMetadata(
        objectId = id,
        wrappedDek = byteArrayOf(1),
        name = "new.mp4",
        type = VaultItemType.VIDEO,
        mimeType = "video/mp4",
        plaintextSizeBytes = 100L,
        createdAtEpochMs = 1L,
        updatedAtEpochMs = 2L,
        ciphertextLengthBytes = 156L,
      ),
      integrity = VaultItemIntegrity.OK,
    )

    val merged = mergeOrReplaceItem(listOf(older), newer)
    assertEquals(1, merged.size)
    assertEquals("new.mp4", merged.single().metadata.name)
    assertEquals(1, merged.map { it.id }.toSet().size)
  }

  @Test
  fun lockSaveDirtyNote_preservesUsageTimestampAndContinuesIfUsageWriteFails() {
    val repo = createRepo("usage_lock_vault")
    val (session, _) = createAndOpenVault(repo)
    val initial = (repo.saveNote(session, null, "Alpha", "first".toByteArray(), nowEpochMs = 1_000L) as VaultOperationResult.Success).value
    val initialId = initial.objectFileName()
    repo.moveItemUsageSync(session, null, initialId, nowEpochMs = 5_000L)

    val noteVm = NoteEditorViewModel()
    noteVm.setAutosaveEnabled(false)
    noteVm.loadExistingNote(repo, session, initialId, editingSessionId = "edit-1")
    waitUntil { noteVm.uiState.value.body == "first" }
    noteVm.updateBody("first updated", repo, session)

    val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    try {
      val manager = VaultSessionManager(scope)
      assertTrue(manager.startSession(session, repository = repo))
      manager.setBeforeLockHookWithRepository { s, r ->
        if (r != null) noteVm.saveDirtyNoteSynchronouslyBeforeLock(r, s)
      }
      manager.lock()
      assertFalse(session.isActive)

      val reopened = (repo.unlockWithPassphrase("amber-falcon-quartz-lumen-73".toCharArray()) as VaultOperationResult.Success).value
      val items = (repo.listDashboardItems(reopened) as VaultOperationResult.Success).value
      val updatedId = items.single().id
      val usage = repo.loadUsage(reopened)
      assertTrue("Expected usage timestamp for saved note id $updatedId in $usage", (usage[updatedId] ?: 0L) >= 5_000L)

      // Now make usage file unwritable by replacing it with a directory and verify lock still completes.
      val usagePath = File(File(tempDir, "usage_lock_vault"), VaultConstants.USAGE_FILE_NAME)
      usagePath.delete()
      assertTrue(usagePath.mkdirs())
      val noteVm2 = NoteEditorViewModel()
      noteVm2.setAutosaveEnabled(false)
      noteVm2.loadExistingNote(repo, reopened, updatedId, editingSessionId = "edit-2")
      waitUntil { noteVm2.uiState.value.body == "first updated" }
      noteVm2.updateBody("second update", repo, reopened)

      val manager2 = VaultSessionManager(scope)
      assertTrue(manager2.startSession(reopened, repository = repo))
      manager2.setBeforeLockHookWithRepository { s, r ->
        if (r != null) noteVm2.saveDirtyNoteSynchronouslyBeforeLock(r, s)
      }
      manager2.lock()
      assertFalse("Session must be locked even when usage write fails", reopened.isActive)
      assertFalse(manager2.state.value.isUnlocked)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun noteEditorTickOnEmptiedExistingNote_opensDialogWithStayChoices() {
    val repo = createRepo("empty_note_tick_vault")
    val (session, _) = createAndOpenVault(repo)
    val note = (repo.saveNote(session, null, "KeepMe", "content".toByteArray()) as VaultOperationResult.Success).value
    val vm = NoteEditorViewModel()
    vm.setAutosaveEnabled(false)
    vm.loadExistingNote(repo, session, note.objectFileName(), editingSessionId = "edit-3")
    waitUntil { vm.uiState.value.title == "KeepMe" && vm.uiState.value.body == "content" }

    vm.updateTitle("", repo, session)
    vm.updateBody("", repo, session)
    var savedCalled = false
    vm.saveNote(repo, session, onSaved = { savedCalled = true })

    assertFalse(savedCalled)
    assertTrue(vm.uiState.value.showEmptyExistingNoteDialog)
    assertTrue(vm.uiState.value.emptyExistingNoteFromSave)

    // Keep previous version and stay restores text without closing
    vm.keepPreviousVersionAndStay()
    assertFalse(vm.uiState.value.showEmptyExistingNoteDialog)
    assertEquals("KeepMe", vm.uiState.value.title)
    assertEquals("content", vm.uiState.value.body)

    // Empty again and choose Save empty note and stay
    vm.updateTitle("", repo, session)
    vm.updateBody("", repo, session)
    vm.saveNote(repo, session)
    assertTrue(vm.uiState.value.showEmptyExistingNoteDialog)
    assertTrue(vm.uiState.value.emptyExistingNoteFromSave)

    var staySaved = false
    vm.saveEmptyNoteAndStay(repo, session, onSaved = { staySaved = true })
    waitUntil { staySaved }
    assertFalse(vm.uiState.value.showEmptyExistingNoteDialog)
    assertFalse(vm.uiState.value.isDirty)
  }

  // --- Part A: File signatures ---

  @Test
  fun videoSignatures_acceptRealHeadersAndRejectDisguisedOrTruncatedFiles() {
    val mp4 = ftypBox("isom", "isom", "mp41", payloadSuffix = byteArrayOf(0, 0, 0, 8))
    val mp4v2 = ftypBox("mp42", "mp42", "avc1")
    val mov = ftypBox("qt  ", "qt  ")
    val threeGp = ftypBox("3gp4", "3gp4", "isom")
    val webm = ebmlHeader("webm") + byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67)

    assertEquals(SupportedImportType.MP4, FileSignatureValidator.verify(mp4, mp4.size, "video/mp4"))
    assertEquals(SupportedImportType.MP4, FileSignatureValidator.verify(mp4v2, mp4v2.size, "video/mp4"))
    assertEquals(SupportedImportType.MOV, FileSignatureValidator.verify(mov, mov.size, "video/quicktime"))
    assertEquals(SupportedImportType.THREE_GP, FileSignatureValidator.verify(threeGp, threeGp.size, "video/3gpp"))
    assertEquals(SupportedImportType.WEBM, FileSignatureValidator.verify(webm, webm.size, "video/webm"))

    // Reject image/audio ISO BMFF brands
    ftypBox("heic", "heic").let { assertNull(FileSignatureValidator.verify(it, it.size, "video/mp4")) }
    ftypBox("avif", "avif").let { assertNull(FileSignatureValidator.verify(it, it.size, "video/mp4")) }
    ftypBox("M4A ", "M4A ", "mp42").let { assertNull(FileSignatureValidator.verify(it, it.size, "video/mp4")) }
    ftypBox("isom", "M4A ").let { assertNull(FileSignatureValidator.verify(it, it.size, "video/mp4")) }

    // Reject Matroska (not WebM)
    ebmlHeader("matroska").let { assertNull(FileSignatureValidator.verify(it, it.size, "video/webm")) }

    // Reject truncated headers
    mp4.copyOf(10).let { assertNull(FileSignatureValidator.verify(it, it.size, "video/mp4")) }
    webm.copyOf(8).let { assertNull(FileSignatureValidator.verify(it, it.size, "video/webm")) }
    ebmlHeader("webm").copyOf(12).let { assertNull(FileSignatureValidator.verify(it, it.size, null)) }

    // Cross-reported ISO BMFF video MIME types are accepted and normalized to the detected type
    assertEquals(SupportedImportType.MOV, FileSignatureValidator.verify(mov, mov.size, "video/mp4"))
    assertEquals(SupportedImportType.MOV, FileSignatureValidator.verify(mov, mov.size, "video/3gpp"))
    assertEquals(SupportedImportType.THREE_GP, FileSignatureValidator.verify(threeGp, threeGp.size, "video/mp4"))
    assertEquals(SupportedImportType.THREE_GP, FileSignatureValidator.verify(threeGp, threeGp.size, "video/quicktime"))
    assertEquals(SupportedImportType.MP4, FileSignatureValidator.verify(mp4, mp4.size, "video/quicktime"))
    assertEquals(SupportedImportType.MP4, FileSignatureValidator.verify(mp4, mp4.size, "video/3gpp"))

    // Normal .mp4 reported as video/mp4 with major brand isom or mp42 and compatible brand 3gp4
    val mp4IsomWith3gp4 = ftypBox("isom", "isom", "3gp4")
    val mp4V2With3gp4 = ftypBox("mp42", "mp42", "3gp4")
    assertEquals(
      SupportedImportType.THREE_GP,
      FileSignatureValidator.verify(mp4IsomWith3gp4, mp4IsomWith3gp4.size, "video/mp4"),
    )
    assertEquals(
      SupportedImportType.THREE_GP,
      FileSignatureValidator.verify(mp4V2With3gp4, mp4V2With3gp4.size, "video/mp4"),
    )

    // Still reject cross-container (WebM vs ISO BMFF) and non-video reported MIME types
    assertNull(FileSignatureValidator.verify(mp4, mp4.size, "video/webm"))
    assertNull(FileSignatureValidator.verify(mov, mov.size, "video/webm"))
    assertNull(FileSignatureValidator.verify(threeGp, threeGp.size, "video/webm"))
    assertNull(FileSignatureValidator.verify(webm, webm.size, "video/mp4"))
    assertNull(FileSignatureValidator.verify(webm, webm.size, "video/quicktime"))
    assertNull(FileSignatureValidator.verify(webm, webm.size, "video/3gpp"))
    assertNull(FileSignatureValidator.verify(mp4, mp4.size, "image/jpeg"))
    assertNull(FileSignatureValidator.verify(mp4, mp4.size, "audio/mp4"))
    assertNull(FileSignatureValidator.verify(mp4, mp4.size, "application/pdf"))
    assertNull(FileSignatureValidator.verify(mp4, mp4.size, "text/plain"))
    assertNull(FileSignatureValidator.verify(webm, webm.size, "image/png"))
    assertNull(FileSignatureValidator.verify(webm, webm.size, "audio/webm"))
    byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).let {
      assertNull(FileSignatureValidator.verify(it, it.size, "video/mp4"))
    }
  }

  // --- Backward compatibility & backup/restore (Standard + Fortress) ---

  @Test
  fun indexAndBackupManifest_decodeLegacyTypesAndRejectUnknownType() {
    val entries = listOf(VaultItemType.DOCUMENT, VaultItemType.IMAGE, VaultItemType.NOTE).mapIndexed { idx, t ->
      VaultItemMetadata(
        objectId = ByteArray(16) { (idx + 1).toByte() },
        wrappedDek = byteArrayOf(1, 2, 3),
        name = "item_$idx",
        type = t,
        mimeType = when (t) {
          VaultItemType.DOCUMENT -> "application/pdf"
          VaultItemType.IMAGE -> "image/png"
          VaultItemType.NOTE -> "text/plain"
          VaultItemType.VIDEO -> "video/mp4"
        },
        plaintextSizeBytes = 10L,
        createdAtEpochMs = 1L,
        updatedAtEpochMs = 2L,
        ciphertextLengthBytes = 66L,
      )
    }
    val legacyIndexBytes = VaultIndex(revision = 3L, items = entries).encode()
    val decodedIndex = (VaultIndex.decode(legacyIndexBytes) as CryptoResult.Success).value
    assertEquals(3, decodedIndex.items.size)
    assertEquals(listOf(VaultItemType.DOCUMENT, VaultItemType.IMAGE, VaultItemType.NOTE), decodedIndex.items.map { it.type })

    // Corrupt first item's type byte to 0x05 and confirm fail-closed
    val badIndex = legacyIndexBytes.copyOf()
    val typeOffset = findFirstTypeOffset(badIndex)
    badIndex[typeOffset] = 0x05
    assertTrue(VaultIndex.decode(badIndex) is CryptoResult.Failure)

    // Legacy backup manifest
    val manifestEntries = entries.map { meta ->
      BackupManifestItem(meta, ByteArray(32) { 7 })
    }
    val legacyManifestBytes = BackupManifest(createdAtEpochMs = 100L, indexRevision = 3L, items = manifestEntries).encode()
    val decodedManifest = (BackupManifest.decode(legacyManifestBytes, engine::expectedStreamCiphertextLength) as CryptoResult.Success).value
    assertEquals(3, decodedManifest.items.size)

    val badManifest = legacyManifestBytes.copyOf()
    val manifestTypeOffset = findFirstTypeOffset(badManifest)
    badManifest[manifestTypeOffset] = 0x05
    assertTrue(BackupManifest.decode(badManifest, engine::expectedStreamCiphertextLength) is CryptoResult.Failure)
  }

  private fun findFirstTypeOffset(bytes: ByteArray): Int {
    // Look for "item_0" UTF-8; type byte immediately follows it.
    val needle = "item_0".toByteArray(Charsets.UTF_8)
    for (i in 0..bytes.size - needle.size - 1) {
      if (needle.indices.all { bytes[i + it] == needle[it] }) {
        return i + needle.size
      }
    }
    error("item_0 not found")
  }

  @Test
  fun videoSurvivesBackupVerifyAndRestore_standardAndFortress() {
    for (mode in listOf(SecurityMode.STANDARD, SecurityMode.HARDWARE_BOUND)) {
      val fakeProvider = FakeFortressKeyProvider()
      val sourceRepo = createRepo("src_${mode.name}", fakeProvider)
      val (session, recoveryCode) = createAndOpenVault(sourceRepo, mode = mode)

      val videoBytes = ftypBox("isom", "isom", "mp41", payloadSuffix = "AEGIS_VIDEO_PAYLOAD_${mode.name}".toByteArray())
      val imported = (sourceRepo.importDocumentStream(
        session = session,
        inputStream = ByteArrayInputStream(videoBytes),
        rawDisplayName = "clip.mp4",
        reportedMimeType = "video/mp4",
      ) as VaultOperationResult.Success).value
      assertEquals(VaultItemType.VIDEO, imported.type)
      assertEquals("video/mp4", imported.mimeType)
      assertEquals(VaultCategory.VIDEOS, VaultCategory.fromItemType(imported.type))

      val backupManager = VaultBackupManager(engine = engine, biometricKeyDeleter = NoOpBiometricKeyDeleter(), fortressKeyProvider = fakeProvider)
      val out = ByteArrayOutputStream()
      val backupRes = backupManager.createAndVerifyBackup(
        repository = sourceRepo,
        session = session,
        outputStreamProvider = { out },
        verifyInputStreamProvider = { ByteArrayInputStream(out.toByteArray()) },
      )
      assertTrue("Backup failed for $mode: $backupRes", backupRes is BackupResult.Success)
      val backupBytes = out.toByteArray()

      val verifyRes = backupManager.verifyBackupForTestRestore(
        input = ByteArrayInputStream(backupBytes),
        recoveryCodeInput = recoveryCode.copyOf(),
      )
      assertTrue("Verify failed for $mode: $verifyRes", verifyRes is BackupResult.Success)

      val restoreProvider = FakeFortressKeyProvider()
      val restoreManager = VaultBackupManager(engine = engine, biometricKeyDeleter = NoOpBiometricKeyDeleter(), fortressKeyProvider = restoreProvider)
      val destDir = File(tempDir, "dst_${mode.name}")
      val restoreRes = restoreManager.restoreBackup(
        input = ByteArrayInputStream(backupBytes),
        recoveryCodeInput = recoveryCode.copyOf(),
        newPassphrase = "another-very-strong-passphrase".toCharArray(),
        targetVaultDir = destDir,
      )
      assertTrue("Restore failed for $mode: $restoreRes", restoreRes is BackupResult.Success)
      val destRepo = VaultRepository(destDir, engine, NoOpBiometricKeyDeleter(), restoreProvider)

      val restoredSession = (destRepo.unlockWithPassphrase("another-very-strong-passphrase".toCharArray()) as VaultOperationResult.Success).value
      val restoredItems = (destRepo.listDashboardItems(restoredSession) as VaultOperationResult.Success).value
      assertEquals(1, restoredItems.size)
      assertEquals(VaultItemType.VIDEO, restoredItems.single().metadata.type)
      val decrypted = (destRepo.readDecryptedItemBytes(restoredSession, restoredItems.single().metadata) as VaultOperationResult.Success).value
      assertArrayEquals(videoBytes, decrypted)
      restoredSession.lock()
      session.lock()
    }
  }

  // --- Part B: MediaDataSource bounds, close, and concurrency ---

  @Test
  fun inMemoryVideoDataSource_readsExactBoundsAndRejectsInvalidOrClosedReads() {
    val payload = ByteArray(100) { (it * 3 + 1).toByte() }
    val ds = InMemoryVideoDataSource(payload)

    assertEquals(100L, ds.size)
    val startBuf = ByteArray(10)
    assertEquals(10, ds.readAt(0, startBuf, 0, 10))
    assertArrayEquals(payload.copyOfRange(0, 10), startBuf)

    val midBuf = ByteArray(12)
    assertEquals(12, ds.readAt(40, midBuf, 0, 12))
    assertArrayEquals(payload.copyOfRange(40, 52), midBuf)

    val endBuf = ByteArray(10)
    assertEquals(5, ds.readAt(95, endBuf, 0, 10))
    assertArrayEquals(payload.copyOfRange(95, 100), endBuf.copyOfRange(0, 5))

    assertEquals(-1, ds.readAt(100, endBuf, 0, 10))
    assertEquals(-1, ds.readAt(500, endBuf, 0, 10))
    assertEquals(0, ds.readAt(0, endBuf, 0, 0))

    assertThrowsIO { ds.readAt(-1, endBuf, 0, 4) }
    assertThrowsIO { ds.readAt(0, endBuf, -1, 4) }
    assertThrowsIO { ds.readAt(0, endBuf, 0, -1) }
    assertThrowsIO { ds.readAt(0, endBuf, 8, 4) }
    assertThrowsIO { ds.readAt(0, endBuf, Int.MAX_VALUE, 10) }

    ds.close()
    assertTrue(payload.all { it == 0.toByte() })
    assertThrowsIO { ds.size }
    assertThrowsIO { ds.readAt(0, startBuf, 0, 4) }
  }

  @Test
  fun inMemoryVideoDataSource_concurrentCloseNeverCrashesOrReturnsZeros() {
    val pool = Executors.newFixedThreadPool(4)
    try {
      repeat(50) {
        val payload = ByteArray(8192) { 0x5A }
        val ds = InMemoryVideoDataSource(payload)
        val unexpectedFailure = AtomicBoolean(false)
        val sawZeroByte = AtomicBoolean(false)
        val readerFuture = pool.submit {
          val buf = ByteArray(256)
          try {
            while (!ds.isClosed) {
              val n = ds.readAt(0, buf, 0, buf.size)
              for (i in 0 until n.coerceAtLeast(0)) {
                if (buf[i] != 0x5A.toByte()) sawZeroByte.set(true)
              }
            }
          } catch (_: IOException) {
            // Expected once closed.
          } catch (_: Throwable) {
            unexpectedFailure.set(true)
          }
        }
        val closerFuture = pool.submit {
          Thread.yield()
          ds.close()
        }
        readerFuture.get(5, TimeUnit.SECONDS)
        closerFuture.get(5, TimeUnit.SECONDS)
        assertFalse("Unexpected exception during concurrent read/close", unexpectedFailure.get())
        assertFalse("Read zeroed bytes as valid data during close", sawZeroByte.get())
        assertTrue(payload.all { it == 0.toByte() })
      }
    } finally {
      pool.shutdownNow()
    }
  }

  // --- Part B: Strict release order, late callbacks, damaged video, no plaintext files ---

  @Test
  fun videoController_releasesPlayerOnceInStrictOrderAndIgnoresLateCallbacks() {
    val events = mutableListOf<String>()
    val payload = ByteArray(64) { 0x42 }
    lateinit var fakePlayer: FakeVideoPlayerAdapter
    val controller = InMemoryVideoController(
      playerFactory = {
        FakeVideoPlayerAdapter(onRelease = {
          events.add("player.release")
          assertFalse("Bytes must not be zeroed before player.release finishes", payload.all { it == 0.toByte() })
        }).also { fakePlayer = it }
      },
      dataSourceFactory = { bytes ->
        object : InMemoryVideoDataSource(bytes) {
          override fun close() {
            events.add("dataSource.close")
            super.close()
            if (bytes.all { it == 0.toByte() }) {
              events.add("bytes.wiped")
            }
          }
        }
      },
      onStateChanged = { /* updated state captured below */ },
      onPlayingChanged = {},
    )

    controller.open(payload)
    assertFalse("Must start paused", controller.currentState().isPlaying)
    assertFalse("Must not loop", fakePlayer.loopingEnabled)

    fakePlayer.simulatePrepared(durationMs = 10_000, width = 1920, height = 1080)
    assertTrue(controller.currentState().isPrepared)
    assertFalse("Must stay paused after prepare", controller.currentState().isPlaying)

    controller.start()
    assertTrue(controller.currentState().isPlaying)
    controller.seekTo(4_500)
    assertEquals(4_500, controller.currentState().positionMs)
    // Rotating/detaching surface keeps playback position
    controller.attachSurface(null)
    assertEquals(4_500, controller.currentState().positionMs)

    // Calling close twice only releases player once, strictly in order
    controller.close()
    controller.close()
    assertEquals(1, fakePlayer.releaseCount)
    assertEquals(listOf("player.release", "dataSource.close", "bytes.wiped"), events)
    assertTrue(payload.all { it == 0.toByte() })

    // Late callbacks after close must be ignored cleanly
    val beforeLate = controller.currentState()
    fakePlayer.simulatePrepared(durationMs = 99_000, width = 10, height = 10)
    fakePlayer.simulateCompletion()
    fakePlayer.simulateError()
    assertEquals(beforeLate, controller.currentState())
  }

  @Test
  fun damagedVideoNeverReachesPlayerAndValidVideoWritesNoPlaintextFile() {
    val repo = createRepo("viewer_video_vault")
    val (session, _) = createAndOpenVault(repo)
    val secretMarker = "UNIQUE_PLAINTEXT_VIDEO_MARKER_987654321".toByteArray()
    val videoBytes = ftypBox("isom", "isom", "mp41", payloadSuffix = secretMarker)
    val imported = (repo.importDocumentStream(
      session = session,
      inputStream = ByteArrayInputStream(videoBytes),
      rawDisplayName = "clip.mp4",
      reportedMimeType = "video/mp4",
    ) as VaultOperationResult.Success).value

    val playerCreations = AtomicInteger(0)
    var fakePlayer: FakeVideoPlayerAdapter? = null
    val viewerVm = ItemViewerViewModel(
      videoPlayerFactory = {
        playerCreations.incrementAndGet()
        FakeVideoPlayerAdapter().also { fakePlayer = it }
      },
      videoDataSourceFactory = { InMemoryVideoDataSource(it) },
    )

    // Valid video loads and plays with NO new plaintext files in filesDir/cacheDir/codeCacheDir
    val filesBefore = snapshotFiles(app.filesDir, app.cacheDir, app.codeCacheDir)
    viewerVm.loadItem(repo, session, imported.objectFileName())
    waitUntil { viewerVm.uiState.value.content is ViewerContent.VideoContent && fakePlayer != null }
    fakePlayer!!.simulatePrepared(durationMs = 5_000, width = 640, height = 360)
    viewerVm.toggleVideoPlayPause()
    val filesAfter = snapshotFiles(app.filesDir, app.cacheDir, app.codeCacheDir)
    assertEquals("Playing video must not create files in filesDir/cacheDir/codeCacheDir", filesBefore, filesAfter)
    // The last-used time is saved in the background. Wait, so its temporary file is not read half-written.
    repo.flushPendingUsageWritesForTest()
    listOf(app.filesDir, app.cacheDir, app.codeCacheDir, File(tempDir, "viewer_video_vault")).forEach { root ->
      root.walkTopDown().filter { it.isFile }.forEach { f ->
        val content = f.readBytes()
        assertFalse("Plaintext marker found in ${f.path}", containsBytes(content, secretMarker))
      }
    }
    viewerVm.clearAll()
    assertEquals(1, fakePlayer.releaseCount)

    // Now corrupt ciphertext and confirm damaged video NEVER reaches playerFactory
    val objectFile = File(File(File(tempDir, "viewer_video_vault"), "objects"), imported.objectFileName())
    val corrupted = objectFile.readBytes().apply { this[lastIndex] = (this[lastIndex].toInt() xor 0xFF).toByte() }
    objectFile.writeBytes(corrupted)
    val playerCallsBefore = playerCreations.get()
    viewerVm.loadItem(repo, session, imported.objectFileName())
    waitUntil { viewerVm.uiState.value.content is ViewerContent.Error }
    assertEquals("Damaged video must never reach player", playerCallsBefore, playerCreations.get())
  }

  // --- Part B: VaultSessionManager inactivity pause rules ---

  @Test
  fun sessionManager_pausesInactivityOnlyDuringRealPlaybackIndependentOfBackup() = runTest {
    val nowMs = AtomicLong(1_000L)
    val manager = VaultSessionManager(backgroundScope, clockMs = { nowMs.get() })
    val repo = createRepo("session_video_vault")
    val (session, _) = createAndOpenVault(repo)
    assertTrue(manager.startSession(session, repository = repo))
    val timeoutMs = manager.state.value.autoLockTimeout.durationMs

    // Pause during video playback
    manager.setVideoPlaybackActive(true)
    nowMs.addAndGet(timeoutMs + 60_000L)
    advanceTimeBy(timeoutMs + 60_000L)
    runCurrent()
    assertTrue("Vault must stay unlocked while video is playing", session.isActive)

    // Start backup while video is playing, then end video -> backup still keeps timer paused
    manager.setBackupInProgress(true)
    manager.setVideoPlaybackActive(false)
    nowMs.addAndGet(timeoutMs + 60_000L)
    advanceTimeBy(timeoutMs + 60_000L)
    runCurrent()
    assertTrue("Backup must keep timer paused after video stops", session.isActive)

    // Ending backup resumes timer from now (does not lock immediately)
    manager.setBackupInProgress(false)
    runCurrent()
    assertTrue(session.isActive)
    nowMs.addAndGet(timeoutMs + 1_000L)
    advanceTimeBy(timeoutMs + 1_000L)
    runCurrent()
    assertFalse("Vault must lock after inactivity once both flags are false", session.isActive)

    // Backgrounding, screen off, and manual lock still lock immediately while playing
    val (session2, _) = createAndOpenVault(createRepo("session_video_bg"))
    assertTrue(manager.startSession(session2))
    manager.setVideoPlaybackActive(true)
    manager.onAppBackgrounded()
    assertFalse("Backgrounding must lock even during playback", session2.isActive)

    val (session3, _) = createAndOpenVault(createRepo("session_video_screen"))
    manager.onAppForegrounded()
    assertTrue(manager.startSession(session3))
    manager.setVideoPlaybackActive(true)
    manager.onScreenOff()
    assertFalse("Screen off must lock even during playback", session3.isActive)

    val (session4, _) = createAndOpenVault(createRepo("session_video_manual"))
    assertTrue(manager.startSession(session4))
    manager.setVideoPlaybackActive(true)
    manager.lock(isManual = true)
    assertFalse("Manual lock must lock even during playback", session4.isActive)
  }

  private fun snapshotFiles(vararg roots: File): Set<String> =
    roots.flatMap { root ->
      if (!root.exists()) emptyList()
      else root.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toList()
    }.toSet()

  private fun containsBytes(haystack: ByteArray, needle: ByteArray): Boolean {
    if (needle.isEmpty() || haystack.size < needle.size) return false
    for (i in 0..haystack.size - needle.size) {
      var match = true
      for (j in needle.indices) {
        if (haystack[i + j] != needle[j]) {
          match = false
          break
        }
      }
      if (match) return true
    }
    return false
  }

  private fun assertThrowsIO(block: () -> Unit) {
    try {
      block()
      fail("Expected IOException")
    } catch (_: IOException) {
    }
  }

  private fun assertThrowsIOOrIllegal(block: () -> Unit) {
    try {
      block()
      fail("Expected IOException or IllegalArgumentException")
    } catch (_: IOException) {
    } catch (_: IllegalArgumentException) {
    }
  }
}

private class FakeVideoPlayerAdapter(
  private val onRelease: () -> Unit = {},
) : VideoPlayerAdapter {
  var loopingEnabled: Boolean = true
  var releaseCount: Int = 0
  private var playing = false
  private var pos = 0
  private var dur = 0
  private var w = 0
  private var h = 0
  private var preparedListener: (() -> Unit)? = null
  private var completionListener: (() -> Unit)? = null
  private var errorListener: ((Int, Int) -> Boolean)? = null
  private var sizeListener: ((Int, Int) -> Unit)? = null

  override fun setDataSource(dataSource: MediaDataSource) = Unit
  override fun setSurface(surface: Surface?) = Unit
  override fun setLooping(looping: Boolean) {
    loopingEnabled = looping
  }
  override fun prepareAsync() = Unit
  override fun start() {
    playing = true
  }
  override fun pause() {
    playing = false
  }
  override fun seekTo(positionMs: Int) {
    pos = positionMs
  }
  override val isPlaying: Boolean get() = playing
  override val currentPositionMs: Int get() = pos
  override val durationMs: Int get() = dur
  override val videoWidth: Int get() = w
  override val videoHeight: Int get() = h
  override fun setOnPreparedListener(listener: (() -> Unit)?) { preparedListener = listener }
  override fun setOnCompletionListener(listener: (() -> Unit)?) { completionListener = listener }
  override fun setOnErrorListener(listener: ((what: Int, extra: Int) -> Boolean)?) { errorListener = listener }
  override fun setOnVideoSizeChangedListener(listener: ((width: Int, height: Int) -> Unit)?) { sizeListener = listener }
  override fun release() {
    releaseCount += 1
    playing = false
    onRelease()
  }

  fun simulatePrepared(durationMs: Int, width: Int, height: Int) {
    dur = durationMs
    w = width
    h = height
    sizeListener?.invoke(width, height)
    preparedListener?.invoke()
  }

  fun simulateCompletion() {
    playing = false
    completionListener?.invoke()
  }

  fun simulateError() {
    errorListener?.invoke(1, -1)
  }
}

private class FakeFortressKeyProvider : FortressKeyProvider {
  private val keys = ConcurrentHashMap<String, SecretKey>()
  private val rng = SecureRandom()

  private fun keyId(vaultId: ByteArray): String = vaultId.joinToString("") { "%02x".format(it) }

  override fun generateVerifiedKey(vaultId: ByteArray): FortressCryptoResult<HardwareSecurityLevel> {
    val gen = KeyGenerator.getInstance("AES").apply { init(256, rng) }
    keys[keyId(vaultId)] = gen.generateKey()
    return FortressCryptoResult.Success(HardwareSecurityLevel.STRONGBOX)
  }

  override fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel =
    if (keys.containsKey(keyId(vaultId))) HardwareSecurityLevel.STRONGBOX else HardwareSecurityLevel.NONE

  override fun checkKeyLevel(vaultId: ByteArray): HardwareLevelCheckResult =
    if (keys.containsKey(keyId(vaultId))) {
      HardwareLevelCheckResult.VerifiedHardware(HardwareSecurityLevel.STRONGBOX)
    } else {
      HardwareLevelCheckResult.KeyMissing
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
    val key = keys[keyId(vaultId)] ?: return FortressCryptoResult.KeyMissing
    val iv = ByteArray(CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES).also { rng.nextBytes(it) }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(CryptoConstants.FORTRESS_GCM_TAG_BITS, iv))
    cipher.updateAAD(associatedData)
    return FortressCryptoResult.Success(iv + cipher.doFinal(plaintext))
  }

  override fun decryptOuter(
    vaultId: ByteArray,
    outerCiphertext: ByteArray,
    associatedData: ByteArray,
  ): FortressCryptoResult<ByteArray> {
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

private class NoOpBiometricKeyDeleter : BiometricKeyDeleter {
  override fun deleteKey(vaultId: ByteArray) = Unit
}

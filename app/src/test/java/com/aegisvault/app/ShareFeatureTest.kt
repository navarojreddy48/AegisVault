package com.aegisvault.app

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows.shadowOf
import com.aegisvault.app.crypto.BiometricKeyDeleter
import com.aegisvault.app.crypto.CryptoConstants
import com.aegisvault.app.crypto.CryptoErrorReason
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressCryptoResult
import com.aegisvault.app.crypto.FortressKeyProvider
import com.aegisvault.app.crypto.HardwareLevelCheckResult
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.platform.BiometricAvailability
import com.aegisvault.app.share.CreatedShareGrant
import com.aegisvault.app.share.ShareGrantStore
import com.aegisvault.app.share.ShareIntentLauncher
import com.aegisvault.app.share.ShareProxyCallback
import com.aegisvault.app.share.SharedItemProvider
import com.aegisvault.app.ui.viewer.InMemoryVideoDataSource
import com.aegisvault.app.ui.viewer.VideoPlayerAdapter
import com.aegisvault.app.ui.viewmodel.ItemViewerViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.ShareDialogStep
import com.aegisvault.app.ui.viewmodel.ShareFlowViewModel
import com.aegisvault.app.ui.viewmodel.ViewerContent
import com.aegisvault.app.vault.SystemPickerKind
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSessionManager
import com.aegisvault.app.vault.VaultSlot
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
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
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ShareFeatureTest {
  private val mainDispatcher = StandardTestDispatcher()
  private val engine = DefaultCryptoEngine()
  private val testPassphrase = "amber-falcon-quartz-lumen-73"
  private lateinit var tempRoot: File
  private lateinit var app: Application
  private val fakeClockMs = AtomicLong(10_000L)

  @Before
  fun setUp() {
    Dispatchers.setMain(mainDispatcher)
    app = ApplicationProvider.getApplicationContext()
    tempRoot = File(app.cacheDir, "share-test-${System.nanoTime()}").apply { mkdirs() }
    ShareGrantStore.endGrant(null)
    fakeClockMs.set(10_000L)
    ShareGrantStore.setClockForTesting { fakeClockMs.get() }
  }

  @After
  fun tearDown() {
    ShareGrantStore.endGrant(null)
    ShareGrantStore.resetClockForTesting()
    tempRoot.deleteRecursively()
    Dispatchers.resetMain()
  }

  private fun createRepo(
    name: String,
    fortressProvider: FortressKeyProvider = ShareFakeFortressKeyProvider(),
  ): Pair<VaultRepository, File> {
    val dir = File(tempRoot, name).apply { mkdirs() }
    return VaultRepository(
      vaultDir = dir,
      engine = engine,
      biometricKeyDeleter = ShareNoOpBiometricKeyDeleter(),
      fortressKeyProvider = fortressProvider,
    ) to dir
  }

  private fun createAndOpenVault(
    repo: VaultRepository,
    mode: SecurityMode = SecurityMode.STANDARD,
  ): VaultSession {
    val prep = (repo.prepareVault(testPassphrase.toCharArray(), mode) as VaultOperationResult.Success).value
    return (repo.commitPreparedVault(prep) as VaultOperationResult.Success).value
  }

  private fun waitUntil(timeoutMs: Long = 10_000L, predicate: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      mainDispatcher.scheduler.runCurrent()
      shadowOf(Looper.getMainLooper()).idle()
      if (predicate()) return
      Thread.sleep(20L)
    }
    mainDispatcher.scheduler.runCurrent()
    shadowOf(Looper.getMainLooper()).idle()
    if (!predicate()) {
      fail("Condition not met within ${timeoutMs}ms")
    }
  }

  private fun snapshotFiles(vararg dirs: File): Set<String> {
    val out = mutableSetOf<String>()
    for (dir in dirs) {
      if (!dir.exists()) continue
      dir.walkTopDown()
        .filter { it.isFile && !it.path.startsWith(tempRoot.path) }
        .forEach { out.add("${it.absolutePath}:${it.length()}") }
    }
    return out
  }

  private fun createProvider(): SharedItemProvider {
    val controller = Robolectric.buildContentProvider(SharedItemProvider::class.java)
      .create(ShareGrantStore.providerAuthority(app))
    return controller.get()
  }

  // --- Bug fix 2: video pause on Export, Share, and non-rotation onStop ---

  @Test
  fun viewerPausesPlayingVideo_onExport_andNonRotationStop_withoutAutoResume() {
    val (repo, _) = createRepo("video_pause_vault")
    val session = createAndOpenVault(repo)
    val fakeMp4 = byteArrayOf(
      0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
      'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
      0, 0, 0, 0,
      'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
      'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '1'.code.toByte(),
    )
    val meta = (repo.importDocumentStream(
      session = session,
      inputStream = ByteArrayInputStream(fakeMp4),
      rawDisplayName = "clip.mp4",
      reportedMimeType = "video/mp4",
    ) as VaultOperationResult.Success).value

    val fakePlayer = ShareFakeVideoPlayer()
    val vm = ItemViewerViewModel(
      videoPlayerFactory = { fakePlayer },
      videoDataSourceFactory = { InMemoryVideoDataSource(it) },
    )
    vm.loadItem(repo, session, meta.objectFileName())
    waitUntil { vm.uiState.value.content is ViewerContent.VideoContent }
    fakePlayer.simulatePrepared(durationMs = 5_000, width = 320, height = 240)
    vm.toggleVideoPlayPause()
    assertTrue("Video should start playing after user taps play", fakePlayer.isPlaying)

    // 1. Export pauses playing video and does not auto-resume
    vm.requestExport()
    assertFalse("Export must pause playing video", fakePlayer.isPlaying)
    vm.dismissExportDialog()
    assertFalse("Dismissing Export must not auto-resume video", fakePlayer.isPlaying)

    // 2. Non-rotation onStop pauses playing video even during picker exception
    vm.toggleVideoPlayPause()
    assertTrue(fakePlayer.isPlaying)
    val holder = VaultSessionHolder(app)
    holder.onNonRotationStopPauseVideo = { vm.pauseVideo() }
    holder.sessionManager.onAppForegrounded()
    assertTrue(holder.sessionManager.startSession(session, repository = repo))
    holder.sessionManager.beginSystemFilePickerException(SystemPickerKind.IMPORT, session, repo)
    holder.notifyNonRotationStop()
    assertFalse("Non-rotation onStop must pause playing video even with picker exception", fakePlayer.isPlaying)
    assertTrue("Picker exception keeps vault unlocked", holder.sessionManager.currentSession()?.isActive == true)

    // 3. Tapping Share pauses playing video and does not auto-resume
    vm.toggleVideoPlayPause()
    assertTrue(fakePlayer.isPlaying)
    val shareVm = ShareFlowViewModel()
    vm.pauseVideo()
    shareVm.requestShare(
      item = meta,
      repository = repo,
      session = session,
      backoffTracker = holder.backoffTrackerFor(VaultSlot.SLOT_1),
      vaultLabel = "Everyday vault",
      canOfferBiometric = false,
    )
    assertFalse("Share tap must pause playing video", fakePlayer.isPlaying)
    shareVm.dismissDialog()
    assertFalse("Dismissing Share must not auto-resume video", fakePlayer.isPlaying)

    vm.clearAll()
    holder.sessionManager.lock()
  }

  // --- Grant store, provider, metadata, random-access reads, and write refusal ---

  @Test
  fun liveToken_returnsExactBytesMetadataMime_supportsRandomAccess_refusesWrites() {
    val payload = ByteArray(1024) { ((it * 37) and 0xFF).toByte() }
    val authority = ShareGrantStore.providerAuthority(app)
    val grant = ShareGrantStore.createGrantTakeOwnership(
      plaintextBytes = payload.copyOf(),
      rawName = "../secret/report.pdf",
      mimeType = "application/pdf",
      authority = authority,
      context = app,
    )
    val uri = grant.uri!!
    assertFalse("URI must not contain file name", uri.toString().contains("report"))
    assertEquals("report.pdf", grant.displayName)
    assertTrue(ShareGrantStore.isGrantActive.value)

    val provider = createProvider()
    assertEquals("application/pdf", provider.getType(uri))
    provider.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null).use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("report.pdf", c.getString(0))
      assertEquals(payload.size.toLong(), c.getLong(1))
    }

    // Random-access reads via ShareProxyCallback
    val callback = ShareProxyCallback(grant.token, ShareGrantStore, app)
    assertEquals(payload.size.toLong(), callback.onGetSize())
    val midBuf = ByteArray(128)
    assertEquals(128, callback.onRead(300L, 128, midBuf))
    assertArrayEquals(payload.copyOfRange(300, 428), midBuf)
    val tailBuf = ByteArray(64)
    assertEquals(24, callback.onRead(1000L, 64, tailBuf))
    assertArrayEquals(payload.copyOfRange(1000, 1024), tailBuf.copyOf(24))
    assertEquals(0, callback.onRead(payload.size.toLong(), 32, tailBuf))

    // Verify Intent flags and no subject/text/label leakage
    val chooser = ShareIntentLauncher.buildShareChooserIntent(uri, "application/pdf")
    assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    @Suppress("DEPRECATION")
    val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
    assertEquals(Intent.ACTION_SEND, send.action)
    assertEquals("application/pdf", send.type)
    assertTrue((send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    assertEquals(0, send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    assertEquals(0, send.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    assertNull(send.getStringExtra(Intent.EXTRA_SUBJECT))
    assertNull(send.getStringExtra(Intent.EXTRA_TEXT))
    val clip: ClipData = send.clipData!!
    assertEquals("", clip.description.label.toString())

    // Write modes must be refused
    for (mode in listOf("w", "rw", "wt", "rwt", "wa")) {
      assertThrowsFileNotFound { provider.openFile(uri, mode) }
    }

    // Mutating operations must be refused
    try {
      provider.insert(uri, null)
      fail("Expected UnsupportedOperationException for insert")
    } catch (_: UnsupportedOperationException) {
    }
    try {
      provider.update(uri, null, null, null)
      fail("Expected UnsupportedOperationException for update")
    } catch (_: UnsupportedOperationException) {
    }
    try {
      provider.delete(uri, null, null)
      fail("Expected UnsupportedOperationException for delete")
    } catch (_: UnsupportedOperationException) {
    }
  }

  @Test
  fun unknownExpiredStoppedReplacedTokens_areRefusedAndOpenCallbackThrowsEio() {
    val authority = ShareGrantStore.providerAuthority(app)
    val provider = createProvider()
    val unknownToken = "0".repeat(32)
    val unknownUri = ShareGrantStore.buildShareUri(authority, unknownToken)

    assertNull(provider.getType(unknownUri))
    provider.query(unknownUri, null, null, null, null).use { assertEquals(0, it.count) }
    assertThrowsFileNotFound { provider.openFile(unknownUri, "r") }

    // 1. Replacement wipes previous grant and invalidates previous callback
    val firstBytes = byteArrayOf(1, 2, 3, 4, 5)
    val firstGrant = ShareGrantStore.createGrantTakeOwnership(firstBytes, "a.txt", "text/plain", authority, app)
    val firstCallback = ShareProxyCallback(firstGrant.token, ShareGrantStore, app)
    val secondGrant = ShareGrantStore.createGrantTakeOwnership(byteArrayOf(9, 8, 7), "b.txt", "text/plain", authority, app)
    assertTrue("Replaced grant bytes must be zeroed", firstBytes.all { it == 0.toByte() })
    assertNull(provider.getType(firstGrant.uri!!))
    assertThrowsEio { firstCallback.onGetSize() }
    assertThrowsEio { firstCallback.onRead(0L, 4, ByteArray(4)) }

    // 2. Expiry wipes active grant and fails open callback with EIO
    val secondCallback = ShareProxyCallback(secondGrant.token, ShareGrantStore, app)
    fakeClockMs.addAndGet(ShareGrantStore.GRANT_TTL_MS)
    assertThrowsEio { secondCallback.onRead(0L, 3, ByteArray(3)) }
    assertFalse(ShareGrantStore.isGrantActive.value)
    val secondUri = secondGrant.uri!!
    assertNull(provider.getType(secondUri))
    provider.query(secondUri, null, null, null, null).use { assertEquals(0, it.count) }
    assertThrowsFileNotFound { provider.openFile(secondUri, "r") }

    // 3. Stopping wipes active grant and fails open callback with EIO
    val thirdBytes = byteArrayOf(42, 43, 44, 45)
    val thirdGrant = ShareGrantStore.createGrantTakeOwnership(thirdBytes, "c.txt", "text/plain", authority, app)
    val thirdCallback = ShareProxyCallback(thirdGrant.token, ShareGrantStore, app)
    ShareGrantStore.endGrant(app)
    assertTrue("Stopped grant bytes must be zeroed", thirdBytes.all { it == 0.toByte() })
    assertFalse(ShareGrantStore.isGrantActive.value)
    assertThrowsEio { thirdCallback.onGetSize() }
    assertThrowsEio { thirdCallback.onRead(0L, 4, ByteArray(4)) }
  }

  @Test
  fun readRacingWithEndGrant_returnsExactBytesOrEio_neverZeros() {
    val size = 4096
    val pattern = ByteArray(size) { 0x5A.toByte() } // non-zero sentinel byte
    val pool = Executors.newFixedThreadPool(2)
    try {
      repeat(100) {
        val backing = pattern.copyOf()
        val grant = ShareGrantStore.createGrantTakeOwnership(
          plaintextBytes = backing,
          rawName = "race.bin",
          mimeType = "application/octet-stream",
          authority = ShareGrantStore.providerAuthority(app),
          context = app,
        )
        val callback = ShareProxyCallback(grant.token, ShareGrantStore, app)
        val gate = CountDownLatch(1)
        val error = AtomicReference<Throwable?>(null)

        val reader = pool.submit {
          gate.await()
          val buf = ByteArray(size)
          try {
            val read = callback.onRead(0L, size, buf)
            if (read != size) {
              error.compareAndSet(null, AssertionError("Unexpected short read: $read"))
            } else {
              for (b in buf) {
                if (b != 0x5A.toByte()) {
                  error.compareAndSet(null, AssertionError("Observed corrupted/zeroed byte: $b"))
                  break
                }
              }
            }
          } catch (e: ErrnoException) {
            if (e.errno != OsConstants.EIO) {
              error.compareAndSet(null, AssertionError("Expected EIO, got errno=${e.errno}"))
            }
          } catch (t: Throwable) {
            error.compareAndSet(null, t)
          }
        }
        val stopper = pool.submit {
          gate.await()
          ShareGrantStore.endGrant(app)
        }
        gate.countDown()
        reader.get(5, TimeUnit.SECONDS)
        stopper.get(5, TimeUnit.SECONDS)
        error.get()?.let { throw it }
        assertTrue("Grant bytes must be zeroed after end", backing.all { it == 0.toByte() })
      }
    } finally {
      pool.shutdownNow()
    }
  }

  // --- Lifecycle: lock keeps grant alive, unlock ends grant, screen off ends grant ---

  @Test
  fun lockKeepsGrantAlive_whileUnlockAndScreenOffEndAndWipeIt() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    try {
      val (repo, _) = createRepo("lifecycle_vault")
      val session1 = createAndOpenVault(repo)
      val manager = VaultSessionManager(scope = scope, clockMs = { fakeClockMs.get() })
      manager.setOnVaultUnlockedHook { ShareGrantStore.endGrant(app) }
      manager.onAppForegrounded()
      assertTrue(manager.startSession(session1, repository = repo))

      val payload = "keep-alive-after-lock".toByteArray()
      val grant = ShareGrantStore.createGrantTakeOwnership(
        plaintextBytes = payload,
        rawName = "doc.txt",
        mimeType = "text/plain",
        authority = ShareGrantStore.providerAuthority(app),
        context = app,
      )
      // Locking wipes session and keys while keeping grant alive
      manager.lock()
      assertFalse(session1.isActive)
      assertTrue("Grant must survive lock until deadline", ShareGrantStore.isGrantActive.value)
      assertNotNull(ShareGrantStore.getMetadataIfLive(grant.token, app))

      // Unlocking a vault ends and wipes the grant
      val session2 = (repo.unlockWithPassphrase(testPassphrase.toCharArray()) as VaultOperationResult.Success).value
      assertTrue(manager.startSession(session2, repository = repo))
      assertFalse("Unlocking must end active share grant", ShareGrantStore.isGrantActive.value)
      assertTrue("Grant bytes must be zeroed on unlock", payload.all { it == 0.toByte() })

      // Screen off ends and wipes the grant (same as MainActivity.screenOffReceiver)
      val payload2 = "wipe-on-screen-off".toByteArray()
      ShareGrantStore.createGrantTakeOwnership(
        plaintextBytes = payload2,
        rawName = "doc2.txt",
        mimeType = "text/plain",
        authority = ShareGrantStore.providerAuthority(app),
        context = app,
      )
      ShareGrantStore.endGrant(app)
      manager.onScreenOff()
      assertFalse(session2.isActive)
      assertFalse(ShareGrantStore.isGrantActive.value)
      assertTrue(payload2.all { it == 0.toByte() })
    } finally {
      scope.cancel()
    }
  }

  // --- Damaged item, wrong passphrase, backoff never reset, biometric failure, Fortress ---

  @Test
  fun damagedItem_wrongPassphrase_failedBiometric_andFortress_neverCreateGrant() = runBlocking {
    val (repo, repoDir) = createRepo("gate_vault")
    val session = createAndOpenVault(repo)
    val secretBytes = "secret-plaintext-123".toByteArray()
    val meta = (repo.importDocumentStream(
      session = session,
      inputStream = ByteArrayInputStream(secretBytes),
      rawDisplayName = "note.txt",
      reportedMimeType = "text/plain",
    ) as VaultOperationResult.Success).value

    val now = AtomicLong(1_000L)
    val tracker = UnlockBackoffTracker { now.get() }
    val shareVm = ShareFlowViewModel()
    val authority = ShareGrantStore.providerAuthority(app)

    // Wrong passphrase creates no grant and records failure in tracker
    shareVm.requestShare(meta, repo, session, tracker, "Everyday vault", canOfferBiometric = false)
    shareVm.proceedToReauth()
    shareVm.updatePassphrase("wrong-passphrase-value")
    var grantCreated = false
    shareVm.verifyPassphraseAndShare(authority, app) { grantCreated = true }
    waitUntil { !shareVm.uiState.value.isVerifying && shareVm.uiState.value.errorRes != null }
    assertFalse(grantCreated)
    assertFalse(ShareGrantStore.isGrantActive.value)
    assertTrue("Tracker must record failure", tracker.failedAttempts > 0)

    // Correct passphrase must NOT reset tracker
    val failuresBefore = tracker.failedAttempts
    shareVm.updatePassphrase(testPassphrase)
    now.addAndGet(tracker.remainingDelayMs() + 100L)
    shareVm.verifyPassphraseAndShare(authority, app) { grantCreated = true }
    waitUntil { grantCreated }
    assertTrue(ShareGrantStore.isGrantActive.value)
    assertEquals("Share must NEVER reset backoff tracker", failuresBefore, tracker.failedAttempts)
    ShareGrantStore.endGrant(app)

    // Fingerprint callback WITHOUT decrypted envelope creates NO grant
    shareVm.requestShare(meta, repo, session, tracker, "Everyday vault", canOfferBiometric = true)
    shareVm.proceedToReauth()
    var bioGranted = false
    shareVm.handleBiometricDecryptionResult(
      vmkRes = CryptoResult.Failure(CryptoErrorReason.AUTHENTICATION_FAILED),
      repository = repo,
      session = session,
      item = meta,
      authority = authority,
      context = app,
      onGrantReady = { bioGranted = true },
    )
    assertFalse(bioGranted)
    assertFalse(ShareGrantStore.isGrantActive.value)
    assertNotNull(shareVm.uiState.value.errorRes)

    // Successful decrypted VMK approves AND immediately zeroes VMK bytes
    val fakeVmk = ByteArray(32) { 0x7F }
    shareVm.handleBiometricDecryptionResult(
      vmkRes = CryptoResult.Success(fakeVmk),
      repository = repo,
      session = session,
      item = meta,
      authority = authority,
      context = app,
      onGrantReady = { bioGranted = true },
    )
    assertTrue(bioGranted)
    assertTrue("Decrypted VMK bytes must be wiped immediately", fakeVmk.all { it == 0.toByte() })
    ShareGrantStore.endGrant(app)

    // Corrupt/shorten the ciphertext object file -> never creates a grant
    val objFile = File(File(repoDir, "objects"), meta.objectFileName())
    assertTrue(objFile.exists())
    objFile.writeBytes(objFile.readBytes().copyOf(12))
    val filesBefore = snapshotFiles(app.filesDir, app.cacheDir, app.codeCacheDir)
    var damagedGranted = false
    shareVm.requestShare(meta, repo, session, tracker, "Everyday vault", canOfferBiometric = false)
    shareVm.proceedToReauth()
    shareVm.updatePassphrase(testPassphrase)
    shareVm.verifyPassphraseAndShare(authority, app) { damagedGranted = true }
    waitUntil { shareVm.uiState.value.step == ShareDialogStep.NONE && shareVm.uiState.value.statusMessageRes != null }
    assertFalse(damagedGranted)
    assertFalse(ShareGrantStore.isGrantActive.value)
    assertEquals(filesBefore, snapshotFiles(app.filesDir, app.cacheDir, app.codeCacheDir))

    // Fortress vault NEVER offers fingerprint even if availability is AVAILABLE
    val (fortressRepo, _) = createRepo("fortress_gate")
    val fSession = createAndOpenVault(fortressRepo, SecurityMode.HARDWARE_BOUND)
    assertFalse(
      "Fortress must never allow biometric share confirmation",
      ShareFlowViewModel.isBiometricShareAllowed(app, fortressRepo, fSession, BiometricAvailability.AVAILABLE),
    )
    shareVm.requestShare(meta, fortressRepo, fSession, tracker, "Fortress", canOfferBiometric = true)
    assertFalse("Fortress UI state must never offer fingerprint", shareVm.uiState.value.canUseBiometric)
    fSession.lock()
    session.lock()
  }

  // --- Unsaved note text & no plaintext written to disk/cache ---

  @Test
  fun sharingUnsavedNote_sharesNewText_andWritesNoPlaintextFilesToDisk() {
    val (repo, _) = createRepo("note_share_vault")
    val session = createAndOpenVault(repo)
    val original = (repo.saveNote(session, null, "Draft", "old text".toByteArray()) as VaultOperationResult.Success).value

    val noteVm = NoteEditorViewModel()
    noteVm.setAutosaveEnabled(false)
    noteVm.loadExistingNote(repo, session, original.objectFileName(), editingSessionId = "share-edit-1")
    waitUntil { noteVm.uiState.value.body == "old text" }

    noteVm.updateBody("updated secret note body", repo, session)
    assertTrue(noteVm.uiState.value.isDirty)

    val readyRef = AtomicReference<VaultItemMetadata?>(null)
    noteVm.prepareForShare(repo, session) { saved -> readyRef.set(saved) }
    waitUntil { readyRef.get() != null }

    val filesBefore = snapshotFiles(app.filesDir, app.cacheDir, app.codeCacheDir)
    val shareVm = ShareFlowViewModel()
    val authority = ShareGrantStore.providerAuthority(app)
    val grantRef = AtomicReference<CreatedShareGrant?>(null)
    shareVm.requestShare(
      item = readyRef.get()!!,
      repository = repo,
      session = session,
      backoffTracker = UnlockBackoffTracker { fakeClockMs.get() },
      vaultLabel = "Everyday vault",
      canOfferBiometric = false,
    )
    shareVm.proceedToReauth()
    shareVm.updatePassphrase(testPassphrase)
    shareVm.verifyPassphraseAndShare(authority, app) { grantRef.set(it) }
    waitUntil { grantRef.get() != null }

    val grant = grantRef.get()!!
    val buf = ByteArray(grant.sizeBytes.toInt())
    val read = ShareGrantStore.readIfLive(grant.token, 0L, buf.size, buf, app)
    assertEquals(buf.size, read)
    assertEquals("updated secret note body", String(buf, Charsets.UTF_8))

    // No new plaintext files in filesDir, cacheDir, or codeCacheDir
    val filesAfter = snapshotFiles(app.filesDir, app.cacheDir, app.codeCacheDir)
    assertEquals(filesBefore, filesAfter)

    // Probe whether StorageManager.openProxyFileDescriptor runs under Robolectric
    val provider = createProvider()
    val proxySupported = try {
      provider.openFile(grant.uri!!, "r").close()
      true
    } catch (_: FileNotFoundException) {
      false
    }
    println("ROBOLECTRIC_PROXY_FD_SUPPORTED=$proxySupported")

    ShareGrantStore.endGrant(app)
    session.lock()
  }

  // --- Sharing fixes ---

  private fun newGrant(bytes: ByteArray = byteArrayOf(1, 2, 3)) = ShareGrantStore.createGrantTakeOwnership(
    plaintextBytes = bytes,
    rawName = "a.txt",
    mimeType = "text/plain",
    authority = ShareGrantStore.providerAuthority(app),
    context = app,
  )

  @Test
  fun grantEndsByItselfAtItsDeadline_andAnOldTimerNeverEndsANewerGrant() {
    val looper = shadowOf(Looper.getMainLooper())
    val first = byteArrayOf(1, 2, 3)
    newGrant(first)
    looper.idleFor(java.time.Duration.ofMinutes(4))
    assertTrue(ShareGrantStore.isGrantActive.value)
    val second = byteArrayOf(4, 5, 6)
    newGrant(second)
    // The first grant's deadline passes here.
    looper.idleFor(java.time.Duration.ofMinutes(2))
    assertTrue("An old timer must not end a newer grant", ShareGrantStore.isGrantActive.value)
    looper.idleFor(java.time.Duration.ofMinutes(3).plusSeconds(1))
    assertFalse(ShareGrantStore.isGrantActive.value)
    assertTrue(second.all { it == 0.toByte() })
  }

  @Test
  fun screenOffEndsGrantWithoutAnyActivity_andReceiverIsRemovedAfterwards() {
    val shadowApp = shadowOf(app as android.app.Application)
    fun receivers() = shadowApp.registeredReceivers.count { it.intentFilter.hasAction(Intent.ACTION_SCREEN_OFF) }
    val before = receivers()
    val bytes = byteArrayOf(7, 8, 9)
    newGrant(bytes)
    newGrant(byteArrayOf(1)).also { assertTrue(bytes.all { b -> b == 0.toByte() }) }
    assertEquals("A replaced grant must remove its receiver", before + 1, receivers())
    app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
    shadowOf(Looper.getMainLooper()).idle()
    assertFalse(ShareGrantStore.isGrantActive.value)
    assertEquals(before, receivers())
  }

  private fun reauth(
    vm: ShareFlowViewModel,
    repo: VaultRepository,
    session: VaultSession,
    item: com.aegisvault.app.vault.VaultItemMetadata,
    tracker: com.aegisvault.app.vault.UnlockBackoffTracker,
    passphrase: String,
    onGrant: (com.aegisvault.app.share.CreatedShareGrant) -> Unit = {},
  ) {
    vm.requestShare(item, repo, session, tracker, "Vault", canOfferBiometric = false)
    vm.proceedToReauth()
    vm.updatePassphrase(passphrase)
    vm.verifyPassphraseAndShare(ShareGrantStore.providerAuthority(app), app, onGrant)
  }

  @Test
  fun sharedNoteGetsTxtName_butKeepsItsTitleInTheVault() {
    val (repo, _) = createRepo("txt_name")
    val session = createAndOpenVault(repo)
    val note = (repo.saveNote(session, null, "Plan", "x".toByteArray()) as VaultOperationResult.Success).value
    val vm = ShareFlowViewModel()
    var name: String? = null
    val tracker = com.aegisvault.app.vault.UnlockBackoffTracker { 0L }
    reauth(vm, repo, session, note, tracker, testPassphrase) { name = it.displayName }
    waitUntil { name != null }
    assertEquals("Plan.txt", name)
    val kept = (repo.listDashboardItems(session) as VaultOperationResult.Success).value.single()
    assertEquals("Plan", kept.metadata.name)
    session.lock()
  }

  @Test
  fun hardwareKeyProblemIsNotCalledAWrongPassphrase_andIsNotCounted() {
    val provider: FortressKeyProvider = ShareFakeFortressKeyProvider()
    var failure: FortressCryptoResult<ByteArray>? = null
    val failing = object : FortressKeyProvider by provider {
      override fun decryptOuter(vaultId: ByteArray, outerCiphertext: ByteArray, associatedData: ByteArray) =
        failure ?: provider.decryptOuter(vaultId, outerCiphertext, associatedData)
    }
    val (repo, _) = createRepo("fortress_hw", failing)
    val session = createAndOpenVault(repo, SecurityMode.HARDWARE_BOUND)
    val note = (repo.saveNote(session, null, "Plan", "x".toByteArray()) as VaultOperationResult.Success).value
    val tracker = com.aegisvault.app.vault.UnlockBackoffTracker { 0L }
    for ((result, message) in listOf(
      FortressCryptoResult.TemporaryFailure("x") to R.string.unlock_error_hardware_key_temporary,
      FortressCryptoResult.KeyMissing to R.string.unlock_error_hardware_key_missing,
      FortressCryptoResult.AuthenticationFailed to R.string.unlock_error_hardware_key_mismatch,
    )) {
      failure = result
      val vm = ShareFlowViewModel()
      reauth(vm, repo, session, note, tracker, testPassphrase)
      waitUntil { vm.uiState.value.errorRes != null }
      assertEquals(message, vm.uiState.value.errorRes)
      assertEquals(0, tracker.failedAttempts)

      val viewer = ItemViewerViewModel()
      viewer.loadItem(repo, session, note.objectFileName())
      waitUntil { viewer.uiState.value.item != null }
      viewer.requestExport()
      viewer.proceedToExportReauth()
      viewer.updateExportPassphrase(testPassphrase)
      viewer.verifyPassphraseForExport(repo, tracker) { fail("Must not be authorized") }
      waitUntil { viewer.uiState.value.export.errorRes != null }
      assertEquals(message, viewer.uiState.value.export.errorRes)
      viewer.clearAll()
    }
    failure = null
    val vm = ShareFlowViewModel()
    reauth(vm, repo, session, note, tracker, "wrong words here")
    waitUntil { vm.uiState.value.errorRes != null }
    assertEquals(R.string.share_reauth_error, vm.uiState.value.errorRes)
    assertEquals(1, tracker.failedAttempts)
    assertFalse(ShareGrantStore.isGrantActive.value)
    session.lock()
  }

  @Test
  fun runningOutOfMemoryWhileSharingShowsAMessageAndCreatesNoGrant() {
    val outOfMemory = object : com.aegisvault.app.crypto.CryptoEngine by engine {
      override fun decryptStream(dek: ByteArray, input: java.io.InputStream, associatedData: ByteArray):
        com.aegisvault.app.crypto.CryptoResult<ByteArray> = throw OutOfMemoryError("test")
    }
    val repo = VaultRepository(
      vaultDir = File(tempRoot, "oom").apply { mkdirs() },
      engine = outOfMemory,
      biometricKeyDeleter = ShareNoOpBiometricKeyDeleter(),
      fortressKeyProvider = ShareFakeFortressKeyProvider(),
    )
    val session = createAndOpenVault(repo)
    val note = (repo.saveNote(session, null, "Big", "x".toByteArray()) as VaultOperationResult.Success).value
    val vm = ShareFlowViewModel()
    reauth(vm, repo, session, note, com.aegisvault.app.vault.UnlockBackoffTracker { 0L }, testPassphrase) {
      fail("No grant may be created")
    }
    waitUntil { vm.uiState.value.statusMessageRes != null }
    assertEquals(R.string.share_error_memory, vm.uiState.value.statusMessageRes)
    assertFalse(ShareGrantStore.isGrantActive.value)
    session.lock()
  }

  @Test
  fun emptiedNoteAsksBeforeSharingOrExportingTheOldText() {
    val (repo, _) = createRepo("emptied_note")
    val session = createAndOpenVault(repo)
    val note = (repo.saveNote(session, null, "Plan", "old secret".toByteArray()) as VaultOperationResult.Success).value
    val vm = com.aegisvault.app.ui.viewmodel.NoteEditorViewModel()
    vm.loadExistingNote(repo, session, note.objectFileName())
    waitUntil { vm.uiState.value.savedMetadata != null }
    vm.updateTitle("")
    vm.updateBody("")
    vm.prepareForShare(repo, session) { fail("Must not share the old text") }
    assertTrue(vm.uiState.value.showEmptyExistingNoteDialog)
    vm.dismissEmptyExistingNoteDialog()
    vm.requestExport(repo, session)
    assertTrue(vm.uiState.value.showEmptyExistingNoteDialog)
    assertEquals(com.aegisvault.app.ui.viewmodel.ExportDialogStep.NONE, vm.uiState.value.export.step)
    vm.clearAll()
    session.lock()
  }

  // --- Merged manifest verification ---

  @Test
  fun mergedManifest_hasNonExportedSharedItemProvider_andNoNewPermissions() {
    val pm = app.packageManager
    val pkgInfo = pm.getPackageInfo(
      app.packageName,
      PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS,
    )
    val provider = pkgInfo.providers?.firstOrNull { it.name == SharedItemProvider::class.java.name }
    assertNotNull("SharedItemProvider must be declared in merged manifest", provider)
    assertFalse("SharedItemProvider must not be exported", provider!!.exported)
    assertTrue("SharedItemProvider must allow URI permission grants", provider.grantUriPermissions)
    assertEquals(ShareGrantStore.providerAuthority(app), provider.authority)

    val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
    assertFalse("INTERNET must not be requested", "android.permission.INTERNET" in permissions)
    assertFalse("ACCESS_NETWORK_STATE must not be requested", "android.permission.ACCESS_NETWORK_STATE" in permissions)
    // AndroidX Core automatically declares app-scoped DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION.
    val nonInternalPermissions = permissions - "${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
    assertEquals(
      "Only the fingerprint, camera, and overlay-hiding permissions may be requested",
      setOf(
        "android.permission.USE_BIOMETRIC",
        "android.permission.CAMERA",
        "android.permission.HIDE_OVERLAY_WINDOWS",
      ),
      nonInternalPermissions,
    )
  }

  private fun assertThrowsEio(block: () -> Unit) {
    try {
      block()
      fail("Expected ErrnoException(EIO)")
    } catch (e: ErrnoException) {
      assertEquals(OsConstants.EIO, e.errno)
    }
  }

  private fun assertThrowsFileNotFound(block: () -> Unit) {
    try {
      block()
      fail("Expected FileNotFoundException")
    } catch (_: FileNotFoundException) {
    }
  }
}

private class ShareNoOpBiometricKeyDeleter : BiometricKeyDeleter {
  override fun deleteKey(vaultId: ByteArray) = Unit
}

private class ShareFakeVideoPlayer : VideoPlayerAdapter {
  private var playing = false
  private var preparedListener: (() -> Unit)? = null
  override fun setDataSource(dataSource: android.media.MediaDataSource) = Unit
  override fun setSurface(surface: android.view.Surface?) = Unit
  override fun setLooping(looping: Boolean) = Unit
  override fun prepareAsync() = Unit
  override fun start() { playing = true }
  override fun pause() { playing = false }
  override fun seekTo(positionMs: Int) = Unit
  override val isPlaying: Boolean get() = playing
  override val currentPositionMs: Int get() = 0
  override val durationMs: Int get() = 5_000
  override val videoWidth: Int get() = 320
  override val videoHeight: Int get() = 240
  override fun setOnPreparedListener(listener: (() -> Unit)?) { preparedListener = listener }
  override fun setOnCompletionListener(listener: (() -> Unit)?) = Unit
  override fun setOnErrorListener(listener: ((what: Int, extra: Int) -> Boolean)?) = Unit
  override fun setOnVideoSizeChangedListener(listener: ((width: Int, height: Int) -> Unit)?) = Unit
  override fun release() { playing = false }
  fun simulatePrepared(durationMs: Int, width: Int, height: Int) {
    preparedListener?.invoke()
  }
}

private class ShareFakeFortressKeyProvider : FortressKeyProvider {
  private val keys = ConcurrentHashMap<String, SecretKey>()
  private val rng = SecureRandom()
  private fun id(vaultId: ByteArray): String = vaultId.joinToString("") { "%02x".format(it) }

  override fun generateVerifiedKey(vaultId: ByteArray): FortressCryptoResult<HardwareSecurityLevel> {
    val gen = KeyGenerator.getInstance("AES").apply { init(256, rng) }
    keys[id(vaultId)] = gen.generateKey()
    return FortressCryptoResult.Success(HardwareSecurityLevel.STRONGBOX)
  }
  override fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel =
    if (keys.containsKey(id(vaultId))) HardwareSecurityLevel.STRONGBOX
    else HardwareSecurityLevel.NONE
  override fun checkKeyLevel(vaultId: ByteArray): HardwareLevelCheckResult =
    if (keys.containsKey(id(vaultId))) {
      HardwareLevelCheckResult.VerifiedHardware(HardwareSecurityLevel.STRONGBOX)
    } else {
      HardwareLevelCheckResult.KeyMissing
    }
  override fun hasKey(vaultId: ByteArray): Boolean = keys.containsKey(id(vaultId))
  override fun deleteKey(vaultId: ByteArray) { keys.remove(id(vaultId)) }
  override fun encryptOuter(vaultId: ByteArray, plaintext: ByteArray, associatedData: ByteArray): FortressCryptoResult<ByteArray> {
    val key = keys[id(vaultId)] ?: return FortressCryptoResult.KeyMissing
    val iv = ByteArray(CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES).also { rng.nextBytes(it) }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(CryptoConstants.FORTRESS_GCM_TAG_BITS, iv))
    cipher.updateAAD(associatedData)
    return FortressCryptoResult.Success(iv + cipher.doFinal(plaintext))
  }
  override fun decryptOuter(vaultId: ByteArray, outerCiphertext: ByteArray, associatedData: ByteArray): FortressCryptoResult<ByteArray> {
    val key = keys[id(vaultId)] ?: return FortressCryptoResult.KeyMissing
    val ivLen = CryptoConstants.FORTRESS_GCM_IV_SIZE_BYTES
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(CryptoConstants.FORTRESS_GCM_TAG_BITS, outerCiphertext.copyOfRange(0, ivLen)))
    cipher.updateAAD(associatedData)
    return FortressCryptoResult.Success(cipher.doFinal(outerCiphertext.copyOfRange(ivLen, outerCiphertext.size)))
  }
}

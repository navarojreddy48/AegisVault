package com.aegisvault.app

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.crypto.BiometricKeyDeleter
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressCryptoResult
import com.aegisvault.app.crypto.FortressKeyProvider
import com.aegisvault.app.crypto.HardwareLevelCheckResult
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.navigation.AegisRoute
import com.aegisvault.app.platform.WindowSecurityState
import com.aegisvault.app.ui.screens.RestoreVaultScreen
import com.aegisvault.app.ui.screens.UnlockScreen
import com.aegisvault.app.ui.theme.AegisVaultTheme
import com.aegisvault.app.ui.viewmodel.RestoreStep
import com.aegisvault.app.ui.viewmodel.RestoreVaultViewModel
import com.aegisvault.app.ui.viewmodel.UnlockUiState
import com.aegisvault.app.ui.viewmodel.WelcomeViewModel
import com.aegisvault.app.vault.BackupError
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRegistry
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSlot
import com.aegisvault.app.vault.VaultSlotInfo
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import androidx.compose.ui.test.performTextClearance
import org.junit.Assert.assertNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-mdpi")
class DualVaultFixesTest {

  @get:Rule
  val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private lateinit var app: Application
  private lateinit var engine: DefaultCryptoEngine
  private lateinit var bioDeleter: NoOpBiometricKeyDeleter
  private lateinit var tempDir: File

  @Before
  fun setUp() {
    app = ApplicationProvider.getApplicationContext()
    engine = DefaultCryptoEngine()
    bioDeleter = NoOpBiometricKeyDeleter()
    tempDir = kotlin.io.path.createTempDirectory("aegis-dual-vault-fixes").toFile()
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

  @Test
  fun dashboardSwitchVaultWithTwoVaultsEndsOnChooser() {
    val keyProvider = RecordingFortressKeyProvider()
    val registry = VaultRegistry(app.filesDir, engine, bioDeleter, keyProvider)
    val stdPass = "everyday-nav-switch-pass-1"
    val fortPass = "private-nav-switch-pass-2"
    createVault(registry, VaultSlot.SLOT_1, stdPass, SecurityMode.STANDARD).lock()
    createVault(registry, VaultSlot.SLOT_2, fortPass, SecurityMode.HARDWARE_BOUND).lock()

    val holder = VaultSessionHolder(app)
    waitForRegistryLoaded(holder)
    val stdRepo = holder.vaultRegistry.repositoryFor(VaultSlot.SLOT_1)
    val unlocked = (stdRepo.unlockWithPassphrase(stdPass.toCharArray()) as VaultOperationResult.Success).value
    holder.selectVaultSlot(VaultSlot.SLOT_1)

    composeTestRule.setContent {
      AegisVaultTheme {
        AegisVaultApp(
          windowSecurityState = WindowSecurityState(flagSecureApplied = true, skippedForDebugEmulator = false),
          sessionHolder = holder,
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.runOnIdle {
      assertTrue(holder.sessionManager.startSession(unlocked, repository = stdRepo))
    }
    // Wait until chooser shows, click Everyday vault, or navigate directly via session on dashboard
    composeTestRule.waitForIdle()
    // Ensure we are on dashboard by unlocking through the real UI on Everyday vault
    if (composeTestRule.onAllNodesWithTag("chooser_open_everyday_vault").fetchSemanticsNodes().isNotEmpty()) {
      composeTestRule.onNodeWithTag("chooser_open_everyday_vault").performClick()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("unlock_input").performTextInput(stdPass)
      composeTestRule.onNodeWithTag("unlock_submit_button").performClick()
    }
    composeTestRule.waitUntil(timeoutMillis = 15_000) {
      composeTestRule.onAllNodesWithTag("top_bar_settings_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("top_bar_settings_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("dashboard_switch_vault").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("dashboard_switch_vault").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("chooser_visibility_note").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("chooser_visibility_note").assertIsDisplayed()
    assertFalse(holder.sessionManager.state.value.isUnlocked)
  }

  @Test
  fun dashboardAddAnotherVaultEndsOnAddChoice_andAutoLockEndsOnUnlock() {
    val keyProvider = RecordingFortressKeyProvider()
    val registry = VaultRegistry(app.filesDir, engine, bioDeleter, keyProvider)
    val stdPass = "everyday-nav-add-pass-1"
    createVault(registry, VaultSlot.SLOT_1, stdPass, SecurityMode.STANDARD).lock()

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

    // Unlock via the real UI
    composeTestRule.onNodeWithTag("unlock_input").performTextInput(stdPass)
    composeTestRule.onNodeWithTag("unlock_submit_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 15_000) {
      composeTestRule.onAllNodesWithTag("top_bar_settings_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("top_bar_settings_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("dashboard_add_another_vault").fetchSemanticsNodes().isNotEmpty()
    }

    // 1. Click "Add another vault" -> must land on AddVaultChoiceScreen (Create + Restore)
    composeTestRule.onNodeWithTag("dashboard_add_another_vault").performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("add_vault_choice_create").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("add_vault_choice_create").assertIsDisplayed()
    composeTestRule.onNodeWithTag("add_vault_choice_restore").assertIsDisplayed()

    // 2. Navigate back to Unlock, unlock again, set a stale pendingPostLockRoute, and trigger auto-lock
    composeTestRule.onNodeWithTag("top_bar_back_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("unlock_input").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("unlock_input").performTextInput(stdPass)
    composeTestRule.onNodeWithTag("unlock_submit_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 15_000) {
      composeTestRule.onAllNodesWithTag("top_bar_settings_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("top_bar_settings_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("dashboard_add_another_vault").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.runOnIdle {
      holder.pendingPostLockRoute = AegisRoute.ROUTE_VAULT_CHOOSER
      holder.sessionManager.onAppBackgrounded()
    }
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("unlock_submit_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("unlock_submit_button").assertIsDisplayed()
    assertEquals(null, holder.pendingPostLockRoute)
    assertFalse(holder.sessionManager.state.value.isUnlocked)
  }

  @Test
  fun singleVaultAddAnotherVaultOpensRestoreAndRestoresMissingType() {
    // Create a Fortress backup from a separate device directory
    val otherRoot = File(tempDir, "other_device").apply { mkdirs() }
    val otherKeys = RecordingFortressKeyProvider()
    val otherRepo = VaultRepository(File(otherRoot, VaultConstants.VAULT_DIR_NAME), engine, bioDeleter, otherKeys)
    val prep = (otherRepo.prepareVault("foreign-private-pass-1".toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
    val recovery = prep.recoveryCodeChars.copyOf()
    val otherSession = (otherRepo.commitPreparedVault(prep) as VaultOperationResult.Success).value
    val backupBytes = createBackupBytes(VaultBackupManager(engine, bioDeleter, otherKeys), otherRepo, otherSession)
    otherSession.lock()
    val backupFile = File(tempDir, "private.aegisbackup").apply { writeBytes(backupBytes) }

    // Install one healthy Standard vault in app.filesDir/vault
    val keyProvider = RecordingFortressKeyProvider()
    val registry = VaultRegistry(app.filesDir, engine, bioDeleter, keyProvider)
    createVault(registry, VaultSlot.SLOT_1, "everyday-one-vault-pass", SecurityMode.STANDARD).lock()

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
      composeTestRule.onAllNodesWithTag("unlock_add_another_vault_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("unlock_add_another_vault_button").performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("add_vault_choice_restore").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("add_vault_choice_restore").performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag("restore_pick_file_button").fetchSemanticsNodes().isNotEmpty()
    }
    composeTestRule.onNodeWithTag("restore_pick_file_button").assertIsDisplayed()

    // Now execute the restore of the missing type (HARDWARE_BOUND) into the free slot
    val bm = VaultBackupManager(engine, bioDeleter, keyProvider)
    val freeRepo = registry.findFreeRepository()!!
    val res = bm.restoreBackup(
      input = ByteArrayInputStream(backupFile.readBytes()),
      recoveryCodeInput = recovery,
      newPassphrase = "restored-private-pass-2".toCharArray(),
      targetVaultDir = freeRepo.vaultDirForBackup(),
      registry = registry,
    )
    assertTrue("Expected missing-type restore to succeed, got $res", res is BackupResult.Success)
    assertEquals(setOf(SecurityMode.STANDARD, SecurityMode.HARDWARE_BOUND), registry.existingSecurityModes())
  }

  @Test
  fun unfinishedSecondFolderRemovedFromUnlockLeavesHealthyVaultUnchanged() {
    val registry = VaultRegistry(app.filesDir, engine, bioDeleter, RecordingFortressKeyProvider())
    createVault(registry, VaultSlot.SLOT_1, "everyday-healthy-pass", SecurityMode.STANDARD).lock()
    val healthyBefore = snapshotDir(File(app.filesDir, VaultSlot.SLOT_1.dirName))

    // Simulate an interrupted creation leaving leftover temp files (no header, no objects) in slot 2
    val slot2Dir = File(app.filesDir, VaultSlot.SLOT_2.dirName).apply { mkdirs() }
    val tempFile = File(slot2Dir, "header.tmp").apply { writeText("leftover") }
    assertTrue(registry.snapshot().infoFor(VaultSlot.SLOT_2) is VaultSlotInfo.Unfinished)
    assertEquals(null, registry.findFreeSlot())

    val cleanupVm = WelcomeViewModel()
    cleanupVm.syncUnfinishedSetup(registry)
    waitUntilTrue { cleanupVm.uiState.value.hasUnfinishedSetup }

    composeTestRule.setContent {
      val cleanupState by cleanupVm.uiState.collectAsStateWithLifecycle()
      AegisVaultTheme {
        UnlockScreen(
          uiState = UnlockUiState(vaultSecurityMode = SecurityMode.STANDARD),
          hasUnfinishedSetup = cleanupState.hasUnfinishedSetup,
          showRemoveUnfinishedDialog = cleanupState.showRemoveUnfinishedDialog,
          removeUnfinishedError = cleanupState.removeUnfinishedError,
          onRequestRemoveUnfinishedSetup = { cleanupVm.requestRemoveUnfinishedSetup() },
          onDismissRemoveUnfinishedSetup = cleanupVm::dismissRemoveUnfinishedSetup,
          onConfirmRemoveUnfinishedSetup = { cleanupVm.confirmRemoveUnfinishedSetup(registry) },
          onNavigateBack = null,
          onInputChange = {},
          onToggleShowInput = {},
          onSwitchMode = {},
          onUnlockClick = {},
          onGoToCreateVault = {},
        )
      }
    }

    composeTestRule.onNodeWithTag("unlock_remove_unfinished_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("unlock_confirm_remove_unfinished_button").performClick()
    waitUntilTrue { registry.findFreeSlot() == VaultSlot.SLOT_2 }

    assertFalse(tempFile.exists())
    assertEquals(VaultSlot.SLOT_2, registry.findFreeSlot())
    assertDirBytesEqual(healthyBefore, snapshotDir(File(app.filesDir, VaultSlot.SLOT_1.dirName)))
  }

  @Test
  fun restoreVaultTypeAlreadyExistsErrorNeverContainsPlaceholder() {
    val keyProvider = RecordingFortressKeyProvider()
    val registry = VaultRegistry(tempDir, engine, bioDeleter, keyProvider)
    val bm = VaultBackupManager(engine, bioDeleter, keyProvider)

    // Create Standard vault A and back it up
    val rootA = File(tempDir, "dup_src").apply { mkdirs() }
    val repoA = VaultRepository(File(rootA, VaultConstants.VAULT_DIR_NAME), engine, bioDeleter, keyProvider)
    val prepA = (repoA.prepareVault("dup-std-pass-one-1".toCharArray(), SecurityMode.STANDARD) as VaultOperationResult.Success).value
    val recA = prepA.recoveryCodeChars.copyOf()
    val sessA = (repoA.commitPreparedVault(prepA) as VaultOperationResult.Success).value
    val backupFile = File(tempDir, "dup_std.aegisbackup").apply { writeBytes(createBackupBytes(bm, repoA, sessA)) }
    sessA.lock()

    // Install a DIFFERENT Standard vault in slot 1 of registry
    createVault(registry, VaultSlot.SLOT_1, "dup-std-pass-two-2", SecurityMode.STANDARD).lock()

    val vm = RestoreVaultViewModel(bm)
    vm.syncRegistryState(registry.snapshot())
    vm.onBackupFileSelected(Uri.fromFile(backupFile))
    vm.updateRecoveryCodeInput(String(recA))
    vm.inspectBackup(app.contentResolver, registry)
    waitUntilTrue { vm.uiState.value.errorRes != null }

    composeTestRule.setContent {
      val state by vm.uiState.collectAsStateWithLifecycle()
      AegisVaultTheme {
        RestoreVaultScreen(
          uiState = state,
          onNavigateBack = {},
          onPickBackupFile = {},
          onRecoveryCodeChange = {},
          onToggleShowRecoveryCode = {},
          onInspectBackup = {},
          onProceedToPassphrase = {},
          onBackToStep = {},
          onNewPassphraseChange = {},
          onConfirmPassphraseChange = {},
          onToggleShowPassphrase = {},
          onStartRestore = {},
          onConfirmFortressDowngrade = {},
          onRetryFortressRestore = {},
          onDismissFortressDowngrade = {},
          onGoToUnlock = {},
        )
      }
    }
    composeTestRule.waitForIdle()
    val resolvedError = app.getString(vm.uiState.value.errorRes!!)
    assertFalse("Restore error must never contain %1\$s: $resolvedError", resolvedError.contains("%1\$s"))
    composeTestRule.onNode(hasText("%1\$s", substring = true)).assertDoesNotExist()
    composeTestRule.onNode(hasText(resolvedError)).assertIsDisplayed()
  }

  @Test
  fun temporaryHardwareErrorWithEverydayVaultShowsRetryWithoutConversionAndRetrySucceeds() {
    val otherKeys = RecordingFortressKeyProvider()
    val otherRoot = File(tempDir, "temp_err_src").apply { mkdirs() }
    val otherRepo = VaultRepository(File(otherRoot, VaultConstants.VAULT_DIR_NAME), engine, bioDeleter, otherKeys)
    val prep = (otherRepo.prepareVault("temp-fort-src-pass".toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
    val rec = prep.recoveryCodeChars.copyOf()
    val sess = (otherRepo.commitPreparedVault(prep) as VaultOperationResult.Success).value
    val bmOther = VaultBackupManager(engine, bioDeleter, otherKeys)
    val backupFile = File(tempDir, "fort_temp.aegisbackup").apply { writeBytes(createBackupBytes(bmOther, otherRepo, sess)) }
    sess.lock()

    val targetKeys = RecordingFortressKeyProvider()
    val registry = VaultRegistry(tempDir, engine, bioDeleter, targetKeys)
    createVault(registry, VaultSlot.SLOT_1, "existing-everyday-pass", SecurityMode.STANDARD).lock()

    val bm = VaultBackupManager(engine, bioDeleter, targetKeys)
    val vm = RestoreVaultViewModel(bm)
    vm.syncRegistryState(registry.snapshot())
    vm.onBackupFileSelected(Uri.fromFile(backupFile))
    vm.updateRecoveryCodeInput(String(rec))
    vm.inspectBackup(app.contentResolver, registry)
    waitUntilTrue { vm.uiState.value.step == RestoreStep.REVIEW_BACKUP }
    vm.proceedToSetPassphrase()
    vm.updateNewPassphrase("restored-fort-temp-ok-1")
    vm.updateConfirmPassphrase("restored-fort-temp-ok-1")

    // Fail the first Fortress key generation with a TEMPORARY error
    targetKeys.failNextGenerate = FortressCryptoResult.TemporaryFailure("Transient Keystore error")
    vm.startRestore(app.contentResolver, registry)
    waitUntilTrue { vm.uiState.value.showFortressDowngradeDialog }

    assertTrue(vm.uiState.value.fortressDialogIsTemporary)
    assertFalse(vm.uiState.value.conversionBlockedStandardExists)

    composeTestRule.setContent {
      val state by vm.uiState.collectAsStateWithLifecycle()
      AegisVaultTheme {
        RestoreVaultScreen(
          uiState = state,
          onNavigateBack = {},
          onPickBackupFile = {},
          onRecoveryCodeChange = {},
          onToggleShowRecoveryCode = {},
          onInspectBackup = {},
          onProceedToPassphrase = {},
          onBackToStep = {},
          onNewPassphraseChange = {},
          onConfirmPassphraseChange = {},
          onToggleShowPassphrase = {},
          onStartRestore = {},
          onConfirmFortressDowngrade = {},
          onRetryFortressRestore = { vm.retryFortressRestore(app.contentResolver, registry) },
          onDismissFortressDowngrade = {},
          onGoToUnlock = {},
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("restore_fortress_downgrade_retry").assertIsDisplayed()
    composeTestRule.onAllNodesWithTag("restore_fortress_downgrade_confirm").fetchSemanticsNodes().let {
      assertTrue("Conversion button must NOT be shown for temporary error when Everyday vault exists", it.isEmpty())
    }
    composeTestRule.onNode(hasText("converted", substring = true, ignoreCase = true)).assertDoesNotExist()

    // Click Retry — now temporary error is cleared and restore must succeed
    composeTestRule.onNodeWithTag("restore_fortress_downgrade_retry").performClick()
    waitUntilTrue { vm.uiState.value.step == RestoreStep.SUCCESS }
    assertEquals(setOf(SecurityMode.STANDARD, SecurityMode.HARDWARE_BOUND), registry.existingSecurityModes())
  }

  @Test
  fun failedFortressRestoreDeletesOnlyTheKeyItCreated() {
    val srcKeys = RecordingFortressKeyProvider()
    val srcRoot = File(tempDir, "key_del_src").apply { mkdirs() }
    val srcRepo = VaultRepository(File(srcRoot, VaultConstants.VAULT_DIR_NAME), engine, bioDeleter, srcKeys)
    val prep = (srcRepo.prepareVault("src-fort-del-pass".toCharArray(), SecurityMode.HARDWARE_BOUND) as VaultOperationResult.Success).value
    val rec = prep.recoveryCodeChars.copyOf()
    val srcSess = (srcRepo.commitPreparedVault(prep) as VaultOperationResult.Success).value
    val restoredVaultIdHex = hex(srcSess.copyVaultId())
    srcRepo.saveNote(srcSess, null, "Fail object note", "This object will be corrupted".toByteArray())
    val backupBytes = createBackupBytes(VaultBackupManager(engine, bioDeleter, srcKeys), srcRepo, srcSess)
    srcSess.lock()

    // Corrupt the very last byte (inside the object ciphertext) so key generation runs and object verify fails
    val corruptBackup = backupBytes.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x5A).toByte() }

    val targetKeys = RecordingFortressKeyProvider()
    val registry = VaultRegistry(tempDir, engine, bioDeleter, targetKeys)
    val existingSess = createVault(registry, VaultSlot.SLOT_1, "existing-keep-me-pass", SecurityMode.STANDARD)
    val existingVaultIdHex = hex(existingSess.copyVaultId())
    existingSess.lock()

    targetKeys.deletedIds.clear()
    val bm = VaultBackupManager(engine, bioDeleter, targetKeys)
    val targetDir = registry.repositoryFor(VaultSlot.SLOT_2).vaultDirForBackup()
    val res = bm.restoreBackup(
      input = ByteArrayInputStream(corruptBackup),
      recoveryCodeInput = rec,
      newPassphrase = "new-failed-restore-pass-1".toCharArray(),
      targetVaultDir = targetDir,
      registry = registry,
    )
    assertTrue("Expected corrupt object restore to fail", res is BackupResult.Failure)
    assertEquals("Must delete ONLY the key created by the failed restore", listOf(restoredVaultIdHex), targetKeys.deletedIds)
    assertFalse("Must never delete the existing vault's key", targetKeys.deletedIds.contains(existingVaultIdHex))
    assertEquals(VaultSlot.SLOT_2, registry.findFreeSlot())
  }

  @Test
  fun suggestedBackupFileNameIncludesVaultType() {
    assertEquals(
      "aegisvault-blackbox-backup-2026-12-24.aegisbackup",
      VaultBackupManager.suggestedBackupFileName(SecurityMode.STANDARD, "2026-12-24"),
    )
    assertEquals(
      "aegisvault-fortress-backup-2026-12-24.aegisbackup",
      VaultBackupManager.suggestedBackupFileName(SecurityMode.HARDWARE_BOUND, "2026-12-24"),
    )
  }

  @Test
  fun hiddenFortressAppearsOnlyAfterItsCodeAndHidesAgainInTheBackground() {
    val registry = VaultRegistry(app.filesDir, engine, bioDeleter, RecordingFortressKeyProvider())
    createVault(registry, VaultSlot.SLOT_1, "blackbox-hidden-pass-1", SecurityMode.STANDARD).lock()
    createVault(registry, VaultSlot.SLOT_2, "fortress-hidden-pass-2", SecurityMode.HARDWARE_BOUND).lock()
    val hidden = com.aegisvault.app.vault.HiddenFortressStore(app.filesDir)
    hidden.enable("4821".toCharArray())
    try {
      val holder = VaultSessionHolder(app)
      waitForRegistryLoaded(holder)
      assertEquals(listOf(VaultSlot.SLOT_1), holder.registrySnapshot.value.existingVaults.map { it.slot })
      assertFalse(holder.registrySnapshot.value.canAddAnotherVault)

      composeTestRule.setContent {
        AegisVaultTheme {
          AegisVaultApp(
            windowSecurityState = WindowSecurityState(flagSecureApplied = true, skippedForDebugEmulator = false),
            sessionHolder = holder,
          )
        }
      }
      fun submit(text: String) {
        composeTestRule.onNodeWithTag("unlock_input").performTextInput(text)
        composeTestRule.onNodeWithTag("unlock_submit_button").performScrollTo().performClick()
      }
      composeTestRule.waitUntil(15_000) {
        composeTestRule.onAllNodesWithTag("unlock_input").fetchSemanticsNodes().isNotEmpty()
      }
      // A wrong code is an ordinary failed attempt.
      submit("1111")
      waitUntilTrue(20_000) { holder.backoffTrackerFor(VaultSlot.SLOT_1).failedAttempts == 1 }
      assertEquals(1, holder.backoffTrackerFor(VaultSlot.SLOT_1).failedAttempts)
      assertTrue(holder.isFortressConcealed())

      composeTestRule.onNodeWithTag("unlock_input").performTextClearance()
      submit("4821")
      waitUntilTrue(20_000) { holder.selectedVaultSlot.value == VaultSlot.SLOT_2 }
      assertEquals(VaultSlot.SLOT_2, holder.selectedVaultSlot.value)
      assertEquals(2, holder.registrySnapshot.value.existingVaults.size)
      // The code opens nothing.
      assertNull(holder.sessionManager.currentBinding())

      composeTestRule.runOnIdle { holder.sessionManager.onAppBackgrounded() }
      waitUntilTrue(5_000) { holder.isFortressConcealed() }
      assertTrue(holder.isFortressConcealed())
      assertEquals(VaultSlot.SLOT_1, holder.selectedVaultSlot.value)
      assertEquals(1, holder.registrySnapshot.value.existingVaults.size)
    } finally {
      hidden.disable()
    }
  }

  private fun createVault(
    registry: VaultRegistry,
    slot: VaultSlot,
    passphrase: String,
    mode: SecurityMode,
  ) = run {
    val repo = registry.repositoryFor(slot)
    val prep = (repo.prepareVault(passphrase.toCharArray(), mode) as VaultOperationResult.Success).value
    (repo.commitPreparedVault(prep) as VaultOperationResult.Success).value
  }

  private fun createBackupBytes(
    bm: VaultBackupManager,
    repo: VaultRepository,
    session: com.aegisvault.app.vault.VaultSession,
  ): ByteArray {
    val out = ByteArrayOutputStream()
    val res = bm.createAndVerifyBackup(
      repository = repo,
      session = session,
      outputStreamProvider = { out },
      verifyInputStreamProvider = { ByteArrayInputStream(out.toByteArray()) },
    )
    assertTrue("Expected backup creation to succeed, got $res", res is BackupResult.Success)
    return out.toByteArray()
  }

  private fun waitForRegistryLoaded(holder: VaultSessionHolder) {
    val deadline = System.currentTimeMillis() + 5_000L
    while (!holder.registrySnapshot.value.isLoaded && System.currentTimeMillis() < deadline) {
      Thread.sleep(20L)
    }
    assertTrue("Registry snapshot must load off the main thread", holder.registrySnapshot.value.isLoaded)
  }

  private fun waitUntilTrue(timeoutMs: Long = 10_000L, predicate: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!predicate() && System.currentTimeMillis() < deadline) {
      org.robolectric.shadows.ShadowLooper.idleMainLooper()
      Thread.sleep(25L)
    }
    org.robolectric.shadows.ShadowLooper.idleMainLooper()
    assertTrue("Timed out waiting for condition", predicate())
  }

  private fun snapshotDir(dir: File): Map<String, ByteArray> =
    if (!dir.exists()) emptyMap() else dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).path to it.readBytes() }

  private fun assertDirBytesEqual(expected: Map<String, ByteArray>, actual: Map<String, ByteArray>) {
    assertEquals(expected.keys, actual.keys)
    expected.forEach { (k, v) -> assertArrayEquals("Changed: $k", v, actual[k]) }
  }

  private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

  private class NoOpBiometricKeyDeleter : BiometricKeyDeleter {
    override fun deleteKey(vaultId: ByteArray) = Unit
  }

  private class RecordingFortressKeyProvider : FortressKeyProvider {
    private val keys = ConcurrentHashMap<String, SecretKey>()
    private val rng = SecureRandom()
    val deletedIds = CopyOnWriteArrayList<String>()
    val generateCalls = AtomicInteger(0)
    @Volatile var failNextGenerate: FortressCryptoResult<HardwareSecurityLevel>? = null

    private fun keyId(vaultId: ByteArray): String = vaultId.joinToString("") { "%02x".format(it) }

    override fun generateVerifiedKey(vaultId: ByteArray): FortressCryptoResult<HardwareSecurityLevel> {
      generateCalls.incrementAndGet()
      failNextGenerate?.let {
        failNextGenerate = null
        return it
      }
      val gen = KeyGenerator.getInstance("AES").apply { init(256, rng) }
      keys[keyId(vaultId)] = gen.generateKey()
      return FortressCryptoResult.Success(HardwareSecurityLevel.TEE)
    }

    override fun measureKeyLevel(vaultId: ByteArray): HardwareSecurityLevel =
      if (keys.containsKey(keyId(vaultId))) HardwareSecurityLevel.TEE else HardwareSecurityLevel.NONE

    override fun checkKeyLevel(vaultId: ByteArray): HardwareLevelCheckResult =
      if (keys.containsKey(keyId(vaultId))) {
        HardwareLevelCheckResult.VerifiedHardware(HardwareSecurityLevel.TEE)
      } else {
        HardwareLevelCheckResult.KeyMissing
      }

    override fun hasKey(vaultId: ByteArray): Boolean = keys.containsKey(keyId(vaultId))

    override fun deleteKey(vaultId: ByteArray) {
      val id = keyId(vaultId)
      deletedIds.add(id)
      keys.remove(id)
    }

    override fun encryptOuter(
      vaultId: ByteArray,
      plaintext: ByteArray,
      associatedData: ByteArray,
    ): FortressCryptoResult<ByteArray> {
      val key = keys[keyId(vaultId)] ?: return FortressCryptoResult.KeyMissing
      val iv = ByteArray(12).also { rng.nextBytes(it) }
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
      cipher.updateAAD(associatedData)
      return FortressCryptoResult.Success(iv + cipher.doFinal(plaintext))
    }

    override fun decryptOuter(
      vaultId: ByteArray,
      outerCiphertext: ByteArray,
      associatedData: ByteArray,
    ): FortressCryptoResult<ByteArray> {
      val key = keys[keyId(vaultId)] ?: return FortressCryptoResult.KeyMissing
      if (outerCiphertext.size < 28) return FortressCryptoResult.AuthenticationFailed
      val iv = outerCiphertext.copyOfRange(0, 12)
      val body = outerCiphertext.copyOfRange(12, outerCiphertext.size)
      return try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(associatedData)
        FortressCryptoResult.Success(cipher.doFinal(body))
      } catch (_: AEADBadTagException) {
        FortressCryptoResult.AuthenticationFailed
      }
    }
  }
}

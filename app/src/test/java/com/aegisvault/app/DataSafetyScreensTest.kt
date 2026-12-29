package com.aegisvault.app

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.aegisvault.app.ui.screens.BackupRecoveryScreen
import com.aegisvault.app.ui.screens.TrashScreen
import com.aegisvault.app.ui.viewmodel.BackupRecoveryUiState
import com.aegisvault.app.ui.viewmodel.OrganizerDialog
import com.aegisvault.app.ui.viewmodel.OrganizerUiState
import com.aegisvault.app.vault.AppPreferences
import com.aegisvault.app.vault.AutoLockTimeout
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultHealthReport
import com.aegisvault.app.vault.VaultItemIntegrity
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DataSafetyScreensTest {
  @get:Rule
  val compose = createComposeRule()

  private fun showBackup(state: BackupRecoveryUiState, onHealthy: () -> Unit = {}, onCheck: () -> Unit = {}) =
    compose.setContent {
      BackupRecoveryScreen(
        uiState = state,
        onNavigateBack = {},
        onLockVault = {},
        onCreateBackupClick = {},
        onCancelBackupClick = {},
        onBackupHealthyItems = onHealthy,
        onCheckHealthClick = onCheck,
        onTestRestoreClick = {},
        onTestRecoveryInputChange = {},
        onToggleShowTestRecovery = {},
        onSubmitTestRestore = {},
        onDismissTestRestoreDialog = {},
        onRotateRecoveryClick = {},
        onRotatePassphraseChange = {},
        onToggleShowRotatePassphrase = {},
        onSubmitRotateReauth = {},
        onProceedToRotateVerify = {},
        onReturnToRotateDisplay = {},
        onRotateChallengeChange = { _, _ -> },
        onVerifyRotateAndFinish = {},
        onDismissRotateDialog = {},
      )
    }

  @Test
  fun damagedBackupAsksBeforeLeavingFilesOut() {
    var agreed = 0
    showBackup(BackupRecoveryUiState(damagedNames = listOf("passport.jpg"), healthyCount = 7), onHealthy = { agreed++ })
    compose.onNodeWithText("• passport.jpg").assertIsDisplayed()
    compose.onNodeWithText("Back up the other 7").performClick()
    assertEquals(1, agreed)
  }

  @Test
  fun healthCheckShowsDamagedNames() {
    var checks = 0
    showBackup(
      BackupRecoveryUiState(healthReport = VaultHealthReport(9, listOf("old.pdf"), recoveryPartInDoubt = false)),
      onCheck = { checks++ },
    )
    compose.onNodeWithText("• old.pdf").performScrollTo().assertIsDisplayed()
    compose.onNodeWithTag("health_check_button").performScrollTo().performClick()
    assertEquals(1, checks)
  }

  @Test
  fun trashOnlyOffersOldItemsAndAsksFirst() {
    fun item(seed: Byte, trashedAt: Long) = DashboardVaultItem(
      VaultItemMetadata(
        objectId = ByteArray(16) { seed },
        wrappedDek = ByteArray(8),
        name = "Item $seed",
        type = VaultItemType.NOTE,
        mimeType = "text/plain",
        plaintextSizeBytes = 1,
        createdAtEpochMs = 1,
        updatedAtEpochMs = 1,
        ciphertextLengthBytes = 1,
        trashedAtEpochMs = trashedAt,
      ),
      VaultItemIntegrity.OK,
    )
    val now = VaultConstants.TRASH_RETENTION_MS + 1_000L
    val old = item(1, 1_000L)
    var opened: OrganizerDialog? = null
    compose.setContent {
      TrashScreen(
        state = OrganizerUiState(trash = listOf(old, item(2, now))),
        nowEpochMs = now,
        onNavigateBack = {},
        onLockVault = {},
        onRestore = {},
        onOpenDialog = { opened = it },
        onDismissMessage = {},
      )
    }
    compose.onAllNodesWithTag("trash_delete_expired_button").assertCountEquals(1)
    compose.onNodeWithTag("trash_delete_expired_button").performClick()
    assertEquals(OrganizerDialog.DeleteForever(setOf(old.id)), opened)
  }

  @Test
  fun autoLockTimeIsRememberedAfterTheAppRestarts() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    assertEquals(AutoLockTimeout.DEFAULT, VaultSessionHolder(app).sessionManager.state.value.autoLockTimeout)
    AppPreferences(app).setAutoLockTimeout(AutoLockTimeout.FIVE_MINUTES)
    assertEquals(AutoLockTimeout.FIVE_MINUTES, VaultSessionHolder(app).sessionManager.state.value.autoLockTimeout)
  }
}

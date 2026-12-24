package com.aegisvault.app.debug.selftest

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.crypto.selftest.SelfTestCheckResult
import com.aegisvault.app.crypto.selftest.SelfTestId
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.DetailRow
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.SectionCard

@Composable
fun SecuritySelfTestScreen(
  uiState: SecuritySelfTestUiState,
  onRunTests: () -> Unit,
  onNavigateBack: () -> Unit,
  onLockVault: () -> Unit,
) {
  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      AegisTopAppBar(
        title = stringResource(R.string.debug_self_test_title),
        onNavigateBack = onNavigateBack,
        onLockClick = onLockVault,
      )
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      Column(
        modifier = Modifier
          .widthIn(max = 640.dp)
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {
        EyebrowLabel(text = stringResource(R.string.debug_self_test_eyebrow))

        Text(
          text = stringResource(R.string.debug_self_test_description),
          style = MaterialTheme.typography.bodyLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Button(
          onClick = onRunTests,
          enabled = !uiState.isRunning,
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .testTag("debug_self_test_run_button"),
          shape = MaterialTheme.shapes.medium,
          colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
          ),
        ) {
          if (uiState.isRunning) {
            CircularProgressIndicator(
              modifier = Modifier.size(20.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(modifier = Modifier.size(10.dp))
            Text(
              text = stringResource(R.string.debug_self_test_running),
              style = MaterialTheme.typography.labelLarge,
            )
          } else {
            Text(
              text = stringResource(
                if (uiState.hasRun) R.string.debug_self_test_rerun else R.string.debug_self_test_run,
              ),
              style = MaterialTheme.typography.labelLarge,
            )
          }
        }

        if (uiState.hasRun) {
          val summaryColor = if (uiState.allPassed) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            MaterialTheme.colorScheme.errorContainer
          }
          val summaryContent = if (uiState.allPassed) {
            MaterialTheme.colorScheme.onSecondaryContainer
          } else {
            MaterialTheme.colorScheme.onErrorContainer
          }

          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = summaryColor,
            border = BorderStroke(1.dp, summaryContent.copy(alpha = 0.25f)),
          ) {
            Row(
              modifier = Modifier.padding(16.dp),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = if (uiState.allPassed) {
                  Icons.Outlined.CheckCircle
                } else {
                  Icons.Outlined.ErrorOutline
                },
                contentDescription = null,
                tint = summaryContent,
              )
              Text(
                text = stringResource(
                  if (uiState.allPassed) {
                    R.string.debug_self_test_summary_pass
                  } else {
                    R.string.debug_self_test_summary_fail
                  },
                ),
                style = MaterialTheme.typography.titleSmall,
                color = summaryContent,
              )
            }
          }

          uiState.argon2DurationMs?.let { durationMs ->
            SectionCard {
              DetailRow(
                icon = Icons.Outlined.Timer,
                title = stringResource(R.string.debug_self_test_argon2_time_label),
                subtitle = stringResource(R.string.debug_self_test_argon2_params),
                trailingText = stringResource(R.string.debug_self_test_ms_value, durationMs),
              )
            }
          }

          SectionCard {
            uiState.checks.forEachIndexed { index, result ->
              SelfTestResultRow(
                result = result,
                showDivider = index < uiState.checks.lastIndex,
              )
            }
          }
        }

        Spacer(modifier = Modifier.height(8.dp))
      }
    }
  }
}

@Composable
private fun SelfTestResultRow(
  result: SelfTestCheckResult,
  showDivider: Boolean,
) {
  val statusLabel = stringResource(
    when {
      result.skipped -> R.string.debug_self_test_status_skipped
      result.passed -> R.string.debug_self_test_status_pass
      else -> R.string.debug_self_test_status_fail
    },
  )
  val statusColor = when {
    result.skipped -> MaterialTheme.colorScheme.onSurfaceVariant
    result.passed -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.error
  }
  val title = stringResource(titleForCheck(result.id))

  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 14.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        imageVector = when {
          result.skipped -> Icons.Outlined.Timer
          result.passed -> Icons.Outlined.CheckCircle
          else -> Icons.Outlined.ErrorOutline
        },
        contentDescription = statusLabel,
        tint = statusColor,
        modifier = Modifier
          .padding(top = 2.dp)
          .size(20.dp),
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = result.detail,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Text(
        text = statusLabel,
        style = MaterialTheme.typography.labelMedium,
        color = statusColor,
      )
    }
    if (showDivider) {
      HorizontalDivider(
        modifier = Modifier.padding(start = 48.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
      )
    }
  }
}

private fun titleForCheck(id: SelfTestId): Int = when (id) {
  SelfTestId.ARGON2ID_RFC9106 -> R.string.debug_check_1_title
  SelfTestId.HKDF_RFC5869 -> R.string.debug_check_2_title
  SelfTestId.ROUND_TRIPS -> R.string.debug_check_3_title
  SelfTestId.BIT_FLIPS -> R.string.debug_check_4_title
  SelfTestId.STRUCTURAL_TAMPERING -> R.string.debug_check_5_title
  SelfTestId.CONTEXT_AND_KEY_MISMATCH -> R.string.debug_check_6_title
  SelfTestId.ARGON2_BOUNDS -> R.string.debug_check_7_title
  SelfTestId.NON_DETERMINISM -> R.string.debug_check_8_title
  SelfTestId.VAULT_CORRECT_UNLOCK -> R.string.debug_check_9_title
  SelfTestId.VAULT_WRONG_PASSPHRASE -> R.string.debug_check_10_title
  SelfTestId.VAULT_RECOVERY_UNLOCK -> R.string.debug_check_11_title
  SelfTestId.VAULT_MISTYPED_RECOVERY -> R.string.debug_check_12_title
  SelfTestId.VAULT_PASSPHRASE_CHANGE -> R.string.debug_check_13_title
  SelfTestId.VAULT_MODIFIED_HEADER -> R.string.debug_check_14_title
  SelfTestId.VAULT_MODIFIED_INDEX -> R.string.debug_check_15_title
  SelfTestId.VAULT_IMPORT_DECRYPT_ROUND_TRIP -> R.string.debug_check_16_title
  SelfTestId.VAULT_INTERRUPTED_IMPORT_CONSISTENT -> R.string.debug_check_17_title
  SelfTestId.VAULT_NO_PLAINTEXT_LEAK_SCAN -> R.string.debug_check_18_title
  SelfTestId.VAULT_BACKUP_RESTORE_ROUND_TRIP -> R.string.debug_check_19_title
  SelfTestId.VAULT_BACKUP_WRONG_RECOVERY -> R.string.debug_check_20_title
  SelfTestId.VAULT_BACKUP_MODIFIED -> R.string.debug_check_21_title
  SelfTestId.VAULT_BACKUP_TRUNCATED_EXTENDED -> R.string.debug_check_22_title
  SelfTestId.VAULT_BACKUP_DUPLICATE_OBJECT_ID -> R.string.debug_check_23_title
  SelfTestId.BIOMETRIC_KEY_REQUIRES_AUTH -> R.string.debug_check_24_title
  SelfTestId.FORTRESS_HARDWARE_PROTECTION -> R.string.debug_check_25_title
}

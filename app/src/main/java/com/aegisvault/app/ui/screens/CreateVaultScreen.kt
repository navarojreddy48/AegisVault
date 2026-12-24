package com.aegisvault.app.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.viewmodel.CreateVaultError
import com.aegisvault.app.ui.viewmodel.CreateVaultStep
import com.aegisvault.app.ui.viewmodel.CreateVaultUiState
import com.aegisvault.app.vault.PassphraseStrength

@Composable
fun CreateVaultScreen(
  uiState: CreateVaultUiState,
  onNavigateBack: () -> Unit,
  onSelectMode: (SecurityMode) -> Unit = {},
  onUseStandardMode: () -> Unit = {},
  onPassphraseChange: (String) -> Unit,
  onConfirmPassphraseChange: (String) -> Unit,
  onToggleShowPassphrase: () -> Unit,
  onSubmitCreateVault: () -> Unit,
  onGoToUnlock: () -> Unit,
  onProceedToVerification: () -> Unit,
  onReturnToRecoveryDisplay: () -> Unit,
  onChallengeInputChange: (Int, String) -> Unit,
  onVerifyRecoveryAndFinish: () -> Unit,
) {
  // Block Back (including system Back gesture) while committing the vault to disk.
  BackHandler(enabled = uiState.isCommitting) {}

  val topBarTitle = when {
    uiState.isAddingSecondVault && uiState.selectedMode == SecurityMode.HARDWARE_BOUND ->
      stringResource(R.string.create_vault_private_title)
    uiState.isAddingSecondVault && uiState.selectedMode == SecurityMode.STANDARD ->
      stringResource(R.string.create_vault_everyday_title)
    else -> stringResource(R.string.create_vault_title)
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      AegisTopAppBar(
        title = topBarTitle,
        onNavigateBack = if (uiState.isCommitting) null else onNavigateBack,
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
          .widthIn(max = 560.dp)
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {
        when (uiState.step) {
          CreateVaultStep.ENTER_PASSPHRASE -> EnterPassphraseStep(
            uiState = uiState,
            onSelectMode = onSelectMode,
            onUseStandardMode = onUseStandardMode,
            onPassphraseChange = onPassphraseChange,
            onConfirmPassphraseChange = onConfirmPassphraseChange,
            onToggleShowPassphrase = onToggleShowPassphrase,
            onSubmitCreateVault = onSubmitCreateVault,
            onGoToUnlock = onGoToUnlock,
          )
          CreateVaultStep.SHOW_RECOVERY_CODE -> ShowRecoveryCodeStep(
            selectedMode = uiState.selectedMode,
            isAddingSecondVault = uiState.isAddingSecondVault,
            recoveryGroups = uiState.recoveryGroups,
            onConfirmWrittenDown = onProceedToVerification,
          )
          CreateVaultStep.VERIFY_RECOVERY_CODE -> VerifyRecoveryCodeStep(
            isWorking = uiState.isWorking,
            isCommitting = uiState.isCommitting,
            challengeGroupIndices = uiState.challengeGroupIndices,
            challengeInputs = uiState.challengeInputs,
            hasError = uiState.errorType == CreateVaultError.RECOVERY_VERIFY_MISMATCH,
            onChallengeInputChange = onChallengeInputChange,
            onReturnToDisplay = onReturnToRecoveryDisplay,
            onVerifyAndFinish = onVerifyRecoveryAndFinish,
          )
        }
      }
    }
  }
}

@Composable
private fun EnterPassphraseStep(
  uiState: CreateVaultUiState,
  onSelectMode: (SecurityMode) -> Unit,
  onUseStandardMode: () -> Unit,
  onPassphraseChange: (String) -> Unit,
  onConfirmPassphraseChange: (String) -> Unit,
  onToggleShowPassphrase: () -> Unit,
  onSubmitCreateVault: () -> Unit,
  onGoToUnlock: () -> Unit,
) {
  EyebrowLabel(
    text = stringResource(
      if (uiState.selectedMode == SecurityMode.HARDWARE_BOUND) {
        R.string.vault_label_private
      } else {
        R.string.vault_label_everyday
      },
    ),
  )

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = stringResource(R.string.create_vault_headline),
      style = MaterialTheme.typography.headlineMedium,
      color = MaterialTheme.colorScheme.onBackground,
    )
    Text(
      text = stringResource(R.string.create_vault_description),
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }

  if (uiState.isAddingSecondVault) {
    val targetLabel = stringResource(
      if (uiState.selectedMode == SecurityMode.HARDWARE_BOUND) {
        R.string.vault_label_private
      } else {
        R.string.vault_label_everyday
      },
    )
    Surface(
      modifier = Modifier
        .fillMaxWidth()
        .testTag("create_vault_second_advice_card"),
      shape = MaterialTheme.shapes.medium,
      color = MaterialTheme.colorScheme.secondaryContainer,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
    ) {
      Column(
        modifier = Modifier.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = stringResource(R.string.create_vault_second_banner_title),
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        Text(
          text = stringResource(R.string.create_vault_second_passphrase_advice),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        Text(
          text = stringResource(R.string.create_vault_second_recovery_advice, targetLabel),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        Text(
          text = stringResource(R.string.vault_stay_separate_note),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
      }
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = stringResource(R.string.create_vault_mode_label),
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onBackground,
    )
    val allowStandard = SecurityMode.STANDARD in uiState.allowedModes
    val allowFortress = SecurityMode.HARDWARE_BOUND in uiState.allowedModes
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (allowStandard) {
        val standardSelected = uiState.selectedMode == SecurityMode.STANDARD
        Surface(
          onClick = { onSelectMode(SecurityMode.STANDARD) },
          enabled = !uiState.isWorking,
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .testTag("create_vault_mode_standard"),
          shape = MaterialTheme.shapes.medium,
          color = if (standardSelected) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            MaterialTheme.colorScheme.surface
          },
          border = BorderStroke(
            width = if (standardSelected) 1.5.dp else 1.dp,
            color = if (standardSelected) {
              MaterialTheme.colorScheme.secondary
            } else {
              MaterialTheme.colorScheme.outlineVariant
            },
          ),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = stringResource(R.string.vault_label_everyday),
              style = MaterialTheme.typography.titleSmall,
              color = if (standardSelected) {
                MaterialTheme.colorScheme.onSecondaryContainer
              } else {
                MaterialTheme.colorScheme.onSurface
              },
            )
            Text(
              text = stringResource(R.string.create_vault_mode_standard_sub),
              style = MaterialTheme.typography.bodySmall,
              color = if (standardSelected) {
                MaterialTheme.colorScheme.onSecondaryContainer
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
            )
          }
        }
      }

      if (allowFortress) {
        val fortressSelected = uiState.selectedMode == SecurityMode.HARDWARE_BOUND
        Surface(
          onClick = { onSelectMode(SecurityMode.HARDWARE_BOUND) },
          enabled = !uiState.isWorking,
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .testTag("create_vault_mode_fortress"),
          shape = MaterialTheme.shapes.medium,
          color = if (fortressSelected) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            MaterialTheme.colorScheme.surface
          },
          border = BorderStroke(
            width = if (fortressSelected) 1.5.dp else 1.dp,
            color = if (fortressSelected) {
              MaterialTheme.colorScheme.secondary
            } else {
              MaterialTheme.colorScheme.outlineVariant
            },
          ),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = stringResource(R.string.vault_label_private),
              style = MaterialTheme.typography.titleSmall,
              color = if (fortressSelected) {
                MaterialTheme.colorScheme.onSecondaryContainer
              } else {
                MaterialTheme.colorScheme.onSurface
              },
            )
            Text(
              text = stringResource(R.string.create_vault_mode_fortress_sub),
              style = MaterialTheme.typography.bodySmall,
              color = if (fortressSelected) {
                MaterialTheme.colorScheme.onSecondaryContainer
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
            )
          }
        }
      }
    }
    if (uiState.isAddingSecondVault && uiState.allowedModes.size == 1) {
      Text(
        text = stringResource(R.string.create_vault_add_missing_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (uiState.selectedMode == SecurityMode.HARDWARE_BOUND) {
      Text(
        text = stringResource(R.string.create_vault_fortress_recovery_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }

  val visualTransformation = if (uiState.showPassphrase) {
    VisualTransformation.None
  } else {
    PasswordVisualTransformation()
  }
  val passwordKeyboard = KeyboardOptions(
    keyboardType = KeyboardType.Password,
    autoCorrectEnabled = false,
  )

  OutlinedTextField(
    value = uiState.passphrase,
    onValueChange = onPassphraseChange,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("create_vault_passphrase_input"),
    enabled = !uiState.isWorking,
    singleLine = true,
    shape = MaterialTheme.shapes.medium,
    label = { Text(stringResource(R.string.create_vault_passphrase_label)) },
    visualTransformation = visualTransformation,
    keyboardOptions = passwordKeyboard,
    trailingIcon = {
      IconButton(
        onClick = onToggleShowPassphrase,
        modifier = Modifier.testTag("create_vault_toggle_visibility"),
      ) {
        Icon(
          imageVector = if (uiState.showPassphrase) {
            Icons.Outlined.VisibilityOff
          } else {
            Icons.Outlined.Visibility
          },
          contentDescription = stringResource(
            if (uiState.showPassphrase) R.string.action_hide_passphrase else R.string.action_show_passphrase,
          ),
        )
      }
    },
    colors = OutlinedTextFieldDefaults.colors(
      focusedContainerColor = MaterialTheme.colorScheme.surface,
      unfocusedContainerColor = MaterialTheme.colorScheme.surface,
      focusedBorderColor = MaterialTheme.colorScheme.secondary,
      unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
    ),
  )

  val strengthText = when {
    uiState.passphrase.isEmpty() -> stringResource(R.string.create_vault_strength_hint)
    uiState.strength == PassphraseStrength.TOO_SHORT -> stringResource(R.string.create_vault_strength_short)
    uiState.strength == PassphraseStrength.COMMON_PASSWORD -> stringResource(R.string.create_vault_strength_common)
    uiState.strength == PassphraseStrength.MINIMUM_MET -> stringResource(R.string.create_vault_strength_min)
    uiState.strength == PassphraseStrength.GOOD -> stringResource(R.string.create_vault_strength_good)
    else -> stringResource(R.string.create_vault_strength_strong)
  }
  val strengthColor = when {
    uiState.passphrase.isEmpty() -> MaterialTheme.colorScheme.onSurfaceVariant
    uiState.strength == PassphraseStrength.TOO_SHORT ||
      uiState.strength == PassphraseStrength.COMMON_PASSWORD -> MaterialTheme.colorScheme.error
    uiState.strength == PassphraseStrength.STRONG -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
  }
  Text(
    text = strengthText,
    style = MaterialTheme.typography.bodySmall,
    color = strengthColor,
  )

  OutlinedTextField(
    value = uiState.confirmPassphrase,
    onValueChange = onConfirmPassphraseChange,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("create_vault_confirm_input"),
    enabled = !uiState.isWorking,
    singleLine = true,
    shape = MaterialTheme.shapes.medium,
    label = { Text(stringResource(R.string.create_vault_confirm_label)) },
    visualTransformation = visualTransformation,
    keyboardOptions = passwordKeyboard,
    colors = OutlinedTextFieldDefaults.colors(
      focusedContainerColor = MaterialTheme.colorScheme.surface,
      unfocusedContainerColor = MaterialTheme.colorScheme.surface,
      focusedBorderColor = MaterialTheme.colorScheme.secondary,
      unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
    ),
  )

  uiState.errorType?.let { error ->
    val standardAllowed = SecurityMode.STANDARD in uiState.allowedModes
    val message = when (error) {
      CreateVaultError.TOO_SHORT -> stringResource(R.string.create_vault_strength_short)
      CreateVaultError.COMMON_PASSWORD -> stringResource(R.string.create_vault_strength_common)
      CreateVaultError.MISMATCH -> stringResource(R.string.create_vault_mismatch)
      CreateVaultError.VAULT_ALREADY_EXISTS -> stringResource(R.string.create_vault_already_exists)
      CreateVaultError.VAULT_TYPE_ALREADY_EXISTS -> stringResource(R.string.create_vault_type_already_exists)
      CreateVaultError.INTERRUPTED_RESTART -> stringResource(R.string.create_vault_interrupted_restart)
      CreateVaultError.CREATED_LOCKED_AFTER_BACKGROUND -> stringResource(R.string.create_vault_created_locked)
      CreateVaultError.FORTRESS_UNAVAILABLE -> stringResource(
        if (standardAllowed) {
          R.string.create_vault_fortress_unavailable
        } else {
          R.string.create_vault_private_unavailable_standard_exists
        },
      )
      CreateVaultError.FORTRESS_TEMPORARY_ERROR -> stringResource(
        if (standardAllowed) {
          R.string.create_vault_fortress_temporary_error
        } else {
          R.string.create_vault_private_temporary_standard_exists
        },
      )
      else -> stringResource(R.string.create_vault_error_generic)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = if (error == CreateVaultError.CREATED_LOCKED_AFTER_BACKGROUND) {
          MaterialTheme.colorScheme.secondary
        } else {
          MaterialTheme.colorScheme.error
        },
        modifier = Modifier.testTag("create_vault_error_text"),
      )
      if (error == CreateVaultError.FORTRESS_UNAVAILABLE && standardAllowed) {
        OutlinedButton(
          onClick = onUseStandardMode,
          enabled = !uiState.isWorking,
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("create_vault_use_standard_button"),
          shape = MaterialTheme.shapes.medium,
        ) {
          Text(text = stringResource(R.string.create_vault_use_standard_mode))
        }
      }
    }
  }

  Spacer(modifier = Modifier.height(4.dp))

  Button(
    onClick = onSubmitCreateVault,
    enabled = !uiState.isWorking,
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 56.dp)
      .testTag("create_vault_submit_button"),
    shape = MaterialTheme.shapes.medium,
    colors = ButtonDefaults.buttonColors(
      containerColor = MaterialTheme.colorScheme.primary,
      contentColor = MaterialTheme.colorScheme.onPrimary,
    ),
  ) {
    if (uiState.isWorking) {
      CircularProgressIndicator(
        modifier = Modifier.size(20.dp),
        strokeWidth = 2.dp,
        color = MaterialTheme.colorScheme.onPrimary,
      )
      Spacer(modifier = Modifier.size(10.dp))
      Text(
        text = stringResource(R.string.create_vault_working),
        style = MaterialTheme.typography.labelLarge,
      )
    } else {
      Text(
        text = stringResource(R.string.create_vault_submit),
        style = MaterialTheme.typography.labelLarge,
      )
    }
  }

  OutlinedButton(
    onClick = onGoToUnlock,
    enabled = !uiState.isWorking,
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 52.dp)
      .testTag("create_vault_go_unlock_button"),
    shape = MaterialTheme.shapes.medium,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    colors = ButtonDefaults.outlinedButtonColors(
      contentColor = MaterialTheme.colorScheme.primary,
    ),
  ) {
    Text(
      text = stringResource(R.string.create_vault_go_unlock),
      style = MaterialTheme.typography.labelLarge,
    )
  }
}

@Composable
private fun ShowRecoveryCodeStep(
  selectedMode: SecurityMode,
  isAddingSecondVault: Boolean,
  recoveryGroups: List<String>,
  onConfirmWrittenDown: () -> Unit,
) {
  val targetLabel = stringResource(
    if (selectedMode == SecurityMode.HARDWARE_BOUND) {
      R.string.vault_label_private
    } else {
      R.string.vault_label_everyday
    },
  )
  EyebrowLabel(text = "$targetLabel · ${stringResource(R.string.recovery_display_eyebrow)}")

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = stringResource(R.string.recovery_display_headline),
      style = MaterialTheme.typography.headlineMedium,
      color = MaterialTheme.colorScheme.onBackground,
    )
    Text(
      text = stringResource(R.string.recovery_display_body),
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (isAddingSecondVault) {
      Text(
        text = stringResource(R.string.create_vault_second_recovery_advice, targetLabel),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.secondary,
      )
    }
    if (selectedMode == SecurityMode.HARDWARE_BOUND) {
      Text(
        text = stringResource(R.string.create_vault_fortress_recovery_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Text(
      text = stringResource(R.string.recovery_leave_restarts_warning),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }

  // 9 groups of 4 displayed without SelectionContainer or Copy button.
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      recoveryGroups.chunked(3).forEachIndexed { rowIndex, rowGroups ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          rowGroups.forEachIndexed { colIndex, group ->
            val groupNumber = rowIndex * 3 + colIndex + 1
            Surface(
              modifier = Modifier.weight(1f),
              shape = MaterialTheme.shapes.small,
              color = MaterialTheme.colorScheme.surfaceContainerLow,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
              Column(
                modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                Text(
                  text = groupNumber.toString(),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                  text = group,
                  style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = MaterialTheme.typography.labelMedium.fontFamily,
                  ),
                  color = MaterialTheme.colorScheme.onSurface,
                  textAlign = TextAlign.Center,
                )
              }
            }
          }
        }
      }
    }
  }

  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.errorContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
  ) {
    Row(
      modifier = Modifier.padding(16.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        imageVector = Icons.Outlined.WarningAmber,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier
          .padding(top = 2.dp)
          .size(20.dp),
      )
      Text(
        text = stringResource(R.string.recovery_loss_warning),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onErrorContainer,
      )
    }
  }

  Button(
    onClick = onConfirmWrittenDown,
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 56.dp)
      .testTag("recovery_written_down_button"),
    shape = MaterialTheme.shapes.medium,
    colors = ButtonDefaults.buttonColors(
      containerColor = MaterialTheme.colorScheme.primary,
      contentColor = MaterialTheme.colorScheme.onPrimary,
    ),
  ) {
    Text(
      text = stringResource(R.string.recovery_display_confirm),
      style = MaterialTheme.typography.labelLarge,
    )
  }
}

@Composable
private fun VerifyRecoveryCodeStep(
  isWorking: Boolean,
  isCommitting: Boolean,
  challengeGroupIndices: List<Int>,
  challengeInputs: List<String>,
  hasError: Boolean,
  onChallengeInputChange: (Int, String) -> Unit,
  onReturnToDisplay: () -> Unit,
  onVerifyAndFinish: () -> Unit,
) {
  EyebrowLabel(text = stringResource(R.string.recovery_verify_eyebrow))

  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = stringResource(R.string.recovery_verify_headline),
      style = MaterialTheme.typography.headlineMedium,
      color = MaterialTheme.colorScheme.onBackground,
    )
    Text(
      text = stringResource(R.string.recovery_verify_body),
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }

  val codeKeyboard = KeyboardOptions(
    keyboardType = KeyboardType.Password,
    autoCorrectEnabled = false,
  )

  challengeGroupIndices.forEachIndexed { pos, groupIndex ->
    OutlinedTextField(
      value = challengeInputs.getOrElse(pos) { "" },
      onValueChange = { onChallengeInputChange(pos, it) },
      enabled = !isWorking,
      modifier = Modifier
        .fillMaxWidth()
        .testTag("recovery_verify_input_$pos"),
      singleLine = true,
      shape = MaterialTheme.shapes.medium,
      label = { Text(stringResource(R.string.recovery_verify_group_label, groupIndex + 1)) },
      keyboardOptions = codeKeyboard,
      colors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surface,
        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
        focusedBorderColor = MaterialTheme.colorScheme.secondary,
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
      ),
    )
  }

  if (isCommitting) {
    Text(
      text = stringResource(R.string.create_vault_committing_wait),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.secondary,
    )
  }

  if (hasError) {
    Text(
      text = stringResource(R.string.recovery_verify_mismatch),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.error,
    )
  }

  Button(
    onClick = onVerifyAndFinish,
    enabled = !isWorking,
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 56.dp)
      .testTag("recovery_verify_submit_button"),
    shape = MaterialTheme.shapes.medium,
    colors = ButtonDefaults.buttonColors(
      containerColor = MaterialTheme.colorScheme.primary,
      contentColor = MaterialTheme.colorScheme.onPrimary,
    ),
  ) {
    if (isCommitting) {
      CircularProgressIndicator(
        modifier = Modifier.size(20.dp),
        strokeWidth = 2.dp,
        color = MaterialTheme.colorScheme.onPrimary,
      )
      Spacer(modifier = Modifier.size(10.dp))
    }
    Text(
      text = stringResource(R.string.action_finish),
      style = MaterialTheme.typography.labelLarge,
    )
  }

  OutlinedButton(
    onClick = onReturnToDisplay,
    enabled = !isWorking,
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 52.dp)
      .testTag("recovery_verify_view_again_button"),
    shape = MaterialTheme.shapes.medium,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    colors = ButtonDefaults.outlinedButtonColors(
      contentColor = MaterialTheme.colorScheme.primary,
    ),
  ) {
    Text(
      text = stringResource(R.string.recovery_verify_show_again),
      style = MaterialTheme.typography.labelLarge,
    )
  }
}

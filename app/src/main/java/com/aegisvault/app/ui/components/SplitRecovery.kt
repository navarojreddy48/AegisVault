package com.aegisvault.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.crypto.RecoveryCodeSplitter
import com.aegisvault.app.crypto.RecoveryCodeSplitter.CombineResult
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.viewmodel.SplitRecoveryUiState

/** Groups of four, four groups on a line, the way it should be written on paper. */
internal fun formatRecoveryPart(part: String): String =
  part.chunked(4).chunked(4).joinToString("\n") { it.joinToString("  ") }

@Composable
fun SplitRecoveryCard(
  state: SplitRecoveryUiState,
  onOpen: () -> Unit,
  onInput: (String) -> Unit,
  onSplit: () -> Unit,
  onShowPart: (Int) -> Unit,
  onClose: () -> Unit,
) {
  GlassCard(contentPadding = PaddingValues(18.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(stringResource(R.string.split_title), style = MaterialTheme.typography.titleMedium)
      Text(
        stringResource(R.string.split_sub),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      GlassButton(
        text = stringResource(R.string.split_action),
        onClick = onOpen,
        isPrimary = false,
        minHeight = 48.dp,
        modifier = Modifier.fillMaxWidth(),
        testTag = "split_open",
      )
    }
  }
  if (!state.isOpen) return
  if (state.parts.isEmpty()) {
    AegisSimpleDialog(
      title = stringResource(R.string.split_title),
      body = stringResource(R.string.split_enter_body),
      confirmLabel = stringResource(R.string.split_confirm),
      busy = state.isBusy,
      confirmEnabled = state.input.isNotBlank(),
      onConfirm = onSplit,
      onDismiss = onClose,
    ) {
      RecoveryCodeField(state.input, R.string.unlock_recovery_label, "split_code_input", onInput)
      state.errorRes?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
    }
    return
  }
  val isLast = state.shownPart == state.parts.lastIndex
  // Only the buttons close this, so a stray tap can't lose the parts halfway through.
  AlertDialog(
    onDismissRequest = {},
    modifier = GlassDialogSurfaceModifier(),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    title = { Text(stringResource(R.string.split_part_title, state.shownPart + 1, state.parts.size)) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
          formatRecoveryPart(state.parts[state.shownPart]),
          fontFamily = FontFamily.Monospace,
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.testTag("split_part_text"),
        )
        Text(stringResource(R.string.split_part_body))
      }
    },
    confirmButton = {
      TextButton(
        onClick = { if (isLast) onClose() else onShowPart(state.shownPart + 1) },
        modifier = Modifier.testTag("split_next"),
      ) { Text(stringResource(if (isLast) R.string.split_done else R.string.split_next)) }
    },
    dismissButton = if (state.shownPart > 0) {
      { TextButton(onClick = { onShowPart(state.shownPart - 1) }) { Text(stringResource(R.string.split_previous)) } }
    } else {
      { TextButton(onClick = onClose) { Text(stringResource(R.string.action_cancel)) } }
    },
  )
}

/** Turns two parts back into the recovery code. [onCode] fills the ordinary recovery code box. */
@Composable
fun CombineRecoveryPartsButton(enabled: Boolean, onUserInput: () -> Unit = {}, onCode: (String) -> Unit) {
  var open by remember { mutableStateOf(false) }
  var first by remember { mutableStateOf("") }
  var second by remember { mutableStateOf("") }
  var errorRes by remember { mutableStateOf<Int?>(null) }

  fun close() {
    open = false
    first = ""
    second = ""
    errorRes = null
  }

  TextButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.testTag("combine_open")) {
    Text(stringResource(R.string.combine_action))
  }
  if (!open) return
  AegisSimpleDialog(
    title = stringResource(R.string.combine_title),
    body = stringResource(R.string.combine_body),
    confirmLabel = stringResource(R.string.combine_confirm),
    confirmEnabled = first.isNotBlank() && second.isNotBlank(),
    onConfirm = {
      when (val result = RecoveryCodeSplitter.combine(first.toCharArray(), second.toCharArray())) {
        is CombineResult.Code -> {
          val code = result.chars.concatToString().chunked(4).joinToString("-")
          result.chars.fill('\u0000')
          close()
          onCode(code)
        }
        CombineResult.FirstInvalid -> errorRes = R.string.combine_error_first
        CombineResult.SecondInvalid -> errorRes = R.string.combine_error_second
        CombineResult.SamePart -> errorRes = R.string.combine_error_same
        CombineResult.DifferentSets -> errorRes = R.string.combine_error_sets
      }
    },
    onDismiss = ::close,
  ) {
    RecoveryCodeField(first, R.string.combine_first, "combine_first") {
      onUserInput()
      first = it
      errorRes = null
    }
    RecoveryCodeField(second, R.string.combine_second, "combine_second") {
      onUserInput()
      second = it
      errorRes = null
    }
    errorRes?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("combine_error")) }
  }
}

@Composable
private fun RecoveryCodeField(value: String, labelRes: Int, tag: String, onChange: (String) -> Unit) {
  GlassTextField(
    value = value,
    onValueChange = onChange,
    singleLine = false,
    maxLines = 4,
    label = { Text(stringResource(labelRes)) },
    keyboardOptions = KeyboardOptions(
      keyboardType = KeyboardType.Password,
      autoCorrectEnabled = false,
      capitalization = KeyboardCapitalization.Characters,
    ),
    modifier = Modifier.fillMaxWidth().testTag(tag),
  )
}

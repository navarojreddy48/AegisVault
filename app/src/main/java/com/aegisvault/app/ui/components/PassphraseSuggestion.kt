package com.aegisvault.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.vault.PassphraseWords

/** Offers five random words. The person still types them once more to confirm. */
@Composable
fun PassphraseSuggestButton(enabled: Boolean = true, onUse: (String) -> Unit) {
  // Only in memory, never in saved state.
  var suggestion by remember { mutableStateOf<String?>(null) }
  TextButton(
    onClick = { suggestion = PassphraseWords.suggest() },
    enabled = enabled,
    modifier = Modifier.testTag("passphrase_suggest_button"),
  ) { Text(stringResource(R.string.passphrase_suggest)) }

  suggestion?.let { words ->
    AlertDialog(
      onDismissRequest = { suggestion = null },
      containerColor = AegisDialogSurface,
      shape = AegisCardShape,
      title = { Text(stringResource(R.string.passphrase_suggest_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(
            text = words,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("passphrase_suggest_words"),
          )
          Text(stringResource(R.string.passphrase_suggest_body))
          TextButton(
            onClick = { suggestion = PassphraseWords.suggest() },
            modifier = Modifier.testTag("passphrase_suggest_again"),
          ) { Text(stringResource(R.string.passphrase_suggest_again)) }
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            suggestion = null
            onUse(words)
          },
          modifier = Modifier.testTag("passphrase_suggest_use"),
        ) { Text(stringResource(R.string.passphrase_suggest_use)) }
      },
      dismissButton = {
        TextButton(onClick = { suggestion = null }) { Text(stringResource(R.string.action_cancel)) }
      },
    )
  }
}

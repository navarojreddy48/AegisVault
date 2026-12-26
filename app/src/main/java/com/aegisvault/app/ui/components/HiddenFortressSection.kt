package com.aegisvault.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.crypto.PinVerifier

/** Shown only inside an unlocked Fortress. [onSetPin] gets null to stop hiding. */
@Composable
fun HiddenFortressSection(
  isHidden: Boolean,
  canHide: Boolean,
  onUserInput: () -> Unit,
  onSetPin: (pin: String?, onResult: (Boolean) -> Unit) -> Unit,
) {
  var dialogOpen by remember { mutableStateOf(false) }
  var pin by remember { mutableStateOf("") }
  var repeated by remember { mutableStateOf("") }
  var visible by remember { mutableStateOf(false) }
  var busy by remember { mutableStateOf(false) }
  var errorRes by remember { mutableStateOf<Int?>(null) }

  fun close() {
    dialogOpen = false
    pin = ""
    repeated = ""
    visible = false
    errorRes = null
  }

  SectionCard {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      GlassIconTile(icon = Icons.Outlined.VisibilityOff, size = 42.dp, iconSize = 20.dp)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = stringResource(R.string.hidden_title),
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = stringResource(
            when {
              isHidden -> R.string.hidden_on
              canHide -> R.string.hidden_off
              else -> R.string.hidden_needs_blackbox
            },
          ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Switch(
        checked = isHidden,
        enabled = !busy && (isHidden || canHide),
        onCheckedChange = { enable ->
          if (enable) {
            dialogOpen = true
          } else {
            busy = true
            onSetPin(null) { busy = false }
          }
        },
        modifier = Modifier.testTag("settings_hidden_fortress_switch"),
      )
    }
  }

  if (dialogOpen) {
    AegisSimpleDialog(
      title = stringResource(R.string.hidden_title),
      body = stringResource(R.string.hidden_dialog_body),
      confirmLabel = stringResource(R.string.hidden_confirm),
      confirmEnabled = PinVerifier.isPinFormat(pin) && repeated.length == PinVerifier.PIN_LENGTH,
      busy = busy,
      onConfirm = {
        if (pin != repeated) {
          errorRes = R.string.hidden_mismatch
        } else {
          busy = true
          onSetPin(pin) { saved ->
            busy = false
            if (saved) close() else errorRes = R.string.dashboard_action_failed
          }
        }
      },
      onDismiss = ::close,
    ) {
      PassphraseField(
        value = pin,
        label = stringResource(R.string.hidden_pin_label),
        errorRes = null,
        visible = visible,
        enabled = !busy,
        onValueChange = {
          onUserInput()
          pin = it.filter { c -> c in '0'..'9' }.take(PinVerifier.PIN_LENGTH)
          errorRes = null
        },
        onToggleVisible = { visible = !visible },
        keyboardType = KeyboardType.NumberPassword,
      )
      PassphraseField(
        value = repeated,
        label = stringResource(R.string.hidden_pin_repeat_label),
        errorRes = errorRes,
        visible = visible,
        enabled = !busy,
        onValueChange = {
          onUserInput()
          repeated = it.filter { c -> c in '0'..'9' }.take(PinVerifier.PIN_LENGTH)
          errorRes = null
        },
        onToggleVisible = { visible = !visible },
        keyboardType = KeyboardType.NumberPassword,
      )
    }
  }
}

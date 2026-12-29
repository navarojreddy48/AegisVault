package com.aegisvault.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.login.PasswordGenerator
import com.aegisvault.app.login.Totp
import com.aegisvault.app.login.TotpConfig
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisSimpleDialog
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.GlassTextField
import com.aegisvault.app.ui.viewmodel.LoginForm
import com.aegisvault.app.ui.viewmodel.LoginUiState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

data class LoginActions(
  val onEdit: () -> Unit = {},
  val onChange: ((LoginForm) -> LoginForm) -> Unit = {},
  val onTogglePassword: () -> Unit = {},
  val onGenerate: (length: Int, symbols: Boolean) -> Unit = { _, _ -> },
  val onCopy: (String) -> Unit = {},
  val onStartScan: () -> Unit = {},
  val onScanned: (String) -> Unit = {},
  val onCancelScan: () -> Unit = {},
  val onSave: () -> Unit = {},
  val onBack: () -> Unit = {},
  val onDismissDiscard: () -> Unit = {},
  val onConfirmDiscard: () -> Unit = {},
  val onOpenAsText: () -> Unit = {},
  val onLockVault: () -> Unit = {},
)

@Composable
fun LoginScreen(state: LoginUiState, isFortress: Boolean, actions: LoginActions) {
  var showGenerator by remember { mutableStateOf(false) }
  if (state.isScanning) {
    QrScanScreen(state.scannedWrongCode, actions.onScanned, onNavigateBack = actions.onCancelScan, onLockVault = actions.onLockVault)
    return
  }
  BackHandler { actions.onBack() }
  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = when {
            state.itemId == null -> stringResource(R.string.login_new_title)
            state.isEditing -> stringResource(R.string.login_edit_title)
            else -> state.saved.title.ifEmpty { stringResource(R.string.category_logins) }
          },
          onNavigateBack = actions.onBack,
          onLockClick = actions.onLockVault,
          compactLockIcon = true,
          extraActions = {
            if (!state.loadFailed && !state.isBusy) {
              if (state.isEditing) {
                IconButton(onClick = actions.onSave, modifier = Modifier.testTag("login_save")) {
                  Icon(Icons.Outlined.Check, stringResource(R.string.login_save))
                }
              } else {
                IconButton(onClick = actions.onEdit, modifier = Modifier.testTag("login_edit")) {
                  Icon(Icons.Outlined.Edit, stringResource(R.string.login_edit_title))
                }
              }
            }
          },
        )
      },
    ) { innerPadding ->
      // innerPadding already leaves room for the keyboard. Adding it again leaves a blank area.
      Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.TopCenter) {
        Column(
          modifier = Modifier
            .widthIn(max = 640.dp)
            .fillMaxSize()
            .testTag("login_scroll")
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          state.errorRes?.let {
            Text(stringResource(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("login_error"))
          }
          state.noticeRes?.let {
            Text(stringResource(it), color = MaterialTheme.colorScheme.secondary, modifier = Modifier.testTag("login_notice"))
          }
          when {
            state.isBusy -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            state.loadFailed -> {
              Text(
                stringResource(if (state.isPlainText) R.string.login_plain_text else R.string.login_load_failed),
                color = MaterialTheme.colorScheme.onSurface,
              )
              if (state.isPlainText) {
                GlassButton(stringResource(R.string.login_open_as_text), onClick = actions.onOpenAsText)
              }
            }
            state.isEditing -> LoginEditor(state, isFortress, actions, onOpenGenerator = { showGenerator = true })
            else -> LoginDetails(state, actions)
          }
        }
      }
    }
  }
  if (showGenerator && state.isEditing) {
    PasswordGeneratorDialog(
      onUse = { length, symbols ->
        showGenerator = false
        actions.onGenerate(length, symbols)
      },
      onDismiss = { showGenerator = false },
    )
  }
  if (state.showDiscard) {
    AegisSimpleDialog(
      title = stringResource(R.string.login_discard_title),
      body = stringResource(R.string.login_discard_body),
      confirmLabel = stringResource(R.string.login_discard_confirm),
      destructive = true,
      onConfirm = actions.onConfirmDiscard,
      onDismiss = actions.onDismissDiscard,
    )
  }
}

@Composable
private fun LoginDetails(state: LoginUiState, actions: LoginActions) {
  val entry = state.entry
  if (entry.username.isNotEmpty()) {
    LoginValue(stringResource(R.string.login_username), entry.username, "login_copy_username") { actions.onCopy(entry.username) }
  }
  if (entry.password.isNotEmpty()) {
    LoginValue(
      label = stringResource(R.string.login_password),
      value = if (state.showPassword) entry.password else "••••••••••",
      copyTag = "login_copy_password",
      monospace = true,
      onToggle = actions.onTogglePassword,
      isShown = state.showPassword,
    ) { actions.onCopy(entry.password) }
  }
  entry.totp?.let { LoginCode(it, actions.onCopy) }
  if (entry.website.isNotEmpty()) {
    LoginValue(stringResource(R.string.login_website), entry.website, "login_copy_website") { actions.onCopy(entry.website) }
  }
  if (entry.notes.isNotEmpty()) {
    GlassCard(contentPadding = PaddingValues(16.dp)) {
      Text(stringResource(R.string.login_notes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(entry.notes, style = MaterialTheme.typography.bodyLarge)
    }
  }
  Text(
    stringResource(R.string.login_copy_hint),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

@Composable
private fun LoginValue(
  label: String,
  value: String,
  copyTag: String,
  monospace: Boolean = false,
  isShown: Boolean = false,
  onToggle: (() -> Unit)? = null,
  onCopy: () -> Unit,
) {
  GlassCard(contentPadding = PaddingValues(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
          value,
          style = MaterialTheme.typography.bodyLarge,
          fontFamily = if (monospace) FontFamily.Monospace else null,
        )
      }
      onToggle?.let { toggle ->
        IconButton(onClick = toggle, modifier = Modifier.testTag("login_toggle_password")) {
          Icon(
            if (isShown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
            stringResource(if (isShown) R.string.login_hide_password else R.string.login_show_password),
          )
        }
      }
      IconButton(onClick = onCopy, modifier = Modifier.testTag(copyTag)) {
        Icon(Icons.Outlined.ContentCopy, stringResource(R.string.login_copy_cd, label))
      }
    }
  }
}

@Composable
private fun LoginCode(config: TotpConfig, onCopy: (String) -> Unit) {
  var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(config) {
    while (true) {
      now = System.currentTimeMillis()
      delay(1000 - now % 1000)
    }
  }
  val code = Totp.code(config, now) ?: return
  LoginValue(
    label = stringResource(R.string.login_code_label, Totp.secondsLeft(config, now)),
    value = code.chunked(3).joinToString(" "),
    copyTag = "login_copy_code",
    monospace = true,
  ) { Totp.code(config, System.currentTimeMillis())?.let(onCopy) }
}

@Composable
private fun LoginEditor(state: LoginUiState, isFortress: Boolean, actions: LoginActions, onOpenGenerator: () -> Unit) {
  val form = state.form
  val plain = KeyboardOptions(autoCorrectEnabled = false)
  GlassTextField(
    value = form.title,
    onValueChange = { value -> actions.onChange { it.copy(title = value) } },
    modifier = Modifier.fillMaxWidth().testTag("login_field_title"),
    label = { Text(stringResource(R.string.login_name)) },
  )
  GlassTextField(
    value = form.username,
    onValueChange = { value -> actions.onChange { it.copy(username = value) } },
    modifier = Modifier.fillMaxWidth().testTag("login_field_username"),
    label = { Text(stringResource(R.string.login_username)) },
    keyboardOptions = plain.copy(keyboardType = KeyboardType.Email),
  )
  GlassTextField(
    value = form.password,
    onValueChange = { value -> actions.onChange { it.copy(password = value) } },
    modifier = Modifier.fillMaxWidth().testTag("login_field_password"),
    label = { Text(stringResource(R.string.login_password)) },
    visualTransformation = if (state.showPassword) VisualTransformation.None else PasswordVisualTransformation(),
    keyboardOptions = plain.copy(keyboardType = KeyboardType.Password),
    trailingIcon = {
      IconButton(onClick = actions.onTogglePassword) {
        Icon(
          if (state.showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
          stringResource(if (state.showPassword) R.string.login_hide_password else R.string.login_show_password),
        )
      }
    },
  )
  TextButton(onClick = onOpenGenerator, modifier = Modifier.testTag("login_generate")) {
    Text(stringResource(R.string.login_generate))
  }
  GlassTextField(
    value = form.website,
    onValueChange = { value -> actions.onChange { it.copy(website = value) } },
    modifier = Modifier.fillMaxWidth().testTag("login_field_website"),
    label = { Text(stringResource(R.string.login_website)) },
    keyboardOptions = plain.copy(keyboardType = KeyboardType.Uri),
  )
  GlassTextField(
    value = form.codeKey,
    onValueChange = { value -> actions.onChange { it.copy(codeKey = value) } },
    modifier = Modifier.fillMaxWidth().testTag("login_field_code_key"),
    label = { Text(stringResource(R.string.login_code_key)) },
    keyboardOptions = plain.copy(keyboardType = KeyboardType.Password),
  )
  GlassButton(
    text = stringResource(R.string.login_scan),
    onClick = actions.onStartScan,
    modifier = Modifier.fillMaxWidth(),
    isPrimary = false,
    leadingIcon = Icons.Outlined.QrCodeScanner,
    minHeight = 48.dp,
    testTag = "login_scan_qr",
  )
  Text(
    stringResource(if (isFortress) R.string.login_code_key_hint else R.string.login_code_key_hint_blackbox),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
  GlassTextField(
    value = form.notes,
    onValueChange = { value -> actions.onChange { it.copy(notes = value) } },
    modifier = Modifier.fillMaxWidth().testTag("login_field_notes"),
    singleLine = false,
    minLines = 3,
    label = { Text(stringResource(R.string.login_notes)) },
  )
  GlassButton(stringResource(R.string.login_save), onClick = actions.onSave, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun PasswordGeneratorDialog(onUse: (Int, Boolean) -> Unit, onDismiss: () -> Unit) {
  var length by remember { mutableIntStateOf(PasswordGenerator.DEFAULT_LENGTH) }
  var symbols by remember { mutableStateOf(true) }
  AegisSimpleDialog(
    title = stringResource(R.string.login_generate),
    body = stringResource(R.string.login_generate_body),
    confirmLabel = stringResource(R.string.login_generate_use),
    onConfirm = { onUse(length, symbols) },
    onDismiss = onDismiss,
  ) {
    Text(stringResource(R.string.login_generate_length, length))
    Slider(
      value = length.toFloat(),
      onValueChange = { length = it.roundToInt() },
      valueRange = PasswordGenerator.MIN_LENGTH.toFloat()..PasswordGenerator.MAX_LENGTH.toFloat(),
    )
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
      Text(stringResource(R.string.login_generate_symbols), Modifier.weight(1f))
      Switch(checked = symbols, onCheckedChange = { symbols = it })
    }
  }
}

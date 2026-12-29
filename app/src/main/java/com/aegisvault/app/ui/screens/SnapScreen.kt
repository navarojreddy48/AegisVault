package com.aegisvault.app.ui.screens

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.SectionCard
import com.aegisvault.app.ui.viewmodel.SnapUiState

/** The locked camera. It can only add photos: nothing from the vault is shown here. */
@Composable
fun SnapScreen(
  uiState: SnapUiState,
  onCaptureStarted: () -> Unit,
  onCaptured: (jpeg: ByteArray, rotationDegrees: Int) -> Unit,
  onCaptureFailed: () -> Unit,
  onNavigateBack: () -> Unit,
) {
  val context = LocalContext.current
  var hasPermission by remember { mutableStateOf(hasCameraPermission(context)) }
  var wasDenied by remember { mutableStateOf(false) }
  val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    hasPermission = granted
    wasDenied = !granted
  }
  LaunchedEffect(Unit) { if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA) }
  BackHandler { onNavigateBack() }
  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = { AegisTopAppBar(title = stringResource(R.string.snap_title), onNavigateBack = onNavigateBack) },
    ) { innerPadding ->
      Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        if (hasPermission) {
          CameraPreview(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            captureEnabled = !uiState.isBusy,
            onCaptureStarted = {
              onCaptureStarted()
              0
            },
            onCaptured = { jpeg, rotation, _ -> onCaptured(jpeg, rotation) },
            onCaptureFailed = onCaptureFailed,
          )
        } else {
          Text(
            stringResource(if (wasDenied) R.string.camera_permission_denied else R.string.camera_permission_body),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
          )
          GlassButton(
            text = stringResource(R.string.camera_permission_action),
            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
          )
        }
        uiState.errorRes?.let {
          Text(stringResource(it), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
        Text(
          text = if (uiState.savedCount == 0) {
            stringResource(R.string.snap_hint)
          } else {
            pluralStringResource(R.plurals.snap_saved, uiState.savedCount, uiState.savedCount)
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          modifier = Modifier.testTag("snap_status"),
        )
      }
    }
  }
}

/** Shown in Blackbox's Security settings. */
@Composable
fun SnapSettingsSection(isEnabled: Boolean, onSetEnabled: (Boolean, onResult: (Boolean) -> Unit) -> Unit) {
  var busy by remember { mutableStateOf(false) }
  var failed by remember { mutableStateOf(false) }
  SectionCard {
    Row(
      Modifier.fillMaxWidth().padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.snap_setting_title), style = MaterialTheme.typography.titleSmall)
        Text(
          stringResource(R.string.snap_setting_body),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (failed) {
          Text(
            stringResource(R.string.snap_setting_failed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }
      }
      Switch(
        checked = isEnabled,
        enabled = !busy,
        onCheckedChange = { wanted ->
          busy = true
          failed = false
          onSetEnabled(wanted) { changed ->
            busy = false
            failed = !changed
          }
        },
        modifier = Modifier.testTag("settings_snap_switch"),
      )
    }
  }
}

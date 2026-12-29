package com.aegisvault.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisSimpleDialog
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.viewmodel.CameraCaptureViewModel
import com.aegisvault.app.ui.viewmodel.CameraUiState

/**
 * Photographs documents straight into memory. CameraX's in-memory callback is used, so no picture
 * file is ever written to storage or the gallery.
 */
@Composable
fun CameraScreen(
  uiState: CameraUiState,
  onCaptureStarted: () -> Int,
  onCaptured: (jpeg: ByteArray, rotationDegrees: Int, startedAt: Int) -> Unit,
  onCaptureFailed: () -> Unit,
  onEditPage: (Int) -> Unit,
  editorActions: PageEditorActions,
  onSave: (asPdf: Boolean) -> Unit,
  onNavigateBack: () -> Unit,
  onLockVault: () -> Unit,
) {
  val context = LocalContext.current
  var hasPermission by remember { mutableStateOf(hasCameraPermission(context)) }
  var wasDenied by remember { mutableStateOf(false) }
  var showDiscard by remember { mutableStateOf(false) }
  val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    hasPermission = granted
    wasDenied = !granted
  }
  LaunchedEffect(Unit) {
    if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
  }
  uiState.editor?.let { editor ->
    PageEditorScreen(editor, isBusy = uiState.isBusy, actions = editorActions, onLockVault = onLockVault)
    return
  }
  val pageCount = uiState.pagePreviews.size
  val goBack = {
    when {
      uiState.isBusy -> Unit
      pageCount > 0 -> showDiscard = true
      else -> onNavigateBack()
    }
  }
  BackHandler { goBack() }

  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = stringResource(R.string.camera_title),
          onNavigateBack = goBack,
          onLockClick = onLockVault,
          compactLockIcon = true,
        )
      },
    ) { innerPadding ->
      Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        if (!hasPermission) {
          Text(
            text = stringResource(if (wasDenied) R.string.camera_permission_denied else R.string.camera_permission_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
          )
          GlassButton(
            text = stringResource(R.string.camera_permission_action),
            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
          )
        } else {
          CameraPreview(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            captureEnabled = !uiState.isBusy && pageCount < CameraCaptureViewModel.MAX_PAGES,
            onCaptureStarted = onCaptureStarted,
            onCaptured = onCaptured,
            onCaptureFailed = onCaptureFailed,
          )
        }
        uiState.errorRes?.let {
          Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (pageCount > 0) {
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(uiState.pagePreviews) { index, preview ->
              Image(
                bitmap = preview,
                contentDescription = stringResource(R.string.camera_edit_page, index + 1),
                modifier = Modifier.height(72.dp).clickable(enabled = !uiState.isBusy) { onEditPage(index) }.testTag("camera_page_$index"),
              )
            }
          }
          Text(
            text = pluralStringResource(R.plurals.camera_pages_note, pageCount, pageCount),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassButton(
              text = stringResource(R.string.camera_save_photos),
              onClick = { onSave(false) },
              isPrimary = false,
              enabled = !uiState.isBusy,
              modifier = Modifier.weight(1f),
              testTag = "camera_save_photos",
            )
            GlassButton(
              text = stringResource(R.string.camera_save_pdf),
              onClick = { onSave(true) },
              enabled = !uiState.isBusy,
              modifier = Modifier.weight(1f),
              testTag = "camera_save_pdf",
            )
          }
        }
      }
    }
  }

  if (showDiscard) {
    AegisSimpleDialog(
      title = stringResource(R.string.camera_discard_title),
      body = stringResource(R.string.camera_discard_body),
      confirmLabel = stringResource(R.string.camera_discard_confirm),
      destructive = true,
      onConfirm = {
        showDiscard = false
        onNavigateBack()
      },
      onDismiss = { showDiscard = false },
    )
  }
}

@Composable
internal fun CameraPreview(
  modifier: Modifier,
  captureEnabled: Boolean,
  onCaptureStarted: () -> Int,
  onCaptured: (ByteArray, Int, Int) -> Unit,
  onCaptureFailed: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
  val capture = remember {
    ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
  }
  var cameraFailed by remember { mutableStateOf(false) }
  // TextureView mode keeps the preview inside this screenshot-protected window.
  val previewView = remember {
    PreviewView(context).apply {
      implementationMode = PreviewView.ImplementationMode.COMPATIBLE
      scaleType = PreviewView.ScaleType.FIT_CENTER
    }
  }

  DisposableEffect(lifecycleOwner) {
    var disposed = false
    var provider: ProcessCameraProvider? = null
    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
      if (disposed) return@addListener
      try {
        val ready = future.get()
        ready.unbindAll()
        ready.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
        provider = ready
      } catch (_: Exception) {
        cameraFailed = true
      }
    }, mainExecutor)
    onDispose {
      disposed = true
      provider?.unbind(preview, capture)
    }
  }

  Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
      if (cameraFailed) {
        Text(stringResource(R.string.camera_unavailable), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
      } else {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
      }
    }
    GlassButton(
      text = stringResource(R.string.camera_take_photo),
      leadingIcon = Icons.Outlined.CameraAlt,
      enabled = captureEnabled && !cameraFailed,
      modifier = Modifier.testTag("camera_shutter"),
      onClick = {
        previewView.display?.let { capture.targetRotation = it.rotation }
        val startedAt = onCaptureStarted()
        capture.takePicture(
          mainExecutor,
          object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
              val rotation = image.imageInfo.rotationDegrees
              val jpeg = image.use {
                val buffer = it.planes[0].buffer
                buffer.rewind()
                ByteArray(buffer.remaining()).also(buffer::get)
              }
              onCaptured(jpeg, rotation, startedAt)
            }

            override fun onError(exception: ImageCaptureException) = onCaptureFailed()
          },
        )
      },
    )
  }
}

internal fun hasCameraPermission(context: Context): Boolean =
  ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

package com.aegisvault.app.ui.screens

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.login.QrReader
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.GlassButton
import java.util.concurrent.Executors

/** Reads QR codes from the live camera picture. No picture is taken, kept or saved. */
@Composable
fun QrScanScreen(isWrongCode: Boolean, onText: (String) -> Unit, onNavigateBack: () -> Unit, onLockVault: () -> Unit) {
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
      topBar = {
        AegisTopAppBar(
          title = stringResource(R.string.login_scan),
          onNavigateBack = onNavigateBack,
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
        if (hasPermission) {
          QrCamera(onText, Modifier.weight(1f).fillMaxWidth())
        } else {
          Text(
            stringResource(if (wasDenied) R.string.login_scan_denied else R.string.login_scan_permission),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
          )
          GlassButton(
            text = stringResource(R.string.camera_permission_action),
            onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
          )
        }
        Text(
          stringResource(if (isWrongCode) R.string.login_scan_wrong else R.string.login_scan_hint),
          color = if (isWrongCode) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodyMedium,
          textAlign = TextAlign.Center,
          modifier = Modifier.testTag("qr_scan_status"),
        )
      }
    }
  }
}

@Composable
private fun QrCamera(onText: (String) -> Unit, modifier: Modifier) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val currentOnText by rememberUpdatedState(onText)
  var cameraFailed by remember { mutableStateOf(false) }
  val previewView = remember {
    PreviewView(context).apply {
      // TextureView mode keeps the preview inside this screenshot-protected window.
      implementationMode = PreviewView.ImplementationMode.COMPATIBLE
      scaleType = PreviewView.ScaleType.FIT_CENTER
    }
  }
  DisposableEffect(lifecycleOwner) {
    var disposed = false
    var provider: ProcessCameraProvider? = null
    val mainExecutor = ContextCompat.getMainExecutor(context)
    val worker = Executors.newSingleThreadExecutor()
    val reader = QrReader()
    val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
    // CameraX's default size of 640x480 is too small for the dense codes some websites show.
    @Suppress("DEPRECATION")
    val analysis = ImageAnalysis.Builder()
      .setTargetResolution(android.util.Size(960, 1280))
      .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
      .build()
    analysis.setAnalyzer(worker) { image ->
      val text = try {
        readQr(image, reader)
      } catch (_: RuntimeException) {
        null
      }
      if (text != null) mainExecutor.execute { if (!disposed) currentOnText(text) }
    }
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
      if (disposed) return@addListener
      try {
        val ready = future.get()
        ready.unbindAll()
        ready.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        provider = ready
      } catch (_: Exception) {
        cameraFailed = true
      }
    }, mainExecutor)
    onDispose {
      disposed = true
      analysis.clearAnalyzer()
      provider?.unbind(preview, analysis)
      worker.shutdown()
    }
  }
  if (cameraFailed) {
    Text(stringResource(R.string.camera_unavailable), modifier, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
  } else {
    AndroidView(factory = { previewView }, modifier = modifier)
  }
}

/** Closes [image] and wipes the copy of its brightness values. */
private fun readQr(image: ImageProxy, reader: QrReader): String? = image.use {
  val plane = it.planes[0]
  val buffer = plane.buffer
  buffer.rewind()
  val gray = ByteArray(buffer.remaining()).also(buffer::get)
  try {
    reader.read(gray, plane.rowStride, it.width, it.height)
  } finally {
    MemoryWipe.zero(gray)
  }
}

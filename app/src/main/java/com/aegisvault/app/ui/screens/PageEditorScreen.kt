package com.aegisvault.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.model.CropGrab
import com.aegisvault.app.ui.model.CropRect
import com.aegisvault.app.ui.viewmodel.PageEditorState
import kotlin.math.min
import kotlin.math.roundToInt

class PageEditorActions(
  val onCropChange: (CropRect) -> Unit,
  val onRotate: (clockwise: Boolean) -> Unit,
  val onApply: () -> Unit,
  val onRemove: () -> Unit,
  val onCancel: () -> Unit,
)

/** Crops and turns one scanned photo that is still only in memory. */
@Composable
fun PageEditorScreen(
  editor: PageEditorState,
  isBusy: Boolean,
  actions: PageEditorActions,
  onLockVault: () -> Unit,
) {
  BackHandler { actions.onCancel() }
  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = stringResource(R.string.page_editor_title),
          onNavigateBack = actions.onCancel,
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
        CropCanvas(editor, enabled = !isBusy, onCropChange = actions.onCropChange, modifier = Modifier.weight(1f).fillMaxWidth())
        Text(
          text = stringResource(R.string.page_editor_hint),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
          IconButton(
            onClick = { actions.onRotate(false) },
            enabled = !isBusy,
            modifier = Modifier.testTag("page_editor_rotate_left"),
          ) { Icon(Icons.AutoMirrored.Outlined.RotateLeft, stringResource(R.string.page_editor_rotate_left)) }
          IconButton(
            onClick = { actions.onRotate(true) },
            enabled = !isBusy,
            modifier = Modifier.testTag("page_editor_rotate_right"),
          ) { Icon(Icons.AutoMirrored.Outlined.RotateRight, stringResource(R.string.page_editor_rotate_right)) }
          IconButton(
            onClick = actions.onRemove,
            enabled = !isBusy,
            modifier = Modifier.testTag("page_editor_remove"),
          ) {
            Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.page_editor_remove), tint = MaterialTheme.colorScheme.error)
          }
        }
        GlassButton(
          text = stringResource(R.string.page_editor_apply),
          onClick = actions.onApply,
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth(),
          testTag = "page_editor_apply",
        )
      }
    }
  }
}

@Composable
private fun CropCanvas(
  editor: PageEditorState,
  enabled: Boolean,
  onCropChange: (CropRect) -> Unit,
  modifier: Modifier,
) {
  val crop by rememberUpdatedState(editor.crop)
  val currentOnCropChange by rememberUpdatedState(onCropChange)
  val sideways = editor.quarterTurns % 2 == 1
  val image = editor.image
  val turnedSize = if (sideways) Size(image.height.toFloat(), image.width.toFloat()) else Size(image.width.toFloat(), image.height.toFloat())
  val description = stringResource(R.string.page_editor_image_cd)
  val frameColor = MaterialTheme.colorScheme.secondary

  Canvas(
    modifier
      .testTag("page_editor_canvas")
      .semantics { contentDescription = description }
      .pointerInput(turnedSize, enabled) {
        if (!enabled) return@pointerInput
        val reach = 32.dp.toPx()
        var grab: CropGrab? = null
        // Several moves can arrive before the next redraw, so the frame is tracked here.
        var dragged = crop
        detectDragGestures(
          onDragStart = { start ->
            val area = fittedArea(size.toSize(), turnedSize, HANDLE_MARGIN.toPx())
            dragged = crop
            grab = dragged.grab(
              (start.x - area.left) / area.width,
              (start.y - area.top) / area.height,
              reach / area.width,
              reach / area.height,
            )
          },
          onDragEnd = { grab = null },
          onDragCancel = { grab = null },
        ) { change, amount ->
          val held = grab ?: return@detectDragGestures
          change.consume()
          val area = fittedArea(size.toSize(), turnedSize, HANDLE_MARGIN.toPx())
          dragged = dragged.dragged(held, amount.x / area.width, amount.y / area.height)
          currentOnCropChange(dragged)
        }
      },
  ) {
    val area = fittedArea(size, turnedSize, HANDLE_MARGIN.toPx())
    val drawn = if (sideways) Size(area.height, area.width) else area.size
    rotate(90f * editor.quarterTurns, area.center) {
      drawImage(
        image = image,
        dstOffset = IntOffset(
          (area.center.x - drawn.width / 2).roundToInt(),
          (area.center.y - drawn.height / 2).roundToInt(),
        ),
        dstSize = IntSize(drawn.width.roundToInt(), drawn.height.roundToInt()),
      )
    }
    val frame = Rect(
      area.left + editor.crop.left * area.width,
      area.top + editor.crop.top * area.height,
      area.left + editor.crop.right * area.width,
      area.top + editor.crop.bottom * area.height,
    )
    val shade = Color.Black.copy(alpha = 0.6f)
    drawRect(shade, area.topLeft, Size(area.width, frame.top - area.top))
    drawRect(shade, Offset(area.left, frame.bottom), Size(area.width, area.bottom - frame.bottom))
    drawRect(shade, Offset(area.left, frame.top), Size(frame.left - area.left, frame.height))
    drawRect(shade, Offset(frame.right, frame.top), Size(area.right - frame.right, frame.height))
    drawRect(frameColor, frame.topLeft, frame.size, style = Stroke(2.dp.toPx()))
    listOf(
      frame.topLeft, frame.topRight, frame.bottomLeft, frame.bottomRight,
      frame.topCenter, frame.bottomCenter, frame.centerLeft, frame.centerRight,
    ).forEach { drawCircle(frameColor, radius = 6.dp.toPx(), center = it) }
  }
}

private val HANDLE_MARGIN = 12.dp

/** Where the photo is drawn: as large as fits, centered, with room for the handles. */
internal fun fittedArea(container: Size, image: Size, margin: Float): Rect {
  val scale = min(
    (container.width - 2 * margin).coerceAtLeast(1f) / image.width,
    (container.height - 2 * margin).coerceAtLeast(1f) / image.height,
  )
  val fitted = Size(image.width * scale, image.height * scale)
  return Rect(Offset((container.width - fitted.width) / 2, (container.height - fitted.height) / 2), fitted)
}

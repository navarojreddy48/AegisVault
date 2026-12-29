package com.aegisvault.app.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.aegisvault.app.ui.components.GlassTextField
import com.aegisvault.app.ui.model.CropRect
import com.aegisvault.app.ui.viewer.PhotoCopyEdit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class HideDetailsActions(
  val onAddBox: (CropRect) -> Unit = {},
  val onUndo: () -> Unit = {},
  val onWatermarkChange: (String) -> Unit = {},
  val onShareCopy: () -> Unit = {},
  val onClose: () -> Unit = {},
)

/** Covers parts of a photo with solid boxes and adds text, for a copy that is then shared. */
@Composable
fun HideDetailsScreen(
  bitmap: Bitmap,
  edit: PhotoCopyEdit,
  actions: HideDetailsActions,
  onLockVault: () -> Unit,
) {
  BackHandler { actions.onClose() }
  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = stringResource(R.string.hide_details_title),
          onNavigateBack = actions.onClose,
          onLockClick = onLockVault,
          compactLockIcon = true,
        )
      },
    ) { innerPadding ->
      Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        BoxCanvas(bitmap, edit.boxes, actions.onAddBox, Modifier.weight(1f).fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = stringResource(R.string.hide_details_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
          )
          TextButton(
            onClick = actions.onUndo,
            enabled = edit.boxes.isNotEmpty(),
            modifier = Modifier.testTag("hide_details_undo"),
          ) { Text(stringResource(R.string.hide_details_undo)) }
        }
        GlassTextField(
          value = edit.watermark,
          onValueChange = actions.onWatermarkChange,
          modifier = Modifier.fillMaxWidth().testTag("hide_details_watermark"),
          singleLine = true,
          label = { Text(stringResource(R.string.hide_details_watermark_label)) },
          placeholder = { Text(stringResource(R.string.hide_details_watermark_example)) },
        )
        GlassButton(
          text = stringResource(R.string.hide_details_share),
          onClick = actions.onShareCopy,
          enabled = !edit.isEmpty,
          modifier = Modifier.fillMaxWidth(),
          testTag = "hide_details_share",
        )
      }
    }
  }
}

@Composable
private fun BoxCanvas(bitmap: Bitmap, boxes: List<CropRect>, onAddBox: (CropRect) -> Unit, modifier: Modifier) {
  val currentOnAddBox by rememberUpdatedState(onAddBox)
  val image = remember(bitmap) { if (bitmap.isRecycled) null else bitmap.asImageBitmap() }
  val imageSize = remember(bitmap) { Size(bitmap.width.toFloat(), bitmap.height.toFloat()) }
  var drawing by remember(bitmap) { mutableStateOf<CropRect?>(null) }
  val description = stringResource(R.string.hide_details_image_cd)
  val outline = MaterialTheme.colorScheme.secondary

  Canvas(
    modifier
      .testTag("hide_details_canvas")
      .semantics { contentDescription = description }
      .pointerInput(bitmap) {
        var from = Offset.Zero
        var to = Offset.Zero
        fun box(): CropRect {
          val area = fittedArea(size.toSize(), imageSize, 0f)
          fun x(value: Float) = ((value - area.left) / area.width).coerceIn(0f, 1f)
          fun y(value: Float) = ((value - area.top) / area.height).coerceIn(0f, 1f)
          return CropRect(x(min(from.x, to.x)), y(min(from.y, to.y)), x(max(from.x, to.x)), y(max(from.y, to.y)))
        }
        // Not detectDragGestures: it reports the start only after the finger has already moved a little,
        // which would leave the first part of a detail uncovered.
        awaitEachGesture {
          val down = awaitFirstDown()
          from = down.position
          to = from
          val lifted = drag(down.id) { change ->
            change.consume()
            to = change.position
            drawing = box()
          }
          val done = box()
          drawing = null
          val isTap = (to - from).getDistance() < viewConfiguration.touchSlop
          if (lifted && !isTap && done.right > done.left && done.bottom > done.top) currentOnAddBox(done)
        }
      },
  ) {
    val area = fittedArea(size, imageSize, 0f)
    if (image != null && !bitmap.isRecycled) {
      drawImage(
        image = image,
        dstOffset = IntOffset(area.left.roundToInt(), area.top.roundToInt()),
        dstSize = IntSize(area.width.roundToInt(), area.height.roundToInt()),
      )
    }
    for (box in boxes + listOfNotNull(drawing)) {
      val corner = Offset(area.left + box.left * area.width, area.top + box.top * area.height)
      val extent = Size((box.right - box.left) * area.width, (box.bottom - box.top) * area.height)
      drawRect(Color.Black, corner, extent)
      drawRect(outline, corner, extent, style = Stroke(1.dp.toPx()))
    }
  }
}

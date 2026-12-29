package com.aegisvault.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.theme.AegisGlassFillMid
import com.aegisvault.app.ui.theme.AegisTypeImage
import com.aegisvault.app.vault.ByteSizeFormatter
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.VaultItemMetadata
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Everything the vault knows about one item. Read from the unlocked index, never from the file itself. */
@Composable
fun ItemDetailsDialog(item: VaultItemMetadata, onDismiss: () -> Unit) {
  val dates = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
  AlertDialog(
    onDismissRequest = onDismiss,
    modifier = GlassDialogSurfaceModifier().testTag("item_details_dialog"),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    title = { Text(stringResource(R.string.action_details), style = MaterialTheme.typography.titleLarge) },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        DetailLine(R.string.details_name, item.name)
        DetailLine(R.string.details_type, stringResource(itemTypeLabelRes(item.mimeType, item.type)))
        DetailLine(R.string.details_size, ByteSizeFormatter.format(item.plaintextSizeBytes))
        DetailLine(R.string.details_added, dates.format(Date(item.createdAtEpochMs)))
        DetailLine(R.string.details_changed, dates.format(Date(item.updatedAtEpochMs)))
        DetailLine(R.string.details_folder, item.folder.ifEmpty { stringResource(R.string.folder_none) })
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp).testTag("item_details_close")) {
        Text(stringResource(R.string.action_close))
      }
    },
  )
}

@Composable
private fun DetailLine(labelRes: Int, value: String) {
  Column(Modifier.semantics(mergeDescendants = true) {}) {
    Text(stringResource(labelRes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
  }
}

/** One square of the photo grid. Actions are reached by pressing and holding to select it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotoGridCell(
  item: DashboardVaultItem,
  thumbnail: ImageBitmap?,
  selectionMode: Boolean,
  selected: Boolean,
  onClick: () -> Unit,
  onLongClick: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(14.dp)
  val pinnedLabel = stringResource(R.string.item_pinned)
  val favouriteLabel = stringResource(R.string.filter_favourites)
  val damagedLabel = stringResource(R.string.dashboard_item_damaged_badge)
  val label = listOfNotNull(
    item.metadata.name,
    pinnedLabel.takeIf { item.metadata.isPinned },
    favouriteLabel.takeIf { item.metadata.isFavourite },
    damagedLabel.takeIf { item.isDamaged },
  ).joinToString(", ")
  Surface(
    modifier = modifier
      .aspectRatio(1f)
      .testTag("photo_grid_cell_${item.id}")
      .semantics {
        contentDescription = label
        if (selectionMode) this.selected = selected
      }
      .combinedClickable(
        onClick = onClick,
        onLongClick = onLongClick,
        onLongClickLabel = if (onLongClick != null) stringResource(R.string.action_select) else null,
      ),
    shape = shape,
    color = AegisGlassFillMid,
    border = when {
      selected -> BorderStroke(3.dp, MaterialTheme.colorScheme.secondary)
      item.isDamaged -> BorderStroke(1.dp, MaterialTheme.colorScheme.error)
      else -> aegisGlassBorderStroke()
    },
  ) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      if (thumbnail != null && !item.isDamaged) {
        Image(thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
      } else {
        Icon(
          imageVector = if (item.isDamaged) Icons.Outlined.WarningAmber else Icons.Outlined.Image,
          contentDescription = null,
          tint = if (item.isDamaged) MaterialTheme.colorScheme.error else AegisTypeImage,
          modifier = Modifier.size(28.dp),
        )
      }
      Row(Modifier.align(Alignment.TopStart).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (item.metadata.isPinned) GridBadge(Icons.Filled.PushPin)
        if (item.metadata.isFavourite) GridBadge(Icons.Filled.Star)
      }
      if (selected) {
        Box(Modifier.align(Alignment.BottomEnd).padding(5.dp)) { GridBadge(Icons.Filled.CheckCircle) }
      }
    }
  }
}

@Composable
private fun GridBadge(icon: ImageVector) {
  Surface(shape = RoundedCornerShape(8.dp), color = AegisDialogSurface) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(3.dp).size(14.dp))
  }
}

/** Shown shortly before the vault locks itself. Touching anywhere keeps it open. */
@Composable
fun AutoLockWarningDialog(secondsLeft: Int, onStay: () -> Unit, onLockNow: () -> Unit) {
  AlertDialog(
    onDismissRequest = onStay,
    modifier = GlassDialogSurfaceModifier().testTag("auto_lock_warning"),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    title = { Text(stringResource(R.string.auto_lock_warning_title), style = MaterialTheme.typography.titleLarge) },
    text = {
      Text(
        stringResource(R.string.auto_lock_warning_body, secondsLeft),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    },
    confirmButton = {
      TextButton(onClick = onStay, modifier = Modifier.heightIn(min = 48.dp).testTag("auto_lock_stay")) {
        Text(stringResource(R.string.auto_lock_warning_stay))
      }
    },
    dismissButton = {
      TextButton(onClick = onLockNow, modifier = Modifier.heightIn(min = 48.dp).testTag("auto_lock_now")) {
        Text(stringResource(R.string.auto_lock_warning_lock))
      }
    },
  )
}

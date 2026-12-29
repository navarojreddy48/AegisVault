package com.aegisvault.app.ui.components

import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Info
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.login.LoginEntry
import com.aegisvault.app.login.isLogin
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.theme.AegisGlassFillMid
import com.aegisvault.app.ui.theme.AegisTypeDocument
import com.aegisvault.app.ui.theme.AegisTypeImage
import com.aegisvault.app.ui.theme.AegisTypeNote
import com.aegisvault.app.ui.theme.AegisTypeOther
import com.aegisvault.app.ui.theme.AegisTypePdf
import com.aegisvault.app.ui.theme.AegisTypeText
import com.aegisvault.app.ui.theme.AegisTypeVideo
import com.aegisvault.app.vault.ByteSizeFormatter
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.VaultItemType
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Shared Liquid Glass item row used by both Home search results and Category screens.
 * [thumbnail] is a small in-memory preview; without one the row shows a plain type icon.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultItemRowCard(
  item: DashboardVaultItem,
  onClick: () -> Unit,
  onRenameClick: () -> Unit,
  onDeleteClick: () -> Unit,
  onShareClick: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  thumbnail: ImageBitmap? = null,
  selectionMode: Boolean = false,
  selected: Boolean = false,
  onLongClick: (() -> Unit)? = null,
  onFavouriteClick: (() -> Unit)? = null,
  onMoveToFolderClick: (() -> Unit)? = null,
  onPinClick: (() -> Unit)? = null,
  onDetailsClick: (() -> Unit)? = null,
) {
  var menuExpanded by remember { mutableStateOf(false) }
  val typeLabel = stringResource(itemTypeLabelRes(item.metadata.mimeType, item.metadata.type))
  val formattedDate = remember(item.metadata.updatedAtEpochMs) {
    DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault())
      .format(Date(item.metadata.updatedAtEpochMs))
  }
  val sizeText = remember(item.metadata.plaintextSizeBytes) {
    ByteSizeFormatter.format(item.metadata.plaintextSizeBytes)
  }

  val icon = when {
    item.isDamaged -> Icons.Outlined.WarningAmber
    item.metadata.mimeType == "application/pdf" -> Icons.Outlined.PictureAsPdf
    item.metadata.mimeType == "text/plain" -> Icons.AutoMirrored.Outlined.TextSnippet
    item.metadata.type == VaultItemType.IMAGE -> Icons.Outlined.Image
    item.metadata.type == VaultItemType.VIDEO -> Icons.Outlined.Videocam
    item.metadata.isLogin -> Icons.Outlined.Key
    item.metadata.type == VaultItemType.NOTE -> Icons.Outlined.EditNote
    else -> Icons.Outlined.Description
  }
  val iconTint = when {
    item.isDamaged -> MaterialTheme.colorScheme.error
    item.metadata.mimeType == "application/pdf" -> AegisTypePdf
    item.metadata.mimeType == "text/plain" -> AegisTypeText
    item.metadata.type == VaultItemType.IMAGE -> AegisTypeImage
    item.metadata.type == VaultItemType.VIDEO -> AegisTypeVideo
    item.metadata.type == VaultItemType.NOTE -> AegisTypeNote
    item.metadata.type == VaultItemType.DOCUMENT -> AegisTypeDocument
    else -> AegisTypeOther
  }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .testTag("vault_item_card_${item.id}")
      .then(if (selectionMode) Modifier.semantics { this.selected = selected } else Modifier)
      .combinedClickable(
        onClick = onClick,
        onLongClick = onLongClick,
        onLongClickLabel = if (onLongClick != null) stringResource(R.string.action_select) else null,
      ),
    shape = AegisCardShape,
    color = AegisGlassFillMid,
    border = if (selected) {
      BorderStroke(2.dp, MaterialTheme.colorScheme.secondary)
    } else if (item.isDamaged) {
      BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f))
    } else {
      aegisGlassBorderStroke()
    },
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 68.dp)
        .padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (thumbnail != null && !item.isDamaged) {
        Image(
          bitmap = thumbnail,
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .testTag("vault_item_thumbnail_${item.id}"),
        )
      } else {
        GlassIconTile(
          icon = icon,
          tint = iconTint,
          size = 44.dp,
          iconSize = 22.dp,
        )
      }

      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = item.metadata.name,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (item.metadata.isPinned) {
            Icon(
              imageVector = Icons.Filled.PushPin,
              contentDescription = stringResource(R.string.item_pinned),
              tint = MaterialTheme.colorScheme.secondary,
              modifier = Modifier.size(16.dp),
            )
          }
          if (item.metadata.isFavourite) {
            Icon(
              imageVector = Icons.Filled.Star,
              contentDescription = stringResource(R.string.filter_favourites),
              tint = MaterialTheme.colorScheme.secondary,
              modifier = Modifier.size(16.dp),
            )
          }
          if (item.isDamaged) {
            Surface(
              shape = MaterialTheme.shapes.extraSmall,
              color = MaterialTheme.colorScheme.errorContainer,
            ) {
              Text(
                text = stringResource(R.string.dashboard_item_damaged_badge),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
              )
            }
          }
        }
        Text(
          text = listOf(typeLabel, sizeText, formattedDate, item.metadata.folder)
            .filter { it.isNotEmpty() }
            .joinToString(" · "),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      if (selectionMode) {
        Icon(
          imageVector = if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
          contentDescription = null,
          tint = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(12.dp),
        )
      } else Box {
        IconButton(
          onClick = { menuExpanded = true },
          modifier = Modifier.testTag("vault_item_menu_${item.id}"),
        ) {
          Icon(
            imageVector = Icons.Outlined.MoreVert,
            contentDescription = stringResource(R.string.dashboard_item_menu_cd, item.metadata.name),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        DropdownMenu(
          expanded = menuExpanded,
          onDismissRequest = { menuExpanded = false },
          containerColor = AegisDialogSurface,
          modifier = GlassDialogSurfaceModifier(MaterialTheme.shapes.medium),
        ) {
          if (!item.isDamaged && onShareClick != null) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.share_action)) },
              leadingIcon = {
                Icon(imageVector = Icons.Outlined.Share, contentDescription = null)
              },
              onClick = {
                menuExpanded = false
                onShareClick()
              },
              modifier = Modifier.testTag("vault_item_share_${item.id}"),
            )
          }
          if (onPinClick != null) {
            DropdownMenuItem(
              text = { Text(stringResource(if (item.metadata.isPinned) R.string.action_unpin else R.string.action_pin)) },
              leadingIcon = {
                Icon(if (item.metadata.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, contentDescription = null)
              },
              onClick = {
                menuExpanded = false
                onPinClick()
              },
              modifier = Modifier.testTag("vault_item_pin_${item.id}"),
            )
          }
          if (onFavouriteClick != null) {
            DropdownMenuItem(
              text = {
                Text(
                  stringResource(
                    if (item.metadata.isFavourite) R.string.action_remove_favourite else R.string.action_add_favourite,
                  ),
                )
              },
              leadingIcon = {
                Icon(
                  imageVector = if (item.metadata.isFavourite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                  contentDescription = null,
                )
              },
              onClick = {
                menuExpanded = false
                onFavouriteClick()
              },
              modifier = Modifier.testTag("vault_item_favourite_${item.id}"),
            )
          }
          if (onMoveToFolderClick != null) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.action_move_to_folder)) },
              leadingIcon = { Icon(imageVector = Icons.Outlined.FolderOpen, contentDescription = null) },
              onClick = {
                menuExpanded = false
                onMoveToFolderClick()
              },
            )
          }
          if (onLongClick != null) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.action_select)) },
              leadingIcon = { Icon(imageVector = Icons.Outlined.CheckCircle, contentDescription = null) },
              onClick = {
                menuExpanded = false
                onLongClick()
              },
            )
          }
          if (onDetailsClick != null) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.action_details)) },
              leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
              onClick = {
                menuExpanded = false
                onDetailsClick()
              },
              modifier = Modifier.testTag("vault_item_details_${item.id}"),
            )
          }
          DropdownMenuItem(
            text = { Text(stringResource(R.string.dashboard_item_action_rename)) },
            leadingIcon = {
              Icon(imageVector = Icons.Outlined.DriveFileRenameOutline, contentDescription = null)
            },
            onClick = {
              menuExpanded = false
              onRenameClick()
            },
          )
          DropdownMenuItem(
            text = {
              Text(
                text = stringResource(R.string.dashboard_item_action_delete),
                color = MaterialTheme.colorScheme.error,
              )
            },
            leadingIcon = {
              Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
              )
            },
            onClick = {
              menuExpanded = false
              onDeleteClick()
            },
          )
        }
      }
    }
  }
}

internal fun itemTypeLabelRes(mimeType: String, itemType: VaultItemType): Int = when (mimeType) {
  "application/pdf" -> R.string.dashboard_item_type_pdf
  "image/jpeg" -> R.string.dashboard_item_type_jpeg
  "image/png" -> R.string.dashboard_item_type_png
  "image/webp" -> R.string.dashboard_item_type_webp
  "image/heic" -> R.string.dashboard_item_type_heic
  "text/plain" -> R.string.dashboard_item_type_text
  LoginEntry.MIME_TYPE -> R.string.dashboard_item_type_login
  "video/mp4" -> R.string.dashboard_item_type_mp4
  "video/quicktime" -> R.string.dashboard_item_type_mov
  "video/3gpp" -> R.string.dashboard_item_type_3gp
  "video/webm" -> R.string.dashboard_item_type_webm
  else -> when (itemType) {
    VaultItemType.DOCUMENT -> R.string.dashboard_item_type_document
    VaultItemType.IMAGE -> R.string.dashboard_item_type_image
    VaultItemType.NOTE -> R.string.dashboard_item_type_note
    VaultItemType.VIDEO -> R.string.dashboard_item_type_video
  }
}

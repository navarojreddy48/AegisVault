package com.aegisvault.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R

/**
 * Calm geometric architectural mark matching the AegisVault launcher icon.
 * Drawn as two overlapping chamfered plates with a single teal precision bar.
 */
@Composable
fun AegisBrandMark(
  modifier: Modifier = Modifier,
  size: Dp = 72.dp,
) {
  val description = stringResource(R.string.cd_brand_mark)
  val containerColor = MaterialTheme.colorScheme.primaryContainer
  val frameColor = MaterialTheme.colorScheme.primary
  val accentColor = MaterialTheme.colorScheme.secondary

  Surface(
    modifier = modifier
      .size(size)
      .semantics { contentDescription = description },
    shape = MaterialTheme.shapes.large,
    color = containerColor,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Canvas(modifier = Modifier.padding(size * 0.2f)) {
      val w = this.size.width
      val h = this.size.height
      val chamfer = w * 0.14f
      val stroke = w * 0.06f

      fun chamferedRect(left: Float, top: Float, right: Float, bottom: Float): Path {
        return Path().apply {
          moveTo(left + chamfer, top)
          lineTo(right - chamfer, top)
          lineTo(right, top + chamfer)
          lineTo(right, bottom - chamfer)
          lineTo(right - chamfer, bottom)
          lineTo(left + chamfer, bottom)
          lineTo(left, bottom - chamfer)
          lineTo(left, top + chamfer)
          close()
        }
      }

      val backPlate = chamferedRect(0f, 0f, w * 0.80f, h * 0.80f)
      drawPath(
        path = backPlate,
        color = frameColor.copy(alpha = 0.22f),
      )
      drawPath(
        path = backPlate,
        color = frameColor,
        style = Stroke(width = stroke),
      )

      val frontPlate = chamferedRect(w * 0.20f, h * 0.20f, w, h)
      drawPath(
        path = frontPlate,
        color = containerColor,
      )
      drawPath(
        path = frontPlate,
        color = frameColor,
        style = Stroke(width = stroke),
      )

      val barWidth = w * 0.42f
      val barHeight = h * 0.11f
      drawRect(
        color = accentColor,
        topLeft = Offset(
          x = w * 0.60f - barWidth / 2f,
          y = h * 0.60f - barHeight / 2f,
        ),
        size = Size(width = barWidth, height = barHeight),
      )
    }
  }
}

@Composable
fun EyebrowLabel(
  text: String,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(
      modifier = Modifier
        .width(16.dp)
        .height(2.dp)
        .background(MaterialTheme.colorScheme.secondary),
    )
    Text(
      text = text,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.secondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
fun OfflineBadge(modifier: Modifier = Modifier) {
  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.small,
    color = MaterialTheme.colorScheme.secondaryContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
  ) {
    Text(
      text = stringResource(R.string.label_offline_only),
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSecondaryContainer,
      maxLines = 1,
    )
  }
}

@Composable
fun InterfaceScaffoldNotice(modifier: Modifier = Modifier) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Row(
      modifier = Modifier.padding(16.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        imageVector = Icons.Outlined.Info,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.secondary,
        modifier = Modifier
          .padding(top = 2.dp)
          .size(20.dp),
      )
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = stringResource(R.string.label_phase_notice_title),
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = stringResource(R.string.label_phase_notice_body),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
fun SectionCard(
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      content()
    }
  }
}

@Composable
fun DetailRow(
  icon: ImageVector,
  title: String,
  subtitle: String,
  modifier: Modifier = Modifier,
  showDivider: Boolean = false,
  trailingText: String? = null,
  onClick: (() -> Unit)? = null,
  testTag: String? = null,
) {
  val clickableModifier = if (onClick != null) {
    Modifier.clickable(role = Role.Button, onClick = onClick)
  } else {
    Modifier
  }
  val tagModifier = if (testTag != null) Modifier.testTag(testTag) else Modifier

  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 64.dp)
        .then(tagModifier)
        .then(clickableModifier)
        .padding(horizontal = 16.dp, vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.size(40.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
        }
      }
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (trailingText != null) {
        Text(
          text = trailingText,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.secondary,
        )
      } else if (onClick != null) {
        Icon(
          imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
          contentDescription = stringResource(R.string.cd_navigate_forward),
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(20.dp),
        )
      }
    }
    if (showDivider) {
      HorizontalDivider(
        modifier = Modifier.padding(start = 70.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
      )
    }
  }
}

@Composable
fun NumberedStepRow(
  stepLabel: String,
  title: String,
  subtitle: String,
  showDivider: Boolean,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 14.dp),
      horizontalArrangement = Arrangement.spacedBy(14.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(32.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Text(
            text = stepLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
        }
      }
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    if (showDivider) {
      HorizontalDivider(
        modifier = Modifier.padding(start = 62.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AegisTopAppBar(
  title: String,
  onNavigateBack: (() -> Unit)? = null,
  onSettingsClick: (() -> Unit)? = null,
  onLockClick: (() -> Unit)? = null,
  extraActions: @Composable RowScope.() -> Unit = {},
) {
  Column {
    TopAppBar(
      title = {
        Text(
          text = title,
          style = MaterialTheme.typography.titleLarge,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      },
      navigationIcon = {
        if (onNavigateBack != null) {
          IconButton(
            onClick = onNavigateBack,
            modifier = Modifier.testTag("top_bar_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
              contentDescription = stringResource(R.string.action_back),
            )
          }
        }
      },
      actions = {
        extraActions()
        if (onSettingsClick != null) {
          IconButton(
            onClick = onSettingsClick,
            modifier = Modifier.testTag("top_bar_settings_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Settings,
              contentDescription = stringResource(R.string.action_settings_content_desc),
            )
          }
        }
        if (onLockClick != null) {
          val lockDesc = stringResource(R.string.action_lock_content_desc)
          OutlinedButton(
            onClick = onLockClick,
            modifier = Modifier
              .padding(end = 12.dp)
              .heightIn(min = 48.dp)
              .testTag("top_bar_lock_button")
              .semantics { contentDescription = lockDesc },
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            colors = ButtonDefaults.outlinedButtonColors(
              contentColor = MaterialTheme.colorScheme.primary,
            ),
          ) {
            Icon(
              imageVector = Icons.Outlined.Lock,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = stringResource(R.string.action_lock),
              style = MaterialTheme.typography.labelLarge,
              maxLines = 1,
            )
          }
        }
      },
      colors = TopAppBarDefaults.topAppBarColors(
        containerColor = MaterialTheme.colorScheme.background,
        titleContentColor = MaterialTheme.colorScheme.onBackground,
        navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
        actionIconContentColor = MaterialTheme.colorScheme.onBackground,
      ),
    )
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
  }
}

@Composable
fun UnfinishedSetupCard(
  removeUnfinishedError: Boolean,
  onRequestRemoveUnfinishedSetup: () -> Unit,
  modifier: Modifier = Modifier,
  cardTestTag: String = "unfinished_setup_card",
  buttonTestTag: String = "remove_unfinished_button",
) {
  Surface(
    modifier = modifier
      .fillMaxWidth()
      .testTag(cardTestTag),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.errorContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = Icons.Outlined.WarningAmber,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onErrorContainer,
        )
        Text(
          text = stringResource(R.string.welcome_unfinished_title),
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onErrorContainer,
        )
      }
      Text(
        text = stringResource(R.string.welcome_unfinished_body),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onErrorContainer,
      )
      if (removeUnfinishedError) {
        Text(
          text = stringResource(R.string.welcome_unfinished_remove_failed),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      }
      OutlinedButton(
        onClick = onRequestRemoveUnfinishedSetup,
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag(buttonTestTag),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.5f)),
      ) {
        Text(
          text = stringResource(R.string.welcome_unfinished_remove_action),
          color = MaterialTheme.colorScheme.onErrorContainer,
        )
      }
    }
  }
}

@Composable
fun RemoveUnfinishedSetupDialog(
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
  confirmTestTag: String = "confirm_remove_unfinished_button",
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(text = stringResource(R.string.welcome_unfinished_dialog_title)) },
    text = { Text(text = stringResource(R.string.welcome_unfinished_dialog_body)) },
    confirmButton = {
      TextButton(
        onClick = onConfirm,
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag(confirmTestTag),
      ) {
        Text(
          text = stringResource(R.string.welcome_unfinished_dialog_confirm),
          color = MaterialTheme.colorScheme.error,
        )
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text(text = stringResource(R.string.action_cancel))
      }
    },
  )
}


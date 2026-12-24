package com.aegisvault.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisChipShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.theme.AegisGlassBorderBottom
import com.aegisvault.app.ui.theme.AegisGlassBorderTop
import com.aegisvault.app.ui.theme.AegisGlassFillHigh
import com.aegisvault.app.ui.theme.AegisGlassFillLow
import com.aegisvault.app.ui.theme.AegisGlassFillMid

/**
 * Displays the bundled AegisVault shield logo asset unchanged.
 */
@Composable
fun AegisBrandMark(
  modifier: Modifier = Modifier,
  size: Dp = 72.dp,
) {
  Image(
    painter = painterResource(id = R.drawable.aegis_logo),
    contentDescription = stringResource(R.string.cd_brand_mark),
    contentScale = ContentScale.Fit,
    modifier = modifier.size(size),
  )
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
    shape = AegisChipShape,
    color = AegisGlassFillMid,
    border = aegisGlassBorderStroke(topColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
  ) {
    Text(
      text = stringResource(R.string.label_offline_only),
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.secondary,
      maxLines = 1,
    )
  }
}

@Composable
fun InterfaceScaffoldNotice(modifier: Modifier = Modifier) {
  GlassCard(
    modifier = modifier,
    fillColor = AegisGlassFillLow,
    contentPadding = PaddingValues(16.dp),
  ) {
    Row(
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
  GlassCard(
    modifier = modifier,
    shape = AegisCardShape,
    fillColor = AegisGlassFillMid,
  ) {
    content()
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
  iconTint: Color = MaterialTheme.colorScheme.primary,
  onClick: (() -> Unit)? = null,
  testTag: String? = null,
) {
  GlassListRow(
    title = title,
    subtitle = subtitle,
    leading = {
      GlassIconTile(
        icon = icon,
        tint = iconTint,
        size = 42.dp,
        iconSize = 20.dp,
      )
    },
    trailing = if (trailingText != null) {
      {
        Text(
          text = trailingText,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.secondary,
        )
      }
    } else {
      null
    },
    modifier = modifier,
    showDivider = showDivider,
    onClick = onClick,
    testTag = testTag,
  )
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
        border = aegisGlassBorderStroke(topColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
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
        color = AegisGlassBorderBottom,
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
  compactLockIcon: Boolean = false,
  settingsContentDescription: String? = null,
  extraActions: @Composable RowScope.() -> Unit = {},
  trailingAction: @Composable RowScope.() -> Unit = {},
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
              contentDescription = settingsContentDescription ?: stringResource(R.string.settings_open_content_desc),
            )
          }
        }
        if (onLockClick != null) {
          val lockDesc = stringResource(R.string.action_lock_content_desc)
          if (compactLockIcon) {
            IconButton(
              onClick = onLockClick,
              modifier = Modifier.testTag("top_bar_lock_button"),
            ) {
              Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = lockDesc,
                tint = MaterialTheme.colorScheme.primary,
              )
            }
          } else {
            OutlinedButton(
              onClick = onLockClick,
              modifier = Modifier
                .padding(end = 12.dp)
                .heightIn(min = 48.dp)
                .testTag("top_bar_lock_button"),
              shape = MaterialTheme.shapes.medium,
              border = aegisGlassBorderStroke(topColor = AegisGlassBorderTop, bottomColor = AegisGlassBorderBottom),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              colors = ButtonDefaults.outlinedButtonColors(
                containerColor = AegisGlassFillHigh,
                contentColor = MaterialTheme.colorScheme.onBackground,
              ),
            ) {
              Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = lockDesc,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = stringResource(R.string.action_lock),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
              )
            }
          }
        }
        trailingAction()
      },
      colors = TopAppBarDefaults.topAppBarColors(
        containerColor = Color.Transparent,
        scrolledContainerColor = AegisDialogSurface.copy(alpha = 0.92f),
        titleContentColor = MaterialTheme.colorScheme.onBackground,
        navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
        actionIconContentColor = MaterialTheme.colorScheme.onBackground,
      ),
    )
    HorizontalDivider(color = AegisGlassBorderBottom)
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
    shape = AegisCardShape,
    color = MaterialTheme.colorScheme.errorContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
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
        shape = MaterialTheme.shapes.medium,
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
    modifier = GlassDialogSurfaceModifier(),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    titleContentColor = MaterialTheme.colorScheme.onSurface,
    textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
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

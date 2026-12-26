package com.aegisvault.app.ui.components

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aegisvault.app.platform.protectDialogWindow
import com.aegisvault.app.R
import com.aegisvault.app.ui.theme.AegisBgBottom
import com.aegisvault.app.ui.theme.AegisBgTop
import com.aegisvault.app.ui.theme.AegisButtonShape
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisChipShape
import com.aegisvault.app.ui.theme.AegisFieldShape
import com.aegisvault.app.ui.theme.AegisGlassBorderBottom
import com.aegisvault.app.ui.theme.AegisGlassBorderTop
import com.aegisvault.app.ui.theme.AegisGlassFillHigh
import com.aegisvault.app.ui.theme.AegisGlassFillLow
import com.aegisvault.app.ui.theme.AegisGlassFillMid
import com.aegisvault.app.ui.theme.AegisPrimaryGradientEnd
import com.aegisvault.app.ui.theme.AegisPrimaryGradientStart
import com.aegisvault.app.ui.theme.AegisTopGlow

@Composable
fun rememberAnimationsEnabled(): Boolean {
  val context = LocalContext.current
  return remember(context) { isAnimatorDurationEnabled(context) }
}

private fun isAnimatorDurationEnabled(context: Context): Boolean = try {
  Settings.Global.getFloat(
    context.contentResolver,
    Settings.Global.ANIMATOR_DURATION_SCALE,
    1f,
  ) > 0f
} catch (_: Exception) {
  true
}

fun aegisGlassBorderBrush(
  topColor: Color = AegisGlassBorderTop,
  bottomColor: Color = AegisGlassBorderBottom,
): Brush = Brush.verticalGradient(listOf(topColor, bottomColor))

fun aegisGlassBorderStroke(
  width: Dp = 1.dp,
  topColor: Color = AegisGlassBorderTop,
  bottomColor: Color = AegisGlassBorderBottom,
): BorderStroke = BorderStroke(width, aegisGlassBorderBrush(topColor, bottomColor))

fun aegisPrimaryButtonBrush(): Brush = Brush.horizontalGradient(
  colors = listOf(AegisPrimaryGradientStart, AegisPrimaryGradientEnd),
)

@Composable
fun AegisBackground(
  modifier: Modifier = Modifier,
  showTopGlow: Boolean = true,
  content: @Composable BoxScope.() -> Unit,
) {
  Box(
    modifier = modifier
      .fillMaxSize()
      .background(Brush.verticalGradient(colors = listOf(AegisBgTop, AegisBgBottom)))
      .drawBehind {
        if (showTopGlow) {
          val radius = size.width.coerceAtLeast(size.height * 0.45f) * 0.85f
          drawCircle(
            brush = Brush.radialGradient(
              colors = listOf(AegisTopGlow, Color.Transparent),
              center = Offset(size.width * 0.5f, size.height * 0.08f),
              radius = radius,
            ),
            radius = radius,
            center = Offset(size.width * 0.5f, size.height * 0.08f),
          )
        }
      },
    content = content,
  )
}

@Composable
fun GlassCard(
  modifier: Modifier = Modifier,
  shape: Shape = AegisCardShape,
  fillColor: Color = AegisGlassFillMid,
  borderTopColor: Color = AegisGlassBorderTop,
  borderBottomColor: Color = AegisGlassBorderBottom,
  contentPadding: PaddingValues = PaddingValues(0.dp),
  content: @Composable ColumnScope.() -> Unit,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = shape,
    color = fillColor,
    contentColor = MaterialTheme.colorScheme.onSurface,
    border = aegisGlassBorderStroke(topColor = borderTopColor, bottomColor = borderBottomColor),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(contentPadding),
      content = content,
    )
  }
}

@Composable
fun GlassButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isPrimary: Boolean = true,
  enabled: Boolean = true,
  shape: Shape = AegisButtonShape,
  minHeight: Dp = 52.dp,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
  testTag: String? = null,
  content: @Composable RowScope.() -> Unit,
) {
  val animationsEnabled = rememberAnimationsEnabled()
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (isPressed && enabled && animationsEnabled) 0.98f else 1f,
    animationSpec = tween(durationMillis = if (animationsEnabled) 90 else 0),
    label = "glass_button_scale",
  )

  val backgroundModifier = when {
    isPrimary && enabled -> Modifier.background(aegisPrimaryButtonBrush(), shape)
    isPrimary && !enabled -> Modifier.background(AegisGlassFillLow, shape)
    enabled -> Modifier.background(AegisGlassFillHigh, shape)
    else -> Modifier.background(AegisGlassFillLow, shape)
  }
  val borderModifier = when {
    isPrimary && enabled -> Modifier.border(
      width = 1.dp,
      brush = aegisGlassBorderBrush(
        topColor = Color.White.copy(alpha = 0.35f),
        bottomColor = Color.White.copy(alpha = 0.08f),
      ),
      shape = shape,
    )
    else -> Modifier.border(
      width = 1.dp,
      brush = aegisGlassBorderBrush(
        topColor = if (enabled) AegisGlassBorderTop else AegisGlassBorderBottom,
        bottomColor = AegisGlassBorderBottom,
      ),
      shape = shape,
    )
  }
  val contentColor = when {
    isPrimary && enabled -> MaterialTheme.colorScheme.onPrimary
    !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    else -> MaterialTheme.colorScheme.onBackground
  }
  val tagMod = if (testTag != null) Modifier.testTag(testTag) else Modifier

  Box(
    modifier = modifier
      .graphicsLayer {
        scaleX = scale
        scaleY = scale
      }
      .heightIn(min = minHeight)
      .clip(shape)
      .then(backgroundModifier)
      .then(borderModifier)
      .then(tagMod)
      .clickable(
        interactionSource = interactionSource,
        indication = ripple(
          color = if (isPrimary) Color.Black.copy(alpha = 0.16f) else MaterialTheme.colorScheme.primary,
        ),
        enabled = enabled,
        role = Role.Button,
        onClick = onClick,
      )
      .padding(contentPadding),
    contentAlignment = Alignment.Center,
  ) {
    androidx.compose.runtime.CompositionLocalProvider(
      androidx.compose.material3.LocalContentColor provides contentColor,
      androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.labelLarge.copy(
        fontWeight = FontWeight.SemiBold,
        color = contentColor,
      ),
    ) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
      )
    }
  }
}

@Composable
fun GlassButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isPrimary: Boolean = true,
  enabled: Boolean = true,
  leadingIcon: ImageVector? = null,
  shape: Shape = AegisButtonShape,
  minHeight: Dp = 52.dp,
  testTag: String? = null,
) {
  GlassButton(
    onClick = onClick,
    modifier = modifier,
    isPrimary = isPrimary,
    enabled = enabled,
    shape = shape,
    minHeight = minHeight,
    testTag = testTag,
  ) {
    if (leadingIcon != null) {
      Icon(
        imageVector = leadingIcon,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
      )
    }
    Text(
      text = text,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
fun GlassTextField(
  value: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  singleLine: Boolean = true,
  isError: Boolean = false,
  minLines: Int = 1,
  maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
  textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
  label: (@Composable () -> Unit)? = null,
  placeholder: (@Composable () -> Unit)? = null,
  leadingIcon: (@Composable () -> Unit)? = null,
  trailingIcon: (@Composable () -> Unit)? = null,
  supportingText: (@Composable () -> Unit)? = null,
  visualTransformation: VisualTransformation = VisualTransformation.None,
  keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
  keyboardActions: KeyboardActions = KeyboardActions.Default,
  shape: Shape = AegisFieldShape,
) {
  val colors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = MaterialTheme.colorScheme.onBackground,
    unfocusedTextColor = MaterialTheme.colorScheme.onBackground,
    disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    errorTextColor = MaterialTheme.colorScheme.onBackground,
    cursorColor = MaterialTheme.colorScheme.primary,
    errorCursorColor = MaterialTheme.colorScheme.error,
    focusedContainerColor = AegisGlassFillHigh,
    unfocusedContainerColor = AegisGlassFillMid,
    disabledContainerColor = AegisGlassFillLow,
    errorContainerColor = AegisGlassFillMid,
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = AegisGlassBorderTop,
    disabledBorderColor = AegisGlassBorderBottom,
    errorBorderColor = MaterialTheme.colorScheme.error,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
    errorLabelColor = MaterialTheme.colorScheme.error,
    focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedLeadingIconColor = MaterialTheme.colorScheme.primary,
    unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedTrailingIconColor = MaterialTheme.colorScheme.onBackground,
    unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    focusedSupportingTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    unfocusedSupportingTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    errorSupportingTextColor = MaterialTheme.colorScheme.error,
  )

  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier,
    enabled = enabled,
    singleLine = singleLine,
    isError = isError,
    minLines = minLines,
    maxLines = maxLines,
    textStyle = textStyle.copy(color = MaterialTheme.colorScheme.onBackground),
    label = label,
    placeholder = placeholder,
    leadingIcon = leadingIcon,
    trailingIcon = trailingIcon,
    supportingText = supportingText,
    visualTransformation = visualTransformation,
    keyboardOptions = keyboardOptions,
    keyboardActions = keyboardActions,
    shape = shape,
    colors = colors,
  )
}

@Composable
fun GlassChip(
  selected: Boolean,
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  leadingIcon: ImageVector? = null,
) {
  val bgColor = if (selected) {
    MaterialTheme.colorScheme.primaryContainer
  } else {
    AegisGlassFillMid
  }
  val border = if (selected) {
    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
  } else {
    aegisGlassBorderStroke()
  }
  val contentColor = if (selected) {
    MaterialTheme.colorScheme.onPrimaryContainer
  } else {
    MaterialTheme.colorScheme.onSurfaceVariant
  }

  Surface(
    onClick = onClick,
    modifier = modifier
      .minimumInteractiveComponentSize()
      .heightIn(min = 48.dp),
    shape = AegisChipShape,
    color = bgColor,
    contentColor = contentColor,
    border = border,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (leadingIcon != null) {
        Icon(
          imageVector = leadingIcon,
          contentDescription = null,
          tint = if (selected) MaterialTheme.colorScheme.primary else contentColor,
          modifier = Modifier.size(16.dp),
        )
      }
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = contentColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
fun GlassIconTile(
  icon: ImageVector,
  modifier: Modifier = Modifier,
  tint: Color = MaterialTheme.colorScheme.primary,
  size: Dp = 44.dp,
  iconSize: Dp = 22.dp,
  shape: Shape = RoundedCornerShape(14.dp),
) {
  Surface(
    modifier = modifier.size(size),
    shape = shape,
    color = tint.copy(alpha = 0.16f),
    border = BorderStroke(1.dp, tint.copy(alpha = 0.34f)),
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(iconSize),
      )
    }
  }
}

@Composable
fun GlassListRow(
  title: String,
  subtitle: String,
  leading: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  trailing: (@Composable () -> Unit)? = null,
  showDivider: Boolean = false,
  onClick: (() -> Unit)? = null,
  testTag: String? = null,
) {
  val clickMod = if (onClick != null) {
    Modifier.clickable(role = Role.Button, onClick = onClick)
  } else {
    Modifier
  }
  val tagMod = if (testTag != null) Modifier.testTag(testTag) else Modifier

  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 64.dp)
        .then(tagMod)
        .then(clickMod)
        .padding(horizontal = 16.dp, vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      leading()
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
      if (trailing != null) {
        trailing()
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
        modifier = Modifier.padding(start = 74.dp),
        color = AegisGlassBorderBottom,
      )
    }
  }
}

@Composable
fun GlassDialogSurfaceModifier(shape: Shape = AegisCardShape): Modifier = Modifier
  .protectDialogWindow()
  .border(aegisGlassBorderStroke(), shape)

package com.aegisvault.app.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

val AegisDarkColorScheme = darkColorScheme(
  primary = AegisAccent,
  onPrimary = AegisOnPrimary,
  primaryContainer = AegisPrimaryContainer,
  onPrimaryContainer = AegisOnPrimaryContainer,
  secondary = AegisAccent,
  onSecondary = AegisOnPrimary,
  secondaryContainer = AegisSecondaryContainer,
  onSecondaryContainer = AegisOnSecondaryContainer,
  tertiary = AegisTertiary,
  onTertiary = AegisOnTertiary,
  tertiaryContainer = AegisTertiaryContainer,
  onTertiaryContainer = AegisOnTertiaryContainer,
  error = AegisError,
  onError = AegisOnError,
  errorContainer = AegisErrorContainer,
  onErrorContainer = AegisOnErrorContainer,
  background = AegisBgTop,
  onBackground = AegisMainText,
  surface = AegisDialogSurface,
  onSurface = AegisMainText,
  surfaceVariant = AegisSurfaceVariant,
  onSurfaceVariant = AegisSecondaryText,
  surfaceContainerLowest = AegisSurfaceContainerLowest,
  surfaceContainerLow = AegisSurfaceContainerLow,
  surfaceContainer = AegisSurfaceContainer,
  surfaceContainerHigh = AegisSurfaceContainerHigh,
  surfaceContainerHighest = AegisSurfaceContainerHighest,
  outline = AegisOutline,
  outlineVariant = AegisOutlineVariant,
)

@Composable
fun AegisVaultTheme(
  @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = true,
  content: @Composable () -> Unit,
) {
  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      val window = (view.context as? Activity)?.window ?: return@SideEffect
      val controller = WindowCompat.getInsetsController(window, view)
      // False = light icons for dark backgrounds.
      controller.isAppearanceLightStatusBars = false
      controller.isAppearanceLightNavigationBars = false
    }
  }

  MaterialTheme(
    colorScheme = AegisDarkColorScheme,
    typography = AegisTypography,
    shapes = AegisShapes,
    content = content,
  )
}

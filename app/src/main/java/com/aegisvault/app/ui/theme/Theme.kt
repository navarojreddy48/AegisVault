package com.aegisvault.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val LightColorScheme = lightColorScheme(
  primary = NavyPrimary,
  onPrimary = OffWhiteOnPrimary,
  primaryContainer = NavyPrimaryContainer,
  onPrimaryContainer = NavyOnPrimaryContainer,
  secondary = TealAccent,
  onSecondary = WhiteOnTeal,
  secondaryContainer = TealContainer,
  onSecondaryContainer = TealOnContainer,
  tertiary = SlateTertiary,
  onTertiary = WhiteOnSlate,
  tertiaryContainer = SlateContainer,
  onTertiaryContainer = SlateOnContainer,
  error = ErrorLight,
  onError = OnErrorLight,
  errorContainer = ErrorContainerLight,
  onErrorContainer = OnErrorContainerLight,
  background = LightBackground,
  onBackground = LightOnBackground,
  surface = LightSurface,
  onSurface = LightOnSurface,
  surfaceVariant = LightSurfaceVariant,
  onSurfaceVariant = LightOnSurfaceVariant,
  surfaceContainerLowest = LightSurfaceContainerLowest,
  surfaceContainerLow = LightSurfaceContainerLow,
  surfaceContainer = LightSurfaceContainer,
  surfaceContainerHigh = LightSurfaceContainerHigh,
  surfaceContainerHighest = LightSurfaceContainerHighest,
  outline = LightOutline,
  outlineVariant = LightOutlineVariant,
)

private val DarkColorScheme = darkColorScheme(
  primary = IcePrimaryDark,
  onPrimary = NavyOnPrimaryDark,
  primaryContainer = NavyContainerDark,
  onPrimaryContainer = IceOnContainerDark,
  secondary = TealAccentDark,
  onSecondary = TealOnAccentDark,
  secondaryContainer = TealContainerDark,
  onSecondaryContainer = TealOnContainerDark,
  tertiary = SlateTertiaryDark,
  onTertiary = NavyOnTertiaryDark,
  tertiaryContainer = SlateContainerDark,
  onTertiaryContainer = SlateOnContainerDark,
  error = ErrorDark,
  onError = OnErrorDark,
  errorContainer = ErrorContainerDark,
  onErrorContainer = OnErrorContainerDark,
  background = DarkBackground,
  onBackground = DarkOnBackground,
  surface = DarkSurface,
  onSurface = DarkOnSurface,
  surfaceVariant = DarkSurfaceVariant,
  onSurfaceVariant = DarkOnSurfaceVariant,
  surfaceContainerLowest = DarkSurfaceContainerLowest,
  surfaceContainerLow = DarkSurfaceContainerLow,
  surfaceContainer = DarkSurfaceContainer,
  surfaceContainerHigh = DarkSurfaceContainerHigh,
  surfaceContainerHighest = DarkSurfaceContainerHighest,
  outline = DarkOutline,
  outlineVariant = DarkOutlineVariant,
)

@Composable
fun AegisVaultTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  content: @Composable () -> Unit,
) {
  val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      val window = (view.context as? Activity)?.window ?: return@SideEffect
      val controller = WindowCompat.getInsetsController(window, view)
      controller.isAppearanceLightStatusBars = !darkTheme
      controller.isAppearanceLightNavigationBars = !darkTheme
    }
  }

  MaterialTheme(
    colorScheme = colorScheme,
    typography = AegisTypography,
    shapes = AegisShapes,
    content = content,
  )
}

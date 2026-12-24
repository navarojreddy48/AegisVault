package com.aegisvault.app

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.aegisvault.app.ui.theme.AegisAccent
import com.aegisvault.app.ui.theme.AegisBgBottom
import com.aegisvault.app.ui.theme.AegisBgTop
import com.aegisvault.app.ui.theme.AegisButtonShape
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.theme.AegisError
import com.aegisvault.app.ui.theme.AegisErrorContainer
import com.aegisvault.app.ui.theme.AegisFieldShape
import com.aegisvault.app.ui.theme.AegisGlassFillHigh
import com.aegisvault.app.ui.theme.AegisGlassFillLow
import com.aegisvault.app.ui.theme.AegisGlassFillMid
import com.aegisvault.app.ui.theme.AegisMainText
import com.aegisvault.app.ui.theme.AegisOnError
import com.aegisvault.app.ui.theme.AegisOnErrorContainer
import com.aegisvault.app.ui.theme.AegisOnPrimary
import com.aegisvault.app.ui.theme.AegisOnPrimaryContainer
import com.aegisvault.app.ui.theme.AegisOnSecondaryContainer
import com.aegisvault.app.ui.theme.AegisOnTertiary
import com.aegisvault.app.ui.theme.AegisOnTertiaryContainer
import com.aegisvault.app.ui.theme.AegisOpaqueSurface
import com.aegisvault.app.ui.theme.AegisPrimaryContainer
import com.aegisvault.app.ui.theme.AegisPrimaryGradientEnd
import com.aegisvault.app.ui.theme.AegisPrimaryGradientStart
import com.aegisvault.app.ui.theme.AegisSecondaryContainer
import com.aegisvault.app.ui.theme.AegisSecondaryText
import com.aegisvault.app.ui.theme.AegisSurfaceContainer
import com.aegisvault.app.ui.theme.AegisTertiary
import com.aegisvault.app.ui.theme.AegisTertiaryContainer
import com.aegisvault.app.ui.theme.AegisTopGlow
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastUnitTest {

  private val minAaContrast = 4.5

  @Test
  fun textColorsMeetWcagAaOverGradientAndLightestGlassSurface() {
    val bgTopGlow = alphaComposite(AegisTopGlow, AegisBgTop)
    val bgBottomGlow = alphaComposite(AegisTopGlow, AegisBgBottom)
    val lightestGlass = alphaComposite(AegisGlassFillHigh, bgBottomGlow)
    val midGlass = alphaComposite(AegisGlassFillMid, bgBottomGlow)
    val lowGlass = alphaComposite(AegisGlassFillLow, bgBottomGlow)

    val backgrounds = listOf(
      "AegisBgTop" to AegisBgTop,
      "AegisBgBottom" to AegisBgBottom,
      "AegisBgTop + TopGlow" to bgTopGlow,
      "AegisBgBottom + TopGlow" to bgBottomGlow,
      "GlassLow over BgBottom+Glow" to lowGlass,
      "GlassMid over BgBottom+Glow" to midGlass,
      "GlassHigh over BgBottom+Glow (lightest glass)" to lightestGlass,
      "AegisDialogSurface" to AegisDialogSurface,
      "AegisOpaqueSurface" to AegisOpaqueSurface,
      "AegisSurfaceContainer" to AegisSurfaceContainer,
    )

    val foregrounds = listOf(
      "AegisMainText" to AegisMainText,
      "AegisSecondaryText" to AegisSecondaryText,
      "AegisAccent" to AegisAccent,
      "AegisError" to AegisError,
      "AegisTertiary" to AegisTertiary,
    )

    for ((bgName, bg) in backgrounds) {
      for ((fgName, fg) in foregrounds) {
        val ratio = contrastRatio(fg, bg)
        assertTrue(
          "$fgName on $bgName contrast ratio %.2f is below %.1f:1".format(ratio, minAaContrast),
          ratio >= minAaContrast,
        )
      }
    }
  }

  @Test
  fun buttonAndContainerPairsMeetWcagAaContrast() {
    val pairs = listOf(
      Triple("AegisOnPrimary", AegisOnPrimary, "AegisAccent" to AegisAccent),
      Triple("AegisOnPrimary", AegisOnPrimary, "AegisPrimaryGradientStart" to AegisPrimaryGradientStart),
      Triple("AegisOnPrimary", AegisOnPrimary, "AegisPrimaryGradientEnd" to AegisPrimaryGradientEnd),
      Triple("AegisOnPrimaryContainer", AegisOnPrimaryContainer, "AegisPrimaryContainer" to AegisPrimaryContainer),
      Triple("AegisOnSecondaryContainer", AegisOnSecondaryContainer, "AegisSecondaryContainer" to AegisSecondaryContainer),
      Triple("AegisOnTertiary", AegisOnTertiary, "AegisTertiary" to AegisTertiary),
      Triple("AegisOnTertiaryContainer", AegisOnTertiaryContainer, "AegisTertiaryContainer" to AegisTertiaryContainer),
      Triple("AegisOnError", AegisOnError, "AegisError" to AegisError),
      Triple("AegisOnErrorContainer", AegisOnErrorContainer, "AegisErrorContainer" to AegisErrorContainer),
    )

    for ((fgName, fg, bgPair) in pairs) {
      val (bgName, bg) = bgPair
      val ratio = contrastRatio(fg, bg)
      assertTrue(
        "$fgName on $bgName contrast ratio %.2f is below %.1f:1".format(ratio, minAaContrast),
        ratio >= minAaContrast,
      )
    }
  }

  @Test
  fun glassFillAlphaAndCornerShapesFollowSpec() {
    assertTrue("GlassFillLow alpha should be ~6%", AegisGlassFillLow.alpha in 0.055f..0.065f)
    assertTrue("GlassFillMid alpha should be ~8%", AegisGlassFillMid.alpha in 0.075f..0.085f)
    assertTrue("GlassFillHigh alpha should be ~10%", AegisGlassFillHigh.alpha in 0.095f..0.105f)

    val density = Density(1f)
    val dummySize = androidx.compose.ui.geometry.Size(200f, 100f)
    assertTrue(
      "Card shape should be 20dp",
      AegisCardShape.topStart == CornerSize(20.dp),
    )
    assertTrue(
      "Button shape should be 16dp",
      AegisButtonShape.topStart == CornerSize(16.dp),
    )
    assertTrue(
      "Field shape should be 16dp",
      AegisFieldShape.topStart == CornerSize(16.dp),
    )
    assertTrue(
      "Card radius resolves cleanly",
      AegisCardShape.topStart.toPx(dummySize, density) == 20f,
    )
  }

  private fun alphaComposite(foreground: Color, background: Color): Color {
    val a = foreground.alpha
    val inv = 1f - a
    return Color(
      red = foreground.red * a + background.red * inv,
      green = foreground.green * a + background.green * inv,
      blue = foreground.blue * a + background.blue * inv,
      alpha = 1f,
    )
  }

  private fun contrastRatio(foreground: Color, background: Color): Double {
    val l1 = relativeLuminance(foreground)
    val l2 = relativeLuminance(background)
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)
  }

  private fun relativeLuminance(color: Color): Double {
    fun linearize(channel: Float): Double {
      val c = channel.toDouble()
      return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * linearize(color.red) +
      0.7152 * linearize(color.green) +
      0.0722 * linearize(color.blue)
  }
}

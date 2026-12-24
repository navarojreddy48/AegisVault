package com.aegisvault.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val AegisCardShape = RoundedCornerShape(20.dp)
val AegisFieldShape = RoundedCornerShape(16.dp)
val AegisButtonShape = RoundedCornerShape(16.dp)
val AegisChipShape = RoundedCornerShape(50)

val AegisShapes = Shapes(
  extraSmall = RoundedCornerShape(8.dp),
  small = RoundedCornerShape(12.dp),
  medium = AegisFieldShape,
  large = AegisCardShape,
  extraLarge = RoundedCornerShape(24.dp),
)

package com.aegisvault.app.ui.model

/** A crop frame as fractions (0 to 1) of the photo's width and height. */
data class CropRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
  /** The same part of the photo after a quarter turn. */
  fun turned(clockwise: Boolean): CropRect =
    if (clockwise) CropRect(1f - bottom, left, 1f - top, right) else CropRect(top, 1f - right, bottom, 1f - left)

  /** Which part of the frame a touch at ([x], [y]) grabs, or null when it is outside the frame. */
  fun grab(x: Float, y: Float, reachX: Float, reachY: Float): CropGrab? {
    if (x < left - reachX || x > right + reachX || y < top - reachY || y > bottom + reachY) return null
    val nearLeft = x - left <= reachX
    val nearRight = right - x <= reachX
    val nearTop = y - top <= reachY
    val nearBottom = bottom - y <= reachY
    // On a small frame both sides can be in reach. Take the closer one.
    val takeLeft = nearLeft && (!nearRight || x - left <= right - x)
    val takeTop = nearTop && (!nearBottom || y - top <= bottom - y)
    return CropGrab(takeLeft, takeTop, nearRight && !takeLeft, nearBottom && !takeTop)
  }

  fun dragged(grab: CropGrab, dx: Float, dy: Float): CropRect {
    if (grab.isWholeFrame) {
      val moveX = dx.coerceIn(-left, 1f - right)
      val moveY = dy.coerceIn(-top, 1f - bottom)
      return CropRect(left + moveX, top + moveY, right + moveX, bottom + moveY)
    }
    return CropRect(
      left = if (grab.left) (left + dx).coerceIn(0f, right - MIN_SIDE) else left,
      top = if (grab.top) (top + dy).coerceIn(0f, bottom - MIN_SIDE) else top,
      right = if (grab.right) (right + dx).coerceIn(left + MIN_SIDE, 1f) else right,
      bottom = if (grab.bottom) (bottom + dy).coerceIn(top + MIN_SIDE, 1f) else bottom,
    )
  }

  companion object {
    val FULL = CropRect(0f, 0f, 1f, 1f)
    const val MIN_SIDE = 0.1f
  }
}

/** The sides being dragged. None means the whole frame moves. */
data class CropGrab(val left: Boolean, val top: Boolean, val right: Boolean, val bottom: Boolean) {
  val isWholeFrame: Boolean get() = !left && !top && !right && !bottom
}

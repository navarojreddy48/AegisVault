package com.aegisvault.app.ui.viewer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.aegisvault.app.ui.model.CropRect
import com.aegisvault.app.vault.WipingByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/** What to change on the copy of a photo that will be shared. The photo in the vault stays as it is. */
data class PhotoCopyEdit(val boxes: List<CropRect>, val watermark: String) {
  val isEmpty: Boolean get() = boxes.isEmpty() && watermark.isBlank()

  companion object {
    const val MAX_WATERMARK_CHARS = 60
    const val MAX_BOXES = 50
  }
}

/**
 * Draws a new JPEG with solid boxes over the hidden parts. Because it is a new picture, the covered
 * pixels, the location, and the other details stored inside the original file are not in it.
 */
object PhotoCopyMaker {
  private const val QUALITY = 92

  /** Returns null when the photo can't be read or there is not enough memory. Never writes to disk. */
  fun make(original: ByteArray, edit: PhotoCopyEdit): ByteArray? {
    var source: Bitmap? = null
    var copy: Bitmap? = null
    val out = WipingByteArrayOutputStream()
    return try {
      source = InMemoryImageDecoder.decodeSampled(original) ?: return null
      copy = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
      val canvas = Canvas(copy)
      canvas.drawColor(Color.WHITE)
      canvas.drawBitmap(source, 0f, 0f, null)
      drawWatermark(canvas, edit.watermark.trim().take(PhotoCopyEdit.MAX_WATERMARK_CHARS))
      val solid = Paint().apply {
        color = Color.BLACK
        isAntiAlias = false
      }
      for (box in edit.boxes) {
        // Rounded outwards, so no edge of a hidden detail can show.
        canvas.drawRect(
          floor(box.left * copy.width), floor(box.top * copy.height),
          ceil(box.right * copy.width), ceil(box.bottom * copy.height),
          solid,
        )
      }
      if (copy.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) out.toByteArray() else null
    } catch (_: OutOfMemoryError) {
      null
    } finally {
      out.wipe()
      source?.recycle()
      copy?.recycle()
    }
  }

  /** Repeats the text across the whole photo, so it can't simply be cropped off. */
  private fun drawWatermark(canvas: Canvas, text: String) {
    if (text.isEmpty()) return
    val width = canvas.width.toFloat()
    val height = canvas.height.toFloat()
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      textSize = maxOf(width, height) / 26f
      color = Color.argb(150, 255, 255, 255)
    }
    val outline = Paint(fill).apply {
      style = Paint.Style.STROKE
      strokeWidth = textSize / 12f
      color = Color.argb(130, 0, 0, 0)
    }
    val reach = hypot(width, height) / 2f
    val stepX = fill.measureText(text) + fill.textSize * 2f
    val stepY = fill.textSize * 4f
    canvas.save()
    canvas.translate(width / 2f, height / 2f)
    canvas.rotate(-30f)
    var row = 0
    var y = -reach
    while (y <= reach + stepY) {
      var x = -reach - if (row % 2 == 0) 0f else stepX / 2f
      while (x <= reach) {
        canvas.drawText(text, x, y, outline)
        canvas.drawText(text, x, y, fill)
        x += stepX
      }
      y += stepY
      row++
    }
    canvas.restore()
  }
}

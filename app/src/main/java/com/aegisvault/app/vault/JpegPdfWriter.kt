package com.aegisvault.app.vault

import java.io.ByteArrayOutputStream
import java.util.Locale

/** One upright JPEG page held in memory. */
class JpegPage(val bytes: ByteArray, val widthPx: Int, val heightPx: Int)

/** Puts JPEG pages into a PDF unchanged, one per page, fully in memory. */
object JpegPdfWriter {
  private const val LONG_SIDE_POINTS = 842f // A4 height

  fun write(pages: List<JpegPage>): ByteArray {
    require(pages.isNotEmpty())
    val out = WipingByteArrayOutputStream()
    try {
      val offsets = IntArray(2 + pages.size * 3)
      fun text(value: String) = out.write(value.toByteArray(Charsets.US_ASCII))
      fun beginObject(number: Int) {
        offsets[number - 1] = out.size()
        text("$number 0 obj\n")
      }

      text("%PDF-1.4\n")
      beginObject(1)
      text("<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
      beginObject(2)
      text("<< /Type /Pages /Count ${pages.size} /Kids [${pages.indices.joinToString(" ") { "${3 + it * 3} 0 R" }}] >>\nendobj\n")
      pages.forEachIndexed { index, page ->
        val pageObject = 3 + index * 3
        val scale = LONG_SIDE_POINTS / maxOf(page.widthPx, page.heightPx)
        val width = String.format(Locale.US, "%.2f", page.widthPx * scale)
        val height = String.format(Locale.US, "%.2f", page.heightPx * scale)
        beginObject(pageObject)
        text(
          "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $width $height] " +
            "/Resources << /XObject << /Im0 ${pageObject + 2} 0 R >> >> /Contents ${pageObject + 1} 0 R >>\nendobj\n",
        )
        val content = "q $width 0 0 $height 0 0 cm /Im0 Do Q"
        beginObject(pageObject + 1)
        text("<< /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n")
        beginObject(pageObject + 2)
        text(
          "<< /Type /XObject /Subtype /Image /Width ${page.widthPx} /Height ${page.heightPx} " +
            "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${page.bytes.size} >>\nstream\n",
        )
        out.write(page.bytes)
        text("\nendstream\nendobj\n")
      }
      val xref = out.size()
      text("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
      offsets.forEach { text(String.format(Locale.US, "%010d 00000 n \n", it)) }
      text("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
      return out.toByteArray()
    } finally {
      out.wipe()
    }
  }
}

/** Clears its final buffer. Buffers dropped while growing are left to the garbage collector. */
internal class WipingByteArrayOutputStream : ByteArrayOutputStream(64 * 1024) {
  fun wipe() {
    buf.fill(0)
    reset()
  }
}

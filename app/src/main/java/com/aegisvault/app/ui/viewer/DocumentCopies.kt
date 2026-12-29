package com.aegisvault.app.ui.viewer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.login.isLogin
import com.aegisvault.app.vault.JpegPage
import com.aegisvault.app.vault.JpegPdfWriter
import com.aegisvault.app.vault.PdfEncryption
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.WipingByteArrayOutputStream

/** Items that can be printed or shared as a PDF. */
enum class PageSource {
  PHOTO,
  PDF,
  TEXT,
  ;

  companion object {
    fun of(item: VaultItemMetadata): PageSource? = when {
      item.isLogin -> null
      item.type == VaultItemType.IMAGE -> PHOTO
      item.mimeType == "application/pdf" -> PDF
      item.mimeType == "text/plain" -> TEXT
      else -> null
    }
  }
}

object PageDrawing {
  private const val TEXT_SIZE = 11f

  /** Fits the whole photo inside [area], turning it when that makes it larger. */
  fun drawPhoto(canvas: Canvas, bitmap: Bitmap, area: RectF) {
    val turn = (bitmap.width > bitmap.height) != (area.width() > area.height())
    val width = (if (turn) bitmap.height else bitmap.width).toFloat()
    val height = (if (turn) bitmap.width else bitmap.height).toFloat()
    val scale = minOf(area.width() / width, area.height() / height)
    val matrix = Matrix().apply {
      postTranslate(-bitmap.width / 2f, -bitmap.height / 2f)
      if (turn) postRotate(90f)
      postScale(scale, scale)
      postTranslate(area.centerX(), area.centerY())
    }
    canvas.drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
  }

  /** Draws [text] on as many pages as it needs. */
  fun drawText(document: PdfDocument, text: String, pageWidth: Int, pageHeight: Int, margin: Int = 48) {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
      textSize = TEXT_SIZE
      color = Color.BLACK
    }
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, pageWidth - 2 * margin)
      .setAlignment(Layout.Alignment.ALIGN_NORMAL)
      .setLineSpacing(2f, 1f)
      .build()
    pageLines(layout.lineCount, pageHeight - 2 * margin, layout::getLineTop, layout::getLineBottom).forEachIndexed { index, lines ->
      val top = layout.getLineTop(lines.first)
      val bottom = layout.getLineBottom(lines.last)
      val page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, index + 1).create())
      page.canvas.translate(margin.toFloat(), (margin - top).toFloat())
      page.canvas.clipRect(0, top, layout.width, bottom)
      layout.draw(page.canvas)
      document.finishPage(page)
    }
  }

  /** The lines that go on each page: every line exactly once, and always at least one page. */
  internal fun pageLines(lineCount: Int, usable: Int, top: (Int) -> Int, bottom: (Int) -> Int): List<IntRange> {
    val pages = ArrayList<IntRange>()
    var line = 0
    do {
      val start = top(line)
      var next = line + 1
      while (next < lineCount && bottom(next) - start <= usable) next++
      pages.add(line until next)
      line = next
    } while (line < lineCount)
    return pages
  }
}

/** Makes a PDF that needs a password to open. Every page becomes a picture. Nothing touches storage. */
object PasswordPdfMaker {
  const val MAX_PAGES = 100
  const val MAX_BYTES = 60L * 1024 * 1024
  private const val PAGE_PX = 2000
  private const val QUALITY = 88

  /** Null when it can't be read, is too large, or there is not enough memory. */
  fun make(original: ByteArray, source: PageSource, password: String): ByteArray? {
    val pages = ArrayList<JpegPage>()
    return try {
      val complete = when (source) {
        PageSource.PHOTO -> addPhoto(original, pages)
        PageSource.PDF -> addPdfPages(original, pages)
        PageSource.TEXT -> addText(original, pages)
      }
      if (!complete || pages.isEmpty()) return null
      val encryption = PdfEncryption(password)
      try {
        JpegPdfWriter.write(pages, encryption)
      } finally {
        encryption.wipe()
      }
    } catch (_: OutOfMemoryError) {
      null
    } catch (_: java.io.IOException) {
      null
    } catch (_: RuntimeException) {
      // Android's PDF code throws these for files it can't handle.
      null
    } finally {
      pages.forEach { MemoryWipe.zero(it.bytes) }
    }
  }

  private fun addPhoto(original: ByteArray, pages: MutableList<JpegPage>): Boolean {
    val bitmap = InMemoryImageDecoder.decodeSampled(original) ?: return false
    return try {
      // Transparent parts would turn black in a JPEG.
      val solid = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
      try {
        Canvas(solid).apply {
          drawColor(Color.WHITE)
          drawBitmap(bitmap, 0f, 0f, null)
        }
        addPage(solid, pages)
      } finally {
        solid.recycle()
      }
    } finally {
      bitmap.recycle()
    }
  }

  private fun addText(original: ByteArray, pages: MutableList<JpegPage>): Boolean {
    val document = PdfDocument()
    val out = WipingByteArrayOutputStream()
    val pdf = try {
      PageDrawing.drawText(document, String(original, Charsets.UTF_8), 595, 842)
      document.writeTo(out)
      out.toByteArray()
    } finally {
      document.close()
      out.wipe()
    }
    return try {
      addPdfPages(pdf, pages)
    } finally {
      MemoryWipe.zero(pdf)
    }
  }

  private fun addPdfPages(pdf: ByteArray, pages: MutableList<JpegPage>): Boolean {
    val session = when (val opened = InMemoryPdfSession.open(pdf)) {
      is PdfSessionResult.Success -> opened.session
      is PdfSessionResult.Failure -> return false
    }
    session.use {
      if (it.pageCount !in 1..MAX_PAGES) return false
      for (index in 0 until it.pageCount) {
        val bitmap = it.renderPageAndEvictFar(index, PAGE_PX) ?: return false
        if (!addPage(bitmap, pages)) return false
      }
    }
    return true
  }

  private fun addPage(bitmap: Bitmap, pages: MutableList<JpegPage>): Boolean {
    val out = WipingByteArrayOutputStream()
    try {
      if (!bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) return false
      pages.add(JpegPage(out.toByteArray(), bitmap.width, bitmap.height))
      return pages.sumOf { it.bytes.size.toLong() } <= MAX_BYTES
    } finally {
      out.wipe()
    }
  }
}

package com.aegisvault.app.platform

import android.content.Context
import android.graphics.RectF
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.ui.viewer.InMemoryImageDecoder
import com.aegisvault.app.ui.viewer.PageDrawing
import com.aegisvault.app.ui.viewer.PageSource
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors

/** One decrypted item waiting to be printed. */
class PrintContent(bytes: ByteArray, val source: PageSource) {
  private var bytes: ByteArray? = bytes

  @Synchronized
  fun <T> use(block: (ByteArray) -> T): T? = bytes?.let(block)

  @Synchronized
  fun wipe() {
    MemoryWipe.zero(bytes)
    bytes = null
  }
}

/**
 * Hands one item to Android's print screen without saving a file. The vault locks as usual while
 * that screen is open, so the content is wiped when printing ends or after [MAX_LIFETIME_MS].
 */
object VaultPrinter {
  const val MAX_LIFETIME_MS = 10 * 60_000L

  /** The job name stays in the phone's print list, so it never contains the item's name. */
  private const val JOB_NAME = "AegisVault document"

  /** Takes ownership of [content]. [context] must be an activity. False if printing can't start. */
  fun print(context: Context, content: PrintContent): Boolean {
    val manager = context.getSystemService(PrintManager::class.java)
    try {
      if (manager != null) {
        manager.print(JOB_NAME, VaultPrintAdapter(context, content), null)
        Handler(Looper.getMainLooper()).postDelayed(content::wipe, MAX_LIFETIME_MS)
        return true
      }
    } catch (_: RuntimeException) {
      // No print service, or the screen is already closing.
    }
    content.wipe()
    return false
  }
}

internal class VaultPrintAdapter(private val context: Context, private val content: PrintContent) : PrintDocumentAdapter() {
  private val worker = Executors.newSingleThreadExecutor()
  private var attributes: PrintAttributes? = null

  override fun onLayout(
    oldAttributes: PrintAttributes?,
    newAttributes: PrintAttributes,
    cancellationSignal: CancellationSignal,
    callback: LayoutResultCallback,
    extras: Bundle?,
  ) {
    if (cancellationSignal.isCanceled) {
      callback.onLayoutCancelled()
      return
    }
    attributes = newAttributes
    val info = PrintDocumentInfo.Builder("document.pdf")
      .setContentType(
        if (content.source == PageSource.PHOTO) PrintDocumentInfo.CONTENT_TYPE_PHOTO else PrintDocumentInfo.CONTENT_TYPE_DOCUMENT,
      )
      .setPageCount(if (content.source == PageSource.PHOTO) 1 else PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
      .build()
    callback.onLayoutFinished(info, oldAttributes != newAttributes)
  }

  override fun onWrite(
    pages: Array<out PageRange>,
    destination: ParcelFileDescriptor,
    cancellationSignal: CancellationSignal,
    callback: WriteResultCallback,
  ) {
    val layout = attributes
    worker.execute {
      val written = try {
        layout != null && write(layout, destination)
      } catch (_: IOException) {
        false
      } catch (_: RuntimeException) {
        false
      } catch (_: OutOfMemoryError) {
        false
      }
      when {
        cancellationSignal.isCanceled -> callback.onWriteCancelled()
        written -> callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        else -> callback.onWriteFailed(null)
      }
    }
  }

  private fun write(layout: PrintAttributes, destination: ParcelFileDescriptor): Boolean = content.use { bytes ->
    val out = FileOutputStream(destination.fileDescriptor)
    if (content.source == PageSource.PDF) {
      out.write(bytes)
      return@use true
    }
    val document = PrintedPdfDocument(context, layout)
    try {
      if (content.source == PageSource.PHOTO) {
        val bitmap = InMemoryImageDecoder.decodeSampled(bytes) ?: return@use false
        val page = document.startPage(0)
        PageDrawing.drawPhoto(page.canvas, bitmap, RectF(document.pageContentRect))
        document.finishPage(page)
        document.writeTo(out)
        bitmap.recycle()
      } else {
        PageDrawing.drawText(document, String(bytes, Charsets.UTF_8), document.pageWidth, document.pageHeight)
        document.writeTo(out)
      }
    } finally {
      document.close()
    }
    true
  } ?: false

  override fun onFinish() {
    worker.execute(content::wipe)
    worker.shutdown()
  }
}

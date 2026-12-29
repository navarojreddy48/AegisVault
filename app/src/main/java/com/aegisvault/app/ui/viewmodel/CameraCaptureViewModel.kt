package com.aegisvault.app.ui.viewmodel

import kotlin.math.roundToInt
import com.aegisvault.app.ui.model.CropRect
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.ui.viewer.InMemoryImageDecoder
import com.aegisvault.app.vault.JpegPage
import com.aegisvault.app.vault.JpegPdfWriter
import com.aegisvault.app.vault.SessionBinding
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.WipingByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A photo being cropped. [quarterTurns] is clockwise, and [crop] is relative to the turned photo. */
data class PageEditorState(
  val index: Int,
  val image: ImageBitmap,
  val quarterTurns: Int = 0,
  val crop: CropRect = CropRect.FULL,
)

data class CameraUiState(
  val pagePreviews: List<ImageBitmap> = emptyList(),
  val isBusy: Boolean = false,
  @param:StringRes val errorRes: Int? = null,
  val editor: PageEditorState? = null,
)

/** Camera pages stay in memory only. They are encrypted when saved and wiped when the vault locks. */
class CameraCaptureViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(CameraUiState())
  val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

  private val pages = ArrayList<JpegPage>()
  private val epoch = AtomicInteger(0)

  fun onCaptureStarted() = _uiState.update { it.copy(isBusy = true, errorRes = null) }

  fun onCaptureFailed() = _uiState.update { it.copy(isBusy = false, errorRes = R.string.camera_capture_error) }

  /** Takes ownership of [jpeg] and wipes it. */
  fun onCaptured(jpeg: ByteArray, rotationDegrees: Int, startedAt: Int) {
    viewModelScope.launch {
      val result = withContext(Dispatchers.Default) { CapturedPhotos.prepare(jpeg, rotationDegrees) }
      if (epoch.get() != startedAt) {
        MemoryWipe.zero(result?.first?.bytes)
        return@launch
      }
      if (result == null) {
        onCaptureFailed()
      } else {
        pages.add(result.first)
        _uiState.update { it.copy(isBusy = false, pagePreviews = it.pagePreviews + result.second) }
      }
    }
  }

  fun currentEpoch(): Int = epoch.get()

  fun openEditor(index: Int) {
    if (_uiState.value.isBusy || index !in pages.indices) return
    val startedAt = epoch.get()
    val source = pages[index].bytes
    _uiState.update { it.copy(isBusy = true, errorRes = null) }
    viewModelScope.launch {
      val image = withContext(Dispatchers.Default) {
        InMemoryImageDecoder.decodeSampled(source, EDITOR_PX, applyExif = false)
      }
      if (epoch.get() != startedAt) return@launch
      _uiState.update {
        if (image == null) {
          it.copy(isBusy = false, errorRes = R.string.page_editor_error)
        } else {
          it.copy(isBusy = false, editor = PageEditorState(index, image.asImageBitmap()))
        }
      }
    }
  }

  fun updateCrop(crop: CropRect) = editEditor { it.copy(crop = crop) }

  fun rotateEditor(clockwise: Boolean) = editEditor {
    it.copy(
      quarterTurns = (it.quarterTurns + if (clockwise) 1 else 3) % 4,
      crop = it.crop.turned(clockwise),
    )
  }

  private fun editEditor(change: (PageEditorState) -> PageEditorState) = _uiState.update { state ->
    if (state.isBusy) state else state.copy(editor = state.editor?.let(change))
  }

  fun closeEditor() = _uiState.update { if (it.isBusy) it else it.copy(editor = null) }

  fun removeEditedPage() {
    val index = _uiState.value.editor?.index ?: return
    if (_uiState.value.isBusy) return
    closeEditor()
    removePage(index)
  }

  /** Replaces the photo with its cropped and turned version. The old bytes are wiped. */
  fun applyEdit() {
    val editor = _uiState.value.editor ?: return
    if (_uiState.value.isBusy || editor.index !in pages.indices) return
    if (editor.quarterTurns == 0 && editor.crop == CropRect.FULL) {
      closeEditor()
      return
    }
    val startedAt = epoch.get()
    val old = pages[editor.index]
    _uiState.update { it.copy(isBusy = true, errorRes = null) }
    viewModelScope.launch {
      val result = withContext(Dispatchers.Default) { cropAndTurn(old.bytes, editor) }
      if (epoch.get() != startedAt) {
        MemoryWipe.zero(result?.first?.bytes)
        return@launch
      }
      if (result == null) {
        _uiState.update { it.copy(isBusy = false, editor = null, errorRes = R.string.page_editor_error) }
        return@launch
      }
      pages[editor.index] = result.first
      MemoryWipe.zero(old.bytes)
      _uiState.update {
        it.copy(
          isBusy = false,
          editor = null,
          pagePreviews = it.pagePreviews.mapIndexed { i, preview -> if (i == editor.index) result.second else preview },
        )
      }
    }
  }

  private fun cropAndTurn(jpeg: ByteArray, editor: PageEditorState): Pair<JpegPage, ImageBitmap>? {
    try {
      val decoded = InMemoryImageDecoder.decodeSampled(jpeg, PAGE_LONG_SIDE_PX, applyExif = false) ?: return null
      // Work out the frame on the photo as stored, then cut and turn in one step.
      var crop = editor.crop
      repeat(editor.quarterTurns) { crop = crop.turned(clockwise = false) }
      val left = (crop.left * decoded.width).roundToInt().coerceIn(0, decoded.width - 1)
      val top = (crop.top * decoded.height).roundToInt().coerceIn(0, decoded.height - 1)
      val right = (crop.right * decoded.width).roundToInt().coerceIn(left + 1, decoded.width)
      val bottom = (crop.bottom * decoded.height).roundToInt().coerceIn(top + 1, decoded.height)
      val edited = Bitmap.createBitmap(
        decoded, left, top, right - left, bottom - top,
        Matrix().apply { postRotate(90f * editor.quarterTurns) }, true,
      )
      if (edited !== decoded) decoded.recycle()
      return CapturedPhotos.encode(edited, EDITED_QUALITY)
    } catch (_: OutOfMemoryError) {
      return null
    }
  }

  fun removePage(index: Int) {
    if (_uiState.value.isBusy || index !in pages.indices) return
    MemoryWipe.zero(pages.removeAt(index).bytes)
    _uiState.update { it.copy(pagePreviews = it.pagePreviews.filterIndexed { i, _ -> i != index }) }
  }

  fun save(binding: SessionBinding, asPdf: Boolean, onSaved: (count: Int) -> Unit) {
    if (_uiState.value.isBusy || pages.isEmpty()) return
    val startedAt = epoch.get()
    val toSave = pages.toList()
    _uiState.update { it.copy(isBusy = true, errorRes = null) }
    viewModelScope.launch {
      val now = System.currentTimeMillis()
      val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date(now))
      var savedCount = 0
      val error = withContext(Dispatchers.IO) {
        if (asPdf) {
          val pdf = try {
            JpegPdfWriter.write(toSave)
          } catch (_: OutOfMemoryError) {
            return@withContext VaultError.FILE_TOO_LARGE
          }
          try {
            addItem(binding, pdf, "Scan $stamp.pdf", VaultItemType.DOCUMENT, "application/pdf", now)
          } finally {
            MemoryWipe.zero(pdf)
          }.also { if (it == null) savedCount = 1 }
        } else {
          var failure: VaultError? = null
          for ((index, page) in toSave.withIndex()) {
            val suffix = if (toSave.size > 1) " (${index + 1})" else ""
            failure = addItem(binding, page.bytes, "Photo $stamp$suffix.jpg", VaultItemType.IMAGE, "image/jpeg", now)
            if (failure != null) break
            savedCount++
          }
          failure
        }
      }
      if (epoch.get() != startedAt || !binding.session.isActive) return@launch
      if (error == null) {
        clearAll()
        onSaved(savedCount)
      } else {
        // Drop photos that were saved, so trying again cannot save them twice.
        repeat(if (asPdf) 0 else savedCount) { MemoryWipe.zero(pages.removeAt(0).bytes) }
        _uiState.update {
          it.copy(
            isBusy = false,
            pagePreviews = it.pagePreviews.takeLast(pages.size),
            errorRes = when (error) {
              VaultError.FILE_TOO_LARGE -> R.string.camera_pdf_too_large
              VaultError.LOW_STORAGE -> R.string.organizer_low_storage
              VaultError.VAULT_FULL -> R.string.vault_full_error
              else -> R.string.dashboard_action_failed
            },
          )
        }
      }
    }
  }

  private fun addItem(
    binding: SessionBinding,
    bytes: ByteArray,
    name: String,
    type: VaultItemType,
    mimeType: String,
    now: Long,
  ): VaultError? = when (
    val result = binding.repository.addItemFromMemory(binding.session, bytes, name, type, mimeType, now, now)
  ) {
    is VaultOperationResult.Success -> null
    is VaultOperationResult.Failure -> result.error
  }

  fun clearAll() {
    epoch.incrementAndGet()
    pages.forEach { MemoryWipe.zero(it.bytes) }
    pages.clear()
    _uiState.value = CameraUiState()
  }

  override fun onCleared() {
    clearAll()
    super.onCleared()
  }

  companion object {
    const val MAX_PAGES = 30
    const val PAGE_LONG_SIDE_PX = VaultConstants.MAX_IMAGE_DECODE_DIMENSION_PX
    private const val EDITOR_PX = 1600
    private const val EDITED_QUALITY = 92
  }
}

/** Turns camera output into upright JPEG pages, in memory. */
internal object CapturedPhotos {
  private const val PREVIEW_PX = 240
  private const val CAPTURE_QUALITY = 88

  /** Takes ownership of [jpeg] and wipes it. Returns the page and a small preview. */
  fun prepare(jpeg: ByteArray, rotationDegrees: Int): Pair<JpegPage, ImageBitmap>? {
    try {
      val decoded = InMemoryImageDecoder.decodeSampled(jpeg, CameraCaptureViewModel.PAGE_LONG_SIDE_PX, applyExif = false) ?: return null
      val upright = if (rotationDegrees % 360 == 0) {
        decoded
      } else {
        Bitmap.createBitmap(
          decoded, 0, 0, decoded.width, decoded.height,
          Matrix().apply { postRotate(rotationDegrees.toFloat()) }, true,
        ).also { if (it !== decoded) decoded.recycle() }
      }
      return encode(upright, CAPTURE_QUALITY)
    } catch (_: OutOfMemoryError) {
      return null
    } finally {
      MemoryWipe.zero(jpeg)
    }
  }

  /** Takes ownership of [bitmap]. */
  fun encode(bitmap: Bitmap, quality: Int): Pair<JpegPage, ImageBitmap>? {
    val out = WipingByteArrayOutputStream()
    try {
      if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
      val page = JpegPage(out.toByteArray(), bitmap.width, bitmap.height)
      val scale = PREVIEW_PX.toFloat() / maxOf(bitmap.width, bitmap.height)
      val preview = Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * scale).toInt().coerceAtLeast(1),
        (bitmap.height * scale).toInt().coerceAtLeast(1),
        true,
      )
      if (preview !== bitmap) bitmap.recycle()
      return page to preview.asImageBitmap()
    } finally {
      out.wipe()
    }
  }
}

package com.aegisvault.app.ui.viewmodel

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

data class CameraUiState(
  val pagePreviews: List<ImageBitmap> = emptyList(),
  val isBusy: Boolean = false,
  @param:StringRes val errorRes: Int? = null,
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
      val result = withContext(Dispatchers.Default) { preparePage(jpeg, rotationDegrees) }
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

  private fun preparePage(jpeg: ByteArray, rotationDegrees: Int): Pair<JpegPage, ImageBitmap>? {
    val out = WipingByteArrayOutputStream()
    try {
      val decoded = InMemoryImageDecoder.decodeSampled(jpeg, PAGE_LONG_SIDE_PX, applyExif = false) ?: return null
      val upright = if (rotationDegrees % 360 == 0) {
        decoded
      } else {
        Bitmap.createBitmap(
          decoded, 0, 0, decoded.width, decoded.height,
          Matrix().apply { postRotate(rotationDegrees.toFloat()) }, true,
        ).also { if (it !== decoded) decoded.recycle() }
      }
      if (!upright.compress(Bitmap.CompressFormat.JPEG, 88, out)) return null
      val page = JpegPage(out.toByteArray(), upright.width, upright.height)
      val scale = PREVIEW_PX.toFloat() / maxOf(upright.width, upright.height)
      val preview = Bitmap.createScaledBitmap(
        upright,
        (upright.width * scale).toInt().coerceAtLeast(1),
        (upright.height * scale).toInt().coerceAtLeast(1),
        true,
      )
      if (preview !== upright) upright.recycle()
      return page to preview.asImageBitmap()
    } catch (_: OutOfMemoryError) {
      return null
    } finally {
      MemoryWipe.zero(jpeg)
      out.wipe()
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
    private const val PREVIEW_PX = 240
  }
}

package com.aegisvault.app.ui.viewmodel

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.ui.model.passphraseCheckErrorRes
import com.aegisvault.app.ui.viewer.AndroidMediaPlayerAdapter
import com.aegisvault.app.ui.model.CropRect
import com.aegisvault.app.ui.viewer.PhotoCopyEdit
import com.aegisvault.app.ui.viewer.BoundedUtf8TextDecoder
import com.aegisvault.app.ui.viewer.DecodedTextPreview
import com.aegisvault.app.ui.viewer.InMemoryImageDecoder
import com.aegisvault.app.ui.viewer.InMemoryPdfSession
import com.aegisvault.app.ui.viewer.InMemoryVideoController
import com.aegisvault.app.ui.viewer.InMemoryVideoDataSource
import com.aegisvault.app.ui.viewer.PdfOpenError
import com.aegisvault.app.ui.viewer.PdfSessionResult
import com.aegisvault.app.ui.viewer.VideoPlaybackState
import com.aegisvault.app.ui.viewer.VideoPlayerAdapter
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ExportDialogStep {
  NONE,
  WARNING,
  REAUTH,
  EXPORTING,
}

data class ExportUiState(
  val step: ExportDialogStep = ExportDialogStep.NONE,
  val passphraseInput: String = "",
  val showPassphrase: Boolean = false,
  val isVerifying: Boolean = false,
  val errorRes: Int? = null,
  val statusMessageRes: Int? = null,
  val statusIsError: Boolean = false,
)

sealed interface ViewerContent {
  data object Loading : ViewerContent
  data object Empty : ViewerContent
  data class ImageContent(val bitmap: Bitmap) : ViewerContent
  data class PdfContent(
    val currentPage: Int,
    val pageCount: Int,
    val bitmap: Bitmap?,
  ) : ViewerContent
  data class TextContent(val preview: DecodedTextPreview) : ViewerContent
  data class VideoContent(val state: VideoPlaybackState) : ViewerContent
  data class Error(val messageRes: Int) : ViewerContent
}

data class ItemViewerUiState(
  val item: VaultItemMetadata? = null,
  val content: ViewerContent = ViewerContent.Empty,
  val export: ExportUiState = ExportUiState(),
  /** Set while the user prepares a copy with hidden details. Dropped with everything else on lock. */
  val hideDetails: PhotoCopyEdit? = null,
)

/**
 * Coordinates verified-end in-memory decryption, rendering, and explicit re-authenticated export.
 * All bitmaps, PdfRenderer, ParcelFileDescriptor, and decrypted text are cleared immediately on
 * leave or vault lock. Never writes plaintext to cache or temp storage.
 */
class ItemViewerViewModel internal constructor(
  private val videoPlayerFactory: () -> VideoPlayerAdapter,
  private val videoDataSourceFactory: (ByteArray) -> InMemoryVideoDataSource,
) : ViewModel() {
  constructor() : this(
    videoPlayerFactory = { AndroidMediaPlayerAdapter() },
    videoDataSourceFactory = { InMemoryVideoDataSource(it) },
  )

  private val _uiState = MutableStateFlow(ItemViewerUiState())
  val uiState: StateFlow<ItemViewerUiState> = _uiState.asStateFlow()

  private val clearEpoch = AtomicInteger(0)
  private val resourceLock = Any()
  private var pdfSession: InMemoryPdfSession? = null
  private var currentImageBitmap: Bitmap? = null
  private var videoController: InMemoryVideoController? = null
  private var loadedObjectIdHex: String? = null
  private var exportAuthorizedItemId: String? = null
  var onItemOpened: ((objectIdHex: String, timestampMs: Long) -> Unit)? = null
  var onVideoPlayingChanged: ((Boolean) -> Unit)? = null

  fun loadItem(
    repository: VaultRepository,
    session: VaultSession,
    objectIdHex: String,
  ) {
    if (loadedObjectIdHex == objectIdHex &&
      _uiState.value.content !is ViewerContent.Empty &&
      _uiState.value.content !is ViewerContent.Error
    ) {
      return
    }
    val epoch = clearEpoch.incrementAndGet()
    releaseResources()
    loadedObjectIdHex = objectIdHex
    _uiState.value = ItemViewerUiState(content = ViewerContent.Loading)

    viewModelScope.launch {
      val itemResult = withContext(Dispatchers.IO) {
        repository.findDashboardItemById(session, objectIdHex)
      }
      if (!isStillValid(session, epoch)) {
        return@launch
      }
      val dashboardItem = when (itemResult) {
        is VaultOperationResult.Success -> itemResult.value
        is VaultOperationResult.Failure -> {
          _uiState.update { it.copy(content = ViewerContent.Error(R.string.item_viewer_error_damaged)) }
          return@launch
        }
      }
      val metadata = dashboardItem.metadata
      if (dashboardItem.isDamaged) {
        _uiState.value = ItemViewerUiState(
          item = metadata,
          content = ViewerContent.Error(R.string.item_viewer_error_damaged),
        )
        return@launch
      }

      // Decrypt fully and verify end of stream BEFORE decoding, playing, or showing anything.
      val decryptResult = try {
        repository.readDecryptedItemBytesAsync(session, metadata)
      } catch (_: OutOfMemoryError) {
        if (!isStillValid(session, epoch)) return@launch
        val errRes = if (metadata.type == VaultItemType.VIDEO || metadata.mimeType.startsWith("video/")) {
          R.string.item_viewer_video_error_memory
        } else {
          R.string.item_viewer_error_damaged
        }
        _uiState.value = ItemViewerUiState(
          item = metadata,
          content = ViewerContent.Error(errRes),
        )
        return@launch
      }
      if (!isStillValid(session, epoch)) {
        if (decryptResult is VaultOperationResult.Success) {
          MemoryWipe.zero(decryptResult.value)
        }
        return@launch
      }
      val plaintextBytes = when (decryptResult) {
        is VaultOperationResult.Success -> decryptResult.value
        is VaultOperationResult.Failure -> {
          _uiState.value = ItemViewerUiState(
            item = metadata,
            content = ViewerContent.Error(R.string.item_viewer_error_damaged),
          )
          return@launch
        }
      }

      var wipePlaintextInFinally = true
      try {
        when {
          metadata.mimeType == "application/pdf" -> {
            val openRes = withContext(Dispatchers.IO) {
              InMemoryPdfSession.open(plaintextBytes)
            }
            if (!isStillValid(session, epoch)) {
              if (openRes is PdfSessionResult.Success) openRes.session.close()
              return@launch
            }
            when (openRes) {
              is PdfSessionResult.Success -> {
                val attached = synchronized(resourceLock) {
                  if (isStillValid(session, epoch)) {
                    pdfSession = openRes.session
                    true
                  } else {
                    false
                  }
                }
                if (!attached) {
                  openRes.session.close()
                  return@launch
                }
                val firstPage = withContext(Dispatchers.Default) {
                  openRes.session.renderPageAndEvictFar(0)
                }
                val committed = synchronized(resourceLock) {
                  if (isStillValid(session, epoch) && pdfSession === openRes.session) {
                    _uiState.value = ItemViewerUiState(
                      item = metadata,
                      content = ViewerContent.PdfContent(
                        currentPage = 0,
                        pageCount = openRes.session.pageCount,
                        bitmap = firstPage,
                      ),
                    )
                    true
                  } else {
                    false
                  }
                }
                if (!committed) {
                  openRes.session.close()
                  return@launch
                }
                val openedAt = System.currentTimeMillis()
                repository.recordItemUsedAsync(session, metadata.objectFileName(), nowEpochMs = openedAt)
                onItemOpened?.invoke(metadata.objectFileName(), openedAt)
              }
              is PdfSessionResult.Failure -> {
                if (!isStillValid(session, epoch)) return@launch
                val errRes = when (openRes.error) {
                  PdfOpenError.ENCRYPTED_PDF -> R.string.item_viewer_error_pdf_encrypted
                  PdfOpenError.MALFORMED_PDF -> R.string.item_viewer_error_pdf_malformed
                  PdfOpenError.EMPTY_PDF -> R.string.item_viewer_error_pdf_empty
                  PdfOpenError.MEMORY_FILE_FAILED -> R.string.item_viewer_error_pdf_memfd
                }
                _uiState.value = ItemViewerUiState(
                  item = metadata,
                  content = ViewerContent.Error(errRes),
                )
              }
            }
          }

          metadata.type == VaultItemType.IMAGE || metadata.mimeType.startsWith("image/") -> {
            val bitmap = withContext(Dispatchers.Default) {
              InMemoryImageDecoder.decodeSampled(plaintextBytes)
            }
            if (!isStillValid(session, epoch)) {
              bitmap?.recycle()
              return@launch
            }
            if (bitmap == null) {
              _uiState.value = ItemViewerUiState(
                item = metadata,
                content = ViewerContent.Error(R.string.item_viewer_error_image),
              )
            } else {
              val attached = synchronized(resourceLock) {
                if (isStillValid(session, epoch)) {
                  currentImageBitmap = bitmap
                  _uiState.value = ItemViewerUiState(
                    item = metadata,
                    content = ViewerContent.ImageContent(bitmap),
                  )
                  true
                } else {
                  false
                }
              }
              if (!attached && !bitmap.isRecycled) {
                bitmap.recycle()
              } else if (attached) {
                val openedAt = System.currentTimeMillis()
                repository.recordItemUsedAsync(session, metadata.objectFileName(), nowEpochMs = openedAt)
                onItemOpened?.invoke(metadata.objectFileName(), openedAt)
              }
            }
          }

          metadata.type == VaultItemType.VIDEO || metadata.mimeType.startsWith("video/") -> {
            val controller = InMemoryVideoController(
              playerFactory = videoPlayerFactory,
              dataSourceFactory = videoDataSourceFactory,
              onStateChanged = { playbackState ->
                if (clearEpoch.get() != epoch) return@InMemoryVideoController
                if (playbackState.errorRes != null) {
                  _uiState.update { state ->
                    if (clearEpoch.get() != epoch) state
                    else state.copy(content = ViewerContent.Error(playbackState.errorRes))
                  }
                } else {
                  _uiState.update { state ->
                    if (clearEpoch.get() != epoch) state
                    else state.copy(content = ViewerContent.VideoContent(playbackState))
                  }
                }
              },
              onPlayingChanged = { playing ->
                if (clearEpoch.get() == epoch || !playing) {
                  onVideoPlayingChanged?.invoke(playing)
                }
              },
            )
            val attached = synchronized(resourceLock) {
              if (isStillValid(session, epoch)) {
                videoController = controller
                _uiState.value = ItemViewerUiState(
                  item = metadata,
                  content = ViewerContent.VideoContent(VideoPlaybackState()),
                )
                true
              } else {
                false
              }
            }
            if (!attached) {
              return@launch
            }
            // Ownership of plaintextBytes moves to InMemoryVideoController/DataSource,
            // which releases player -> closes data source -> wipes bytes on close/error/lock.
            wipePlaintextInFinally = false
            controller.open(plaintextBytes)
            val openedAt = System.currentTimeMillis()
            repository.recordItemUsedAsync(session, metadata.objectFileName(), nowEpochMs = openedAt)
            onItemOpened?.invoke(metadata.objectFileName(), openedAt)
          }

          else -> {
            val preview = withContext(Dispatchers.Default) {
              BoundedUtf8TextDecoder.decode(plaintextBytes)
            }
            if (!isStillValid(session, epoch)) {
              return@launch
            }
            if (preview == null) {
              _uiState.value = ItemViewerUiState(
                item = metadata,
                content = ViewerContent.Error(R.string.item_viewer_error_text),
              )
            } else {
              _uiState.value = ItemViewerUiState(
                item = metadata,
                content = ViewerContent.TextContent(preview),
              )
              val openedAt = System.currentTimeMillis()
              repository.recordItemUsedAsync(session, metadata.objectFileName(), nowEpochMs = openedAt)
              onItemOpened?.invoke(metadata.objectFileName(), openedAt)
            }
          }
        }
      } finally {
        if (wipePlaintextInFinally) {
          // Plaintext copy is wiped as soon as it has been decoded / copied into memfd.
          MemoryWipe.zero(plaintextBytes)
        }
      }
    }
  }

  fun attachVideoSurface(surface: Surface?) {
    synchronized(resourceLock) { videoController }?.attachSurface(surface)
  }

  fun toggleVideoPlayPause() {
    synchronized(resourceLock) { videoController }?.togglePlayPause()
  }

  fun pauseVideo() {
    synchronized(resourceLock) { videoController }?.pause()
  }

  fun seekVideoTo(positionMs: Int) {
    synchronized(resourceLock) { videoController }?.seekTo(positionMs)
  }

  fun pollVideoPosition() {
    synchronized(resourceLock) { videoController }?.pollPosition()
  }

  fun goToPdfPage(pageIndex: Int) {
    val epoch = clearEpoch.get()
    val activePdf = synchronized(resourceLock) { pdfSession } ?: return
    val clamped = pageIndex.coerceIn(0, (activePdf.pageCount - 1).coerceAtLeast(0))
    viewModelScope.launch {
      val bitmap = withContext(Dispatchers.Default) {
        activePdf.renderPageAndEvictFar(clamped)
      }
      synchronized(resourceLock) {
        if (clearEpoch.get() != epoch || pdfSession !== activePdf) {
          return@synchronized
        }
        _uiState.update { state ->
          if (state.content is ViewerContent.PdfContent) {
            state.copy(
              content = ViewerContent.PdfContent(
                currentPage = clamped,
                pageCount = activePdf.pageCount,
                bitmap = bitmap,
              ),
            )
          } else {
            state
          }
        }
      }
    }
  }

  fun requestExport() {
    if (_uiState.value.item == null) return
    pauseVideo()
    _uiState.update {
      it.copy(
        export = ExportUiState(step = ExportDialogStep.WARNING),
      )
    }
  }

  fun proceedToExportReauth() {
    _uiState.update {
      it.copy(
        export = ExportUiState(step = ExportDialogStep.REAUTH),
      )
    }
  }

  fun updateExportPassphrase(value: String) {
    _uiState.update {
      it.copy(export = it.export.copy(passphraseInput = value, errorRes = null))
    }
  }

  fun toggleExportPassphraseVisibility() {
    _uiState.update {
      it.copy(export = it.export.copy(showPassphrase = !it.export.showPassphrase))
    }
  }

  fun dismissExportDialog() {
    if (_uiState.value.export.step == ExportDialogStep.EXPORTING) return
    exportAuthorizedItemId = null
    _uiState.update {
      it.copy(export = ExportUiState())
    }
  }

  fun openHideDetails() = _uiState.update {
    if (it.content is ViewerContent.ImageContent) it.copy(hideDetails = PhotoCopyEdit(emptyList(), "")) else it
  }

  fun closeHideDetails() = _uiState.update { it.copy(hideDetails = null) }

  fun addHiddenBox(box: CropRect) = updateHideDetails {
    if (it.boxes.size < PhotoCopyEdit.MAX_BOXES) it.copy(boxes = it.boxes + box) else it
  }

  fun undoHiddenBox() = updateHideDetails { it.copy(boxes = it.boxes.dropLast(1)) }

  fun updateWatermark(text: String) = updateHideDetails {
    it.copy(watermark = text.take(PhotoCopyEdit.MAX_WATERMARK_CHARS))
  }

  private fun updateHideDetails(change: (PhotoCopyEdit) -> PhotoCopyEdit) =
    _uiState.update { state -> state.copy(hideDetails = state.hideDetails?.let(change)) }

  fun clearExportPassphraseInput() {
    _uiState.update {
      it.copy(export = it.export.copy(passphraseInput = "", showPassphrase = false))
    }
  }

  fun dismissExportStatusMessage() {
    _uiState.update {
      it.copy(export = it.export.copy(statusMessageRes = null, statusIsError = false))
    }
  }

  fun verifyPassphraseForExport(
    repository: VaultRepository,
    tracker: UnlockBackoffTracker,
    onAuthorized: (VaultItemMetadata) -> Unit,
  ) {
    val item = _uiState.value.item ?: return
    val current = _uiState.value.export
    if (current.isVerifying) return
    if (tracker.isCoolingDown()) {
      _uiState.update {
        it.copy(export = it.export.copy(passphraseInput = "", errorRes = R.string.passphrase_wait_error))
      }
      return
    }
    val chars = current.passphraseInput.toCharArray()
    _uiState.update {
      it.copy(export = it.export.copy(isVerifying = true, errorRes = null))
    }
    viewModelScope.launch {
      try {
        val error = repository.checkPassphraseAsync(chars)
        if (error == null) {
          exportAuthorizedItemId = item.objectFileName()
          _uiState.update {
            it.copy(export = ExportUiState(step = ExportDialogStep.NONE))
          }
          onAuthorized(item)
        } else {
          if (error == VaultError.UNLOCK_FAILED) tracker.recordFailure()
          _uiState.update {
            it.copy(
              export = it.export.copy(
                isVerifying = false,
                passphraseInput = "",
                errorRes = passphraseCheckErrorRes(error, R.string.export_reauth_error),
              ),
            )
          }
        }
      } finally {
        MemoryWipe.zero(chars)
      }
    }
  }

  fun performExportWrite(
    uri: Uri,
    contentResolver: ContentResolver,
    repository: VaultRepository,
    session: VaultSession,
  ) {
    val item = _uiState.value.item
    val authorizedId = exportAuthorizedItemId
    exportAuthorizedItemId = null
    if (item == null || authorizedId != item.objectFileName()) {
      viewModelScope.launch {
        val deleted = withContext(Dispatchers.IO) { tryDeleteDocument(contentResolver, uri) }
        _uiState.update {
          it.copy(
            export = ExportUiState(
              step = ExportDialogStep.NONE,
              statusMessageRes = if (deleted) R.string.export_refused_deleted else R.string.export_refused_manual_delete,
              statusIsError = true,
            ),
          )
        }
      }
      return
    }
    _uiState.update {
      it.copy(export = ExportUiState(step = ExportDialogStep.EXPORTING))
    }

    viewModelScope.launch {
      val outcome = withContext(Dispatchers.IO) {
        try {
          val stream = com.aegisvault.app.platform.openTruncatingOutputStream(contentResolver, uri)
          val result = stream.use { out ->
            repository.writeVerifiedExportAsync(session, item, out)
          }
          if (result is VaultOperationResult.Success) {
            Pair(R.string.export_success, false)
          } else {
            val deleted = tryDeleteDocument(contentResolver, uri)
            Pair(
              if (deleted) R.string.export_failed_deleted else R.string.export_failed_manual_delete,
              true,
            )
          }
        } catch (_: IOException) {
          val deleted = tryDeleteDocument(contentResolver, uri)
          Pair(
            if (deleted) R.string.export_failed_deleted else R.string.export_failed_manual_delete,
            true,
          )
        } catch (_: SecurityException) {
          val deleted = tryDeleteDocument(contentResolver, uri)
          Pair(
            if (deleted) R.string.export_failed_deleted else R.string.export_failed_manual_delete,
            true,
          )
        } catch (_: Exception) {
          val deleted = tryDeleteDocument(contentResolver, uri)
          Pair(
            if (deleted) R.string.export_failed_deleted else R.string.export_failed_manual_delete,
            true,
          )
        }
      }
      if (!session.isActive) {
        clearAll()
        return@launch
      }
      _uiState.update {
        it.copy(
          export = ExportUiState(
            step = ExportDialogStep.NONE,
            statusMessageRes = outcome.first,
            statusIsError = outcome.second,
          ),
        )
      }
    }
  }

  fun showExportLostMessage(deletedEmptyDocument: Boolean) {
    exportAuthorizedItemId = null
    _uiState.update {
      it.copy(
        export = ExportUiState(
          step = ExportDialogStep.NONE,
          statusMessageRes = if (deletedEmptyDocument) R.string.export_refused_deleted else R.string.export_refused_manual_delete,
          statusIsError = true,
        ),
      )
    }
  }

  fun showExportPickerUnavailable() {
    exportAuthorizedItemId = null
    _uiState.update {
      it.copy(
        export = ExportUiState(
          step = ExportDialogStep.NONE,
          statusMessageRes = R.string.export_picker_unavailable,
          statusIsError = true,
        ),
      )
    }
  }

  fun clearAll() {
    clearEpoch.incrementAndGet()
    releaseResources()
    loadedObjectIdHex = null
    exportAuthorizedItemId = null
    _uiState.value = ItemViewerUiState()
  }

  private fun isStillValid(session: VaultSession, epoch: Int): Boolean =
    session.isActive && clearEpoch.get() == epoch

  private fun releaseResources() {
    val controllerToClose: InMemoryVideoController?
    synchronized(resourceLock) {
      pdfSession?.close()
      pdfSession = null
      currentImageBitmap?.let { bmp ->
        if (!bmp.isRecycled) bmp.recycle()
      }
      currentImageBitmap = null
      controllerToClose = videoController
      videoController = null
    }
    controllerToClose?.close()
    onVideoPlayingChanged?.invoke(false)
  }

  private fun tryDeleteDocument(contentResolver: ContentResolver, uri: Uri): Boolean {
    return try {
      DocumentsContract.deleteDocument(contentResolver, uri)
    } catch (_: Exception) {
      false
    }
  }

  override fun onCleared() {
    clearAll()
    super.onCleared()
  }
}

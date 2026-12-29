package com.aegisvault.app.ui.viewmodel

import com.aegisvault.app.vault.setPinned
import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.platform.openTruncatingOutputStream
import com.aegisvault.app.ui.model.passphraseCheckErrorRes
import com.aegisvault.app.ui.viewer.InMemoryImageDecoder
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.SessionBinding
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.createFolder
import com.aegisvault.app.vault.deleteFolder
import com.aegisvault.app.vault.deleteFromTrash
import com.aegisvault.app.vault.emptyTrash
import com.aegisvault.app.vault.fileNameWithExtension
import com.aegisvault.app.vault.findNotesContaining
import com.aegisvault.app.vault.listFolders
import com.aegisvault.app.vault.moveItemsToVault
import com.aegisvault.app.vault.moveToFolder
import com.aegisvault.app.vault.moveToTrash
import com.aegisvault.app.vault.renameFolder
import com.aegisvault.app.vault.restoreFromTrash
import com.aegisvault.app.vault.setFavourite
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface ItemFilter {
  data object All : ItemFilter
  data object Favourites : ItemFilter
  data class Folder(val name: String) : ItemFilter

  fun matches(item: DashboardVaultItem): Boolean = when (this) {
    All -> true
    Favourites -> item.metadata.isFavourite
    is Folder -> item.metadata.folder == name
  }
}

sealed interface OrganizerDialog {
  /** Creates a folder. When [ids] is not empty, the items are moved into it. */
  data class NewFolder(val ids: Set<String> = emptySet()) : OrganizerDialog
  data class RenameFolder(val name: String) : OrganizerDialog
  data class DeleteFolder(val name: String) : OrganizerDialog
  data class ChooseFolder(val ids: Set<String>) : OrganizerDialog
  data class TrashItems(val ids: Set<String>) : OrganizerDialog
  data class DeleteForever(val ids: Set<String>) : OrganizerDialog
  data object EmptyTrash : OrganizerDialog
  data class MoveToVault(val ids: Set<String>) : OrganizerDialog
  data class ExportItems(val ids: Set<String>) : OrganizerDialog
  data class Details(val item: VaultItemMetadata) : OrganizerDialog
}

data class OrganizerMessage(
  @param:StringRes val textRes: Int,
  val args: List<Any> = emptyList(),
  val isError: Boolean = false,
)

data class OrganizerUiState(
  val folders: List<String> = emptyList(),
  val homeFilter: ItemFilter = ItemFilter.All,
  val categoryFilter: ItemFilter = ItemFilter.All,
  val selection: Set<String> = emptySet(),
  val contentMatchIds: Set<String> = emptySet(),
  val isSearchingNotes: Boolean = false,
  val thumbnails: Map<String, ImageBitmap> = emptyMap(),
  val trash: List<DashboardVaultItem> = emptyList(),
  val dialog: OrganizerDialog? = null,
  val input: String = "",
  @param:StringRes val inputErrorRes: Int? = null,
  val showPassphrase: Boolean = false,
  val isBusy: Boolean = false,
  val progressDone: Int = 0,
  val progressTotal: Int = 0,
  val message: OrganizerMessage? = null,
  /** Everything reported since the vault was unlocked and not dismissed, oldest first. Shown behind the bell on Home. */
  val notices: List<OrganizerMessage> = emptyList(),
  val unseenNotices: Int = 0,
) {
  fun withMessage(new: OrganizerMessage?): OrganizerUiState = if (new == null) {
    copy(message = null)
  } else {
    // A repeated message replaces the earlier one, so the same notice never piles up.
    val seen = notices.dropLast(unseenNotices).filterNot { it == new }
    val unseen = notices.takeLast(unseenNotices).filterNot { it == new } + new
    copy(message = new, notices = (seen + unseen).takeLast(MAX_NOTICES), unseenNotices = unseen.size.coerceAtMost(MAX_NOTICES))
  }

  companion object {
    const val MAX_NOTICES = 20
  }
}

/**
 * Trash, folders, favourites, previews, note text search, and actions on several items.
 * Everything here is memory only and is cleared when the vault locks.
 */
class OrganizerViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(OrganizerUiState())
  val uiState: StateFlow<OrganizerUiState> = _uiState.asStateFlow()

  private val epoch = AtomicInteger(0)
  private var searchJob: Job? = null
  private var workJob: Job? = null
  private val thumbnailLock = Mutex()
  private val thumbnailsWithoutPreview = HashSet<String>()
  private var exportAuthorizedIds: Set<String>? = null

  private fun stillValid(binding: SessionBinding, startedAt: Int): Boolean =
    binding.session.isActive && epoch.get() == startedAt

  // ---- Loading ----

  fun refresh(binding: SessionBinding) {
    val startedAt = epoch.get()
    viewModelScope.launch { reload(binding, startedAt) }
  }

  private suspend fun reload(binding: SessionBinding, startedAt: Int) {
    val (folders, trash) = withContext(Dispatchers.IO) {
      binding.repository.listFolders(binding.session) to binding.repository.listTrashedItems(binding.session)
    }
    if (!stillValid(binding, startedAt)) return
    _uiState.update { state ->
      val names = (folders as? VaultOperationResult.Success)?.value ?: state.folders
      state.copy(
        folders = names,
        homeFilter = state.homeFilter.keepIfPresent(names),
        categoryFilter = state.categoryFilter.keepIfPresent(names),
        trash = (trash as? VaultOperationResult.Success)?.value
          ?.sortedByDescending { it.metadata.trashedAtEpochMs } ?: state.trash,
      )
    }
  }

  private fun ItemFilter.keepIfPresent(folders: List<String>): ItemFilter =
    if (this is ItemFilter.Folder && name !in folders) ItemFilter.All else this

  // ---- Filters and selection ----

  fun setHomeFilter(filter: ItemFilter) = _uiState.update { it.copy(homeFilter = filter) }

  fun setCategoryFilter(filter: ItemFilter) =
    _uiState.update { it.copy(categoryFilter = filter, selection = emptySet()) }

  fun toggleSelected(id: String) = _uiState.update {
    it.copy(selection = if (id in it.selection) it.selection - id else it.selection + id)
  }

  fun select(ids: Set<String>) = _uiState.update { it.copy(selection = ids) }

  fun clearSelection() = _uiState.update { it.copy(selection = emptySet()) }

  /** Closes the message where it is shown, and removes it from behind the bell because it has been read. */
  fun dismissMessage() = _uiState.update { state ->
    val index = state.notices.indexOfLast { it === state.message }
    if (index < 0) state.copy(message = null) else state.without(index)
  }

  fun markNoticesSeen() = _uiState.update { it.copy(unseenNotices = 0) }

  fun dismissNotice(index: Int) = _uiState.update { if (index in it.notices.indices) it.without(index) else it }

  private fun OrganizerUiState.without(index: Int): OrganizerUiState {
    val removed = notices[index]
    val left = notices.filterIndexed { i, _ -> i != index }
    // The newest ones are the unseen ones.
    val wasUnseen = index >= notices.size - unseenNotices
    return copy(
      message = message.takeUnless { it === removed },
      notices = left,
      unseenNotices = if (wasUnseen) unseenNotices - 1 else unseenNotices,
    )
  }

  fun showMessage(message: OrganizerMessage) = _uiState.update { it.withMessage(message) }

  // ---- Note text search ----

  /** Decrypts notes one at a time in memory after a short pause in typing. */
  fun searchNotes(binding: SessionBinding, query: String) {
    searchJob?.cancel()
    val trimmed = query.trim()
    if (trimmed.length < MIN_NOTE_SEARCH_LENGTH) {
      _uiState.update { it.copy(contentMatchIds = emptySet(), isSearchingNotes = false) }
      return
    }
    val startedAt = epoch.get()
    _uiState.update { it.copy(contentMatchIds = emptySet(), isSearchingNotes = true) }
    searchJob = viewModelScope.launch {
      delay(NOTE_SEARCH_DELAY_MS)
      val matches = withContext(Dispatchers.IO) {
        binding.repository.findNotesContaining(binding.session, trimmed) { !isActive }
      }
      if (!isActive || !stillValid(binding, startedAt)) return@launch
      _uiState.update { it.copy(contentMatchIds = matches, isSearchingNotes = false) }
    }
  }

  // ---- Previews ----

  /** Runs in the row's own scope, so scrolling past an item cancels its work. */
  suspend fun loadThumbnail(binding: SessionBinding, item: DashboardVaultItem) {
    val id = item.id
    if (item.metadata.type != VaultItemType.IMAGE || item.isDamaged) return
    if (_uiState.value.thumbnails.containsKey(id)) return
    val startedAt = epoch.get()
    val bitmap = thumbnailLock.withLock {
      if (!stillValid(binding, startedAt) || id in thumbnailsWithoutPreview) return
      withContext(Dispatchers.IO) { readOrCreateThumbnail(binding, item) }.also {
        if (it == null) thumbnailsWithoutPreview.add(id)
      }
    } ?: return
    if (!stillValid(binding, startedAt)) return
    _uiState.update { state ->
      val next = LinkedHashMap(state.thumbnails)
      next[id] = bitmap
      while (next.size > MAX_THUMBNAILS_IN_MEMORY) next.remove(next.keys.first())
      state.copy(thumbnails = next)
    }
  }

  private fun readOrCreateThumbnail(binding: SessionBinding, item: DashboardVaultItem): ImageBitmap? {
    val repo = binding.repository
    val size = VaultConstants.THUMBNAIL_SIZE_PX
    try {
      repo.readThumbnail(binding.session, item.metadata)?.let { saved ->
        try {
          InMemoryImageDecoder.decodeSampled(saved, size)?.let { return it.asImageBitmap() }
        } finally {
          MemoryWipe.zero(saved)
        }
      }
      val full = repo.readDecryptedItemBytes(binding.session, item.metadata)
      val bytes = (full as? VaultOperationResult.Success)?.value ?: return null
      val bitmap = try {
        InMemoryImageDecoder.decodeSampled(bytes, size)
      } finally {
        MemoryWipe.zero(bytes)
      } ?: return null
      val out = ByteArrayOutputStream()
      if (bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)) {
        val encoded = out.toByteArray()
        try {
          repo.writeThumbnail(binding.session, item.metadata, encoded)
        } finally {
          MemoryWipe.zero(encoded)
        }
      }
      return bitmap.asImageBitmap()
    } catch (_: OutOfMemoryError) {
      return null
    }
  }

  // ---- Dialogs ----

  fun openDialog(dialog: OrganizerDialog) {
    if (_uiState.value.isBusy) return
    _uiState.update {
      it.copy(
        dialog = dialog,
        input = (dialog as? OrganizerDialog.RenameFolder)?.name.orEmpty(),
        inputErrorRes = null,
        showPassphrase = false,
        progressDone = 0,
        progressTotal = 0,
        message = null,
      )
    }
  }

  fun dismissDialog() {
    if (_uiState.value.isBusy) return
    _uiState.update { it.copy(dialog = null, input = "", inputErrorRes = null, showPassphrase = false) }
  }

  fun updateInput(value: String) = _uiState.update { it.copy(input = value, inputErrorRes = null) }

  fun toggleShowPassphrase() = _uiState.update { it.copy(showPassphrase = !it.showPassphrase) }

  fun clearTypedPassphrase() = _uiState.update {
    if (it.dialog is OrganizerDialog.MoveToVault || it.dialog is OrganizerDialog.ExportItems) {
      it.copy(input = "", showPassphrase = false)
    } else {
      it
    }
  }

  // ---- Changes ----

  /** Runs one change off the main thread, then reloads. [onSuccess] gets the result. */
  private fun <T> runChange(
    binding: SessionBinding,
    onChanged: () -> Unit,
    onFailure: ((VaultError) -> OrganizerUiState.() -> OrganizerUiState)? = null,
    message: (T) -> OrganizerMessage?,
    change: (VaultRepository) -> VaultOperationResult<T>,
  ) {
    if (_uiState.value.isBusy) return
    val startedAt = epoch.get()
    _uiState.update { it.copy(isBusy = true, message = null) }
    workJob = viewModelScope.launch {
      val result = withContext(Dispatchers.IO) { change(binding.repository) }
      if (!stillValid(binding, startedAt)) return@launch
      when (result) {
        is VaultOperationResult.Success -> {
          _uiState.update {
            it.copy(
              isBusy = false,
              dialog = null,
              input = "",
              inputErrorRes = null,
              selection = emptySet(),
            ).withMessage(message(result.value))
          }
        }
        is VaultOperationResult.Failure -> {
          val custom = onFailure?.invoke(result.error)
          _uiState.update {
            custom?.invoke(it.copy(isBusy = false))
              ?: it.copy(isBusy = false, dialog = null, input = "").withMessage(failureMessage(result.error))
          }
        }
      }
      reload(binding, startedAt)
      if (stillValid(binding, startedAt)) onChanged()
    }
  }

  private fun failureMessage(error: VaultError): OrganizerMessage = OrganizerMessage(
    textRes = when (error) {
      VaultError.VAULT_FULL -> R.string.vault_full_error
      VaultError.LOW_STORAGE -> R.string.organizer_low_storage
      else -> R.string.dashboard_action_failed
    },
    isError = true,
  )

  private fun folderNameError(error: VaultError): (OrganizerUiState.() -> OrganizerUiState) = {
    if (error == VaultError.INVALID_NAME) {
      copy(inputErrorRes = R.string.folder_name_error)
    } else {
      copy(dialog = null, input = "").withMessage(failureMessage(error))
    }
  }

  fun moveToTrash(binding: SessionBinding, ids: Set<String>, onChanged: () -> Unit) =
    runChange<Unit>(binding, onChanged, message = { OrganizerMessage(R.string.trash_moved, listOf(ids.size)) }) {
      it.moveToTrash(binding.session, ids)
    }

  fun restoreFromTrash(binding: SessionBinding, ids: Set<String>, onChanged: () -> Unit) =
    runChange<Unit>(binding, onChanged, message = { OrganizerMessage(R.string.trash_restored) }) {
      it.restoreFromTrash(binding.session, ids)
    }

  fun deleteForever(binding: SessionBinding, ids: Set<String>, onChanged: () -> Unit) =
    runChange<Int>(binding, onChanged, message = { OrganizerMessage(R.string.trash_deleted) }) {
      it.deleteFromTrash(binding.session, ids)
    }

  fun emptyTrash(binding: SessionBinding, onChanged: () -> Unit) =
    runChange<Int>(binding, onChanged, message = { OrganizerMessage(R.string.trash_deleted) }) {
      it.emptyTrash(binding.session)
    }

  fun setFavourite(binding: SessionBinding, ids: Set<String>, favourite: Boolean, onChanged: () -> Unit) =
    runChange<Unit>(binding, onChanged, message = { null }) { it.setFavourite(binding.session, ids, favourite) }

  fun setPinned(binding: SessionBinding, ids: Set<String>, pinned: Boolean, onChanged: () -> Unit) =
    runChange<Unit>(binding, onChanged, message = { null }) { it.setPinned(binding.session, ids, pinned) }

  fun moveToFolder(binding: SessionBinding, ids: Set<String>, folder: String, onChanged: () -> Unit) =
    runChange<Unit>(
      binding,
      onChanged,
      message = {
        if (folder.isEmpty()) {
          OrganizerMessage(R.string.folder_items_removed)
        } else {
          OrganizerMessage(R.string.folder_items_moved, listOf(folder))
        }
      },
    ) { it.moveToFolder(binding.session, ids, folder) }

  fun createFolder(binding: SessionBinding, ids: Set<String>, onChanged: () -> Unit) {
    val name = _uiState.value.input
    runChange<String>(
      binding,
      onChanged,
      onFailure = ::folderNameError,
      message = { if (ids.isEmpty()) null else OrganizerMessage(R.string.folder_items_moved, listOf(it)) },
    ) { repo ->
      val created = repo.createFolder(binding.session, name)
      if (created is VaultOperationResult.Success && ids.isNotEmpty()) {
        when (val moved = repo.moveToFolder(binding.session, ids, created.value)) {
          is VaultOperationResult.Success -> created
          is VaultOperationResult.Failure -> moved
        }
      } else {
        created
      }
    }
  }

  fun renameFolder(binding: SessionBinding, oldName: String, onChanged: () -> Unit) {
    val name = _uiState.value.input.trim()
    runChange<Unit>(binding, onChanged, onFailure = ::folderNameError, message = {
      // Keep showing the folder under its new name.
      _uiState.update { s ->
        val old = ItemFilter.Folder(oldName)
        val new = ItemFilter.Folder(name)
        s.copy(
          homeFilter = if (s.homeFilter == old) new else s.homeFilter,
          categoryFilter = if (s.categoryFilter == old) new else s.categoryFilter,
        )
      }
      null
    }) { it.renameFolder(binding.session, oldName, name) }
  }

  fun deleteFolder(binding: SessionBinding, name: String, onChanged: () -> Unit) =
    runChange<Unit>(binding, onChanged, message = { OrganizerMessage(R.string.folder_deleted) }) {
      it.deleteFolder(binding.session, name)
    }

  /** Saves text sent by another app as a new note. */
  fun saveSharedText(binding: SessionBinding, title: String, text: String, onChanged: () -> Unit) =
    runChange<VaultItemMetadata>(binding, onChanged, message = { OrganizerMessage(R.string.incoming_text_saved) }) {
      val bytes = text.toByteArray(Charsets.UTF_8)
      try {
        it.saveNote(binding.session, null, title.ifBlank { text.lineSequence().first { l -> l.isNotBlank() }.take(60) }, bytes)
      } finally {
        MemoryWipe.zero(bytes)
      }
    }

  // ---- Move to the other vault ----

  fun moveToVault(
    binding: SessionBinding,
    ids: Set<String>,
    target: VaultRepository,
    targetTracker: UnlockBackoffTracker,
    targetLabel: String,
    onProgress: () -> Unit,
    onChanged: () -> Unit,
  ) {
    val state = _uiState.value
    if (state.isBusy || state.input.isEmpty()) return
    if (targetTracker.isCoolingDown()) {
      _uiState.update { it.copy(input = "", inputErrorRes = R.string.passphrase_wait_error) }
      return
    }
    val startedAt = epoch.get()
    val chars = state.input.toCharArray()
    _uiState.update {
      it.copy(isBusy = true, input = "", inputErrorRes = null, progressDone = 0, progressTotal = ids.size)
    }
    workJob = viewModelScope.launch {
      try {
        val opened = target.unlockWithPassphraseAsync(chars)
        val targetSession = when (opened) {
          is VaultOperationResult.Success -> opened.value
          is VaultOperationResult.Failure -> {
            val hardware = opened.error == VaultError.HARDWARE_KEY_UNAVAILABLE ||
              opened.error == VaultError.HARDWARE_KEY_TEMPORARY_ERROR ||
              opened.error == VaultError.HARDWARE_KEY_MISMATCH
            if (!hardware) targetTracker.recordFailure()
            if (stillValid(binding, startedAt)) {
              _uiState.update {
                it.copy(
                  isBusy = false,
                  inputErrorRes = if (hardware) R.string.move_vault_hardware_error else R.string.passphrase_check_error,
                )
              }
            }
            return@launch
          }
        }
        // The other vault is open only inside this block and is never shown on screen.
        val result = try {
          withContext(Dispatchers.IO) {
            binding.repository.moveItemsToVault(
              session = binding.session,
              ids = ids.toList(),
              target = target,
              targetSession = targetSession,
              isCancelled = { !isActive || !stillValid(binding, startedAt) },
              onProgress = { done ->
                _uiState.update { it.copy(progressDone = done) }
                onProgress()
              },
            )
          }
        } finally {
          targetSession.lock()
        }
        if (!stillValid(binding, startedAt)) return@launch
        val message = if (result.failed == 0) {
          OrganizerMessage(R.string.move_vault_done, listOf(result.moved, targetLabel))
        } else {
          OrganizerMessage(R.string.move_vault_partial, listOf(result.moved, result.failed), isError = true)
        }
        _uiState.update { it.copy(isBusy = false, dialog = null, selection = emptySet()).withMessage(message) }
        reload(binding, startedAt)
        onChanged()
      } finally {
        MemoryWipe.zero(chars)
      }
    }
  }

  // ---- Export several items ----

  fun authorizeExport(
    binding: SessionBinding,
    ids: Set<String>,
    tracker: UnlockBackoffTracker,
    onAuthorized: () -> Unit,
  ) {
    val state = _uiState.value
    if (state.isBusy || state.input.isEmpty()) return
    if (tracker.isCoolingDown()) {
      _uiState.update { it.copy(input = "", inputErrorRes = R.string.passphrase_wait_error) }
      return
    }
    val startedAt = epoch.get()
    val chars = state.input.toCharArray()
    _uiState.update { it.copy(isBusy = true, input = "", inputErrorRes = null) }
    workJob = viewModelScope.launch {
      try {
        val error = binding.repository.checkPassphraseAsync(chars)
        if (!stillValid(binding, startedAt)) return@launch
        if (error == null) {
          exportAuthorizedIds = ids
          _uiState.update { it.copy(isBusy = false, dialog = null) }
          onAuthorized()
        } else {
          if (error == VaultError.UNLOCK_FAILED) tracker.recordFailure()
          _uiState.update {
            it.copy(isBusy = false, inputErrorRes = passphraseCheckErrorRes(error, R.string.passphrase_check_error))
          }
        }
      } finally {
        MemoryWipe.zero(chars)
      }
    }
  }

  fun cancelAuthorizedExport() {
    exportAuthorizedIds = null
  }

  /** Writes each item into the chosen folder. A failed file is removed again. */
  fun exportToFolder(
    binding: SessionBinding,
    treeUri: Uri,
    resolver: ContentResolver,
    onProgress: () -> Unit,
  ) {
    val ids = exportAuthorizedIds ?: return
    exportAuthorizedIds = null
    if (_uiState.value.isBusy) return
    val startedAt = epoch.get()
    _uiState.update {
      it.copy(
        isBusy = true,
        dialog = OrganizerDialog.ExportItems(ids),
        progressDone = 0,
        progressTotal = ids.size,
      )
    }
    workJob = viewModelScope.launch {
      var saved = 0
      withContext(Dispatchers.IO) {
        val listed = binding.repository.listDashboardItems(binding.session)
        val items = (listed as? VaultOperationResult.Success)?.value.orEmpty().filter { it.id in ids && !it.isDamaged }
        for (item in items) {
          if (!stillValid(binding, startedAt)) break
          if (exportOne(binding, item, treeUri, resolver)) saved++
          _uiState.update { it.copy(progressDone = it.progressDone + 1) }
          onProgress()
        }
      }
      if (!stillValid(binding, startedAt)) return@launch
      val failed = ids.size - saved
      _uiState.update {
        it.copy(
          isBusy = false,
          dialog = null,
          selection = emptySet(),
        ).withMessage(
          if (failed == 0) {
            OrganizerMessage(R.string.export_many_done, listOf(saved))
          } else {
            OrganizerMessage(R.string.export_many_partial, listOf(saved, failed), isError = true)
          },
        )
      }
    }
  }

  private suspend fun exportOne(
    binding: SessionBinding,
    item: DashboardVaultItem,
    treeUri: Uri,
    resolver: ContentResolver,
  ): Boolean {
    var target: Uri? = null
    var done = false
    try {
      val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
      val uri = DocumentsContract.createDocument(
        resolver,
        parent,
        item.metadata.mimeType.ifBlank { "application/octet-stream" },
        item.metadata.fileNameWithExtension(),
      ) ?: return false
      target = uri
      val result = openTruncatingOutputStream(resolver, uri).use { out ->
        binding.repository.writeVerifiedExportAsync(binding.session, item.metadata, out)
      }
      done = result is VaultOperationResult.Success
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      // Storage apps can throw many exception types. The item counts as not exported.
    } finally {
      if (!done) target?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
    }
    return done
  }

  // ---- Lock ----

  fun clearOnLock() {
    epoch.incrementAndGet()
    searchJob?.cancel()
    workJob?.cancel()
    exportAuthorizedIds = null
    thumbnailsWithoutPreview.clear()
    _uiState.value = OrganizerUiState()
  }

  override fun onCleared() {
    clearOnLock()
    super.onCleared()
  }

  companion object {
    const val MIN_NOTE_SEARCH_LENGTH = 2
    const val NOTE_SEARCH_DELAY_MS = 350L
    const val MAX_THUMBNAILS_IN_MEMORY = 120
  }
}

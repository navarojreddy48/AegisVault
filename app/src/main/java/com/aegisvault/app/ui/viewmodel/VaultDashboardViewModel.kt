package com.aegisvault.app.ui.viewmodel

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.ItemNameSanitizer
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultItemIntegrity
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class VaultSortOrder(val labelRes: Int) {
  NEWEST(R.string.dashboard_sort_newest),
  OLDEST(R.string.dashboard_sort_oldest),
  NAME(R.string.dashboard_sort_name),
}

enum class ImportFileStatus {
  QUEUED,
  RUNNING,
  IMPORTED,
  UNSUPPORTED_TYPE,
  TOO_LARGE,
  LOW_STORAGE,
  CANCELLED,
  FAILED,
}

data class ImportFileProgress(
  val index: Int,
  val displayName: String,
  val bytesRead: Long = 0L,
  val status: ImportFileStatus = ImportFileStatus.QUEUED,
)

data class ImportBatchState(
  val isRunning: Boolean = false,
  val isCompleted: Boolean = false,
  val currentIndex: Int = 0,
  val files: List<ImportFileProgress> = emptyList(),
) {
  val importedCount: Int get() = files.count { it.status == ImportFileStatus.IMPORTED }
  val skippedOrFailedCount: Int
    get() = files.count { it.status != ImportFileStatus.IMPORTED && it.status != ImportFileStatus.QUEUED && it.status != ImportFileStatus.RUNNING }
}

sealed interface DashboardContentState {
  data object Loading : DashboardContentState
  data class Ready(val items: List<DashboardVaultItem>) : DashboardContentState
  data object Error : DashboardContentState
}

data class VaultDashboardUiState(
  val searchQuery: String = "",
  val selectedCategory: VaultCategory = VaultCategory.ALL,
  val sortOrder: VaultSortOrder = VaultSortOrder.NEWEST,
  val isAddSheetOpen: Boolean = false,
  val contentState: DashboardContentState = DashboardContentState.Loading,
  val importBatch: ImportBatchState? = null,
  val renameTarget: DashboardVaultItem? = null,
  val renameInput: String = "",
  val renameError: Boolean = false,
  val deleteTarget: DashboardVaultItem? = null,
  val damagedTarget: DashboardVaultItem? = null,
  val transientBannerErrorRes: Int? = null,
  val isMutating: Boolean = false,
) {
  fun filteredItems(): List<DashboardVaultItem> {
    val allItems = (contentState as? DashboardContentState.Ready)?.items ?: return emptyList()
    val query = searchQuery.trim()
    val filtered = allItems.filter { item ->
      val categoryMatches = when (selectedCategory) {
        VaultCategory.ALL -> true
        VaultCategory.DOCUMENTS -> item.metadata.type == VaultItemType.DOCUMENT
        VaultCategory.IMAGES -> item.metadata.type == VaultItemType.IMAGE
        VaultCategory.NOTES -> item.metadata.type == VaultItemType.NOTE
      }
      val searchMatches = query.isEmpty() || item.metadata.name.contains(query, ignoreCase = true)
      categoryMatches && searchMatches
    }
    return when (sortOrder) {
      VaultSortOrder.NAME -> filtered.sortedWith(
        compareBy<DashboardVaultItem> { it.metadata.name.lowercase() }
          .thenByDescending { it.metadata.createdAtEpochMs },
      )
      VaultSortOrder.NEWEST -> filtered.sortedWith(
        compareByDescending<DashboardVaultItem> { it.metadata.createdAtEpochMs }
          .thenBy { it.metadata.name.lowercase() },
      )
      VaultSortOrder.OLDEST -> filtered.sortedWith(
        compareBy<DashboardVaultItem> { it.metadata.createdAtEpochMs }
          .thenBy { it.metadata.name.lowercase() },
      )
    }
  }
}

/**
 * Holds transient in-memory UI state for the Vault dashboard and coordinates encrypted imports.
 * No decrypted names, search queries, or import metadata are written to disk or saved state.
 */
class VaultDashboardViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(VaultDashboardUiState())
  val uiState: StateFlow<VaultDashboardUiState> = _uiState.asStateFlow()

  private val clearEpoch = AtomicInteger(0)
  private var importJob: Job? = null
  private var importCancelFlag: AtomicBoolean? = null

  fun loadItems(vaultRepository: VaultRepository, session: VaultSession) {
    val epoch = clearEpoch.get()
    if (!session.isActive) return
    _uiState.update { it.copy(contentState = DashboardContentState.Loading, transientBannerErrorRes = null) }
    viewModelScope.launch {
      val result = vaultRepository.listDashboardItemsAsync(session)
      if (!isStillValid(session, epoch)) return@launch
      _uiState.update { state ->
        if (!isStillValid(session, epoch)) return@update state
        when (result) {
          is VaultOperationResult.Success -> state.copy(contentState = DashboardContentState.Ready(result.value))
          is VaultOperationResult.Failure -> state.copy(contentState = DashboardContentState.Error)
        }
      }
    }
  }

  fun updateSearchQuery(query: String) {
    _uiState.update { it.copy(searchQuery = query) }
  }

  fun clearSearchQuery() {
    _uiState.update { it.copy(searchQuery = "") }
  }

  fun selectCategory(category: VaultCategory) {
    _uiState.update { it.copy(selectedCategory = category) }
  }

  fun selectSortOrder(sortOrder: VaultSortOrder) {
    _uiState.update { it.copy(sortOrder = sortOrder) }
  }

  fun setAddSheetOpen(open: Boolean) {
    _uiState.update { it.copy(isAddSheetOpen = open) }
  }

  fun showPickerUnavailableError() {
    _uiState.update { it.copy(transientBannerErrorRes = R.string.dashboard_picker_unavailable) }
  }

  fun dismissBannerError() {
    _uiState.update { it.copy(transientBannerErrorRes = null) }
  }

  fun openRenameDialog(item: DashboardVaultItem) {
    _uiState.update {
      it.copy(
        renameTarget = item,
        renameInput = item.metadata.name,
        renameError = false,
      )
    }
  }

  fun updateRenameInput(value: String) {
    _uiState.update { it.copy(renameInput = value, renameError = false) }
  }

  fun dismissRenameDialog() {
    _uiState.update { it.copy(renameTarget = null, renameInput = "", renameError = false) }
  }

  fun confirmRename(vaultRepository: VaultRepository, session: VaultSession) {
    val target = _uiState.value.renameTarget ?: return
    val newName = _uiState.value.renameInput.trim()
    if (!ItemNameSanitizer.isValidRename(newName)) {
      _uiState.update { it.copy(renameError = true) }
      return
    }
    val epoch = clearEpoch.get()
    _uiState.update { it.copy(isMutating = true, renameError = false) }
    viewModelScope.launch {
      val result = vaultRepository.renameItemAsync(session, target.id, newName)
      if (!isStillValid(session, epoch)) return@launch
      when (result) {
        is VaultOperationResult.Success -> {
          _uiState.update {
            it.copy(
              isMutating = false,
              renameTarget = null,
              renameInput = "",
              renameError = false,
            )
          }
          refreshItemsSilently(vaultRepository, session, epoch)
        }
        is VaultOperationResult.Failure -> {
          _uiState.update { state ->
            when (result.error) {
              VaultError.INVALID_NAME -> state.copy(isMutating = false, renameError = true)
              VaultError.VAULT_FULL -> state.copy(
                isMutating = false,
                renameTarget = null,
                renameInput = "",
                transientBannerErrorRes = R.string.vault_full_error,
              )
              else -> state.copy(
                isMutating = false,
                renameTarget = null,
                renameInput = "",
                transientBannerErrorRes = R.string.dashboard_action_failed,
              )
            }
          }
        }
      }
    }
  }

  fun openDeleteDialog(item: DashboardVaultItem) {
    _uiState.update { it.copy(deleteTarget = item) }
  }

  fun dismissDeleteDialog() {
    _uiState.update { it.copy(deleteTarget = null) }
  }

  fun confirmDelete(vaultRepository: VaultRepository, session: VaultSession) {
    val target = _uiState.value.deleteTarget ?: return
    val epoch = clearEpoch.get()
    _uiState.update { it.copy(isMutating = true) }
    viewModelScope.launch {
      val result = vaultRepository.deleteItemAsync(session, target.id)
      if (!isStillValid(session, epoch)) return@launch
      when (result) {
        is VaultOperationResult.Success -> {
          _uiState.update {
            it.copy(
              isMutating = false,
              deleteTarget = null,
              damagedTarget = if (it.damagedTarget?.id == target.id) null else it.damagedTarget,
            )
          }
          refreshItemsSilently(vaultRepository, session, epoch)
        }
        is VaultOperationResult.Failure -> {
          _uiState.update {
            it.copy(
              isMutating = false,
              deleteTarget = null,
              transientBannerErrorRes = R.string.dashboard_action_failed,
            )
          }
        }
      }
    }
  }

  fun openDamagedDialog(item: DashboardVaultItem) {
    if (item.integrity != VaultItemIntegrity.OK) {
      _uiState.update { it.copy(damagedTarget = item) }
    }
  }

  fun dismissDamagedDialog() {
    _uiState.update { it.copy(damagedTarget = null) }
  }

  fun startImport(
    uris: List<Uri>,
    contentResolver: ContentResolver,
    vaultRepository: VaultRepository,
    session: VaultSession,
  ) {
    if (uris.isEmpty() || !session.isActive) return
    if (importJob?.isActive == true) return

    val epoch = clearEpoch.get()
    val cancelFlag = AtomicBoolean(false)
    importCancelFlag = cancelFlag

    importJob = viewModelScope.launch {
      val entries = withContext(Dispatchers.IO) {
        uris.mapIndexed { index, uri ->
          val rawName = queryDisplayName(contentResolver, uri)
          val displayName = ItemNameSanitizer.sanitize(rawName, "File ${index + 1}")
          val mime = contentResolver.getType(uri)
          Triple(uri, displayName, mime)
        }
      }
      if (!isStillValid(session, epoch)) return@launch

      val initialProgress = entries.mapIndexed { index, (_, name, _) ->
        ImportFileProgress(index = index, displayName = name, status = ImportFileStatus.QUEUED)
      }
      _uiState.update {
        if (!isStillValid(session, epoch)) return@update it
        it.copy(
          importBatch = ImportBatchState(
            isRunning = true,
            isCompleted = false,
            currentIndex = 0,
            files = initialProgress,
          ),
          transientBannerErrorRes = null,
        )
      }

      for (i in entries.indices) {
        val (uri, displayName, mime) = entries[i]
        if (!isStillValid(session, epoch)) return@launch
        if (cancelFlag.get()) {
          updateFileProgress(i, session, epoch) { it.copy(status = ImportFileStatus.CANCELLED) }
          continue
        }

        _uiState.update { state ->
          if (!isStillValid(session, epoch)) return@update state
          state.copy(
            importBatch = state.importBatch?.copy(currentIndex = i),
          )
        }
        updateFileProgress(i, session, epoch) { it.copy(status = ImportFileStatus.RUNNING, bytesRead = 0L) }

        val status = withContext(Dispatchers.IO) {
          try {
            val stream = contentResolver.openInputStream(uri)
              ?: return@withContext ImportFileStatus.FAILED
            stream.use { input ->
              val res = vaultRepository.importDocumentStream(
                session = session,
                inputStream = input,
                rawDisplayName = displayName,
                reportedMimeType = mime,
                isCancelled = { cancelFlag.get() || !isStillValid(session, epoch) },
                onBytesRead = { read ->
                  updateFileProgress(i, session, epoch) { it.copy(bytesRead = read) }
                },
              )
              when (res) {
                is VaultOperationResult.Success -> ImportFileStatus.IMPORTED
                is VaultOperationResult.Failure -> when (res.error) {
                  VaultError.UNSUPPORTED_FILE_TYPE -> ImportFileStatus.UNSUPPORTED_TYPE
                  VaultError.FILE_TOO_LARGE -> ImportFileStatus.TOO_LARGE
                  VaultError.LOW_STORAGE -> ImportFileStatus.LOW_STORAGE
                  VaultError.VAULT_FULL -> {
                    _uiState.update { it.copy(transientBannerErrorRes = R.string.vault_full_error) }
                    ImportFileStatus.FAILED
                  }
                  VaultError.IMPORT_CANCELLED,
                  VaultError.UNLOCK_FAILED,
                  -> ImportFileStatus.CANCELLED
                  else -> ImportFileStatus.FAILED
                }
              }
            }
          } catch (_: IOException) {
            ImportFileStatus.FAILED
          } catch (_: SecurityException) {
            ImportFileStatus.FAILED
          }
        }

        if (!isStillValid(session, epoch)) return@launch
        updateFileProgress(i, session, epoch) { it.copy(status = status) }
      }

      if (!isStillValid(session, epoch)) return@launch
      _uiState.update { state ->
        if (!isStillValid(session, epoch)) return@update state
        state.copy(
          importBatch = state.importBatch?.copy(isRunning = false, isCompleted = true),
        )
      }
      refreshItemsSilently(vaultRepository, session, epoch)
    }
  }

  fun cancelImport() {
    importCancelFlag?.set(true)
  }

  fun dismissImportSummary() {
    if (_uiState.value.importBatch?.isRunning == true) return
    _uiState.update { it.copy(importBatch = null) }
  }

  fun resetTransientState() {
    clearEpoch.incrementAndGet()
    importCancelFlag?.set(true)
    importJob?.cancel()
    importJob = null
    importCancelFlag = null
    _uiState.value = VaultDashboardUiState()
  }

  private fun isStillValid(session: VaultSession, epoch: Int): Boolean =
    session.isActive && clearEpoch.get() == epoch

  private fun updateFileProgress(
    index: Int,
    session: VaultSession,
    epoch: Int,
    transform: (ImportFileProgress) -> ImportFileProgress,
  ) {
    if (!isStillValid(session, epoch)) return
    _uiState.update { state ->
      if (!isStillValid(session, epoch)) return@update state
      val batch = state.importBatch ?: return@update state
      if (index !in batch.files.indices) return@update state
      val updatedFiles = batch.files.toMutableList()
      updatedFiles[index] = transform(updatedFiles[index])
      state.copy(importBatch = batch.copy(files = updatedFiles))
    }
  }

  private suspend fun refreshItemsSilently(
    vaultRepository: VaultRepository,
    session: VaultSession,
    epoch: Int,
  ) {
    val result = vaultRepository.listDashboardItemsAsync(session)
    if (!isStillValid(session, epoch)) return
    _uiState.update { state ->
      if (!isStillValid(session, epoch)) return@update state
      when (result) {
        is VaultOperationResult.Success -> state.copy(contentState = DashboardContentState.Ready(result.value))
        is VaultOperationResult.Failure -> state.copy(contentState = DashboardContentState.Error)
      }
    }
  }

  private fun queryDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
    return try {
      contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (col >= 0 && !cursor.isNull(col)) cursor.getString(col) else null
        } else {
          null
        }
      }
    } catch (_: Exception) {
      null
    }
  }
}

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
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.moveToTrash
import java.io.IOException
import java.util.Locale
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
  RECENTLY_MODIFIED(R.string.sort_recently_modified),
  RECENTLY_USED(R.string.sort_recently_used),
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
  val importedToCategory: VaultCategory? = null,
  val importedToOtherCategory: Boolean = false,
)

data class ImportBatchState(
  val isRunning: Boolean = false,
  val isCompleted: Boolean = false,
  val currentIndex: Int = 0,
  val files: List<ImportFileProgress> = emptyList(),
  val expectedCategory: VaultCategory? = null,
) {
  val importedCount: Int get() = files.count { it.status == ImportFileStatus.IMPORTED }
  val skippedOrFailedCount: Int
    get() = files.count { it.status != ImportFileStatus.IMPORTED && it.status != ImportFileStatus.QUEUED && it.status != ImportFileStatus.RUNNING }
  val redirectedCount: Int
    get() = files.count { it.status == ImportFileStatus.IMPORTED && it.importedToOtherCategory }
}

sealed interface DashboardContentState {
  data object Loading : DashboardContentState
  data class Ready(val items: List<DashboardVaultItem>) : DashboardContentState
  data object Error : DashboardContentState
}

data class VaultDashboardUiState(
  val searchQuery: String = "",
  val categorySortOrders: Map<VaultCategory, VaultSortOrder> = emptyMap(),
  val usageTimes: Map<String, Long> = emptyMap(),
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
  fun sortOrderFor(category: VaultCategory): VaultSortOrder =
    categorySortOrders[category] ?: VaultSortOrder.RECENTLY_MODIFIED

  fun countFor(category: VaultCategory): Int {
    val allItems = (contentState as? DashboardContentState.Ready)?.items ?: return 0
    return allItems.count { category.matches(it.metadata.type) }
  }

  /**
   * Matches item names and note titles across every category, plus the notes in [contentMatchIds],
   * whose text was matched separately.
   */
  fun searchResults(contentMatchIds: Set<String> = emptySet()): List<DashboardVaultItem> {
    val allItems = (contentState as? DashboardContentState.Ready)?.items ?: return emptyList()
    val query = searchQuery.trim()
    if (query.isEmpty()) return emptyList()
    return sortItems(
      items = allItems.filter { it.metadata.name.contains(query, ignoreCase = true) || it.id in contentMatchIds },
      sortOrder = VaultSortOrder.RECENTLY_MODIFIED,
      usageTimes = usageTimes,
    )
  }

  /** Every item in a folder, or every favourite, whatever its type. */
  fun itemsForFilter(filter: ItemFilter): List<DashboardVaultItem> = sortItems(
    items = (contentState as? DashboardContentState.Ready)?.items.orEmpty().filter { filter.matches(it) },
    sortOrder = VaultSortOrder.RECENTLY_MODIFIED,
    usageTimes = usageTimes,
  )

  fun itemsForCategory(
    category: VaultCategory,
    filter: ItemFilter = ItemFilter.All,
  ): List<DashboardVaultItem> {
    val allItems = (contentState as? DashboardContentState.Ready)?.items ?: return emptyList()
    return sortItems(
      items = allItems.filter { category.matches(it.metadata.type) && filter.matches(it) },
      sortOrder = sortOrderFor(category),
      usageTimes = usageTimes,
    )
  }

  companion object {
    /** Pinned items come first. Within each group the chosen order applies. */
    fun sortItems(
      items: List<DashboardVaultItem>,
      sortOrder: VaultSortOrder,
      usageTimes: Map<String, Long>,
    ): List<DashboardVaultItem> =
      sortByOrder(items, sortOrder, usageTimes).sortedByDescending { it.metadata.isPinned }

    private fun sortByOrder(
      items: List<DashboardVaultItem>,
      sortOrder: VaultSortOrder,
      usageTimes: Map<String, Long>,
    ): List<DashboardVaultItem> = when (sortOrder) {
      VaultSortOrder.NAME -> items.sortedWith(
        compareBy<DashboardVaultItem> { it.metadata.name.lowercase(Locale.ROOT) }
          .thenByDescending { it.metadata.updatedAtEpochMs }
          .thenBy { it.id },
      )
      VaultSortOrder.RECENTLY_MODIFIED -> items.sortedWith(
        compareByDescending<DashboardVaultItem> { it.metadata.updatedAtEpochMs }
          .thenBy { it.metadata.name.lowercase(Locale.ROOT) }
          .thenBy { it.id },
      )
      VaultSortOrder.RECENTLY_USED -> items.sortedWith(
        compareBy<DashboardVaultItem> { if (usageTimes[it.id] != null) 0 else 1 }
          .thenByDescending { usageTimes[it.id] ?: Long.MIN_VALUE }
          .thenByDescending { it.metadata.updatedAtEpochMs }
          .thenBy { it.metadata.name.lowercase(Locale.ROOT) }
          .thenBy { it.id },
      )
    }
  }
}

/**
 * Holds transient in-memory UI state for the Home and Category screens and coordinates encrypted
 * imports. No decrypted names, search queries, sort choices, scroll offsets, or import metadata
 * are written to disk or saved instance state.
 */
class VaultDashboardViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(VaultDashboardUiState())
  val uiState: StateFlow<VaultDashboardUiState> = _uiState.asStateFlow()

  private val clearEpoch = AtomicInteger(0)
  private var importJob: Job? = null
  private var importCancelFlag: AtomicBoolean? = null
  // Integer scroll positions only, kept strictly in memory and cleared on lock.
  private val scrollPositions = mutableMapOf<String, Pair<Int, Int>>()

  fun getScrollPosition(key: String): Pair<Int, Int> = scrollPositions[key] ?: (0 to 0)

  fun saveScrollPosition(key: String, index: Int, offset: Int) {
    scrollPositions[key] = index to offset
  }

  fun loadItems(vaultRepository: VaultRepository, session: VaultSession) {
    val epoch = clearEpoch.get()
    if (!session.isActive) return
    val showSpinner = _uiState.value.contentState !is DashboardContentState.Ready
    if (showSpinner) {
      _uiState.update { it.copy(contentState = DashboardContentState.Loading, transientBannerErrorRes = null) }
    }
    viewModelScope.launch {
      val result = vaultRepository.listDashboardItemsAsync(session)
      val usage = vaultRepository.loadUsageAsync(session)
      if (!isStillValid(session, epoch)) return@launch
      _uiState.update { state ->
        if (!isStillValid(session, epoch)) return@update state
        when (result) {
          is VaultOperationResult.Success -> state.copy(
            contentState = DashboardContentState.Ready(result.value),
            usageTimes = usage,
          )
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

  fun selectSortOrder(category: VaultCategory, sortOrder: VaultSortOrder) {
    _uiState.update { state ->
      state.copy(categorySortOrders = state.categorySortOrders + (category to sortOrder))
    }
  }

  fun recordUsageInMemory(objectIdHex: String, timestampMs: Long) {
    _uiState.update { state ->
      val prev = state.usageTimes[objectIdHex] ?: 0L
      state.copy(usageTimes = state.usageTimes + (objectIdHex to maxOf(prev, timestampMs)))
    }
  }

  fun moveUsageInMemory(oldObjectIdHex: String?, newObjectIdHex: String, timestampMs: Long) {
    _uiState.update { state ->
      val next = LinkedHashMap(state.usageTimes)
      val prev = if (oldObjectIdHex != null && oldObjectIdHex != newObjectIdHex) {
        next.remove(oldObjectIdHex)
      } else {
        next[newObjectIdHex]
      }
      next[newObjectIdHex] = maxOf(prev ?: 0L, timestampMs)
      state.copy(usageTimes = next)
    }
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
          val renamedMeta = result.value
          _uiState.update { state ->
            val updatedContent = when (val cur = state.contentState) {
              is DashboardContentState.Ready -> DashboardContentState.Ready(
                cur.items.map { item ->
                  if (item.id == target.id) item.copy(metadata = renamedMeta) else item
                },
              )
              else -> cur
            }
            state.copy(
              isMutating = false,
              renameTarget = null,
              renameInput = "",
              renameError = false,
              contentState = updatedContent,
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

  /** Moves a healthy item to Trash. A damaged item cannot be restored, so it is removed for good. */
  fun confirmDelete(vaultRepository: VaultRepository, session: VaultSession) {
    val target = _uiState.value.deleteTarget ?: return
    val epoch = clearEpoch.get()
    _uiState.update { it.copy(isMutating = true) }
    viewModelScope.launch {
      val result = if (target.isDamaged) {
        vaultRepository.deleteItemAsync(session, target.id)
      } else {
        withContext(Dispatchers.IO) { vaultRepository.moveToTrash(session, setOf(target.id)) }
      }
      if (!isStillValid(session, epoch)) return@launch
      when (result) {
        is VaultOperationResult.Success -> {
          _uiState.update { state ->
            val updatedContent = when (val cur = state.contentState) {
              is DashboardContentState.Ready -> DashboardContentState.Ready(
                cur.items.filterNot { it.id == target.id },
              )
              else -> cur
            }
            state.copy(
              isMutating = false,
              deleteTarget = null,
              damagedTarget = if (state.damagedTarget?.id == target.id) null else state.damagedTarget,
              contentState = updatedContent,
              usageTimes = state.usageTimes - target.id,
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
    expectedCategory: VaultCategory? = null,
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
            expectedCategory = expectedCategory,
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

        val importOutcome = withContext(Dispatchers.IO) {
          try {
            val stream = contentResolver.openInputStream(uri)
              ?: return@withContext Triple(ImportFileStatus.FAILED, null as VaultCategory?, null as Pair<DashboardVaultItem, Long>?)
            stream.use { input ->
              val importTime = System.currentTimeMillis()
              val res = vaultRepository.importDocumentStream(
                session = session,
                inputStream = input,
                rawDisplayName = displayName,
                reportedMimeType = mime,
                isCancelled = { cancelFlag.get() || !isStillValid(session, epoch) },
                onBytesRead = { read ->
                  updateFileProgress(i, session, epoch) { it.copy(bytesRead = read) }
                },
                nowEpochMs = importTime,
              )
              when (res) {
                is VaultOperationResult.Success -> {
                  val actualCategory = VaultCategory.fromItemType(res.value.type)
                  val dashboardItem = DashboardVaultItem(
                    metadata = res.value,
                    integrity = VaultItemIntegrity.OK,
                  )
                  Triple(ImportFileStatus.IMPORTED, actualCategory, dashboardItem to importTime)
                }
                is VaultOperationResult.Failure -> {
                  val st = when (res.error) {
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
                  Triple(st, null, null)
                }
              }
            }
          } catch (_: IOException) {
            Triple(ImportFileStatus.FAILED, null, null)
          } catch (_: SecurityException) {
            Triple(ImportFileStatus.FAILED, null, null)
          }
        }

        if (!isStillValid(session, epoch)) return@launch
        val (status, actualCategory, importedPair) = importOutcome
        updateFileProgress(i, session, epoch) {
          it.copy(
            status = status,
            importedToCategory = actualCategory,
            importedToOtherCategory = actualCategory != null &&
              expectedCategory != null &&
              actualCategory != expectedCategory,
          )
        }
        if (importedPair != null) {
          val (dashboardItem, importTime) = importedPair
          _uiState.update { state ->
            if (!isStillValid(session, epoch)) return@update state
            val updatedContent = when (val cur = state.contentState) {
              is DashboardContentState.Ready -> DashboardContentState.Ready(
                mergeOrReplaceItem(cur.items, dashboardItem),
              )
              else -> cur
            }
            state.copy(
              contentState = updatedContent,
              usageTimes = state.usageTimes + (dashboardItem.id to importTime),
            )
          }
        }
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
    scrollPositions.clear()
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

internal fun mergeOrReplaceItem(
  items: List<DashboardVaultItem>,
  incoming: DashboardVaultItem,
): List<DashboardVaultItem> {
  val existingIndex = items.indexOfFirst { it.id == incoming.id }
  return if (existingIndex >= 0) {
    items.toMutableList().apply { set(existingIndex, incoming) }
  } else {
    items + incoming
  }
}

package com.aegisvault.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import com.aegisvault.app.ui.model.VaultCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class VaultDashboardUiState(
  val searchQuery: String = "",
  val selectedCategory: VaultCategory = VaultCategory.ALL,
  val isAddSheetOpen: Boolean = false,
)

/**
 * Holds transient in-memory UI state for the Vault dashboard scaffold.
 * No values are persisted to disk or saved instance state.
 */
class VaultDashboardViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(VaultDashboardUiState())
  val uiState: StateFlow<VaultDashboardUiState> = _uiState.asStateFlow()

  fun updateSearchQuery(query: String) {
    _uiState.update { it.copy(searchQuery = query) }
  }

  fun clearSearchQuery() {
    _uiState.update { it.copy(searchQuery = "") }
  }

  fun selectCategory(category: VaultCategory) {
    _uiState.update { it.copy(selectedCategory = category) }
  }

  fun setAddSheetOpen(open: Boolean) {
    _uiState.update { it.copy(isAddSheetOpen = open) }
  }

  fun resetTransientState() {
    _uiState.value = VaultDashboardUiState()
  }
}

package com.aegisvault.app.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.login.LoginEntry
import com.aegisvault.app.login.PasswordGenerator
import com.aegisvault.app.login.ScannedLoginCode
import com.aegisvault.app.login.Totp
import com.aegisvault.app.login.isLogin
import com.aegisvault.app.vault.SessionBinding
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultOperationResult
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LoginForm(
  val title: String = "",
  val username: String = "",
  val password: String = "",
  val website: String = "",
  val codeKey: String = "",
  val notes: String = "",
) {
  override fun toString(): String = "LoginForm(hidden)"
}

data class LoginUiState(
  val isOpen: Boolean = false,
  val itemId: String? = null,
  val saved: LoginForm = LoginForm(),
  val form: LoginForm = LoginForm(),
  val entry: LoginEntry = LoginEntry(),
  val isEditing: Boolean = false,
  val isBusy: Boolean = false,
  val showPassword: Boolean = false,
  val showDiscard: Boolean = false,
  val loadFailed: Boolean = false,
  /** The item could be opened but isn't in the login form, so it can only be shown as text. */
  val isPlainText: Boolean = false,
  val isScanning: Boolean = false,
  val scannedWrongCode: Boolean = false,
  @param:StringRes val errorRes: Int? = null,
  @param:StringRes val noticeRes: Int? = null,
) {
  val isDirty: Boolean get() = isEditing && form != saved

  override fun toString(): String = "LoginUiState(hidden)"
}

/** Shows and edits one saved login. Everything stays in memory and is dropped when the vault locks. */
class LoginViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(LoginUiState())
  val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()
  private val epoch = AtomicInteger(0)

  fun openNew() {
    epoch.incrementAndGet()
    _uiState.value = LoginUiState(isOpen = true, isEditing = true, showPassword = true)
  }

  fun open(binding: SessionBinding, itemId: String) {
    val startedAt = epoch.incrementAndGet()
    _uiState.value = LoginUiState(isOpen = true, itemId = itemId, isBusy = true)
    viewModelScope.launch {
      val loaded = withContext(Dispatchers.IO) { read(binding, itemId) }
      if (epoch.get() != startedAt || !binding.session.isActive) return@launch
      _uiState.value = when {
        loaded == null -> LoginUiState(isOpen = true, itemId = itemId, loadFailed = true)
        loaded.second == null ->
          LoginUiState(isOpen = true, itemId = itemId, loadFailed = true, isPlainText = true)
        else -> shown(itemId, loaded.first, loaded.second!!)
      }
      if (loaded != null) binding.repository.recordItemUsedAsync(binding.session, itemId)
    }
  }

  private fun shown(itemId: String, title: String, entry: LoginEntry): LoginUiState {
    val form = LoginForm(
      title, entry.username, entry.password, entry.website, entry.totp?.let(Totp::format).orEmpty(), entry.notes,
    )
    return LoginUiState(isOpen = true, itemId = itemId, saved = form, form = form, entry = entry)
  }

  private fun read(binding: SessionBinding, itemId: String): Pair<String, LoginEntry?>? {
    val item = when (val found = binding.repository.findDashboardItemById(binding.session, itemId)) {
      is VaultOperationResult.Success -> found.value
      is VaultOperationResult.Failure -> return null
    }
    if (item.isDamaged || !item.metadata.isLogin) return null
    val bytes = when (val read = binding.repository.readDecryptedItemBytes(binding.session, item.metadata)) {
      is VaultOperationResult.Success -> read.value
      is VaultOperationResult.Failure -> return null
    }
    return try {
      item.metadata.name to LoginEntry.fromText(String(bytes, Charsets.UTF_8))
    } finally {
      MemoryWipe.zero(bytes)
    }
  }

  fun startEditing() = _uiState.update {
    if (it.isBusy || it.loadFailed) it else it.copy(isEditing = true, noticeRes = null, errorRes = null)
  }

  fun edit(change: (LoginForm) -> LoginForm) = _uiState.update {
    if (it.isBusy || !it.isEditing) it else it.copy(form = change(it.form), errorRes = null)
  }

  fun generatePassword(length: Int, symbols: Boolean) {
    val password = PasswordGenerator.generate(length, symbols)
    _uiState.update {
      if (it.isBusy || !it.isEditing) it else it.copy(form = it.form.copy(password = password), showPassword = true, errorRes = null)
    }
  }

  fun startScan() = _uiState.update {
    if (it.isBusy || !it.isEditing) it else it.copy(isScanning = true, scannedWrongCode = false, errorRes = null, noticeRes = null)
  }

  fun cancelScan() = _uiState.update { it.copy(isScanning = false, scannedWrongCode = false) }

  /** Fills in the code key, and the name and username only if they are still empty. Nothing is saved yet. */
  fun onScanned(text: String) {
    val scanned = ScannedLoginCode.from(text)
    _uiState.update {
      when {
        !it.isScanning || !it.isEditing -> it
        scanned == null -> it.copy(scannedWrongCode = true)
        else -> it.copy(
          isScanning = false,
          scannedWrongCode = false,
          noticeRes = R.string.login_scan_done,
          form = it.form.copy(
            codeKey = Totp.format(scanned.config),
            title = it.form.title.ifBlank { scanned.website },
            username = it.form.username.ifBlank { scanned.account },
          ),
        )
      }
    }
  }

  fun toggleShowPassword() = _uiState.update { it.copy(showPassword = !it.showPassword) }

  fun showCopied(copied: Boolean) = _uiState.update {
    it.copy(
      noticeRes = if (copied) R.string.login_copied else null,
      errorRes = if (copied) null else R.string.login_copy_failed,
    )
  }

  fun save(binding: SessionBinding, onSaved: () -> Unit) {
    val state = _uiState.value
    if (state.isBusy || !state.isEditing) return
    val form = state.form
    val totp = if (form.codeKey.isBlank()) null else Totp.parse(form.codeKey)
    val error = when {
      form.title.isBlank() -> R.string.login_error_name
      form.codeKey.isNotBlank() && totp == null -> R.string.login_error_code_key
      else -> null
    }
    if (error != null) {
      _uiState.update { it.copy(errorRes = error) }
      return
    }
    val entry = LoginEntry(form.username, form.password, form.website.trim(), totp, form.notes)
    val startedAt = epoch.get()
    _uiState.update { it.copy(isBusy = true, errorRes = null, noticeRes = null) }
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) {
        val bytes = entry.toText().toByteArray(Charsets.UTF_8)
        try {
          binding.repository.saveNote(
            binding.session, state.itemId, form.title.trim(), bytes, mimeType = LoginEntry.MIME_TYPE,
          )
        } finally {
          MemoryWipe.zero(bytes)
        }
      }
      if (epoch.get() != startedAt || !binding.session.isActive) return@launch
      when (result) {
        is VaultOperationResult.Success -> {
          _uiState.value = shown(result.value.objectFileName(), result.value.name, entry)
            .copy(noticeRes = R.string.login_saved)
          onSaved()
        }
        is VaultOperationResult.Failure -> _uiState.update {
          it.copy(
            isBusy = false,
            errorRes = when (result.error) {
              VaultError.LOW_STORAGE -> R.string.organizer_low_storage
              VaultError.FILE_TOO_LARGE -> R.string.login_error_too_long
              else -> R.string.dashboard_action_failed
            },
          )
        }
      }
    }
  }

  /** Leaves editing first, then the screen. Unsaved changes ask before they are dropped. */
  fun requestBack(onLeave: () -> Unit) {
    val state = _uiState.value
    when {
      state.isBusy && state.isEditing -> Unit
      state.isDirty -> _uiState.update { it.copy(showDiscard = true) }
      state.isEditing && state.itemId != null -> stopEditing()
      else -> onLeave()
    }
  }

  fun dismissDiscard() = _uiState.update { it.copy(showDiscard = false) }

  fun confirmDiscard(onLeave: () -> Unit) {
    if (_uiState.value.itemId == null) onLeave() else stopEditing()
  }

  private fun stopEditing() = _uiState.update {
    it.copy(form = it.saved, isEditing = false, showDiscard = false, showPassword = false, errorRes = null)
  }

  fun clearAll() {
    epoch.incrementAndGet()
    _uiState.value = LoginUiState()
  }
}

package com.aegisvault.app.debug.selftest

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.selftest.CryptoSelfTestSuite
import com.aegisvault.app.crypto.selftest.SelfTestCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SecuritySelfTestUiState(
  val isRunning: Boolean = false,
  val hasRun: Boolean = false,
  val checks: List<SelfTestCheckResult> = emptyList(),
  val argon2DurationMs: Long? = null,
) {
  val allPassed: Boolean get() = hasRun && checks.isNotEmpty() && checks.all { it.passed }
}

class SecuritySelfTestViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(SecuritySelfTestUiState())
  val uiState: StateFlow<SecuritySelfTestUiState> = _uiState.asStateFlow()

  fun runSelfTests(appPrivateStorageRoots: List<java.io.File> = emptyList()) {
    if (_uiState.value.isRunning) return
    _uiState.update { it.copy(isRunning = true) }
    viewModelScope.launch(Dispatchers.Default) {
      val result = CryptoSelfTestSuite.runAll(
        engine = DefaultCryptoEngine(),
        appPrivateStorageRoots = appPrivateStorageRoots,
      )
      _uiState.value = SecuritySelfTestUiState(
        isRunning = false,
        hasRun = true,
        checks = result.checks,
        argon2DurationMs = result.argon2DefaultDurationMs,
      )
    }
  }
}

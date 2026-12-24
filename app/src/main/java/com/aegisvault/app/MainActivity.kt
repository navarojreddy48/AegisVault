package com.aegisvault.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.aegisvault.app.platform.WindowSecurityPolicy
import com.aegisvault.app.ui.theme.AegisVaultTheme
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSessionManager
import java.io.File

class MainActivity : ComponentActivity() {
  private lateinit var vaultRepository: VaultRepository
  private lateinit var sessionManager: VaultSessionManager

  private val screenOffReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      if (intent?.action == Intent.ACTION_SCREEN_OFF) {
        sessionManager.onScreenOff()
      }
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val windowSecurityState = WindowSecurityPolicy.apply(this)

    // Process death always starts locked; no secrets are read from savedInstanceState.
    vaultRepository = VaultRepository(File(filesDir, VaultConstants.VAULT_DIR_NAME))
    sessionManager = VaultSessionManager(scope = lifecycleScope)

    val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
      @Suppress("UnspecifiedRegisterReceiverFlag")
      registerReceiver(screenOffReceiver, filter)
    }

    enableEdgeToEdge()
    setContent {
      AegisVaultTheme {
        AegisVaultApp(
          windowSecurityState = windowSecurityState,
          vaultRepository = vaultRepository,
          sessionManager = sessionManager,
        )
      }
    }
  }

  override fun onStart() {
    super.onStart()
    sessionManager.onAppForegrounded()
  }

  override fun onStop() {
    super.onStop()
    if (!isChangingConfigurations) {
      sessionManager.onAppBackgrounded()
    }
  }

  override fun onUserInteraction() {
    super.onUserInteraction()
    sessionManager.recordUserInteraction()
  }

  override fun onDestroy() {
    try {
      unregisterReceiver(screenOffReceiver)
    } catch (_: IllegalArgumentException) {
      // Receiver was not registered.
    }
    sessionManager.lock()
    super.onDestroy()
  }
}

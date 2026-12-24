package com.aegisvault.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.aegisvault.app.platform.WindowSecurityPolicy
import com.aegisvault.app.ui.theme.AegisVaultTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val windowSecurityState = WindowSecurityPolicy.apply(this)
    enableEdgeToEdge()
    setContent {
      AegisVaultTheme {
        AegisVaultApp(windowSecurityState = windowSecurityState)
      }
    }
  }
}

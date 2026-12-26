package com.aegisvault.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.aegisvault.app.platform.IncomingShareParser
import com.aegisvault.app.platform.PrivateKeyboardInput
import com.aegisvault.app.platform.WindowSecurityPolicy
import com.aegisvault.app.share.ShareGrantStore
import com.aegisvault.app.ui.theme.AegisVaultTheme

class MainActivity : ComponentActivity() {
  private val sessionHolder: VaultSessionHolder by viewModels()

  private val screenOffReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      if (intent?.action == Intent.ACTION_SCREEN_OFF) {
        ShareGrantStore.endGrant(context ?: this@MainActivity)
        sessionHolder.sessionManager.onScreenOff()
        sessionHolder.dropIncomingShare()
      }
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val windowSecurityState = WindowSecurityPolicy.apply(this)

    val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
      @Suppress("UnspecifiedRegisterReceiverFlag")
      registerReceiver(screenOffReceiver, filter)
    }

    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )
    // After a rotation the same intent is delivered again, so only a fresh start counts.
    if (savedInstanceState == null) acceptIncomingShare(intent)
    // The launch intent holds the shared text for as long as this screen lives, so replace it.
    setIntent(Intent(this, MainActivity::class.java))
    setContent {
      AegisVaultTheme(darkTheme = true) {
        PrivateKeyboardInput {
          AegisVaultApp(
            windowSecurityState = windowSecurityState,
            sessionHolder = sessionHolder,
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    acceptIncomingShare(intent)
  }

  private fun acceptIncomingShare(intent: Intent?) {
    val share = IncomingShareParser.parse(intent, ShareGrantStore.providerAuthority(this))
    if (share != null) {
      sessionHolder.offerIncomingShare(share)
      Toast.makeText(this, R.string.incoming_unlock_hint, Toast.LENGTH_LONG).show()
    } else if (intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE) {
      Toast.makeText(this, R.string.incoming_unsupported, Toast.LENGTH_LONG).show()
    }
  }

  override fun onStart() {
    super.onStart()
    ShareGrantStore.checkExpiry(this)
    sessionHolder.sessionManager.onAppForegrounded()
  }

  override fun onStop() {
    super.onStop()
    if (!isChangingConfigurations) {
      sessionHolder.notifyNonRotationStop()
      sessionHolder.sessionManager.onAppBackgrounded()
    }
  }

  override fun onUserInteraction() {
    super.onUserInteraction()
    sessionHolder.sessionManager.recordUserInteraction()
  }

  override fun onDestroy() {
    try {
      unregisterReceiver(screenOffReceiver)
    } catch (_: IllegalArgumentException) {
      // Receiver was not registered.
    }
    if (!isChangingConfigurations) {
      sessionHolder.clearInMemorySelection()
      sessionHolder.sessionManager.lock()
    }
    super.onDestroy()
  }
}

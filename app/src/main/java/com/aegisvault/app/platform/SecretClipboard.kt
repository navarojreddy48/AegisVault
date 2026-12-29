package com.aegisvault.app.platform

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle

/** Copies a secret, hides it from the system's clipboard preview, and clears it after a short time. */
object SecretClipboard {
  const val CLEAR_AFTER_MS = 30_000L
  private const val LABEL = "AegisVault"

  /** The value is ClipDescription.EXTRA_IS_SENSITIVE, which only has a name from Android 13. */
  internal const val SENSITIVE_FLAG = "android.content.extra.IS_SENSITIVE"

  private val handler = Handler(Looper.getMainLooper())
  private var pendingClear: Runnable? = null

  /** Main thread only. False if the phone refused. */
  fun copy(context: Context, secret: String): Boolean {
    val clipboard = context.applicationContext.getSystemService(ClipboardManager::class.java) ?: return false
    val clip = ClipData.newPlainText(LABEL, secret)
    clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE_FLAG, true) }
    try {
      clipboard.setPrimaryClip(clip)
    } catch (_: RuntimeException) {
      return false
    }
    pendingClear?.let(handler::removeCallbacks)
    val clear = Runnable {
      pendingClear = null
      clearIfOurs(clipboard)
    }
    pendingClear = clear
    handler.postDelayed(clear, CLEAR_AFTER_MS)
    return true
  }

  private fun clearIfOurs(clipboard: ClipboardManager) {
    try {
      // Android hides the clipboard from apps in the background. If it can't be checked, clear it.
      val current: ClipDescription? = clipboard.primaryClipDescription
      if (current == null || current.label == LABEL) clipboard.clearPrimaryClip()
    } catch (_: RuntimeException) {
      // Nothing more can be done.
    }
  }
}

package com.aegisvault.app.platform

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import com.aegisvault.app.IncomingShare
import com.aegisvault.app.vault.VaultConstants

/**
 * Reads what another app sent with "Share to AegisVault". The sender is not trusted: only
 * `content://` addresses of other apps are accepted, never file paths or this app's own provider.
 */
object IncomingShareParser {
  const val MAX_SHARED_FILES = 50
  private const val MAX_TITLE_CHARS = 200

  fun parse(intent: Intent?, ownAuthority: String): IncomingShare? {
    val action = intent?.action
    if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    return try {
      val uris = if (action == Intent.ACTION_SEND_MULTIPLE) {
        IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
      } else {
        listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
      }.filter { isForeignContent(it, ownAuthority) }.distinct().take(MAX_SHARED_FILES)

      val text = if (uris.isEmpty()) {
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
          ?.takeIf { it.isNotBlank() && it.length <= VaultConstants.MAX_SHARED_TEXT_CHARS }
      } else {
        null
      }
      if (uris.isEmpty() && text == null) {
        null
      } else {
        IncomingShare(uris, text, intent.getStringExtra(Intent.EXTRA_SUBJECT)?.take(MAX_TITLE_CHARS))
      }
    } catch (_: RuntimeException) {
      // Extras from another app can be malformed.
      null
    }
  }

  private fun isForeignContent(uri: Uri, ownAuthority: String): Boolean =
    uri.scheme == ContentResolver.SCHEME_CONTENT &&
      !uri.authority.isNullOrEmpty() &&
      uri.authority?.substringAfterLast('@') != ownAuthority
}

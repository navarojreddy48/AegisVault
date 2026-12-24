package com.aegisvault.app.share

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Builds and launches the Android share chooser for a single live in-memory share grant.
 * Grants ONLY [Intent.FLAG_GRANT_READ_URI_PERMISSION], never write or persistable permissions,
 * and never attaches the file name in EXTRA_SUBJECT, EXTRA_TEXT, ClipData label, or logs.
 */
object ShareIntentLauncher {
  fun buildShareChooserIntent(shareUri: Uri, mimeType: String): Intent {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
      type = mimeType
      putExtra(Intent.EXTRA_STREAM, shareUri)
      clipData = ClipData.newRawUri("", shareUri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(sendIntent, null).apply {
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
  }

  fun launchShareChooser(
    context: Context,
    shareUri: Uri,
    mimeType: String,
  ): Boolean {
    val chooser = buildShareChooserIntent(shareUri, mimeType)
    return try {
      context.startActivity(chooser)
      true
    } catch (_: ActivityNotFoundException) {
      ShareGrantStore.endGrant(context)
      false
    } catch (_: SecurityException) {
      ShareGrantStore.endGrant(context)
      false
    } catch (_: Exception) {
      ShareGrantStore.endGrant(context)
      false
    }
  }
}

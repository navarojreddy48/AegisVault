package com.aegisvault.app.vault

import android.content.Context
import android.content.SharedPreferences

/**
 * Minimal preferences wrapper.
 *
 * Security rule: stores ONLY note autosave, photo grid, and the auto-lock minutes. No user content, file names,
 * timestamps, passphrases, or keys may ever be placed in SharedPreferences.
 */
class AppPreferences(context: Context) {
  private val prefs: SharedPreferences =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun isNoteAutosaveEnabled(): Boolean = prefs.getBoolean(KEY_NOTE_AUTOSAVE_ENABLED, true)

  fun setNoteAutosaveEnabled(enabled: Boolean) {
    prefs.edit().putBoolean(KEY_NOTE_AUTOSAVE_ENABLED, enabled).apply()
  }

  fun isPhotoGridEnabled(): Boolean = prefs.getBoolean(KEY_PHOTO_GRID_ENABLED, true)

  fun setPhotoGridEnabled(enabled: Boolean) {
    prefs.edit().putBoolean(KEY_PHOTO_GRID_ENABLED, enabled).apply()
  }

  fun autoLockTimeout(): AutoLockTimeout {
    val minutes = prefs.getInt(KEY_AUTO_LOCK_MINUTES, AutoLockTimeout.DEFAULT.minutes)
    return AutoLockTimeout.entries.firstOrNull { it.minutes == minutes } ?: AutoLockTimeout.DEFAULT
  }

  fun setAutoLockTimeout(timeout: AutoLockTimeout) {
    prefs.edit().putInt(KEY_AUTO_LOCK_MINUTES, timeout.minutes).apply()
  }

  companion object {
    const val PREFS_NAME = "aegisvault_prefs"
    const val KEY_NOTE_AUTOSAVE_ENABLED = "note_autosave_enabled"
    const val KEY_AUTO_LOCK_MINUTES = "auto_lock_minutes"
    const val KEY_PHOTO_GRID_ENABLED = "photo_grid_enabled"
  }
}

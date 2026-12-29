package com.aegisvault.app.vault

import android.content.Context
import android.content.SharedPreferences

/**
 * Minimal preferences wrapper.
 *
 * Security rule: stores ONLY two on/off choices: note autosave and photo grid. No user content, file names,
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

  companion object {
    const val PREFS_NAME = "aegisvault_prefs"
    const val KEY_NOTE_AUTOSAVE_ENABLED = "note_autosave_enabled"
    const val KEY_PHOTO_GRID_ENABLED = "photo_grid_enabled"
  }
}

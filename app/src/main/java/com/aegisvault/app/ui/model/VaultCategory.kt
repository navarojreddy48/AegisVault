package com.aegisvault.app.ui.model

import androidx.annotation.StringRes
import com.aegisvault.app.R

enum class VaultCategory(@param:StringRes val labelRes: Int) {
  ALL(R.string.category_all),
  DOCUMENTS(R.string.category_documents),
  IMAGES(R.string.category_images),
  NOTES(R.string.category_notes),
}

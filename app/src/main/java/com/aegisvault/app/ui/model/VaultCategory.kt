package com.aegisvault.app.ui.model

import androidx.annotation.StringRes
import com.aegisvault.app.R
import com.aegisvault.app.vault.VaultItemType

enum class VaultCategory(@param:StringRes val labelRes: Int) {
  NOTES(R.string.category_notes),
  IMAGES(R.string.category_images),
  DOCUMENTS(R.string.category_documents),
  VIDEOS(R.string.category_videos),
  ;

  fun matches(itemType: VaultItemType): Boolean = when (this) {
    NOTES -> itemType == VaultItemType.NOTE
    IMAGES -> itemType == VaultItemType.IMAGE
    DOCUMENTS -> itemType == VaultItemType.DOCUMENT
    VIDEOS -> itemType == VaultItemType.VIDEO
  }

  companion object {
    fun fromRouteArg(raw: String?): VaultCategory? =
      entries.firstOrNull { it.name == raw }

    fun fromItemType(itemType: VaultItemType): VaultCategory = when (itemType) {
      VaultItemType.NOTE -> NOTES
      VaultItemType.IMAGE -> IMAGES
      VaultItemType.DOCUMENT -> DOCUMENTS
      VaultItemType.VIDEO -> VIDEOS
    }
  }
}

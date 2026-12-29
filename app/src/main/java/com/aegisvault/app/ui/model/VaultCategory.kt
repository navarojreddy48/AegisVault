package com.aegisvault.app.ui.model

import androidx.annotation.StringRes
import com.aegisvault.app.R
import com.aegisvault.app.login.isLogin
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType

enum class VaultCategory(@param:StringRes val labelRes: Int) {
  NOTES(R.string.category_notes),
  IMAGES(R.string.category_images),
  DOCUMENTS(R.string.category_documents),
  VIDEOS(R.string.category_videos),
  LOGINS(R.string.category_logins),
  ;

  fun matches(item: VaultItemMetadata): Boolean = when (this) {
    NOTES -> item.type == VaultItemType.NOTE && !item.isLogin
    IMAGES -> item.type == VaultItemType.IMAGE
    DOCUMENTS -> item.type == VaultItemType.DOCUMENT
    VIDEOS -> item.type == VaultItemType.VIDEO
    LOGINS -> item.isLogin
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

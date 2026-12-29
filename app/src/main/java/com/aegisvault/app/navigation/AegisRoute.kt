package com.aegisvault.app.navigation

import com.aegisvault.app.ui.model.VaultCategory

sealed class AegisRoute(val route: String) {
  data object Welcome : AegisRoute(ROUTE_WELCOME)
  data object VaultChooser : AegisRoute(ROUTE_VAULT_CHOOSER)
  data object AddVaultChoice : AegisRoute(ROUTE_ADD_VAULT_CHOICE)
  data object CreateVault : AegisRoute(ROUTE_CREATE_VAULT)
  data object Unlock : AegisRoute(ROUTE_UNLOCK)
  data object Dashboard : AegisRoute(ROUTE_DASHBOARD)
  data object Category : AegisRoute(ROUTE_CATEGORY)
  data object ItemViewer : AegisRoute(ROUTE_ITEM_VIEWER)
  data object NoteEditor : AegisRoute(ROUTE_NOTE_EDITOR)
  data object BackupRecovery : AegisRoute(ROUTE_BACKUP_RECOVERY)
  data object SecuritySettings : AegisRoute(ROUTE_SECURITY_SETTINGS)
  data object RecoveryNewPassphrase : AegisRoute(ROUTE_RECOVERY_NEW_PASSPHRASE)
  data object ChangePassphrase : AegisRoute(ROUTE_CHANGE_PASSPHRASE)
  data object RestoreVault : AegisRoute(ROUTE_RESTORE_VAULT)
  data object Trash : AegisRoute(ROUTE_TRASH)
  data object Camera : AegisRoute(ROUTE_CAMERA)
  data object Login : AegisRoute(ROUTE_LOGIN)
  data object Snap : AegisRoute(ROUTE_SNAP)

  companion object {
    const val ROUTE_WELCOME = "welcome"
    const val ROUTE_VAULT_CHOOSER = "vault_chooser"
    const val ROUTE_ADD_VAULT_CHOICE = "add_vault_choice"
    const val ROUTE_CREATE_VAULT = "create_vault"
    const val ROUTE_UNLOCK = "unlock"
    const val ROUTE_DASHBOARD = "dashboard"
    const val ARG_CATEGORY = "category"
    const val ROUTE_CATEGORY = "category/{$ARG_CATEGORY}"
    const val ROUTE_ITEM_VIEWER = "item_viewer"
    const val ROUTE_NOTE_EDITOR = "note_editor"
    const val ROUTE_BACKUP_RECOVERY = "backup_recovery"
    const val ROUTE_SECURITY_SETTINGS = "security_settings"
    const val ROUTE_RECOVERY_NEW_PASSPHRASE = "recovery_new_passphrase"
    const val ROUTE_CHANGE_PASSPHRASE = "change_passphrase"
    const val ROUTE_RESTORE_VAULT = "restore_vault"
    const val ROUTE_TRASH = "trash"
    const val ROUTE_CAMERA = "camera"
    const val ROUTE_LOGIN = "login"
    const val ROUTE_SNAP = "snap"

    fun categoryRoute(category: VaultCategory): String = "category/${category.name}"

    private val UNPROTECTED_ROUTES = setOf(
      ROUTE_WELCOME,
      ROUTE_VAULT_CHOOSER,
      ROUTE_ADD_VAULT_CHOICE,
      ROUTE_CREATE_VAULT,
      ROUTE_UNLOCK,
      ROUTE_RESTORE_VAULT,
      // Works while locked, because it can only add photos.
      ROUTE_SNAP,
    )

    fun isProtectedRoute(route: String?): Boolean = route != null && route !in UNPROTECTED_ROUTES
  }
}

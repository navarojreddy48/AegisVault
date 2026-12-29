package com.aegisvault.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.viewmodel.OrganizerMessage
import com.aegisvault.app.vault.BackupRecord
import com.aegisvault.app.vault.DashboardVaultItem

/** Everything Home has to tell the person. Held in memory only, and gone when the vault locks. */
data class HomeNotices(
  val items: List<DashboardVaultItem> = emptyList(),
  val backupRecord: BackupRecord? = null,
  val shareGrantActive: Boolean = false,
  val recoveryWithoutPassphrase: Boolean = false,
  val importLocked: Boolean = false,
  val errorRes: Int? = null,
  val messages: List<OrganizerMessage> = emptyList(),
  val unseenMessages: Int = 0,
) {
  private val needsBackup: Boolean
    get() = items.isNotEmpty() && backupRecord?.countNotBackedUp(items.map { it.metadata }) != 0

  /** The number on the bell. Things that still need doing count until they are done; messages only until they are seen. */
  val count: Int
    get() = listOf(needsBackup, shareGrantActive, recoveryWithoutPassphrase, importLocked, errorRes != null).count { it } +
      unseenMessages

  val isEmpty: Boolean
    get() = items.isEmpty() && count == 0 && messages.isEmpty()
}

@Composable
fun NotificationBell(notices: HomeNotices, onClick: () -> Unit) {
  val count = notices.count
  val description = if (count == 0) {
    stringResource(R.string.notifications_open)
  } else {
    pluralStringResource(R.plurals.notifications_open_count, count, count)
  }
  IconButton(onClick = onClick, modifier = Modifier.testTag("top_bar_notifications_button")) {
    BadgedBox(
      badge = {
        if (count > 0) {
          Badge(Modifier.testTag("notifications_badge").clearAndSetSemantics {}) { Text(count.toString()) }
        }
      },
    ) {
      Icon(Icons.Outlined.Notifications, description)
    }
  }
}

@Composable
fun NotificationsDialog(
  notices: HomeNotices,
  onOpenBackup: () -> Unit,
  onStopSharing: () -> Unit,
  onDismissImportLocked: () -> Unit,
  onDismissError: () -> Unit,
  onDismissMessage: (Int) -> Unit,
  onClose: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onClose,
    modifier = GlassDialogSurfaceModifier().testTag("notifications_dialog"),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    title = { Text(stringResource(R.string.notifications_title), style = MaterialTheme.typography.titleLarge) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (notices.isEmpty) Text(stringResource(R.string.notifications_none))
        if (notices.shareGrantActive) ShareGrantActiveBanner(onStopSharing)
        if (notices.recoveryWithoutPassphrase) {
          Text(
            stringResource(R.string.dashboard_recovery_backup_notice),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
          )
          GlassButton(
            text = stringResource(R.string.dashboard_recovery_backup_action),
            onClick = onOpenBackup,
            testTag = "dashboard_recovery_backup_button",
          )
        }
        notices.errorRes?.let { NoticeBanner(stringResource(it), isError = true, onDismiss = onDismissError) }
        if (notices.importLocked) {
          NoticeBanner(stringResource(R.string.import_locked_while_picker_open), isError = false, onDismiss = onDismissImportLocked)
        }
        if (notices.items.isNotEmpty()) {
          BackupReminderRow(items = notices.items, record = notices.backupRecord, onClick = onOpenBackup)
        }
        for (index in notices.messages.indices.reversed()) {
          OrganizerMessageBanner(notices.messages[index]) { onDismissMessage(index) }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp).padding(end = 4.dp).testTag("notifications_close")) {
        Text(stringResource(R.string.notifications_close))
      }
    },
  )
}

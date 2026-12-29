package com.aegisvault.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.vault.BackupRecord
import com.aegisvault.app.vault.DashboardVaultItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Shown only inside the open vault, because a phone notification would reveal that one is used. */
@Composable
fun BackupReminderRow(items: List<DashboardVaultItem>, record: BackupRecord?, onClick: () -> Unit) {
  val missing = remember(items, record) { record?.countNotBackedUp(items.map { it.metadata }) }
  val text = if (record == null || missing == null) {
    stringResource(R.string.backup_reminder_none)
  } else {
    val zone = ZoneId.systemDefault()
    val made = Instant.ofEpochMilli(record.createdAtEpochMs).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(made, LocalDate.now(zone)).coerceIn(0L, 9999L).toInt()
    val age = if (days == 0) stringResource(R.string.backup_reminder_today) else pluralStringResource(R.plurals.backup_reminder_days, days, days)
    if (missing == 0) {
      stringResource(R.string.backup_reminder_complete, age)
    } else {
      pluralStringResource(R.plurals.backup_reminder_missing, missing, missing, age)
    }
  }
  val isComplete = missing == 0
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .heightIn(min = 48.dp)
      .padding(horizontal = 4.dp)
      .testTag("dashboard_backup_reminder"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
      imageVector = if (isComplete) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
      contentDescription = null,
      tint = if (isComplete) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
      modifier = Modifier.size(18.dp),
    )
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

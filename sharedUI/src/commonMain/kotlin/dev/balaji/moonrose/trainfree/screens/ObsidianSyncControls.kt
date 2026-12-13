package dev.balaji.moonrose.trainfree.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.balaji.moonrose.trainfree.db.ObsidianSyncManager
import dev.balaji.moonrose.trainfree.db.ObsidianSyncState
import dev.balaji.moonrose.trainfree.db.UserSettingsRepository
import dev.balaji.moonrose.trainfree.obsidian.ObsidianErrorKind
import dev.balaji.moonrose.trainfree.obsidian.rememberObsidianFolderPicker
import dev.balaji.moonrose.trainfree.sharedui.resources.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ObsidianSyncSection() {
    val settings by UserSettingsRepository.settings.collectAsState(initial = null)
    val current = settings ?: return

    val obsidianState = remember { ObsidianSyncState() }
    val uiState by obsidianState.uiState.collectAsState()
    val managerSyncing by ObsidianSyncManager.isSyncing.collectAsState()
    val busy = uiState.working || managerSyncing

    var subfolderDraft by remember { mutableStateOf(current.obsidianSubfolderPath) }
    LaunchedEffect(current.obsidianSubfolderPath) {
        subfolderDraft = current.obsidianSubfolderPath
    }

    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    ObsidianSyncManager.reconcileFolderAccess()
                    obsidianState.refreshFolder()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pickFolder = rememberObsidianFolderPicker { ok ->
        obsidianState.onFolderPicked(ok)
    }

    Text(
        text = stringResource(Res.string.obsidian_sync_section),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 24.dp, bottom = 4.dp),
    )

    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(Res.string.obsidian_vault_folder),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = uiState.folderName ?: stringResource(Res.string.obsidian_folder_not_selected),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(
                enabled = !busy,
                onClick = pickFolder,
            ) {
                Text(
                    stringResource(
                        if (uiState.folderName != null) {
                            Res.string.obsidian_change_folder
                        } else {
                            Res.string.obsidian_choose_folder
                        },
                    ),
                )
            }
        }

        if (uiState.folderName != null) {
            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.obsidian_auto_sync),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                Switch(
                    checked = current.obsidianSyncEnabled,
                    enabled = !busy,
                    onCheckedChange = { obsidianState.setEnabled(it) },
                )
            }

            OutlinedTextField(
                value = subfolderDraft,
                onValueChange = { subfolderDraft = it },
                label = { Text(stringResource(Res.string.obsidian_subfolder_label)) },
                placeholder = { Text(stringResource(Res.string.obsidian_subfolder_placeholder)) },
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            val normalizedDraft = subfolderDraft.trim()
            if (normalizedDraft != current.obsidianSubfolderPath) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        enabled = !busy,
                        onClick = { obsidianState.saveSubfolderPath(subfolderDraft) },
                    ) {
                        Text(stringResource(Res.string.obsidian_save_subfolder))
                    }
                }
            }

            val activeError = uiState.error ?: current.obsidianLastError
            val statusText: String? = when {
                uiState.backfillProgress != null -> {
                    val progress = uiState.backfillProgress!!
                    stringResource(Res.string.obsidian_syncing_progress, progress.completed, progress.total)
                }
                busy -> stringResource(Res.string.obsidian_syncing)
                activeError != null -> obsidianErrorLabel(activeError)
                current.obsidianLastSyncedAt != null -> stringResource(
                    Res.string.obsidian_last_synced,
                    formatDriveSyncTimestamp(current.obsidianLastSyncedAt!!),
                )
                else -> null
            }
            if (statusText != null) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (activeError != null && !busy && uiState.backfillProgress == null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = { obsidianState.syncPastWorkouts() },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(Res.string.obsidian_sync_past_workouts))
                }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { obsidianState.disconnect() },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(Res.string.obsidian_disconnect))
                }
            }
        } else if (current.obsidianSyncEnabled && current.obsidianLastError != null) {
            Text(
                text = obsidianErrorLabel(current.obsidianLastError!!),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedButton(
                enabled = !busy,
                onClick = { obsidianState.disconnect() },
            ) {
                Text(stringResource(Res.string.obsidian_disconnect))
            }
        }
    }

    uiState.error?.let { error ->
        AlertDialog(
            onDismissRequest = { obsidianState.dismissError() },
            title = { Text(stringResource(Res.string.obsidian_error_title)) },
            text = { Text(obsidianErrorLabel(error)) },
            confirmButton = {
                TextButton(onClick = { obsidianState.dismissError() }) {
                    Text(stringResource(Res.string.ok))
                }
            },
        )
    }

    uiState.notice?.let { notice ->
        AlertDialog(
            onDismissRequest = { obsidianState.dismissNotice() },
            text = {
                Text(obsidianNoticeLabel(notice, uiState.lastBackfillCount ?: 0))
            },
            confirmButton = {
                TextButton(onClick = { obsidianState.dismissNotice() }) {
                    Text(stringResource(Res.string.ok))
                }
            },
        )
    }
}

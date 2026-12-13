package dev.balaji.moonrose.trainfree.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.balaji.moonrose.trainfree.db.MarkdownSyncManager
import dev.balaji.moonrose.trainfree.db.MarkdownSyncState
import dev.balaji.moonrose.trainfree.markdown.rememberMarkdownFolderPicker
import dev.balaji.moonrose.trainfree.model.UserSettings
import dev.balaji.moonrose.trainfree.sharedui.resources.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarkdownSyncControls(settings: UserSettings) {
    val markdownState = remember { MarkdownSyncState() }
    val uiState by markdownState.uiState.collectAsState()
    val managerSyncing by MarkdownSyncManager.isSyncing.collectAsState()
    val busy = uiState.working || managerSyncing

    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    MarkdownSyncManager.reconcileFolderAccess()
                    markdownState.refreshFolder()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pickFolder = rememberMarkdownFolderPicker { ok ->
        markdownState.onFolderPicked(ok)
    }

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
                if (uiState.folderName == null) {
                    val helpTooltipState = rememberTooltipState(isPersistent = true)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.markdown_sync_section),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        TooltipBox(
                            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                            tooltip = {
                                RichTooltip(caretShape = TooltipDefaults.caretShape()) {
                                    Text(stringResource(Res.string.markdown_sync_help_tooltip))
                                }
                            },
                            state = helpTooltipState,
                            focusable = true,
                        ) {
                            IconButton(
                                onClick = { scope.launch { helpTooltipState.show() } },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                                    contentDescription = stringResource(Res.string.markdown_sync_help_label),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = stringResource(Res.string.markdown_sync_folder),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                Text(
                    text = uiState.folderName ?: stringResource(Res.string.markdown_folder_not_selected),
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
                            Res.string.markdown_change_folder
                        } else {
                            Res.string.markdown_choose_folder
                        },
                    ),
                )
            }
        }

        if (uiState.folderName != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.markdown_auto_sync),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                Switch(
                    checked = settings.markdownSyncEnabled,
                    enabled = !busy,
                    onCheckedChange = { markdownState.setEnabled(it) },
                )
            }

            val activeError = uiState.error ?: settings.markdownLastError
            val statusText: String? = when {
                uiState.backfillProgress != null -> {
                    val progress = uiState.backfillProgress!!
                    stringResource(Res.string.markdown_syncing_progress, progress.completed, progress.total)
                }
                busy -> stringResource(Res.string.markdown_syncing)
                activeError != null -> markdownErrorLabel(activeError)
                settings.markdownLastSyncedAt != null -> stringResource(
                    Res.string.markdown_last_synced,
                    formatDriveSyncTimestamp(settings.markdownLastSyncedAt!!),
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
                    onClick = { markdownState.syncPastWorkouts() },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(Res.string.markdown_sync_past_workouts))
                }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { markdownState.disconnect() },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(Res.string.markdown_disconnect))
                }
            }
        } else if (settings.markdownSyncEnabled && settings.markdownLastError != null) {
            Text(
                text = markdownErrorLabel(settings.markdownLastError!!),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedButton(
                enabled = !busy,
                onClick = { markdownState.disconnect() },
            ) {
                Text(stringResource(Res.string.markdown_disconnect))
            }
        }
    }

    uiState.error?.let { error ->
        AlertDialog(
            onDismissRequest = { markdownState.dismissError() },
            title = { Text(stringResource(Res.string.markdown_error_title)) },
            text = { Text(markdownErrorLabel(error)) },
            confirmButton = {
                TextButton(onClick = { markdownState.dismissError() }) {
                    Text(stringResource(Res.string.ok))
                }
            },
        )
    }

    uiState.notice?.let { notice ->
        AlertDialog(
            onDismissRequest = { markdownState.dismissNotice() },
            text = {
                Text(markdownNoticeLabel(notice, uiState.lastBackfillCount ?: 0))
            },
            confirmButton = {
                TextButton(onClick = { markdownState.dismissNotice() }) {
                    Text(stringResource(Res.string.ok))
                }
            },
        )
    }
}

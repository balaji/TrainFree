package dev.balaji.moonrose.trainfree.obsidian

import androidx.compose.runtime.Composable

/**
 * Returns a launcher that opens the OS folder picker so the user can grant
 * TrainFree persistent read/write access to an Obsidian vault folder.
 * User cancellation is a no-op.
 */
@Composable
internal expect fun rememberObsidianFolderPicker(
    onPicked: (Boolean) -> Unit,
): () -> Unit

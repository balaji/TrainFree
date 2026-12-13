package dev.balaji.moonrose.trainfree.markdown

import androidx.compose.runtime.Composable

/**
 * Returns a launcher that opens the OS folder picker so the user can grant
 * TrainFree persistent read/write access to a Markdown sync folder.
 * User cancellation is a no-op.
 */
@Composable
internal expect fun rememberMarkdownFolderPicker(
    onPicked: (Boolean) -> Unit,
): () -> Unit

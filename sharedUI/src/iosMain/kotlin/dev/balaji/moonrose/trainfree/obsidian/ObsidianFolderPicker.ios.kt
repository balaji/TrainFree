package dev.balaji.moonrose.trainfree.obsidian

import androidx.compose.runtime.Composable

// Native SwiftUI ProfileView uses `.fileImporter` directly.
@Composable
internal actual fun rememberObsidianFolderPicker(
    onPicked: (Boolean) -> Unit,
): () -> Unit = {}

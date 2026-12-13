package dev.balaji.moonrose.trainfree.markdown

import androidx.compose.runtime.Composable

// Native SwiftUI ProfileView uses `.fileImporter` directly.
@Composable
internal actual fun rememberMarkdownFolderPicker(
    onPicked: (Boolean) -> Unit,
): () -> Unit = {}

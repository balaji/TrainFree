package dev.balaji.moonrose.trainfree.obsidian

/**
 * Language-neutral Obsidian sync failure categories. Persisted as [value] in
 * `user_settings`; each platform shell maps them to localized text.
 */
enum class ObsidianErrorKind(val value: String) {
    FOLDER_NOT_SELECTED("folder_not_selected"),
    PERMISSION_DENIED("permission_denied"),
    INVALID_PATH("invalid_path"),
    IO_ERROR("io_error"),
    ;

    companion object {
        fun fromValue(value: String?): ObsidianErrorKind? = entries.firstOrNull { it.value == value }
    }
}

sealed class ObsidianWriteResult

data class ObsidianWriteSuccess(
    val syncedAtMillis: Long,
) : ObsidianWriteResult()

data class ObsidianWriteFailure(
    val kind: ObsidianErrorKind,
) : ObsidianWriteResult()

/**
 * Platform bridge for persisting access to a user-selected Obsidian vault
 * folder and writing Markdown workout notes into it (Android SAF document
 * tree, iOS security-scoped folder bookmark).
 *
 * Implementations must never throw on expected permission or I/O failures —
 * return [ObsidianWriteFailure] instead.
 */
interface ObsidianVaultProvider {
    suspend fun isFolderConfigured(): Boolean

    suspend fun configuredFolderName(): String?

    suspend fun clearFolder()

    suspend fun writeMarkdownFile(
        subfolderSegments: List<String>,
        fileName: String,
        content: String,
    ): ObsidianWriteResult
}

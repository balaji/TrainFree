package dev.balaji.moonrose.trainfree.markdown

/**
 * Language-neutral Markdown sync failure categories. Persisted as [value] in
 * `user_settings`; each platform shell maps them to localized text.
 */
enum class MarkdownSyncErrorKind(val value: String) {
    FOLDER_NOT_SELECTED("folder_not_selected"),
    PERMISSION_DENIED("permission_denied"),
    IO_ERROR("io_error"),
    ;

    companion object {
        fun fromValue(value: String?): MarkdownSyncErrorKind? = entries.firstOrNull { it.value == value }
    }
}

sealed class MarkdownWriteResult

data class MarkdownWriteSuccess(
    val syncedAtMillis: Long,
) : MarkdownWriteResult()

data class MarkdownWriteFailure(
    val kind: MarkdownSyncErrorKind,
) : MarkdownWriteResult()

/**
 * Platform bridge for persisting access to a user-selected Markdown sync
 * folder and writing Markdown workout notes into it (Android SAF document
 * tree, iOS security-scoped folder bookmark).
 *
 * Implementations must never throw on expected permission or I/O failures —
 * return [MarkdownWriteFailure] instead.
 */
interface MarkdownFolderProvider {
    suspend fun isFolderConfigured(): Boolean

    suspend fun configuredFolderName(): String?

    suspend fun clearFolder()

    suspend fun writeMarkdownFile(
        fileName: String,
        content: String,
    ): MarkdownWriteResult
}

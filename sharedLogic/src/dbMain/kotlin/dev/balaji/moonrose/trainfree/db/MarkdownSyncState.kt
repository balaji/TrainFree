package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.markdown.MarkdownSyncErrorKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MarkdownSyncNotice {
    FOLDER_CONNECTED,
    BACKFILL_COMPLETE,
    BACKFILL_EMPTY,
}

data class MarkdownBackfillProgress(
    val completed: Int,
    val total: Int,
)

data class MarkdownSyncUiState(
    val folderName: String? = null,
    val working: Boolean = false,
    val backfillProgress: MarkdownBackfillProgress? = null,
    val lastBackfillCount: Int? = null,
    val error: MarkdownSyncErrorKind? = null,
    val notice: MarkdownSyncNotice? = null,
)

/**
 * Shared Markdown sync state holder consumed by both Android Compose and iOS
 * SwiftUI Settings views.
 */
class MarkdownSyncState internal constructor(
    private val engine: MarkdownSyncEngine,
    private val scope: CoroutineScope,
) {
    constructor() : this(MarkdownSyncManager.engine, CoroutineScope(Dispatchers.Main))

    private val _uiState = MutableStateFlow(MarkdownSyncUiState())
    val uiState: StateFlow<MarkdownSyncUiState> = _uiState.asStateFlow()

    init {
        refreshFolder()
    }

    fun refreshFolder() {
        scope.launch {
            val name = if (engine.isFolderConfigured()) engine.configuredFolderName() else null
            _uiState.update { it.copy(folderName = name) }
        }
    }

    fun onFolderPicked(success: Boolean) {
        if (!success) {
            _uiState.update {
                it.copy(
                    error = MarkdownSyncErrorKind.PERMISSION_DENIED,
                    notice = null,
                )
            }
            refreshFolder()
            return
        }
        scope.launch {
            val name = if (engine.isFolderConfigured()) engine.configuredFolderName() else null
            if (name == null) {
                _uiState.update {
                    it.copy(
                        folderName = null,
                        error = MarkdownSyncErrorKind.PERMISSION_DENIED,
                        notice = null,
                    )
                }
                return@launch
            }
            val enableError = engine.setEnabled(true)
            _uiState.update {
                it.copy(
                    folderName = name,
                    error = enableError,
                    notice = MarkdownSyncNotice.FOLDER_CONNECTED.takeIf { enableError == null },
                )
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        if (_uiState.value.working) return
        scope.launch {
            val error = engine.setEnabled(enabled)
            _uiState.update { it.copy(error = error, notice = null) }
        }
    }

    fun syncPastWorkouts() {
        if (_uiState.value.working) return
        _uiState.update {
            it.copy(
                working = true,
                backfillProgress = null,
                lastBackfillCount = null,
                error = null,
                notice = null,
            )
        }
        scope.launch {
            val result = engine.syncAllPastWorkouts { completed, total ->
                _uiState.update {
                    it.copy(backfillProgress = MarkdownBackfillProgress(completed = completed, total = total))
                }
            }
            val notice = when {
                result.error != null -> null
                result.totalCount == 0 -> MarkdownSyncNotice.BACKFILL_EMPTY
                else -> MarkdownSyncNotice.BACKFILL_COMPLETE
            }
            _uiState.update {
                it.copy(
                    working = false,
                    backfillProgress = null,
                    lastBackfillCount = if (result.error == null) result.syncedCount else null,
                    error = result.error,
                    notice = notice,
                )
            }
        }
    }

    fun disconnect() {
        if (_uiState.value.working) return
        scope.launch {
            engine.disconnect()
            _uiState.update {
                MarkdownSyncUiState(folderName = null)
            }
        }
    }

    fun dismissNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }
}

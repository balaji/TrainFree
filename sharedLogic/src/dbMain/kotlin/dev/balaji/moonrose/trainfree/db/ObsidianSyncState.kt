package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.obsidian.ObsidianErrorKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ObsidianSyncNotice {
    FOLDER_CONNECTED,
    SUBFOLDER_SAVED,
    BACKFILL_COMPLETE,
    BACKFILL_EMPTY,
}

data class ObsidianBackfillProgress(
    val completed: Int,
    val total: Int,
)

data class ObsidianSyncUiState(
    val folderName: String? = null,
    val working: Boolean = false,
    val backfillProgress: ObsidianBackfillProgress? = null,
    val lastBackfillCount: Int? = null,
    val error: ObsidianErrorKind? = null,
    val notice: ObsidianSyncNotice? = null,
)

/**
 * Shared Obsidian sync state holder consumed by both Android Compose and iOS
 * SwiftUI Settings views.
 */
class ObsidianSyncState internal constructor(
    private val engine: ObsidianSyncEngine,
    private val scope: CoroutineScope,
) {
    constructor() : this(ObsidianSyncManager.engine, CoroutineScope(Dispatchers.Main))

    private val _uiState = MutableStateFlow(ObsidianSyncUiState())
    val uiState: StateFlow<ObsidianSyncUiState> = _uiState.asStateFlow()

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
                    error = ObsidianErrorKind.PERMISSION_DENIED,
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
                        error = ObsidianErrorKind.PERMISSION_DENIED,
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
                    notice = ObsidianSyncNotice.FOLDER_CONNECTED.takeIf { enableError == null },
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

    fun saveSubfolderPath(rawPath: String) {
        if (_uiState.value.working) return
        scope.launch {
            val error = engine.saveSubfolderPath(rawPath)
            _uiState.update {
                it.copy(
                    error = error,
                    notice = ObsidianSyncNotice.SUBFOLDER_SAVED.takeIf { error == null },
                )
            }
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
                    it.copy(backfillProgress = ObsidianBackfillProgress(completed = completed, total = total))
                }
            }
            val notice = when {
                result.error != null -> null
                result.totalCount == 0 -> ObsidianSyncNotice.BACKFILL_EMPTY
                else -> ObsidianSyncNotice.BACKFILL_COMPLETE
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
                ObsidianSyncUiState(folderName = null)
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

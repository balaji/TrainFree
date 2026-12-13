package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.model.ExerciseType
import dev.balaji.moonrose.trainfree.model.UserSettings
import dev.balaji.moonrose.trainfree.obsidian.ObsidianErrorKind
import dev.balaji.moonrose.trainfree.obsidian.ObsidianExerciseEntry
import dev.balaji.moonrose.trainfree.obsidian.ObsidianSetEntry
import dev.balaji.moonrose.trainfree.obsidian.ObsidianVaultProvider
import dev.balaji.moonrose.trainfree.obsidian.ObsidianWorkoutSnapshot
import dev.balaji.moonrose.trainfree.obsidian.ObsidianWriteFailure
import dev.balaji.moonrose.trainfree.obsidian.ObsidianWriteResult
import dev.balaji.moonrose.trainfree.obsidian.ObsidianWriteSuccess
import dev.balaji.moonrose.trainfree.obsidian.formatObsidianWorkoutMarkdown
import dev.balaji.moonrose.trainfree.obsidian.normalizeObsidianSubfolderPath
import dev.balaji.moonrose.trainfree.obsidian.sanitizeObsidianFileName
import kotlin.concurrent.Volatile
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Persistence seam so [ObsidianSyncEngine] can be unit tested without Room. */
internal interface ObsidianSyncStore {
    suspend fun currentSettings(): UserSettings
    suspend fun loadCompletedSessionSnapshot(sessionId: Long, zone: TimeZone): ObsidianWorkoutSnapshot?
    suspend fun completedSessionIds(): List<Long>
    suspend fun findRecord(sessionId: Long): ObsidianSyncRecordEntity?
    suspend fun allRecordedFileNames(): Set<String>
    suspend fun upsertRecord(record: ObsidianSyncRecordEntity)
    suspend fun setEnabled(enabled: Boolean)
    suspend fun setSubfolderPath(path: String)
    suspend fun setLastSyncedAt(millis: Long?)
    suspend fun setLastError(error: ObsidianErrorKind?)
}

internal class RoomObsidianSyncStore : ObsidianSyncStore {
    override suspend fun currentSettings(): UserSettings = UserSettingsRepository.settings.first()

    @OptIn(ExperimentalTime::class)
    override suspend fun loadCompletedSessionSnapshot(
        sessionId: Long,
        zone: TimeZone,
    ): ObsidianWorkoutSnapshot? {
        val db = AppDb.db
        val session = db.workoutSessionDao().findById(sessionId) ?: return null
        if (session.testData) return null
        val completedAt = session.completedAt ?: return null

        val completedDetails = db.workoutSessionDetailDao()
            .getForSession(sessionId)
            .filter { it.completed }
            .sortedBy { it.position }
        if (completedDetails.isEmpty()) return null

        val settings = UserSettingsRepository.settings.first()
        val routine = session.routineId?.let { db.routineDao().findById(it) }
        val program = routine?.let { db.programDao().findById(it.programId) }
        val title = resolveWorkoutTitle(session.title, routine?.name, session.performedAt)
        val dateIso = Instant.fromEpochMilliseconds(session.performedAt).toLocalDateTime(zone).date.toString()

        val exerciseIds = completedDetails.map { it.exerciseId }.distinct()
        val exercisesById = exerciseIds.associateWith { id -> db.exerciseDao().findById(id) }

        val grouped = LinkedHashMap<Long, MutableList<WorkoutSessionDetailEntity>>()
        for (detail in completedDetails) {
            grouped.getOrPut(detail.exerciseId) { mutableListOf() }.add(detail)
        }

        val exercises = grouped.map { (exerciseId, rows) ->
            val entity = exercisesById[exerciseId]
            val exerciseType = ExerciseType.fromValue(entity?.exerciseType) ?: ExerciseType.STRENGTH
            ObsidianExerciseEntry(
                name = entity?.name ?: "Exercise #$exerciseId",
                exerciseType = exerciseType,
                bodyPart = entity?.bodyPart,
                sets = rows.map { row ->
                    ObsidianSetEntry(
                        setType = row.setType,
                        weight = row.actualWeight,
                        weightUnit = row.weightUnit,
                        reps = row.actualReps,
                        durationSeconds = row.actualDuration,
                        distance = row.actualDistance,
                    )
                },
            )
        }

        return ObsidianWorkoutSnapshot(
            sessionId = session.id,
            title = title,
            performedAtMillis = session.performedAt,
            completedAtMillis = completedAt,
            dateIso = dateIso,
            programName = program?.name,
            routineName = routine?.name,
            displayUnit = settings.weightUnit,
            exercises = exercises,
        )
    }

    override suspend fun completedSessionIds(): List<Long> =
        AppDb.db.workoutSessionDao()
            .getAll()
            .filter { !it.testData && it.completedAt != null }
            .sortedWith(compareBy<WorkoutSessionEntity> { it.performedAt }.thenBy { it.id })
            .map { it.id }

    override suspend fun findRecord(sessionId: Long): ObsidianSyncRecordEntity? =
        AppDb.db.obsidianSyncRecordDao().findBySessionId(sessionId)

    override suspend fun allRecordedFileNames(): Set<String> =
        AppDb.db.obsidianSyncRecordDao().getAll().mapTo(HashSet()) { it.fileName.lowercase() }

    override suspend fun upsertRecord(record: ObsidianSyncRecordEntity) {
        AppDb.db.obsidianSyncRecordDao().upsert(record)
    }

    override suspend fun setEnabled(enabled: Boolean) {
        UserSettingsRepository.setObsidianSyncEnabled(enabled)
    }

    override suspend fun setSubfolderPath(path: String) {
        UserSettingsRepository.setObsidianSubfolderPath(path)
    }

    override suspend fun setLastSyncedAt(millis: Long?) {
        UserSettingsRepository.setObsidianLastSyncedAt(millis)
    }

    override suspend fun setLastError(error: ObsidianErrorKind?) {
        UserSettingsRepository.setObsidianLastError(error)
    }
}

data class ObsidianBackfillResult(
    val syncedCount: Int,
    val totalCount: Int,
    val error: ObsidianErrorKind?,
)

internal class ObsidianSyncEngine(
    private val store: ObsidianSyncStore,
    private val providerRef: () -> ObsidianVaultProvider?,
    private val zoneRef: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {
    private val syncMutex = Mutex()

    suspend fun configuredFolderName(): String? = providerRef()?.configuredFolderName()

    suspend fun isFolderConfigured(): Boolean = providerRef()?.isFolderConfigured() ?: false

    suspend fun syncSession(sessionId: Long): ObsidianWriteResult? = syncMutex.withLock {
        try {
            val settings = store.currentSettings()
            if (!settings.obsidianSyncEnabled) return@withLock null

            val provider = providerRef() ?: return@withLock null
            if (!provider.isFolderConfigured()) {
                store.setLastError(ObsidianErrorKind.PERMISSION_DENIED)
                return@withLock ObsidianWriteFailure(ObsidianErrorKind.PERMISSION_DENIED)
            }

            val segments = normalizeObsidianSubfolderPath(settings.obsidianSubfolderPath)
            if (segments == null) {
                store.setLastError(ObsidianErrorKind.INVALID_PATH)
                return@withLock ObsidianWriteFailure(ObsidianErrorKind.INVALID_PATH)
            }

            val usedFileNames = store.allRecordedFileNames().toMutableSet()
            writeSessionLocked(
                sessionId = sessionId,
                provider = provider,
                segments = segments,
                usedFileNames = usedFileNames,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            store.setLastError(ObsidianErrorKind.IO_ERROR)
            ObsidianWriteFailure(ObsidianErrorKind.IO_ERROR)
        }
    }

    suspend fun syncAllPastWorkouts(
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): ObsidianBackfillResult = syncMutex.withLock {
        try {
            val provider = providerRef()
            if (provider == null || !provider.isFolderConfigured()) {
                store.setLastError(ObsidianErrorKind.FOLDER_NOT_SELECTED)
                return@withLock ObsidianBackfillResult(0, 0, ObsidianErrorKind.FOLDER_NOT_SELECTED)
            }

            val settings = store.currentSettings()
            val segments = normalizeObsidianSubfolderPath(settings.obsidianSubfolderPath)
            if (segments == null) {
                store.setLastError(ObsidianErrorKind.INVALID_PATH)
                return@withLock ObsidianBackfillResult(0, 0, ObsidianErrorKind.INVALID_PATH)
            }

            val sessionIds = store.completedSessionIds()
            val usedFileNames = store.allRecordedFileNames().toMutableSet()
            val total = sessionIds.size
            var syncedCount = 0
            var processed = 0
            var fatalError: ObsidianErrorKind? = null

            for (sessionId in sessionIds) {
                val result = writeSessionLocked(
                    sessionId = sessionId,
                    provider = provider,
                    segments = segments,
                    usedFileNames = usedFileNames,
                    updateLastErrorOnSuccess = false,
                )
                processed++
                when (result) {
                    is ObsidianWriteSuccess -> syncedCount++
                    is ObsidianWriteFailure -> {
                        fatalError = result.kind
                        if (result.kind == ObsidianErrorKind.PERMISSION_DENIED ||
                            result.kind == ObsidianErrorKind.FOLDER_NOT_SELECTED ||
                            result.kind == ObsidianErrorKind.INVALID_PATH
                        ) {
                            onProgress(processed, total)
                            break
                        }
                    }
                    null -> Unit
                }
                onProgress(processed, total)
            }

            if (fatalError != null) {
                store.setLastError(fatalError)
            } else {
                store.setLastError(null)
            }
            ObsidianBackfillResult(syncedCount = syncedCount, totalCount = total, error = fatalError)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            store.setLastError(ObsidianErrorKind.IO_ERROR)
            ObsidianBackfillResult(0, 0, ObsidianErrorKind.IO_ERROR)
        }
    }

    suspend fun saveSubfolderPath(raw: String): ObsidianErrorKind? = syncMutex.withLock {
        val segments = normalizeObsidianSubfolderPath(raw)
        if (segments == null) {
            store.setLastError(ObsidianErrorKind.INVALID_PATH)
            return@withLock ObsidianErrorKind.INVALID_PATH
        }
        val normalized = segments.joinToString("/")
        store.setSubfolderPath(normalized)
        if (store.currentSettings().obsidianLastError == ObsidianErrorKind.INVALID_PATH) {
            store.setLastError(null)
        }
        null
    }

    suspend fun setEnabled(enabled: Boolean): ObsidianErrorKind? = syncMutex.withLock {
        if (enabled) {
            val provider = providerRef()
            if (provider == null || !provider.isFolderConfigured()) {
                store.setLastError(ObsidianErrorKind.FOLDER_NOT_SELECTED)
                return@withLock ObsidianErrorKind.FOLDER_NOT_SELECTED
            }
        }
        store.setEnabled(enabled)
        store.setLastError(null)
        null
    }

    suspend fun disconnect(): Unit = syncMutex.withLock {
        store.setEnabled(false)
        providerRef()?.clearFolder()
        store.setLastError(null)
        store.setLastSyncedAt(null)
    }

    suspend fun reconcileFolderAccess() {
        try {
            val settings = store.currentSettings()
            if (!settings.obsidianSyncEnabled) return
            val provider = providerRef() ?: return
            if (!provider.isFolderConfigured()) {
                store.setLastError(ObsidianErrorKind.PERMISSION_DENIED)
            } else if (settings.obsidianLastError == ObsidianErrorKind.PERMISSION_DENIED ||
                settings.obsidianLastError == ObsidianErrorKind.FOLDER_NOT_SELECTED
            ) {
                store.setLastError(null)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Best-effort lifecycle check.
        }
    }

    private suspend fun writeSessionLocked(
        sessionId: Long,
        provider: ObsidianVaultProvider,
        segments: List<String>,
        usedFileNames: MutableSet<String>,
        updateLastErrorOnSuccess: Boolean = true,
    ): ObsidianWriteResult? {
        val snapshot = store.loadCompletedSessionSnapshot(sessionId, zoneRef()) ?: return null
        val existingRecord = store.findRecord(sessionId)
        val fileName = existingRecord?.fileName ?: pickUniqueFileName(snapshot, usedFileNames)
        val markdown = formatObsidianWorkoutMarkdown(snapshot)

        return when (val result = provider.writeMarkdownFile(segments, fileName, markdown)) {
            is ObsidianWriteSuccess -> {
                usedFileNames.add(fileName.lowercase())
                store.upsertRecord(
                    ObsidianSyncRecordEntity(
                        sessionId = sessionId,
                        fileName = fileName,
                        lastSyncedAt = result.syncedAtMillis,
                    ),
                )
                store.setLastSyncedAt(result.syncedAtMillis)
                if (updateLastErrorOnSuccess) {
                    store.setLastError(null)
                }
                result
            }
            is ObsidianWriteFailure -> {
                store.setLastError(result.kind)
                result
            }
        }
    }

    private fun pickUniqueFileName(
        snapshot: ObsidianWorkoutSnapshot,
        usedFileNames: Set<String>,
    ): String {
        var index = 1
        while (true) {
            val candidate = sanitizeObsidianFileName(snapshot.title, snapshot.dateIso, index)
            if (candidate.lowercase() !in usedFileNames) {
                return candidate
            }
            index++
        }
    }
}

/**
 * Coordinates best-effort Obsidian Markdown export between TrainFree's local
 * Room DB and the platform's [ObsidianVaultProvider].
 */
object ObsidianSyncManager {
    @Volatile
    private var provider: ObsidianVaultProvider? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    internal val engine: ObsidianSyncEngine by lazy {
        ObsidianSyncEngine(
            store = RoomObsidianSyncStore(),
            providerRef = { provider },
        )
    }

    fun register(provider: ObsidianVaultProvider) {
        this.provider = provider
    }

    /**
     * Best-effort auto-sync hook triggered after a workout session finishes or
     * a completed session is edited/renamed. Never fails local saves.
     */
    fun onWorkoutSaved(sessionId: Long) {
        if (provider == null) return
        scope.launch {
            _isSyncing.value = true
            try {
                engine.syncSession(sessionId)
            } catch (_: Throwable) {
                // Best-effort; never surface into local workout saves.
            } finally {
                _isSyncing.value = false
            }
        }
    }

    suspend fun reconcileFolderAccess() {
        engine.reconcileFolderAccess()
    }
}

package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.markdown.MarkdownExerciseEntry
import dev.balaji.moonrose.trainfree.markdown.MarkdownFolderProvider
import dev.balaji.moonrose.trainfree.markdown.MarkdownSetEntry
import dev.balaji.moonrose.trainfree.markdown.MarkdownSyncErrorKind
import dev.balaji.moonrose.trainfree.markdown.MarkdownWorkoutSnapshot
import dev.balaji.moonrose.trainfree.markdown.MarkdownWriteFailure
import dev.balaji.moonrose.trainfree.markdown.MarkdownWriteResult
import dev.balaji.moonrose.trainfree.markdown.MarkdownWriteSuccess
import dev.balaji.moonrose.trainfree.markdown.formatWorkoutMarkdown
import dev.balaji.moonrose.trainfree.markdown.sanitizeMarkdownFileName
import dev.balaji.moonrose.trainfree.model.ExerciseType
import dev.balaji.moonrose.trainfree.model.UserSettings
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

/** Persistence seam so [MarkdownSyncEngine] can be unit tested without Room. */
internal interface MarkdownSyncStore {
    suspend fun currentSettings(): UserSettings
    suspend fun loadCompletedSessionSnapshot(sessionId: Long, zone: TimeZone): MarkdownWorkoutSnapshot?
    suspend fun completedSessionIds(): List<Long>
    suspend fun findRecord(sessionId: Long): MarkdownSyncRecordEntity?
    suspend fun allRecordedFileNames(): Set<String>
    suspend fun upsertRecord(record: MarkdownSyncRecordEntity)
    suspend fun setEnabled(enabled: Boolean)
    suspend fun setLastSyncedAt(millis: Long?)
    suspend fun setLastError(error: MarkdownSyncErrorKind?)
}

internal class RoomMarkdownSyncStore : MarkdownSyncStore {
    override suspend fun currentSettings(): UserSettings = UserSettingsRepository.settings.first()

    @OptIn(ExperimentalTime::class)
    override suspend fun loadCompletedSessionSnapshot(
        sessionId: Long,
        zone: TimeZone,
    ): MarkdownWorkoutSnapshot? {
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

        val runs = mutableListOf<Pair<Pair<Long, Int?>, MutableList<WorkoutSessionDetailEntity>>>()
        for (detail in completedDetails) {
            val key = detail.exerciseId to detail.supersetGroup
            val last = runs.lastOrNull()
            if (last != null && last.first == key) {
                last.second.add(detail)
            } else {
                runs += key to mutableListOf(detail)
            }
        }

        val exercises = runs.map { (key, rows) ->
            val (exerciseId, supersetGroup) = key
            val entity = exercisesById[exerciseId]
            val exerciseType = ExerciseType.fromValue(entity?.exerciseType) ?: ExerciseType.STRENGTH
            MarkdownExerciseEntry(
                name = entity?.name ?: "Exercise #$exerciseId",
                exerciseType = exerciseType,
                bodyPart = entity?.bodyPart,
                sets = rows.map { row ->
                    MarkdownSetEntry(
                        setType = row.setType,
                        weight = row.actualWeight,
                        weightUnit = row.weightUnit,
                        reps = row.actualReps,
                        durationSeconds = row.actualDuration,
                        distance = row.actualDistance,
                    )
                },
                supersetGroup = supersetGroup,
            )
        }

        return MarkdownWorkoutSnapshot(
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

    override suspend fun findRecord(sessionId: Long): MarkdownSyncRecordEntity? =
        AppDb.db.markdownSyncRecordDao().findBySessionId(sessionId)

    override suspend fun allRecordedFileNames(): Set<String> =
        AppDb.db.markdownSyncRecordDao().getAll().mapTo(HashSet()) { it.fileName.lowercase() }

    override suspend fun upsertRecord(record: MarkdownSyncRecordEntity) {
        AppDb.db.markdownSyncRecordDao().upsert(record)
    }

    override suspend fun setEnabled(enabled: Boolean) {
        UserSettingsRepository.setMarkdownSyncEnabled(enabled)
    }

    override suspend fun setLastSyncedAt(millis: Long?) {
        UserSettingsRepository.setMarkdownLastSyncedAt(millis)
    }

    override suspend fun setLastError(error: MarkdownSyncErrorKind?) {
        UserSettingsRepository.setMarkdownLastError(error)
    }
}

data class MarkdownBackfillResult(
    val syncedCount: Int,
    val totalCount: Int,
    val error: MarkdownSyncErrorKind?,
)

internal class MarkdownSyncEngine(
    private val store: MarkdownSyncStore,
    private val providerRef: () -> MarkdownFolderProvider?,
    private val zoneRef: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {
    private val syncMutex = Mutex()

    suspend fun configuredFolderName(): String? = providerRef()?.configuredFolderName()

    suspend fun isFolderConfigured(): Boolean = providerRef()?.isFolderConfigured() ?: false

    suspend fun syncSession(sessionId: Long): MarkdownWriteResult? = syncMutex.withLock {
        try {
            val settings = store.currentSettings()
            if (!settings.markdownSyncEnabled) return@withLock null

            val provider = providerRef() ?: return@withLock null
            if (!provider.isFolderConfigured()) {
                store.setLastError(MarkdownSyncErrorKind.PERMISSION_DENIED)
                return@withLock MarkdownWriteFailure(MarkdownSyncErrorKind.PERMISSION_DENIED)
            }

            val usedFileNames = store.allRecordedFileNames().toMutableSet()
            writeSessionLocked(
                sessionId = sessionId,
                provider = provider,
                usedFileNames = usedFileNames,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            store.setLastError(MarkdownSyncErrorKind.IO_ERROR)
            MarkdownWriteFailure(MarkdownSyncErrorKind.IO_ERROR)
        }
    }

    suspend fun syncAllPastWorkouts(
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): MarkdownBackfillResult = syncMutex.withLock {
        try {
            val provider = providerRef()
            if (provider == null || !provider.isFolderConfigured()) {
                store.setLastError(MarkdownSyncErrorKind.FOLDER_NOT_SELECTED)
                return@withLock MarkdownBackfillResult(0, 0, MarkdownSyncErrorKind.FOLDER_NOT_SELECTED)
            }

            val sessionIds = store.completedSessionIds()
            val usedFileNames = store.allRecordedFileNames().toMutableSet()
            val total = sessionIds.size
            var syncedCount = 0
            var processed = 0
            var fatalError: MarkdownSyncErrorKind? = null

            for (sessionId in sessionIds) {
                val result = writeSessionLocked(
                    sessionId = sessionId,
                    provider = provider,
                    usedFileNames = usedFileNames,
                    updateLastErrorOnSuccess = false,
                )
                processed++
                when (result) {
                    is MarkdownWriteSuccess -> syncedCount++
                    is MarkdownWriteFailure -> {
                        fatalError = result.kind
                        if (result.kind == MarkdownSyncErrorKind.PERMISSION_DENIED ||
                            result.kind == MarkdownSyncErrorKind.FOLDER_NOT_SELECTED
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
            MarkdownBackfillResult(syncedCount = syncedCount, totalCount = total, error = fatalError)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            store.setLastError(MarkdownSyncErrorKind.IO_ERROR)
            MarkdownBackfillResult(0, 0, MarkdownSyncErrorKind.IO_ERROR)
        }
    }

    suspend fun setEnabled(enabled: Boolean): MarkdownSyncErrorKind? = syncMutex.withLock {
        if (enabled) {
            val provider = providerRef()
            if (provider == null || !provider.isFolderConfigured()) {
                store.setLastError(MarkdownSyncErrorKind.FOLDER_NOT_SELECTED)
                return@withLock MarkdownSyncErrorKind.FOLDER_NOT_SELECTED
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
            if (!settings.markdownSyncEnabled) return
            val provider = providerRef() ?: return
            if (!provider.isFolderConfigured()) {
                store.setLastError(MarkdownSyncErrorKind.PERMISSION_DENIED)
            } else if (settings.markdownLastError == MarkdownSyncErrorKind.PERMISSION_DENIED ||
                settings.markdownLastError == MarkdownSyncErrorKind.FOLDER_NOT_SELECTED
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
        provider: MarkdownFolderProvider,
        usedFileNames: MutableSet<String>,
        updateLastErrorOnSuccess: Boolean = true,
    ): MarkdownWriteResult? {
        val snapshot = store.loadCompletedSessionSnapshot(sessionId, zoneRef()) ?: return null
        val existingRecord = store.findRecord(sessionId)
        val fileName = existingRecord?.fileName ?: pickUniqueFileName(snapshot, usedFileNames)
        val markdown = formatWorkoutMarkdown(snapshot)

        return when (val result = provider.writeMarkdownFile(fileName, markdown)) {
            is MarkdownWriteSuccess -> {
                usedFileNames.add(fileName.lowercase())
                store.upsertRecord(
                    MarkdownSyncRecordEntity(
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
            is MarkdownWriteFailure -> {
                store.setLastError(result.kind)
                result
            }
        }
    }

    private fun pickUniqueFileName(
        snapshot: MarkdownWorkoutSnapshot,
        usedFileNames: Set<String>,
    ): String {
        var index = 1
        while (true) {
            val candidate = sanitizeMarkdownFileName(snapshot.title, snapshot.dateIso, index)
            if (candidate.lowercase() !in usedFileNames) {
                return candidate
            }
            index++
        }
    }
}

/**
 * Coordinates best-effort Markdown export between TrainFree's local Room DB and
 * the platform's [MarkdownFolderProvider].
 */
object MarkdownSyncManager {
    @Volatile
    private var provider: MarkdownFolderProvider? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    internal val engine: MarkdownSyncEngine by lazy {
        MarkdownSyncEngine(
            store = RoomMarkdownSyncStore(),
            providerRef = { provider },
        )
    }

    fun register(provider: MarkdownFolderProvider) {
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

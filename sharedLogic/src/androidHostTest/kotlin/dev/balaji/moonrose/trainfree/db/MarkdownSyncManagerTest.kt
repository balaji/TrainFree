package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.markdown.MarkdownExerciseEntry
import dev.balaji.moonrose.trainfree.markdown.MarkdownFolderProvider
import dev.balaji.moonrose.trainfree.markdown.MarkdownSetEntry
import dev.balaji.moonrose.trainfree.markdown.MarkdownSyncErrorKind
import dev.balaji.moonrose.trainfree.markdown.MarkdownWorkoutSnapshot
import dev.balaji.moonrose.trainfree.markdown.MarkdownWriteFailure
import dev.balaji.moonrose.trainfree.markdown.MarkdownWriteResult
import dev.balaji.moonrose.trainfree.markdown.MarkdownWriteSuccess
import dev.balaji.moonrose.trainfree.model.ExerciseType
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.UserSettings
import dev.balaji.moonrose.trainfree.model.WeightUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone

class MarkdownSyncManagerTest {

    private class FakeMarkdownStore : MarkdownSyncStore {
        var settings = UserSettings()
        val snapshots = mutableMapOf<Long, MarkdownWorkoutSnapshot>()
        val records = mutableMapOf<Long, MarkdownSyncRecordEntity>()

        override suspend fun currentSettings(): UserSettings = settings

        override suspend fun loadCompletedSessionSnapshot(
            sessionId: Long,
            zone: TimeZone,
        ): MarkdownWorkoutSnapshot? = snapshots[sessionId]

        override suspend fun completedSessionIds(): List<Long> =
            snapshots.keys.sorted()

        override suspend fun findRecord(sessionId: Long): MarkdownSyncRecordEntity? =
            records[sessionId]

        override suspend fun allRecordedFileNames(): Set<String> =
            records.values.mapTo(HashSet()) { it.fileName.lowercase() }

        override suspend fun upsertRecord(record: MarkdownSyncRecordEntity) {
            records[record.sessionId] = record
        }

        override suspend fun setEnabled(enabled: Boolean) {
            settings = settings.copy(markdownSyncEnabled = enabled)
        }

        override suspend fun setLastSyncedAt(millis: Long?) {
            settings = settings.copy(markdownLastSyncedAt = millis)
        }

        override suspend fun setLastError(error: MarkdownSyncErrorKind?) {
            settings = settings.copy(markdownLastError = error)
        }
    }

    private class FakeMarkdownProvider : MarkdownFolderProvider {
        var configured = true
        var folderName: String? = "Workouts"
        var cleared = false
        var nextFailure: MarkdownSyncErrorKind? = null
        var failOnCallNumber: Int? = null
        var writeCount = 0
        val writtenFiles = mutableMapOf<String, String>()

        override suspend fun isFolderConfigured(): Boolean = configured

        override suspend fun configuredFolderName(): String? = folderName

        override suspend fun clearFolder() {
            cleared = true
            configured = false
            folderName = null
        }

        override suspend fun writeMarkdownFile(
            fileName: String,
            content: String,
        ): MarkdownWriteResult {
            writeCount++
            val failure = nextFailure ?: if (failOnCallNumber == writeCount) MarkdownSyncErrorKind.PERMISSION_DENIED else null
            if (failure != null) {
                return MarkdownWriteFailure(failure)
            }
            writtenFiles[fileName] = content
            return MarkdownWriteSuccess(syncedAtMillis = 10_000L + writeCount)
        }
    }

    private fun sampleSnapshot(
        sessionId: Long,
        title: String = "Push Day",
        dateIso: String = "2026-12-12",
    ) = MarkdownWorkoutSnapshot(
        sessionId = sessionId,
        title = title,
        performedAtMillis = 1_700_000_000_000L,
        completedAtMillis = 1_700_000_000_000L + 1_800_000L,
        dateIso = dateIso,
        programName = "PPL",
        routineName = "Push",
        displayUnit = WeightUnit.METRIC,
        exercises = listOf(
            MarkdownExerciseEntry(
                name = "Bench Press",
                exerciseType = ExerciseType.STRENGTH,
                bodyPart = "chest",
                sets = listOf(
                    MarkdownSetEntry(SetType.NORMAL, 80.0, WeightUnit.METRIC, 8, null, null),
                ),
            ),
        ),
    )

    @Test
    fun syncSessionExportsMarkdownAndOverwritesSameFileOnEdit() = runBlocking {
        val store = FakeMarkdownStore().apply {
            settings = UserSettings(markdownSyncEnabled = true)
            snapshots[1L] = sampleSnapshot(1L, title = "Push Day")
        }
        val provider = FakeMarkdownProvider()
        val engine = MarkdownSyncEngine(store, { provider }, { TimeZone.UTC })

        val first = engine.syncSession(1L)
        assertIs<MarkdownWriteSuccess>(first)
        val fileName = "2026-12-12 - Push Day.md"
        assertTrue(fileName in provider.writtenFiles)
        assertEquals(fileName, store.records[1L]?.fileName)
        assertEquals(10_001L, store.settings.markdownLastSyncedAt)
        assertNull(store.settings.markdownLastError)

        // Rename/edit session: must overwrite the tracked filename instead of creating a duplicate.
        store.snapshots[1L] = sampleSnapshot(1L, title = "Heavy Push")
        val second = engine.syncSession(1L)
        assertIs<MarkdownWriteSuccess>(second)
        assertEquals(1, provider.writtenFiles.size)
        assertTrue(provider.writtenFiles[fileName]!!.contains("# Heavy Push"))
    }

    @Test
    fun syncSessionDisambiguatesSameDayCollisions() = runBlocking {
        val store = FakeMarkdownStore().apply {
            settings = UserSettings(markdownSyncEnabled = true)
            snapshots[1L] = sampleSnapshot(1L, title = "Push Day")
            snapshots[2L] = sampleSnapshot(2L, title = "Push Day")
        }
        val provider = FakeMarkdownProvider()
        val engine = MarkdownSyncEngine(store, { provider }, { TimeZone.UTC })

        assertIs<MarkdownWriteSuccess>(engine.syncSession(1L))
        assertIs<MarkdownWriteSuccess>(engine.syncSession(2L))

        assertEquals("2026-12-12 - Push Day.md", store.records[1L]?.fileName)
        assertEquals("2026-12-12 - Push Day (2).md", store.records[2L]?.fileName)
        assertEquals(2, provider.writtenFiles.size)
    }

    @Test
    fun syncSessionSkipsWhenDisabledOrIneligibleAndRecordsErrors() = runBlocking {
        val store = FakeMarkdownStore().apply {
            settings = UserSettings(markdownSyncEnabled = false)
            snapshots[1L] = sampleSnapshot(1L)
        }
        val provider = FakeMarkdownProvider()
        val engine = MarkdownSyncEngine(store, { provider }, { TimeZone.UTC })

        assertNull(engine.syncSession(1L))
        assertEquals(0, provider.writeCount)

        // Revoked permission records error cleanly without throwing
        store.settings = store.settings.copy(markdownSyncEnabled = true)
        provider.configured = false
        val denied = engine.syncSession(1L)
        assertIs<MarkdownWriteFailure>(denied)
        assertEquals(MarkdownSyncErrorKind.PERMISSION_DENIED, denied.kind)
        assertEquals(MarkdownSyncErrorKind.PERMISSION_DENIED, store.settings.markdownLastError)
    }

    @Test
    fun backfillSyncsAllAndStopsEarlyOnPermissionDenied() = runBlocking {
        val store = FakeMarkdownStore().apply {
            snapshots[1L] = sampleSnapshot(1L, title = "Workout A")
            snapshots[2L] = sampleSnapshot(2L, title = "Workout B")
            snapshots[3L] = sampleSnapshot(3L, title = "Workout C")
        }
        val provider = FakeMarkdownProvider().apply {
            failOnCallNumber = 2
        }
        val engine = MarkdownSyncEngine(store, { provider }, { TimeZone.UTC })

        val progressCalls = mutableListOf<Pair<Int, Int>>()
        val result = engine.syncAllPastWorkouts { done, total -> progressCalls += done to total }

        assertEquals(1, result.syncedCount)
        assertEquals(3, result.totalCount)
        assertEquals(MarkdownSyncErrorKind.PERMISSION_DENIED, result.error)
        assertEquals(MarkdownSyncErrorKind.PERMISSION_DENIED, store.settings.markdownLastError)
        assertEquals(listOf(1 to 3, 2 to 3), progressCalls)
    }

    @Test
    fun enableAndDisconnectUpdateSettingsCleanly() = runBlocking {
        val store = FakeMarkdownStore()
        val provider = FakeMarkdownProvider().apply { configured = false }
        val engine = MarkdownSyncEngine(store, { provider }, { TimeZone.UTC })

        assertEquals(MarkdownSyncErrorKind.FOLDER_NOT_SELECTED, engine.setEnabled(true))
        assertFalse(store.settings.markdownSyncEnabled)

        provider.configured = true
        assertNull(engine.setEnabled(true))
        assertTrue(store.settings.markdownSyncEnabled)

        engine.disconnect()
        assertTrue(provider.cleared)
        assertFalse(store.settings.markdownSyncEnabled)
        assertNull(store.settings.markdownLastError)
        assertNull(store.settings.markdownLastSyncedAt)
    }

    @Test
    fun markdownSettingsAreMarkedDeviceLocal() {
        assertTrue(MARKDOWN_SYNC_SETTING_KEYS.all { it in DEVICE_LOCAL_SETTING_KEYS })
    }
}

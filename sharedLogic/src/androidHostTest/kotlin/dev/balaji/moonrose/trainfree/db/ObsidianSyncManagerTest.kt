package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.model.ExerciseType
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.UserSettings
import dev.balaji.moonrose.trainfree.model.WeightUnit
import dev.balaji.moonrose.trainfree.obsidian.ObsidianErrorKind
import dev.balaji.moonrose.trainfree.obsidian.ObsidianExerciseEntry
import dev.balaji.moonrose.trainfree.obsidian.ObsidianSetEntry
import dev.balaji.moonrose.trainfree.obsidian.ObsidianVaultProvider
import dev.balaji.moonrose.trainfree.obsidian.ObsidianWorkoutSnapshot
import dev.balaji.moonrose.trainfree.obsidian.ObsidianWriteFailure
import dev.balaji.moonrose.trainfree.obsidian.ObsidianWriteResult
import dev.balaji.moonrose.trainfree.obsidian.ObsidianWriteSuccess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone

class ObsidianSyncManagerTest {

    private class FakeObsidianStore : ObsidianSyncStore {
        var settings = UserSettings()
        val snapshots = mutableMapOf<Long, ObsidianWorkoutSnapshot>()
        val records = mutableMapOf<Long, ObsidianSyncRecordEntity>()

        override suspend fun currentSettings(): UserSettings = settings

        override suspend fun loadCompletedSessionSnapshot(
            sessionId: Long,
            zone: TimeZone,
        ): ObsidianWorkoutSnapshot? = snapshots[sessionId]

        override suspend fun completedSessionIds(): List<Long> =
            snapshots.keys.sorted()

        override suspend fun findRecord(sessionId: Long): ObsidianSyncRecordEntity? =
            records[sessionId]

        override suspend fun allRecordedFileNames(): Set<String> =
            records.values.mapTo(HashSet()) { it.fileName.lowercase() }

        override suspend fun upsertRecord(record: ObsidianSyncRecordEntity) {
            records[record.sessionId] = record
        }

        override suspend fun setEnabled(enabled: Boolean) {
            settings = settings.copy(obsidianSyncEnabled = enabled)
        }

        override suspend fun setSubfolderPath(path: String) {
            settings = settings.copy(obsidianSubfolderPath = path)
        }

        override suspend fun setLastSyncedAt(millis: Long?) {
            settings = settings.copy(obsidianLastSyncedAt = millis)
        }

        override suspend fun setLastError(error: ObsidianErrorKind?) {
            settings = settings.copy(obsidianLastError = error)
        }
    }

    private class FakeObsidianProvider : ObsidianVaultProvider {
        var configured = true
        var folderName: String? = "MyVault"
        var cleared = false
        var nextFailure: ObsidianErrorKind? = null
        var failOnCallNumber: Int? = null
        var writeCount = 0
        val writtenFiles = mutableMapOf<Pair<List<String>, String>, String>()

        override suspend fun isFolderConfigured(): Boolean = configured

        override suspend fun configuredFolderName(): String? = folderName

        override suspend fun clearFolder() {
            cleared = true
            configured = false
            folderName = null
        }

        override suspend fun writeMarkdownFile(
            subfolderSegments: List<String>,
            fileName: String,
            content: String,
        ): ObsidianWriteResult {
            writeCount++
            val failure = nextFailure ?: if (failOnCallNumber == writeCount) ObsidianErrorKind.PERMISSION_DENIED else null
            if (failure != null) {
                return ObsidianWriteFailure(failure)
            }
            writtenFiles[subfolderSegments to fileName] = content
            return ObsidianWriteSuccess(syncedAtMillis = 10_000L + writeCount)
        }
    }

    private fun sampleSnapshot(
        sessionId: Long,
        title: String = "Push Day",
        dateIso: String = "2026-12-12",
    ) = ObsidianWorkoutSnapshot(
        sessionId = sessionId,
        title = title,
        performedAtMillis = 1_700_000_000_000L,
        completedAtMillis = 1_700_000_000_000L + 1_800_000L,
        dateIso = dateIso,
        programName = "PPL",
        routineName = "Push",
        displayUnit = WeightUnit.METRIC,
        exercises = listOf(
            ObsidianExerciseEntry(
                name = "Bench Press",
                exerciseType = ExerciseType.STRENGTH,
                bodyPart = "chest",
                sets = listOf(
                    ObsidianSetEntry(SetType.NORMAL, 80.0, WeightUnit.METRIC, 8, null, null),
                ),
            ),
        ),
    )

    @Test
    fun syncSessionExportsMarkdownAndOverwritesSameFileOnEdit() = runBlocking {
        val store = FakeObsidianStore().apply {
            settings = UserSettings(
                obsidianSyncEnabled = true,
                obsidianSubfolderPath = "Fitness/Workouts",
            )
            snapshots[1L] = sampleSnapshot(1L, title = "Push Day")
        }
        val provider = FakeObsidianProvider()
        val engine = ObsidianSyncEngine(store, { provider }, { TimeZone.UTC })

        val first = engine.syncSession(1L)
        assertIs<ObsidianWriteSuccess>(first)
        val key = listOf("Fitness", "Workouts") to "2026-12-12 - Push Day.md"
        assertTrue(key in provider.writtenFiles)
        assertEquals("2026-12-12 - Push Day.md", store.records[1L]?.fileName)
        assertEquals(10_001L, store.settings.obsidianLastSyncedAt)
        assertNull(store.settings.obsidianLastError)

        // Rename/edit session: must overwrite the tracked filename instead of creating a duplicate.
        store.snapshots[1L] = sampleSnapshot(1L, title = "Heavy Push")
        val second = engine.syncSession(1L)
        assertIs<ObsidianWriteSuccess>(second)
        assertEquals(1, provider.writtenFiles.size)
        assertTrue(provider.writtenFiles[key]!!.contains("# Heavy Push"))
    }

    @Test
    fun syncSessionDisambiguatesSameDayCollisions() = runBlocking {
        val store = FakeObsidianStore().apply {
            settings = UserSettings(obsidianSyncEnabled = true)
            snapshots[1L] = sampleSnapshot(1L, title = "Push Day")
            snapshots[2L] = sampleSnapshot(2L, title = "Push Day")
        }
        val provider = FakeObsidianProvider()
        val engine = ObsidianSyncEngine(store, { provider }, { TimeZone.UTC })

        assertIs<ObsidianWriteSuccess>(engine.syncSession(1L))
        assertIs<ObsidianWriteSuccess>(engine.syncSession(2L))

        assertEquals("2026-12-12 - Push Day.md", store.records[1L]?.fileName)
        assertEquals("2026-12-12 - Push Day (2).md", store.records[2L]?.fileName)
        assertEquals(2, provider.writtenFiles.size)
    }

    @Test
    fun syncSessionSkipsWhenDisabledOrIneligibleAndRecordsErrors() = runBlocking {
        val store = FakeObsidianStore().apply {
            settings = UserSettings(obsidianSyncEnabled = false)
            snapshots[1L] = sampleSnapshot(1L)
        }
        val provider = FakeObsidianProvider()
        val engine = ObsidianSyncEngine(store, { provider }, { TimeZone.UTC })

        assertNull(engine.syncSession(1L))
        assertEquals(0, provider.writeCount)

        // Invalid subfolder path is rejected without calling provider
        store.settings = store.settings.copy(
            obsidianSyncEnabled = true,
            obsidianSubfolderPath = "../escape",
        )
        val invalid = engine.syncSession(1L)
        assertIs<ObsidianWriteFailure>(invalid)
        assertEquals(ObsidianErrorKind.INVALID_PATH, invalid.kind)
        assertEquals(ObsidianErrorKind.INVALID_PATH, store.settings.obsidianLastError)
        assertEquals(0, provider.writeCount)

        // Revoked permission records error cleanly without throwing
        store.settings = store.settings.copy(obsidianSubfolderPath = "")
        provider.configured = false
        val denied = engine.syncSession(1L)
        assertIs<ObsidianWriteFailure>(denied)
        assertEquals(ObsidianErrorKind.PERMISSION_DENIED, denied.kind)
        assertEquals(ObsidianErrorKind.PERMISSION_DENIED, store.settings.obsidianLastError)
    }

    @Test
    fun backfillSyncsAllAndStopsEarlyOnPermissionDenied() = runBlocking {
        val store = FakeObsidianStore().apply {
            snapshots[1L] = sampleSnapshot(1L, title = "Workout A")
            snapshots[2L] = sampleSnapshot(2L, title = "Workout B")
            snapshots[3L] = sampleSnapshot(3L, title = "Workout C")
        }
        val provider = FakeObsidianProvider().apply {
            failOnCallNumber = 2
        }
        val engine = ObsidianSyncEngine(store, { provider }, { TimeZone.UTC })

        val progressCalls = mutableListOf<Pair<Int, Int>>()
        val result = engine.syncAllPastWorkouts { done, total -> progressCalls += done to total }

        assertEquals(1, result.syncedCount)
        assertEquals(3, result.totalCount)
        assertEquals(ObsidianErrorKind.PERMISSION_DENIED, result.error)
        assertEquals(ObsidianErrorKind.PERMISSION_DENIED, store.settings.obsidianLastError)
        assertEquals(listOf(1 to 3, 2 to 3), progressCalls)
    }

    @Test
    fun saveSubfolderEnableAndDisconnectUpdateSettingsCleanly() = runBlocking {
        val store = FakeObsidianStore()
        val provider = FakeObsidianProvider().apply { configured = false }
        val engine = ObsidianSyncEngine(store, { provider }, { TimeZone.UTC })

        assertEquals(ObsidianErrorKind.FOLDER_NOT_SELECTED, engine.setEnabled(true))
        assertFalse(store.settings.obsidianSyncEnabled)

        provider.configured = true
        assertNull(engine.setEnabled(true))
        assertTrue(store.settings.obsidianSyncEnabled)

        assertEquals(ObsidianErrorKind.INVALID_PATH, engine.saveSubfolderPath("bad/../path"))
        assertNull(engine.saveSubfolderPath(" /Fitness\\Logs/ "))
        assertEquals("Fitness/Logs", store.settings.obsidianSubfolderPath)

        engine.disconnect()
        assertTrue(provider.cleared)
        assertFalse(store.settings.obsidianSyncEnabled)
        assertNull(store.settings.obsidianLastError)
        assertNull(store.settings.obsidianLastSyncedAt)
    }

    @Test
    fun obsidianSettingsAreMarkedDeviceLocal() {
        assertTrue(OBSIDIAN_SYNC_SETTING_KEYS.all { it in DEVICE_LOCAL_SETTING_KEYS })
    }
}

package dev.balaji.moonrose.trainfree.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID

class ProgramUsageStatsDbTest {
    private val dbPath = NSTemporaryDirectory() + "program-usage-stats-${NSUUID().UUIDString}.db"

    @OptIn(ExperimentalForeignApi::class)
    @AfterTest
    fun tearDown() {
        val fm = NSFileManager.defaultManager
        listOf(dbPath, "$dbPath-wal", "$dbPath-shm").forEach { path ->
            if (fm.fileExistsAtPath(path)) {
                fm.removeItemAtPath(path, null)
            }
        }
    }

    private fun openTestDb(): AppDatabase =
        Room.databaseBuilder<AppDatabase>(name = dbPath)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.Default)
            .build()

    @Test
    fun observeWorkoutStatsByRoutineCountsCompletedRoutineSessionsAndUpdatesReactively() = runBlocking {
        val db = openTestDb()
        try {
            val now = 1_000L
            db.profileDao().upsert(
                ProfileEntity(
                    id = PROFILE_ID,
                    age = 30,
                    gender = "male",
                    weight = 80.0,
                    height = 180.0,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            val programId = db.programDao().insert(
                ProgramEntity(profileId = PROFILE_ID, name = "Split", createdAt = now, updatedAt = now),
            )
            val routineA = db.routineDao().insert(
                RoutineEntity(programId = programId, name = "Day A", position = 1, createdAt = now, updatedAt = now),
            )
            val routineB = db.routineDao().insert(
                RoutineEntity(programId = programId, name = "Day B", position = 2, createdAt = now, updatedAt = now),
            )

            // Completed sessions for routine A.
            val s1 = db.workoutSessionDao().insert(
                WorkoutSessionEntity(
                    profileId = PROFILE_ID,
                    routineId = routineA,
                    performedAt = 100_000L,
                    completedAt = 101_000L,
                    title = "Day A",
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            val s2 = db.workoutSessionDao().insert(
                WorkoutSessionEntity(
                    profileId = PROFILE_ID,
                    routineId = routineA,
                    performedAt = 250_000L,
                    completedAt = 251_000L,
                    title = "Day A",
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            // In-progress session for routine B (must be ignored).
            db.workoutSessionDao().insert(
                WorkoutSessionEntity(
                    profileId = PROFILE_ID,
                    routineId = routineB,
                    performedAt = 300_000L,
                    completedAt = null,
                    title = "Day B",
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            // Empty workout with null routine_id (must be ignored).
            db.workoutSessionDao().insert(
                WorkoutSessionEntity(
                    profileId = PROFILE_ID,
                    routineId = null,
                    performedAt = 400_000L,
                    completedAt = 401_000L,
                    title = "Empty",
                    createdAt = now,
                    updatedAt = now,
                ),
            )

            val initial = db.workoutSessionDao().observeWorkoutStatsByRoutine(PROFILE_ID).first()
            assertEquals(
                listOf(RoutineWorkoutStatsRow(routineId = routineA, workoutCount = 2, lastPerformedAt = 250_000L)),
                initial,
            )

            // Delete the newer session for routine A and confirm the flow reflects the remaining one.
            db.workoutSessionDao().delete(s2)
            val afterDeleteLatest = db.workoutSessionDao().observeWorkoutStatsByRoutine(PROFILE_ID).first()
            assertEquals(
                listOf(RoutineWorkoutStatsRow(routineId = routineA, workoutCount = 1, lastPerformedAt = 100_000L)),
                afterDeleteLatest,
            )

            // Delete the remaining session and confirm no stats rows remain.
            db.workoutSessionDao().delete(s1)
            val afterDeleteAll = db.workoutSessionDao().observeWorkoutStatsByRoutine(PROFILE_ID).first()
            assertTrue(afterDeleteAll.isEmpty())
        } finally {
            db.close()
        }
    }
}

package dev.balaji.moonrose.trainfree.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.WeightUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID

/**
 * Reconstructs a real v22 database from the exported schema SQL, runs
 * [MIGRATION_22_23] with destructive fallback disabled, and verifies Room's
 * schema validation plus `superset_group` defaults and persistence on both
 * `work_sets` and `workout_session_details`.
 */
class Migration22To23Test {
    private val dbPath = NSTemporaryDirectory() + "migration-22-23-${NSUUID().UUIDString}.db"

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

    @Test
    fun migratesV22DatabaseToV23PreservesExistingRowsAndPersistsSupersetGroup() {
        seedV22Database()

        val db = Room.databaseBuilder<AppDatabase>(name = dbPath)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.Default)
            .addMigrations(*ALL_MIGRATIONS)
            .build()

        try {
            runBlocking {
                val existingWorkSets = db.workSetDao().getForRoutine(10L)
                assertEquals(1, existingWorkSets.size)
                assertNull(existingWorkSets[0].supersetGroup)

                val existingDetails = db.workoutSessionDetailDao().getForSession(100L)
                assertEquals(1, existingDetails.size)
                assertNull(existingDetails[0].supersetGroup)

                db.workSetDao().insert(
                    WorkSetEntity(
                        routineId = 10L,
                        exerciseId = 2L,
                        position = 2,
                        createdAt = 2_000L,
                        updatedAt = 2_000L,
                        supersetGroup = 1,
                    ),
                )
                val migratedWorkSets = db.workSetDao().getForRoutine(10L)
                assertEquals(2, migratedWorkSets.size)
                assertEquals(1, migratedWorkSets[1].supersetGroup)

                db.workoutSessionDetailDao().insert(
                    WorkoutSessionDetailEntity(
                        workoutSessionId = 100L,
                        workSetDetailId = null,
                        exerciseId = 2L,
                        position = 2,
                        targetWeight = null,
                        targetReps = 10,
                        targetDuration = null,
                        targetDistance = null,
                        actualWeight = 50.0,
                        actualReps = 10,
                        actualDuration = null,
                        actualDistance = null,
                        setType = SetType.NORMAL,
                        weightUnit = WeightUnit.METRIC,
                        completed = true,
                        createdAt = 2_000L,
                        updatedAt = 2_000L,
                        supersetGroup = 1,
                    ),
                )
                val migratedDetails = db.workoutSessionDetailDao().getForSession(100L)
                assertEquals(2, migratedDetails.size)
                assertEquals(1, migratedDetails[1].supersetGroup)
            }
        } finally {
            db.close()
        }
    }

    private fun seedV22Database() {
        val connection = BundledSQLiteDriver().open(dbPath)
        try {
            listOf(
                "CREATE TABLE IF NOT EXISTS `profile` (`id` INTEGER NOT NULL, `age` INTEGER, `gender` TEXT, `weight` REAL, `height` REAL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                "CREATE TABLE IF NOT EXISTS `exercises` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `exercise_type` TEXT, `body_part` TEXT, `other_body_parts` TEXT, `equipment` TEXT, `builtin` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)",
                "CREATE TABLE IF NOT EXISTS `programs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profile_id` INTEGER NOT NULL, `name` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, FOREIGN KEY(`profile_id`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE TABLE IF NOT EXISTS `routines` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `program_id` INTEGER NOT NULL, `name` TEXT NOT NULL, `position` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, FOREIGN KEY(`program_id`) REFERENCES `programs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE TABLE IF NOT EXISTS `work_sets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `routine_id` INTEGER NOT NULL, `exercise_id` INTEGER NOT NULL, `position` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, FOREIGN KEY(`routine_id`) REFERENCES `routines`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`exercise_id`) REFERENCES `exercises`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
                "CREATE TABLE IF NOT EXISTS `work_set_details` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `work_set_id` INTEGER NOT NULL, `position` INTEGER NOT NULL, `target_weight` REAL, `target_reps` INTEGER, `target_duration` INTEGER, `target_distance` REAL, `set_type` TEXT NOT NULL DEFAULT 'normal', `weight_unit` TEXT NOT NULL DEFAULT 'metric', `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, FOREIGN KEY(`work_set_id`) REFERENCES `work_sets`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE TABLE IF NOT EXISTS `workout_sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profile_id` INTEGER NOT NULL, `routine_id` INTEGER, `performed_at` INTEGER NOT NULL, `completed_at` INTEGER, `title` TEXT NOT NULL DEFAULT '', `test_data` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, FOREIGN KEY(`profile_id`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`routine_id`) REFERENCES `routines`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
                "CREATE TABLE IF NOT EXISTS `workout_session_details` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `workout_session_id` INTEGER NOT NULL, `work_set_detail_id` INTEGER, `exercise_id` INTEGER NOT NULL, `position` INTEGER NOT NULL, `target_weight` REAL, `target_reps` INTEGER, `target_duration` INTEGER, `target_distance` REAL, `actual_weight` REAL, `actual_reps` INTEGER, `actual_duration` INTEGER, `actual_distance` REAL, `set_type` TEXT NOT NULL DEFAULT 'normal', `weight_unit` TEXT NOT NULL DEFAULT 'metric', `completed` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, FOREIGN KEY(`workout_session_id`) REFERENCES `workout_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`work_set_detail_id`) REFERENCES `work_set_details`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , FOREIGN KEY(`exercise_id`) REFERENCES `exercises`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
                "CREATE TABLE IF NOT EXISTS `user_settings` (`key` TEXT NOT NULL, `value` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`key`))",
                "CREATE TABLE IF NOT EXISTS `body_metrics` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profile_id` INTEGER NOT NULL, `weight` REAL NOT NULL, `weight_unit` TEXT NOT NULL DEFAULT 'metric', `logged_at` INTEGER NOT NULL, `external_id` TEXT, `test_data` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, FOREIGN KEY(`profile_id`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE TABLE IF NOT EXISTS `ai_insight_cache` (`card_id` TEXT NOT NULL, `stats_hash` TEXT NOT NULL, `text` TEXT NOT NULL, `generated_at` INTEGER NOT NULL, PRIMARY KEY(`card_id`))",
                "CREATE TABLE IF NOT EXISTS `journal_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profile_id` INTEGER NOT NULL, `epoch_day` INTEGER NOT NULL, `content` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, FOREIGN KEY(`profile_id`) REFERENCES `profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE TABLE IF NOT EXISTS `markdown_sync_records` (`session_id` INTEGER NOT NULL, `file_name` TEXT NOT NULL, `last_synced_at` INTEGER NOT NULL, PRIMARY KEY(`session_id`), FOREIGN KEY(`session_id`) REFERENCES `workout_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_exercises_name` ON `exercises` (`name`)",
                "CREATE INDEX IF NOT EXISTS `index_programs_profile_id` ON `programs` (`profile_id`)",
                "CREATE INDEX IF NOT EXISTS `index_routines_program_id` ON `routines` (`program_id`)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_routines_program_id_position` ON `routines` (`program_id`, `position`)",
                "CREATE INDEX IF NOT EXISTS `index_work_sets_routine_id` ON `work_sets` (`routine_id`)",
                "CREATE INDEX IF NOT EXISTS `index_work_sets_exercise_id` ON `work_sets` (`exercise_id`)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_work_sets_routine_id_position` ON `work_sets` (`routine_id`, `position`)",
                "CREATE INDEX IF NOT EXISTS `index_work_set_details_work_set_id` ON `work_set_details` (`work_set_id`)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_work_set_details_work_set_id_position` ON `work_set_details` (`work_set_id`, `position`)",
                "CREATE INDEX IF NOT EXISTS `index_workout_sessions_routine_id` ON `workout_sessions` (`routine_id`)",
                "CREATE INDEX IF NOT EXISTS `index_workout_sessions_profile_id_performed_at` ON `workout_sessions` (`profile_id`, `performed_at`)",
                "CREATE INDEX IF NOT EXISTS `index_workout_session_details_work_set_detail_id` ON `workout_session_details` (`work_set_detail_id`)",
                "CREATE INDEX IF NOT EXISTS `index_workout_session_details_exercise_id` ON `workout_session_details` (`exercise_id`)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_workout_session_details_workout_session_id_position` ON `workout_session_details` (`workout_session_id`, `position`)",
                "CREATE INDEX IF NOT EXISTS `index_body_metrics_profile_id_logged_at` ON `body_metrics` (`profile_id`, `logged_at`)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_body_metrics_external_id` ON `body_metrics` (`external_id`)",
                "CREATE INDEX IF NOT EXISTS `index_journal_entries_profile_id` ON `journal_entries` (`profile_id`)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_journal_entries_profile_id_epoch_day` ON `journal_entries` (`profile_id`, `epoch_day`)",
                "INSERT INTO `profile` (`id`, `age`, `gender`, `weight`, `height`, `created_at`, `updated_at`) VALUES (1, 30, 'male', 82.5, 178.0, 1000, 1000)",
                "INSERT INTO `exercises` (`id`, `name`, `exercise_type`, `body_part`, `other_body_parts`, `equipment`, `builtin`, `created_at`, `updated_at`) VALUES (1, 'Squat', 'strength', 'legs', NULL, 'barbell', 1, 1000, 1000)",
                "INSERT INTO `exercises` (`id`, `name`, `exercise_type`, `body_part`, `other_body_parts`, `equipment`, `builtin`, `created_at`, `updated_at`) VALUES (2, 'Bench Press', 'strength', 'chest', NULL, 'barbell', 1, 1000, 1000)",
                "INSERT INTO `programs` (`id`, `profile_id`, `name`, `created_at`, `updated_at`) VALUES (1, 1, 'PPL', 1000, 1000)",
                "INSERT INTO `routines` (`id`, `program_id`, `name`, `position`, `created_at`, `updated_at`) VALUES (10, 1, 'Push', 1, 1000, 1000)",
                "INSERT INTO `work_sets` (`id`, `routine_id`, `exercise_id`, `position`, `created_at`, `updated_at`) VALUES (1, 10, 1, 1, 1000, 1000)",
                "INSERT INTO `workout_sessions` (`id`, `profile_id`, `routine_id`, `performed_at`, `completed_at`, `title`, `test_data`, `created_at`, `updated_at`) VALUES (100, 1, 10, 1000, 2000, 'Push Day', 0, 1000, 2000)",
                "INSERT INTO `workout_session_details` (`id`, `workout_session_id`, `work_set_detail_id`, `exercise_id`, `position`, `target_weight`, `target_reps`, `target_duration`, `target_distance`, `actual_weight`, `actual_reps`, `actual_duration`, `actual_distance`, `set_type`, `weight_unit`, `completed`, `created_at`, `updated_at`) VALUES (1, 100, NULL, 1, 1, NULL, 5, NULL, NULL, 60.0, 5, NULL, NULL, 'normal', 'metric', 1, 1000, 2000)",
                "PRAGMA user_version = 22",
            ).forEach { connection.execSQL(it) }
        } finally {
            connection.close()
        }
    }
}

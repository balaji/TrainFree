package dev.balaji.moonrose.trainfree.db

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.TypeConverters

@Database(
    entities = [
        ProfileEntity::class,
        ExerciseEntity::class,
        ProgramEntity::class,
        RoutineEntity::class,
        WorkSetEntity::class,
        WorkSetDetailEntity::class,
        WorkoutSessionEntity::class,
        WorkoutSessionDetailEntity::class,
        UserSettingEntity::class,
        BodyMetricEntity::class,
        AiInsightCacheEntity::class,
        JournalEntryEntity::class,
        ObsidianSyncRecordEntity::class,
    ],
    version = 22,
    exportSchema = true,
)
@TypeConverters(Converters::class)
@ConstructedBy(AppDatabaseConstructor::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao
    abstract fun programDao(): ProgramDao
    abstract fun routineDao(): RoutineDao
    abstract fun exerciseDao(): ExerciseDao
    abstract fun workSetDao(): WorkSetDao
    abstract fun workSetDetailDao(): WorkSetDetailDao
    abstract fun workoutSessionDao(): WorkoutSessionDao
    abstract fun workoutSessionDetailDao(): WorkoutSessionDetailDao
    abstract fun userSettingDao(): UserSettingDao
    abstract fun bodyMetricDao(): BodyMetricDao
    abstract fun aiInsightCacheDao(): AiInsightCacheDao
    abstract fun journalEntryDao(): JournalEntryDao
    abstract fun obsidianSyncRecordDao(): ObsidianSyncRecordDao
}

// Room's KSP processor generates the per-platform actuals.
@Suppress("KotlinNoActualForExpect", "EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA")
expect object AppDatabaseConstructor : RoomDatabaseConstructor<AppDatabase> {
    override fun initialize(): AppDatabase
}

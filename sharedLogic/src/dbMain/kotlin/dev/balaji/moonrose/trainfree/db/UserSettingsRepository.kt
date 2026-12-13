package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.backup.DriveErrorKind
import dev.balaji.moonrose.trainfree.calendar.WeekStart
import dev.balaji.moonrose.trainfree.insights.BmiClassification
import dev.balaji.moonrose.trainfree.insights.BmiFormula
import dev.balaji.moonrose.trainfree.insights.OneRmFormula
import dev.balaji.moonrose.trainfree.obsidian.ObsidianErrorKind
import dev.balaji.moonrose.trainfree.model.AppFont
import dev.balaji.moonrose.trainfree.model.AppFontSize
import dev.balaji.moonrose.trainfree.model.Appearance
import dev.balaji.moonrose.trainfree.model.DEFAULT_REST_TIMER_SECONDS
import dev.balaji.moonrose.trainfree.model.ProgressionCardConfig
import dev.balaji.moonrose.trainfree.model.RestTimerSound
import dev.balaji.moonrose.trainfree.model.UserSettings
import dev.balaji.moonrose.trainfree.model.WeightUnit
import dev.balaji.moonrose.trainfree.model.clampRestTimerSeconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal const val SETTING_WEEK_START = "week_start"
internal const val SETTING_APPEARANCE = "appearance"
internal const val SETTING_WEIGHT_UNIT = "weight_unit"
internal const val SETTING_NOTIFICATIONS_ENABLED = "notifications_enabled"
internal const val SETTING_EXACT_ALARM_PROMPTED = "exact_alarm_prompted"
internal const val SETTING_HEALTH_SYNC_WORKOUTS = "health_sync_workouts"
internal const val SETTING_HEALTH_SYNC_WEIGHT = "health_sync_weight"
internal const val SETTING_HEALTH_LAST_WEIGHT_SYNC = "health_last_weight_sync_at"
internal const val SETTING_REST_TIMER_DURATION = "rest_timer_duration_seconds"
internal const val SETTING_REST_TIMER_SOUND = "rest_timer_sound"
internal const val SETTING_APP_FONT = "app_font"
internal const val SETTING_APP_FONT_SIZE = "app_font_size"
internal const val SETTING_ONE_RM_FORMULA = "one_rm_formula"
internal const val SETTING_BMI_FORMULA = "bmi_formula"
internal const val SETTING_BMI_CLASSIFICATION = "bmi_classification"
internal const val SETTING_PROGRESSION_CARDS = "progression_cards"
internal const val SETTING_BARBELL_BAR_WEIGHTS = "barbell_bar_weights"
internal const val SETTING_AI_CONTENT_REPORTS = "ai_content_reports"

// Device-local Google Drive sync state. Never exported into backup files and
// preserved across restores (see BackupRepository).
internal const val SETTING_GOOGLE_DRIVE_SYNC_ENABLED = "google_drive_sync_enabled"
internal const val SETTING_GOOGLE_DRIVE_ACCOUNT_EMAIL = "google_drive_account_email"
internal const val SETTING_GOOGLE_DRIVE_FILE_ID = "google_drive_file_id"
internal const val SETTING_GOOGLE_DRIVE_LAST_SYNCED_AT = "google_drive_last_synced_at"
internal const val SETTING_GOOGLE_DRIVE_PENDING_SYNC = "google_drive_pending_sync"
internal const val SETTING_GOOGLE_DRIVE_LAST_ERROR = "google_drive_last_error"

internal val GOOGLE_DRIVE_SETTING_KEYS: Set<String> = setOf(
    SETTING_GOOGLE_DRIVE_SYNC_ENABLED,
    SETTING_GOOGLE_DRIVE_ACCOUNT_EMAIL,
    SETTING_GOOGLE_DRIVE_FILE_ID,
    SETTING_GOOGLE_DRIVE_LAST_SYNCED_AT,
    SETTING_GOOGLE_DRIVE_PENDING_SYNC,
    SETTING_GOOGLE_DRIVE_LAST_ERROR,
)

// Device-local Health Sync state. Never exported into backup files and
// preserved across restores (see BackupRepository).
internal val HEALTH_SYNC_SETTING_KEYS: Set<String> = setOf(
    SETTING_HEALTH_SYNC_WORKOUTS,
    SETTING_HEALTH_SYNC_WEIGHT,
    SETTING_HEALTH_LAST_WEIGHT_SYNC,
)

// Device-local Obsidian sync state. Never exported into backup files and
// preserved across restores (see BackupRepository).
internal const val SETTING_OBSIDIAN_SYNC_ENABLED = "obsidian_sync_enabled"
internal const val SETTING_OBSIDIAN_SUBFOLDER_PATH = "obsidian_subfolder_path"
internal const val SETTING_OBSIDIAN_LAST_SYNCED_AT = "obsidian_last_synced_at"
internal const val SETTING_OBSIDIAN_LAST_ERROR = "obsidian_last_error"

internal val OBSIDIAN_SYNC_SETTING_KEYS: Set<String> = setOf(
    SETTING_OBSIDIAN_SYNC_ENABLED,
    SETTING_OBSIDIAN_SUBFOLDER_PATH,
    SETTING_OBSIDIAN_LAST_SYNCED_AT,
    SETTING_OBSIDIAN_LAST_ERROR,
)

internal val DEVICE_LOCAL_SETTING_KEYS: Set<String> =
    GOOGLE_DRIVE_SETTING_KEYS + HEALTH_SYNC_SETTING_KEYS + OBSIDIAN_SYNC_SETTING_KEYS

internal const val MAX_PROGRESSION_CARDS = 3
internal const val MAX_PROGRESSION_EXERCISES = 3

/** Separators for the progression-cards value: untypeable, so safe in exercise names. */
private const val CARD_SEPARATOR = '\u001E'
private const val FIELD_SEPARATOR = '\u001F'
private const val AXIS_PCT = "pct"
private const val AXIS_ABS = "abs"

object UserSettingsRepository {
    val settings: Flow<UserSettings> =
        AppDb.db.userSettingDao().observeAll().map { it.toUserSettings() }

    suspend fun setWeekStart(weekStart: WeekStart) = set(SETTING_WEEK_START, weekStart.value)

    suspend fun setAppearance(appearance: Appearance) = set(SETTING_APPEARANCE, appearance.value)

    suspend fun setWeightUnit(weightUnit: WeightUnit) = set(SETTING_WEIGHT_UNIT, weightUnit.value)

    suspend fun setNotificationsEnabled(enabled: Boolean) =
        set(SETTING_NOTIFICATIONS_ENABLED, enabled.toString())

    suspend fun setExactAlarmPrompted(prompted: Boolean) =
        set(SETTING_EXACT_ALARM_PROMPTED, prompted.toString())

    suspend fun setHealthSyncWorkouts(enabled: Boolean) {
        set(SETTING_HEALTH_SYNC_WORKOUTS, enabled.toString())
        if (enabled) {
            HealthSyncManager.syncWorkoutsToHealth()
        }
    }

    suspend fun setHealthSyncWeight(enabled: Boolean) =
        set(SETTING_HEALTH_SYNC_WEIGHT, enabled.toString())

    suspend fun lastHealthWeightSyncAt(): Long? =
        AppDb.db.userSettingDao().find(SETTING_HEALTH_LAST_WEIGHT_SYNC)?.value?.toLongOrNull()

    suspend fun setLastHealthWeightSyncAt(millis: Long) =
        set(SETTING_HEALTH_LAST_WEIGHT_SYNC, millis.toString())

    suspend fun setRestTimerDurationSeconds(seconds: Int) =
        set(SETTING_REST_TIMER_DURATION, clampRestTimerSeconds(seconds).toString())

    suspend fun setRestTimerSound(sound: RestTimerSound) =
        set(SETTING_REST_TIMER_SOUND, sound.value)

    suspend fun setAppFont(font: AppFont) = set(SETTING_APP_FONT, font.value)

    suspend fun setAppFontSize(size: AppFontSize) = set(SETTING_APP_FONT_SIZE, size.value)

    suspend fun setOneRmFormula(formula: OneRmFormula) = set(SETTING_ONE_RM_FORMULA, formula.value)

    suspend fun setBmiFormula(formula: BmiFormula) = set(SETTING_BMI_FORMULA, formula.value)

    suspend fun setBmiClassification(classification: BmiClassification) =
        set(SETTING_BMI_CLASSIFICATION, classification.value)

    suspend fun setProgressionCards(configs: List<ProgressionCardConfig>) =
        set(SETTING_PROGRESSION_CARDS, encodeProgressionCards(configs))

    /**
     * Last bar weight the user picked on the plate keyboard for [exerciseId],
     * or null if never chosen. Keyed by unit too, so a remembered 20 kg is
     * never read back as 20 lb.
     */
    suspend fun barWeightFor(exerciseId: Long, unit: WeightUnit): Double? =
        decodeBarWeights(AppDb.db.userSettingDao().find(SETTING_BARBELL_BAR_WEIGHTS)?.value)[
            BarWeightKey(exerciseId, unit),
        ]

    suspend fun setBarWeight(exerciseId: Long, unit: WeightUnit, weight: Double) {
        val current = decodeBarWeights(AppDb.db.userSettingDao().find(SETTING_BARBELL_BAR_WEIGHTS)?.value)
        val updated = current + (BarWeightKey(exerciseId, unit) to weight)
        set(SETTING_BARBELL_BAR_WEIGHTS, encodeBarWeights(updated))
    }

    suspend fun setObsidianSyncEnabled(enabled: Boolean) =
        set(SETTING_OBSIDIAN_SYNC_ENABLED, enabled.toString())

    suspend fun setObsidianSubfolderPath(path: String) =
        set(SETTING_OBSIDIAN_SUBFOLDER_PATH, path)

    suspend fun setObsidianLastSyncedAt(millis: Long?) =
        set(SETTING_OBSIDIAN_LAST_SYNCED_AT, millis?.toString() ?: "")

    suspend fun setObsidianLastError(error: ObsidianErrorKind?) =
        set(SETTING_OBSIDIAN_LAST_ERROR, error?.value ?: "")

    private suspend fun set(key: String, value: String) {
        val now = nowMillis()
        val existing = AppDb.db.userSettingDao().find(key)
        AppDb.db.userSettingDao().upsert(
            UserSettingEntity(
                key = key,
                value = value,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            ),
        )
    }
}

// Internal (not private) so AppDatabaseTest can exercise the mapping.
internal fun List<UserSettingEntity>.toUserSettings(): UserSettings {
    val byKey = associate { it.key to it.value }
    return UserSettings(
        weekStart = WeekStart.fromValue(byKey[SETTING_WEEK_START]),
        appearance = Appearance.fromValue(byKey[SETTING_APPEARANCE]),
        weightUnit = WeightUnit.fromValue(byKey[SETTING_WEIGHT_UNIT]),
        oneRmFormula = OneRmFormula.fromValue(byKey[SETTING_ONE_RM_FORMULA]),
        bmiFormula = BmiFormula.fromValue(byKey[SETTING_BMI_FORMULA]),
        bmiClassification = BmiClassification.fromValue(byKey[SETTING_BMI_CLASSIFICATION]),
        notificationsEnabled = byKey[SETTING_NOTIFICATIONS_ENABLED].toBoolean(),
        exactAlarmPrompted = byKey[SETTING_EXACT_ALARM_PROMPTED].toBoolean(),
        healthSyncWorkouts = byKey[SETTING_HEALTH_SYNC_WORKOUTS].toBoolean(),
        healthSyncWeight = byKey[SETTING_HEALTH_SYNC_WEIGHT].toBoolean(),
        restTimerDurationSeconds = byKey[SETTING_REST_TIMER_DURATION]?.toIntOrNull()
            ?.let(::clampRestTimerSeconds)
            ?: DEFAULT_REST_TIMER_SECONDS,
        restTimerSound = RestTimerSound.fromValue(byKey[SETTING_REST_TIMER_SOUND]),
        appFont = AppFont.fromValue(byKey[SETTING_APP_FONT]),
        appFontSize = AppFontSize.fromValue(byKey[SETTING_APP_FONT_SIZE]),
        progressionCards = decodeProgressionCards(byKey[SETTING_PROGRESSION_CARDS]),
        googleDriveSyncEnabled = byKey[SETTING_GOOGLE_DRIVE_SYNC_ENABLED].toBoolean(),
        googleDriveAccountEmail = byKey[SETTING_GOOGLE_DRIVE_ACCOUNT_EMAIL]?.takeIf { it.isNotBlank() },
        googleDriveLastSyncedAt = byKey[SETTING_GOOGLE_DRIVE_LAST_SYNCED_AT]?.toLongOrNull(),
        googleDrivePendingSync = byKey[SETTING_GOOGLE_DRIVE_PENDING_SYNC].toBoolean(),
        googleDriveLastError = DriveErrorKind.fromValue(byKey[SETTING_GOOGLE_DRIVE_LAST_ERROR]),
        obsidianSyncEnabled = byKey[SETTING_OBSIDIAN_SYNC_ENABLED].toBoolean(),
        obsidianSubfolderPath = byKey[SETTING_OBSIDIAN_SUBFOLDER_PATH] ?: "",
        obsidianLastSyncedAt = byKey[SETTING_OBSIDIAN_LAST_SYNCED_AT]?.toLongOrNull(),
        obsidianLastError = ObsidianErrorKind.fromValue(byKey[SETTING_OBSIDIAN_LAST_ERROR]),
    )
}

internal fun encodeProgressionCards(configs: List<ProgressionCardConfig>): String =
    configs
        .filter { it.exercises.isNotEmpty() }
        .take(MAX_PROGRESSION_CARDS)
        .joinToString(CARD_SEPARATOR.toString()) { config ->
            val axis = if (config.showPctChange) AXIS_PCT else AXIS_ABS
            (listOf(axis) + config.exercises.take(MAX_PROGRESSION_EXERCISES))
                .joinToString(FIELD_SEPARATOR.toString())
        }

internal data class BarWeightKey(val exerciseId: Long, val unit: WeightUnit)

internal fun encodeBarWeights(weights: Map<BarWeightKey, Double>): String =
    weights.entries.joinToString(CARD_SEPARATOR.toString()) { (key, weight) ->
        listOf(key.exerciseId.toString(), key.unit.value, weight.toString())
            .joinToString(FIELD_SEPARATOR.toString())
    }

/** Lenient decode: malformed records are dropped. */
internal fun decodeBarWeights(value: String?): Map<BarWeightKey, Double> {
    if (value.isNullOrEmpty()) return emptyMap()
    return value.split(CARD_SEPARATOR)
        .mapNotNull { encoded ->
            val fields = encoded.split(FIELD_SEPARATOR)
            if (fields.size != 3) return@mapNotNull null
            val exerciseId = fields[0].toLongOrNull() ?: return@mapNotNull null
            val unit = WeightUnit.entries.firstOrNull { it.value == fields[1] } ?: return@mapNotNull null
            val weight = fields[2].toDoubleOrNull() ?: return@mapNotNull null
            BarWeightKey(exerciseId, unit) to weight
        }
        .toMap()
}

/** Lenient decode: cards without exercises are dropped, caps enforced. */
internal fun decodeProgressionCards(value: String?): List<ProgressionCardConfig> {
    if (value.isNullOrEmpty()) return emptyList()
    return value.split(CARD_SEPARATOR)
        .mapNotNull { encoded ->
            val fields = encoded.split(FIELD_SEPARATOR)
            val exercises = fields.drop(1).filter { it.isNotBlank() }.take(MAX_PROGRESSION_EXERCISES)
            if (exercises.isEmpty()) return@mapNotNull null
            ProgressionCardConfig(exercises = exercises, showPctChange = fields.first() == AXIS_PCT)
        }
        .take(MAX_PROGRESSION_CARDS)
}

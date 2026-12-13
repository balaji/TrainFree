package dev.balaji.moonrose.trainfree.screens

import androidx.compose.runtime.Composable
import dev.balaji.moonrose.trainfree.backup.DriveErrorKind
import dev.balaji.moonrose.trainfree.calendar.WeekMath
import dev.balaji.moonrose.trainfree.chat.AiContentReportReason
import dev.balaji.moonrose.trainfree.chat.ChatMessage
import dev.balaji.moonrose.trainfree.chat.ChatSuggestedPrompt
import dev.balaji.moonrose.trainfree.db.BackupError
import dev.balaji.moonrose.trainfree.db.BackupNotice
import dev.balaji.moonrose.trainfree.db.DriveBackupNotice
import dev.balaji.moonrose.trainfree.db.MAX_AGE
import dev.balaji.moonrose.trainfree.db.MIN_AGE
import dev.balaji.moonrose.trainfree.db.ObsidianSyncNotice
import dev.balaji.moonrose.trainfree.db.driveSyncTimeParts
import dev.balaji.moonrose.trainfree.insights.BmiCategory
import dev.balaji.moonrose.trainfree.insights.BmiClassification
import dev.balaji.moonrose.trainfree.insights.BmiFormula
import dev.balaji.moonrose.trainfree.insights.InsightCard
import dev.balaji.moonrose.trainfree.insights.InsightMath
import dev.balaji.moonrose.trainfree.insights.OneRmFormula
import dev.balaji.moonrose.trainfree.model.AppFont
import dev.balaji.moonrose.trainfree.model.AppFontSize
import dev.balaji.moonrose.trainfree.model.HeightConversion
import dev.balaji.moonrose.trainfree.model.RestTimerSound
import dev.balaji.moonrose.trainfree.model.SampleProgram
import dev.balaji.moonrose.trainfree.model.SampleRoutine
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.WeightUnit
import dev.balaji.moonrose.trainfree.obsidian.ObsidianErrorKind
import org.jetbrains.compose.resources.stringResource
import dev.balaji.moonrose.trainfree.sharedui.resources.*

/*
 * Localized rendering of the language-neutral keys, enums, and structured
 * data that sharedLogic produces. sharedLogic never emits display text (see
 * e.g. InsightCard, SampleProgram); this file is where the
 * Compose UI turns those keys into strings. The iOS SwiftUI
 * shell keeps its own equivalent of these mappings.
 */

@Composable
internal fun weightUnitLabel(unit: WeightUnit): String = stringResource(
    when (unit) {
        WeightUnit.METRIC -> Res.string.unit_kg
        WeightUnit.IMPERIAL -> Res.string.unit_lb
    },
)

@Composable
internal fun distanceUnitLabel(unit: WeightUnit): String = stringResource(
    when (unit) {
        WeightUnit.METRIC -> Res.string.unit_km
        WeightUnit.IMPERIAL -> Res.string.unit_mi
    },
)

@Composable
internal fun restTimerSoundLabel(sound: RestTimerSound): String = stringResource(
    when (sound) {
        RestTimerSound.NONE -> Res.string.rest_sound_none
        RestTimerSound.DEFAULT -> Res.string.rest_sound_default
        RestTimerSound.PROXIMA -> Res.string.rest_sound_proxima
        RestTimerSound.MIRA -> Res.string.rest_sound_mira
        RestTimerSound.ANTARES -> Res.string.rest_sound_antares
        RestTimerSound.ALTAIR -> Res.string.rest_sound_altair
        RestTimerSound.DENEB -> Res.string.rest_sound_deneb
    },
)

@Composable
internal fun appFontLabel(font: AppFont): String = stringResource(
    when (font) {
        AppFont.SYSTEM_UI -> Res.string.font_system_ui
        AppFont.GOOGLE_SANS -> Res.string.font_google_sans
        AppFont.INTER -> Res.string.font_inter
    },
)

@Composable
internal fun appFontSizeLabel(size: AppFontSize): String = stringResource(
    when (size) {
        AppFontSize.DEFAULT -> Res.string.font_size_default
        AppFontSize.LARGER -> Res.string.font_size_larger
        AppFontSize.LARGEST -> Res.string.font_size_largest
    },
)

/** Stored kilograms rendered in the display unit: "82 kg" / "180.8 lb". */
@Composable
internal fun weightValueLabel(kg: Double, unit: WeightUnit): String = when (unit) {
    WeightUnit.METRIC -> stringResource(Res.string.weight_kg_value, InsightMath.formatNumber(kg))
    WeightUnit.IMPERIAL ->
        stringResource(Res.string.weight_lb_value, InsightMath.formatNumber(unit.fromKilograms(kg)))
}

/** Stored centimeters rendered in the display unit: "180 cm" / "5 ft 11 in". */
@Composable
internal fun heightValueLabel(cm: Double, unit: WeightUnit): String = when (unit) {
    WeightUnit.METRIC -> stringResource(Res.string.height_cm_value, InsightMath.formatNumber(cm))
    WeightUnit.IMPERIAL -> HeightConversion.cmToFeetInches(cm).let {
        stringResource(Res.string.height_ft_in_value, it.feet.toString(), it.inches.toString())
    }
}

@Composable
internal fun oneRmFormulaLabel(formula: OneRmFormula): String = stringResource(
    when (formula) {
        OneRmFormula.EPLEY -> Res.string.one_rm_formula_epley
        OneRmFormula.BRZYCKI -> Res.string.one_rm_formula_brzycki
        OneRmFormula.LOMBARDI -> Res.string.one_rm_formula_lombardi
        OneRmFormula.OCONNER -> Res.string.one_rm_formula_oconner
    },
)

@Composable
internal fun bmiCategoryLabel(category: BmiCategory): String = stringResource(
    when (category) {
        BmiCategory.UNDERWEIGHT -> Res.string.bmi_category_underweight
        BmiCategory.NORMAL -> Res.string.bmi_category_normal
        BmiCategory.OVERWEIGHT -> Res.string.bmi_category_overweight
        BmiCategory.OBESE -> Res.string.bmi_category_obese
    },
)

@Composable
internal fun bmiFormulaLabel(formula: BmiFormula): String = stringResource(
    when (formula) {
        BmiFormula.STANDARD -> Res.string.bmi_formula_standard
        BmiFormula.TREFETHEN -> Res.string.bmi_formula_trefethen
    },
)

@Composable
internal fun bmiClassificationLabel(classification: BmiClassification): String = stringResource(
    when (classification) {
        BmiClassification.WHO -> Res.string.bmi_classification_who
        BmiClassification.ASIAN_PACIFIC -> Res.string.bmi_classification_asian_pacific
    },
)

@Composable
internal fun bmiFormulaInfoText(formula: BmiFormula): String = stringResource(
    when (formula) {
        BmiFormula.STANDARD -> Res.string.bmi_info_standard
        BmiFormula.TREFETHEN -> Res.string.bmi_info_trefethen
    },
)

@Composable
internal fun bmiClassificationInfoText(classification: BmiClassification): String = stringResource(
    when (classification) {
        BmiClassification.WHO -> Res.string.bmi_info_who
        BmiClassification.ASIAN_PACIFIC -> Res.string.bmi_info_asian_pacific
    },
)

@Composable
internal fun oneRmInfoText(formula: OneRmFormula): String = stringResource(
    when (formula) {
        OneRmFormula.EPLEY -> Res.string.one_rm_info_epley
        OneRmFormula.BRZYCKI -> Res.string.one_rm_info_brzycki
        OneRmFormula.LOMBARDI -> Res.string.one_rm_info_lombardi
        OneRmFormula.OCONNER -> Res.string.one_rm_info_oconner
    },
)

/** Full name, for the set-type menu and the read-only day detail. */
@Composable
internal fun setTypeLabel(setType: SetType): String = stringResource(
    when (setType) {
        SetType.NORMAL -> Res.string.set_type_normal
        SetType.WARMUP -> Res.string.warm_up
        SetType.DROP -> Res.string.drop_set
    },
)

/**
 * The one-letter marker shown in place of a set number. NORMAL has none — it
 * keeps its working-set number — so callers supply that themselves.
 */
@Composable
internal fun setTypeMarker(setType: SetType): String? = when (setType) {
    SetType.NORMAL -> null
    SetType.WARMUP -> stringResource(Res.string.warmup_marker)
    SetType.DROP -> stringResource(Res.string.dropset_marker)
}

@Composable
internal fun monthAbbreviation(monthOfYear: Int): String = stringResource(
    when (monthOfYear) {
        1 -> Res.string.month_jan_short
        2 -> Res.string.month_feb_short
        3 -> Res.string.month_mar_short
        4 -> Res.string.month_apr_short
        5 -> Res.string.month_may_short
        6 -> Res.string.month_jun_short
        7 -> Res.string.month_jul_short
        8 -> Res.string.month_aug_short
        9 -> Res.string.month_sep_short
        10 -> Res.string.month_oct_short
        11 -> Res.string.month_nov_short
        else -> Res.string.month_dec_short
    },
)

@Composable
internal fun monthYearAbbreviation(monthOfYear: Int, year: Int): String {
    val shortYear = ((year % 100) + 100) % 100
    return stringResource(
        Res.string.month_year_short,
        monthAbbreviation(monthOfYear),
        shortYear.toString().padStart(2, '0'),
    )
}

/** e.g. "Jul 7, 2026". */
@Composable
internal fun formatDayTitle(epochDay: Long): String {
    val parts = WeekMath.dayParts(epochDay)
    return stringResource(
        Res.string.day_title,
        monthAbbreviation(parts.monthOfYear),
        parts.dayOfMonth.toString(),
        parts.year.toString(),
    )
}

@Composable
internal fun insightCardTitle(card: InsightCard): String = when (card.kind) {
    "volume" -> stringResource(Res.string.insight_title_volume)
    "frequency" -> stringResource(Res.string.insight_title_frequency)
    "body_weight" -> stringResource(Res.string.body_weight)
    // progression/plateau cards are titled by the exercise name, which is
    // user/catalog data shown verbatim.
    else -> card.exerciseName.orEmpty()
}

@Composable
internal fun insightHeadline(card: InsightCard, unitLabel: String): String {
    val args = card.headlineArgs
    return when (card.headlineKey) {
        InsightCard.HEADLINE_VOLUME_THIS_WEEK ->
            stringResource(Res.string.insight_volume_this_week, args[0], unitLabel)
        InsightCard.HEADLINE_STREAK_WEEKS -> stringResource(Res.string.insight_streak_weeks, args[0])
        InsightCard.HEADLINE_NO_STREAK -> stringResource(Res.string.insight_no_streak)
        InsightCard.HEADLINE_PLATEAU_AT -> stringResource(Res.string.insight_plateau_at, args[0], unitLabel)
        InsightCard.HEADLINE_EST_1RM -> stringResource(Res.string.insight_est_1rm, args[0], unitLabel)
        InsightCard.HEADLINE_LATEST_BODY_WEIGHT ->
            stringResource(Res.string.insight_latest_body_weight, args[0], unitLabel)
        // An unknown key means sharedLogic is newer than this UI; show the
        // bare values rather than nothing.
        else -> args.joinToString(" ")
    }
}

@Composable
internal fun insightDetail(card: InsightCard, unitLabel: String): String {
    val args = card.detailArgs
    return when (card.detailKey) {
        InsightCard.DETAIL_PCT_VS_PRIOR_WEEK -> stringResource(Res.string.insight_pct_vs_prior_week, args[0])
        InsightCard.DETAIL_PCT_VS_N_WEEK_AVG ->
            stringResource(Res.string.insight_pct_vs_n_week_avg, args[0], args[1])
        InsightCard.DETAIL_PCT_VS_4_WEEK_AVG -> stringResource(Res.string.insight_pct_vs_4_week_avg, args[0])
        InsightCard.DETAIL_SETS_IN_SESSIONS ->
            stringResource(Res.string.insight_sets_in_sessions, args[0], args[1])
        InsightCard.DETAIL_WORKOUTS_30_DAYS -> stringResource(Res.string.insight_workouts_30_days, args[0])
        InsightCard.DETAIL_WORKOUTS_30_DAYS_LONGEST ->
            stringResource(Res.string.insight_workouts_30_days_longest, args[0], args[1])
        InsightCard.DETAIL_FLAT_ACROSS_WEEKS -> stringResource(Res.string.insight_flat_across_weeks, args[0])
        InsightCard.DETAIL_SLOPE_PER_WEEK ->
            stringResource(Res.string.insight_slope_per_week, args[0], unitLabel, args[1])
        InsightCard.DETAIL_CHANGE_30_DAYS -> stringResource(Res.string.insight_change_30_days, args[0], unitLabel)
        InsightCard.DETAIL_LOG_REGULARLY -> stringResource(Res.string.insight_log_regularly)
        else -> args.joinToString(" ")
    }
}

/**
 * Display label for a language-neutral gender key stored in profile.gender
 * (see GENDER_KEYS). Unknown values — e.g. saved by a newer app version —
 * are shown verbatim rather than hidden.
 */
@Composable
internal fun genderLabel(key: String): String = when (key) {
    "male" -> stringResource(Res.string.gender_male)
    "female" -> stringResource(Res.string.gender_female)
    "other" -> stringResource(Res.string.gender_other)
    else -> key
}

@Composable
internal fun profileAgeErrorText(): String =
    stringResource(Res.string.profile_age_range, MIN_AGE.toString(), MAX_AGE.toString())

// The sample mappings fall back to the raw id so a sample added to
// sharedLogic without a matching resource is visibly unlocalized, not
// silently mislabeled.

@Composable
internal fun sampleProgramName(sample: SampleProgram): String = when (sample.id) {
    "full-body-3day" -> stringResource(Res.string.sample_full_body_3day_name)
    "upper-lower-4day" -> stringResource(Res.string.sample_upper_lower_4day_name)
    "push-pull-legs-5day" -> stringResource(Res.string.sample_push_pull_legs_5day_name)
    else -> sample.id
}

@Composable
internal fun sampleProgramSummary(sample: SampleProgram): String = when (sample.id) {
    "full-body-3day" -> stringResource(Res.string.sample_full_body_3day_summary)
    "upper-lower-4day" -> stringResource(Res.string.sample_upper_lower_4day_summary)
    "push-pull-legs-5day" -> stringResource(Res.string.sample_push_pull_legs_5day_summary)
    else -> sample.id
}

@Composable
internal fun sampleRoutineName(routine: SampleRoutine): String = when (routine.id) {
    "full-body-a" -> stringResource(Res.string.sample_routine_full_body_a)
    "full-body-b" -> stringResource(Res.string.sample_routine_full_body_b)
    "full-body-c" -> stringResource(Res.string.sample_routine_full_body_c)
    "upper-a" -> stringResource(Res.string.sample_routine_upper_a)
    "lower-a" -> stringResource(Res.string.sample_routine_lower_a)
    "upper-b" -> stringResource(Res.string.sample_routine_upper_b)
    "lower-b" -> stringResource(Res.string.sample_routine_lower_b)
    "push" -> stringResource(Res.string.sample_routine_push)
    "pull" -> stringResource(Res.string.sample_routine_pull)
    "legs" -> stringResource(Res.string.sample_routine_legs)
    "upper" -> stringResource(Res.string.sample_routine_upper)
    "lower" -> stringResource(Res.string.sample_routine_lower)
    else -> routine.id
}

/**
 * Display label for a lowercase exercise-catalog key (bodyPart, equipment, or
 * exerciseType value stored in the DB). Unknown keys — e.g. from a newer
 * catalog — fall back to the old capitalize-the-key rendering.
 */
@Composable
internal fun exerciseCatalogLabel(key: String): String = when (key) {
    "back" -> stringResource(Res.string.body_part_back)
    "biceps" -> stringResource(Res.string.body_part_biceps)
    "calves" -> stringResource(Res.string.body_part_calves)
    "chest" -> stringResource(Res.string.body_part_chest)
    "core" -> stringResource(Res.string.body_part_core)
    "forearms" -> stringResource(Res.string.body_part_forearms)
    "full body" -> stringResource(Res.string.body_part_full_body)
    "glutes" -> stringResource(Res.string.body_part_glutes)
    "hamstrings" -> stringResource(Res.string.body_part_hamstrings)
    "shoulders" -> stringResource(Res.string.body_part_shoulders)
    "thighs" -> stringResource(Res.string.body_part_thighs)
    "triceps" -> stringResource(Res.string.body_part_triceps)
    "machine" -> stringResource(Res.string.equipment_machine)
    "body weight" -> stringResource(Res.string.equipment_body_weight)
    "cable" -> stringResource(Res.string.equipment_cable)
    "barbell" -> stringResource(Res.string.equipment_barbell)
    "smith machine" -> stringResource(Res.string.equipment_smith_machine)
    "dumbbell" -> stringResource(Res.string.equipment_dumbbell)
    "kettlebell" -> stringResource(Res.string.equipment_kettlebell)
    "other" -> stringResource(Res.string.equipment_other)
    "band" -> stringResource(Res.string.equipment_band)
    "strength" -> stringResource(Res.string.exercise_type_strength)
    "duration" -> stringResource(Res.string.exercise_type_duration)
    "distance" -> stringResource(Res.string.exercise_type_distance)
    "reps_duration" -> stringResource(Res.string.exercise_type_reps_duration)
    "distance_duration" -> stringResource(Res.string.exercise_type_distance_duration)
    "reps_distance" -> stringResource(Res.string.exercise_type_reps_distance)
    else -> key.replaceFirstChar(Char::uppercase)
}

@Composable
internal fun chatSuggestedPromptLabel(prompt: ChatSuggestedPrompt): String = when (prompt.key) {
    ChatSuggestedPrompt.KEY_SUMMARY -> stringResource(Res.string.chat_prompt_summary)
    ChatSuggestedPrompt.KEY_REVIEW_PROGRESS -> stringResource(Res.string.chat_prompt_review_progress)
    ChatSuggestedPrompt.KEY_PRS -> stringResource(Res.string.chat_prompt_prs)
    ChatSuggestedPrompt.KEY_LAST_WORKOUT -> stringResource(Res.string.chat_prompt_last_workout)
    ChatSuggestedPrompt.KEY_NEXT_ROUTINE -> stringResource(Res.string.chat_prompt_next_routine)
    ChatSuggestedPrompt.KEY_SUGGEST_ROUTINE -> stringResource(Res.string.chat_prompt_suggest_routine)
    ChatSuggestedPrompt.KEY_EXERCISE_PROGRESSION ->
        stringResource(Res.string.chat_prompt_exercise_progression, prompt.arg)
    ChatSuggestedPrompt.KEY_EXERCISE_FORM ->
        stringResource(Res.string.chat_prompt_exercise_form, prompt.arg)
    ChatSuggestedPrompt.KEY_EXERCISE_SUBSTITUTES ->
        stringResource(Res.string.chat_prompt_exercise_substitutes, prompt.arg)
    ChatSuggestedPrompt.KEY_DAY_SUMMARY -> stringResource(Res.string.chat_prompt_day_summary)
    else -> prompt.key
}

@Composable
internal fun chatErrorLabel(errorKey: String): String = when (errorKey) {
    ChatMessage.ERROR_UNAVAILABLE -> stringResource(Res.string.chat_error_unavailable)
    ChatMessage.ERROR_CONTEXT_TOO_LONG -> stringResource(Res.string.chat_error_context_too_long)
    else -> stringResource(Res.string.chat_error_generation_failed)
}

@Composable
internal fun chatAvailabilityMessage(availability: String): String? = when (availability) {
    "apple_intelligence_disabled" -> stringResource(Res.string.chat_status_apple_intelligence_disabled)
    "model_downloading" -> stringResource(Res.string.chat_status_model_downloading)
    "available" -> null
    else -> stringResource(Res.string.chat_status_unavailable)
}

@Composable
internal fun backupErrorLabel(error: BackupError): String = stringResource(
    when (error) {
        BackupError.INVALID_FILE -> Res.string.backup_error_invalid_file
        BackupError.UNSUPPORTED_VERSION -> Res.string.backup_error_unsupported_version
        BackupError.MISSING_PROFILE -> Res.string.backup_error_missing_profile
        BackupError.EXPORT_FAILED -> Res.string.backup_error_export_failed
        BackupError.IMPORT_FAILED -> Res.string.backup_error_import_failed
    },
)

@Composable
internal fun backupNoticeLabel(notice: BackupNotice): String = stringResource(
    when (notice) {
        BackupNotice.EXPORT_SUCCEEDED -> Res.string.backup_export_succeeded
        BackupNotice.IMPORT_SUCCEEDED -> Res.string.backup_import_succeeded
    },
)

@Composable
internal fun driveErrorLabel(error: DriveErrorKind): String = stringResource(
    when (error) {
        DriveErrorKind.AUTH_REQUIRED -> Res.string.google_drive_error_auth
        DriveErrorKind.CANCELLED -> Res.string.google_drive_error_auth
        DriveErrorKind.OFFLINE -> Res.string.google_drive_error_offline
        DriveErrorKind.NOT_FOUND -> Res.string.google_drive_error_not_found
        DriveErrorKind.NOT_CONFIGURED -> Res.string.google_drive_error_not_configured
        DriveErrorKind.QUOTA_EXCEEDED -> Res.string.google_drive_error_quota_exceeded
        DriveErrorKind.UNKNOWN -> Res.string.google_drive_error_unknown
    },
)

@Composable
internal fun driveNoticeLabel(notice: DriveBackupNotice): String = stringResource(
    when (notice) {
        DriveBackupNotice.ENABLED -> Res.string.google_drive_notice_enabled
        DriveBackupNotice.SYNCED -> Res.string.google_drive_notice_synced
        DriveBackupNotice.RESTORED -> Res.string.google_drive_notice_restored
    },
)

@Composable
internal fun formatDriveSyncTimestamp(millis: Long): String {
    val parts = driveSyncTimeParts(millis)
    val date = formatDayTitle(parts.epochDay)
    val hh = parts.hour.toString().padStart(2, '0')
    val mm = parts.minute.toString().padStart(2, '0')
    return "$date, $hh:$mm"
}

@Composable
internal fun aiReportReasonLabel(reasonKey: String): String = stringResource(
    when (reasonKey) {
        AiContentReportReason.OFFENSIVE -> Res.string.ai_report_reason_offensive
        AiContentReportReason.UNSAFE_ADVICE -> Res.string.ai_report_reason_unsafe_advice
        AiContentReportReason.INACCURATE -> Res.string.ai_report_reason_inaccurate
        else -> Res.string.ai_report_reason_other
    },
)

@Composable
internal fun obsidianErrorLabel(error: ObsidianErrorKind): String = stringResource(
    when (error) {
        ObsidianErrorKind.FOLDER_NOT_SELECTED -> Res.string.obsidian_error_folder_not_selected
        ObsidianErrorKind.PERMISSION_DENIED -> Res.string.obsidian_error_permission_denied
        ObsidianErrorKind.INVALID_PATH -> Res.string.obsidian_error_invalid_path
        ObsidianErrorKind.IO_ERROR -> Res.string.obsidian_error_io
    },
)

@Composable
internal fun obsidianNoticeLabel(notice: ObsidianSyncNotice, syncedCount: Int): String = when (notice) {
    ObsidianSyncNotice.FOLDER_CONNECTED -> stringResource(Res.string.obsidian_notice_folder_connected)
    ObsidianSyncNotice.SUBFOLDER_SAVED -> stringResource(Res.string.obsidian_notice_subfolder_saved)
    ObsidianSyncNotice.BACKFILL_COMPLETE -> stringResource(Res.string.obsidian_notice_backfill_complete, syncedCount)
    ObsidianSyncNotice.BACKFILL_EMPTY -> stringResource(Res.string.obsidian_notice_backfill_empty)
}

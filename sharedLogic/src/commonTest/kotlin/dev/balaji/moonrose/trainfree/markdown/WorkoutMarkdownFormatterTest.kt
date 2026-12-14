package dev.balaji.moonrose.trainfree.markdown

import dev.balaji.moonrose.trainfree.model.ExerciseType
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.WeightUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkoutMarkdownFormatterTest {

    @Test
    fun sanitizeFileNameNormalizesFallbackAndSuffix() {
        assertEquals(
            "2026-12-12 - Push Day A B 1.md",
            sanitizeMarkdownFileName("Push: Day / A [B] #1", "2026-12-12"),
        )
        assertEquals(
            "2026-12-12 - Workout.md",
            sanitizeMarkdownFileName("///...", "2026-12-12"),
        )
        assertEquals(
            "2026-12-12 - Push Day (2).md",
            sanitizeMarkdownFileName("Push Day", "2026-12-12", collisionIndex = 2),
        )
    }

    @Test
    fun formatMarkdownIncludesFrontmatterEscapingAndAdaptiveTables() {
        val snapshot = MarkdownWorkoutSnapshot(
            sessionId = 42L,
            title = "Upper: \"Heavy\" \\ Day",
            performedAtMillis = 1_700_000_000_000L,
            completedAtMillis = 1_700_000_000_000L + 50 * 60_000L,
            dateIso = "2026-12-12",
            programName = "PPL \"2026\"",
            routineName = "Push A",
            displayUnit = WeightUnit.IMPERIAL,
            exercises = listOf(
                MarkdownExerciseEntry(
                    name = "Bench Press",
                    exerciseType = ExerciseType.STRENGTH,
                    bodyPart = "chest",
                    sets = listOf(
                        MarkdownSetEntry(
                            setType = SetType.WARMUP,
                            weight = 60.0,
                            weightUnit = WeightUnit.METRIC,
                            reps = 8,
                            durationSeconds = null,
                            distance = null,
                        ),
                        MarkdownSetEntry(
                            setType = SetType.NORMAL,
                            weight = 225.0,
                            weightUnit = WeightUnit.IMPERIAL,
                            reps = 5,
                            durationSeconds = null,
                            distance = null,
                        ),
                        MarkdownSetEntry(
                            setType = SetType.DROP,
                            weight = 185.0,
                            weightUnit = WeightUnit.IMPERIAL,
                            reps = 8,
                            durationSeconds = null,
                            distance = null,
                        ),
                    ),
                ),
                MarkdownExerciseEntry(
                    name = "Plank",
                    exerciseType = ExerciseType.DURATION,
                    bodyPart = "core",
                    sets = listOf(
                        MarkdownSetEntry(
                            setType = SetType.NORMAL,
                            weight = null,
                            weightUnit = WeightUnit.METRIC,
                            reps = null,
                            durationSeconds = 95,
                            distance = null,
                        ),
                    ),
                ),
                MarkdownExerciseEntry(
                    name = "Treadmill Run",
                    exerciseType = ExerciseType.DISTANCE_DURATION,
                    bodyPart = "cardio",
                    sets = listOf(
                        MarkdownSetEntry(
                            setType = SetType.NORMAL,
                            weight = null,
                            weightUnit = WeightUnit.METRIC,
                            reps = null,
                            durationSeconds = 3665,
                            distance = 5.0,
                        ),
                    ),
                ),
            ),
        )

        val md = formatWorkoutMarkdown(snapshot)

        assertTrue(md.contains("date: 2026-12-12"))
        assertTrue(md.contains("""workout: "Upper: \"Heavy\" \\ Day""""))
        assertTrue(md.contains("""program: "PPL \"2026\"""""))
        assertTrue(md.contains("""routine: "Push A""""))
        assertTrue(md.contains("duration_minutes: 50"))
        // 2 normal/drop sets for Bench + 1 Plank + 1 Run = 4 non-warmup sets
        assertTrue(md.contains("total_sets: 4"))
        assertTrue(md.contains("tags: [workout, trainfree]"))
        assertTrue(md.contains("trainfree_session_id: 42"))

        // Bench table: metric 60 kg -> 132.3 lb; imperial 225 lb preserved
        assertTrue(md.contains("## Bench Press"))
        assertTrue(md.contains("| # | Weight | Reps |"))
        assertTrue(md.contains("| W | 132.3 lb | 8 |"))
        assertTrue(md.contains("| 1 | 225 lb | 5 |"))
        assertTrue(md.contains("| D | 185 lb | 8 |"))

        // Plank table: no Weight column when weight is null & non-strength
        assertTrue(md.contains("## Plank"))
        assertTrue(md.contains("| # | Duration |"))
        assertTrue(md.contains("| 1 | 1:35 |"))

        // Run table: metric 5.0 km -> 3.1 mi; 3665s -> 1:01:05
        assertTrue(md.contains("## Treadmill Run"))
        assertTrue(md.contains("| # | Duration | Distance |"))
        assertTrue(md.contains("| 1 | 1:01:05 | 3.1 mi |"))
    }

    @Test
    fun formatMarkdownOmitsOptionalFieldsWhenAbsent() {
        val snapshot = MarkdownWorkoutSnapshot(
            sessionId = 7L,
            title = "Quick Session",
            performedAtMillis = 1_700_000_000_000L,
            completedAtMillis = 1_700_000_000_000L, // journal-logged (same timestamp)
            dateIso = "2026-12-12",
            programName = null,
            routineName = null,
            displayUnit = WeightUnit.METRIC,
            exercises = emptyList(),
        )

        val md = formatWorkoutMarkdown(snapshot)
        assertFalse(md.contains("program:"))
        assertFalse(md.contains("routine:"))
        assertFalse(md.contains("duration_minutes:"))
        assertTrue(md.contains("exercises: []"))
        assertTrue(md.contains("total_sets: 0"))
    }

    @Test
    fun formatMarkdownGroupsSupersetEntriesWhileListingAllExercisesInFrontmatter() {
        val snapshot = MarkdownWorkoutSnapshot(
            sessionId = 9L,
            title = "Upper Superset",
            performedAtMillis = 1_700_000_000_000L,
            completedAtMillis = 1_700_000_000_000L + 30 * 60_000L,
            dateIso = "2026-12-14",
            programName = null,
            routineName = null,
            displayUnit = WeightUnit.METRIC,
            exercises = listOf(
                MarkdownExerciseEntry(
                    name = "Barbell Back Squat",
                    exerciseType = ExerciseType.STRENGTH,
                    bodyPart = "legs",
                    sets = listOf(
                        MarkdownSetEntry(SetType.NORMAL, 100.0, WeightUnit.METRIC, 5, null, null),
                    ),
                    supersetGroup = 1,
                ),
                MarkdownExerciseEntry(
                    name = "Dumbbell Bench Press",
                    exerciseType = ExerciseType.STRENGTH,
                    bodyPart = "chest",
                    sets = listOf(
                        MarkdownSetEntry(SetType.NORMAL, 30.0, WeightUnit.METRIC, 10, null, null),
                    ),
                    supersetGroup = 1,
                ),
            ),
        )

        val md = formatWorkoutMarkdown(snapshot)
        assertTrue(md.contains("  - \"Barbell Back Squat\""))
        assertTrue(md.contains("  - \"Dumbbell Bench Press\""))
        assertTrue(md.contains("## Superset: Barbell Back Squat & Dumbbell Bench Press"))
        assertTrue(md.contains("### A: Barbell Back Squat"))
        assertTrue(md.contains("### B: Dumbbell Bench Press"))
    }
}

package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.calendar.WeekMath
import dev.balaji.moonrose.trainfree.model.Program
import dev.balaji.moonrose.trainfree.model.Routine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProgramUsageStatsTest {

    @Test
    fun relativeWorkoutDaysAgoCoversZeroThroughSixAndNullOutsideWindow() {
        val today = 20_500L
        assertEquals(0, WeekMath.relativeWorkoutDaysAgo(today, today))
        assertEquals(1, WeekMath.relativeWorkoutDaysAgo(today - 1, today))
        assertEquals(2, WeekMath.relativeWorkoutDaysAgo(today - 2, today))
        assertEquals(6, WeekMath.relativeWorkoutDaysAgo(today - 6, today))
        assertNull(WeekMath.relativeWorkoutDaysAgo(today - 7, today))
        assertNull(WeekMath.relativeWorkoutDaysAgo(today - 30, today))
        assertNull(WeekMath.relativeWorkoutDaysAgo(today + 1, today))
    }

    @Test
    fun attachRoutineWorkoutStatsMapsMatchingStatsAndZerosMissing() {
        val routines = listOf(
            Routine(id = 1L, name = "Push", programId = 10L, position = 1),
            Routine(id = 2L, name = "Pull", programId = 10L, position = 2),
        )
        val stats = listOf(
            RoutineWorkoutStatsRow(routineId = 1L, workoutCount = 4, lastPerformedAt = 1_750_000_000_000L),
        )

        val result = attachRoutineWorkoutStats(routines, stats)

        assertEquals(4, result[0].workoutCount)
        assertEquals(1_750_000_000_000L, result[0].lastPerformedAtMillis)
        assertEquals(0, result[1].workoutCount)
        assertNull(result[1].lastPerformedAtMillis)
    }

    @Test
    fun attachProgramWorkoutStatsSumsCountsAndTakesLatestAcrossRoutines() {
        val programs = listOf(
            Program(id = 10L, name = "PPL"),
            Program(id = 20L, name = "Full Body"),
            Program(id = 30L, name = "Empty"),
        )
        val routines = listOf(
            Routine(id = 1L, name = "Push", programId = 10L, position = 1, workoutCount = 3, lastPerformedAtMillis = 1_750_000_000_000L),
            Routine(id = 2L, name = "Pull", programId = 10L, position = 2, workoutCount = 0, lastPerformedAtMillis = null),
            Routine(id = 3L, name = "Legs", programId = 10L, position = 3, workoutCount = 5, lastPerformedAtMillis = 1_760_000_000_000L),
            Routine(id = 4L, name = "FB A", programId = 20L, position = 1, workoutCount = 0, lastPerformedAtMillis = null),
        )

        val result = attachProgramWorkoutStats(programs, routines)

        assertEquals(8, result[0].workoutCount)
        assertEquals(1_760_000_000_000L, result[0].lastPerformedAtMillis)

        assertEquals(0, result[1].workoutCount)
        assertNull(result[1].lastPerformedAtMillis)

        assertEquals(0, result[2].workoutCount)
        assertNull(result[2].lastPerformedAtMillis)
    }
}

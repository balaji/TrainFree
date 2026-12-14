package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.model.SetType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class RoutineUpdateFromSessionTest {
    private fun detail(
        exerciseId: Long,
        position: Int,
        targetReps: Int? = null,
        actualReps: Int? = null,
        targetDuration: Int? = null,
        actualDuration: Int? = null,
        setType: SetType = SetType.NORMAL,
        supersetGroup: Int? = null,
    ) = WorkoutSessionDetailEntity(
        workoutSessionId = 1L,
        workSetDetailId = null,
        exerciseId = exerciseId,
        position = position,
        targetWeight = 60.0,
        targetReps = targetReps,
        targetDuration = targetDuration,
        targetDistance = 5.0,
        actualWeight = 62.5,
        actualReps = actualReps,
        actualDuration = actualDuration,
        actualDistance = 5.2,
        setType = setType,
        completed = false,
        createdAt = 0L,
        updatedAt = 0L,
        supersetGroup = supersetGroup,
    )

    private fun set(reps: Int?, setType: SetType = SetType.NORMAL, duration: Int? = null) =
        RoutineTemplateSet(setType, reps, duration)

    @Test
    fun groupsAdjacentRowsByExerciseInPositionOrder() {
        val template = sessionRoutineTemplate(
            listOf(
                detail(exerciseId = 2, position = 3, targetReps = 10),
                detail(exerciseId = 1, position = 1, targetReps = 5, setType = SetType.WARMUP),
                detail(exerciseId = 1, position = 2, targetReps = 5),
            ),
        )
        assertEquals(
            listOf(
                RoutineTemplateExercise(1, listOf(set(5, SetType.WARMUP), set(5))),
                RoutineTemplateExercise(2, listOf(set(10))),
            ),
            template,
        )
    }

    @Test
    fun loggedRepsAndDurationWinOverTargets() {
        val template = sessionRoutineTemplate(
            listOf(
                detail(exerciseId = 1, position = 1, targetReps = 8, actualReps = 10),
                detail(exerciseId = 2, position = 2, targetDuration = 60, actualDuration = 90),
            ),
        )
        assertEquals(set(10), template[0].sets.single())
        assertEquals(set(null, duration = 90), template[1].sets.single())
    }

    @Test
    fun untouchedSessionMatchesRoutineAndAddedSetDoesNot() {
        val routine = listOf(RoutineTemplateExercise(1, listOf(set(8), set(8))))
        val untouched = sessionRoutineTemplate(
            listOf(
                detail(exerciseId = 1, position = 1, targetReps = 8),
                detail(exerciseId = 1, position = 2, targetReps = 8, actualReps = 8),
            ),
        )
        assertEquals(routine, untouched)

        val withExtraSet = sessionRoutineTemplate(
            listOf(
                detail(exerciseId = 1, position = 1, targetReps = 8),
                detail(exerciseId = 1, position = 2, targetReps = 8),
                detail(exerciseId = 1, position = 3, actualReps = 6),
            ),
        )
        assertNotEquals(routine, withExtraSet)
    }

    @Test
    fun supersetGroupingNormalizesIdsAndDetectsChanges() {
        val standalone = listOf(
            RoutineTemplateExercise(1, listOf(set(8))),
            RoutineTemplateExercise(2, listOf(set(10))),
        )
        val supersetted = sessionRoutineTemplate(
            listOf(
                detail(exerciseId = 1, position = 1, targetReps = 8, supersetGroup = 4),
                detail(exerciseId = 2, position = 2, targetReps = 10, supersetGroup = 4),
            ),
        )
        assertNotEquals(standalone, supersetted)
        assertEquals(
            listOf(
                RoutineTemplateExercise(1, listOf(set(8)), supersetGroup = 1),
                RoutineTemplateExercise(2, listOf(set(10)), supersetGroup = 1),
            ),
            supersetted,
        )

        // An orphaned supersetGroup with only one exercise normalizes to null.
        val orphaned = sessionRoutineTemplate(
            listOf(detail(exerciseId = 1, position = 1, targetReps = 8, supersetGroup = 2)),
        )
        assertEquals(listOf(RoutineTemplateExercise(1, listOf(set(8)), supersetGroup = null)), orphaned)
    }
}

package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.model.Exercise
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.WeightUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SupersetStateTest {
    private val squat = Exercise(1L, "Barbell Back Squat", "strength", "legs", "barbell", true)
    private val bench = Exercise(2L, "Dumbbell Bench Press", "strength", "chest", "dumbbell", true)
    private val plank = Exercise(3L, "Plank", "duration", "core", "bodyweight", true)
    private val row = Exercise(4L, "Barbell Row", "strength", "back", "barbell", true)

    @Test
    fun routineAddSupersetAndPairedRoundEditing() {
        var state = RoutineDetailUiState(loading = false)
            .addSuperset(idA = 10L, idB = 11L, exerciseA = squat, exerciseB = bench, unit = WeightUnit.METRIC)

        assertEquals(1, state.blocks.size)
        val block = state.blocks.single()
        assertTrue(block.isSuperset)
        assertEquals(1, block.roundCount)
        assertEquals(1, block.workingRoundCount)
        assertFalse(state.workSets[0].canBeDropSet(0))

        // Add paired round
        state = state.addSetAt(0, WeightUnit.METRIC)
        assertEquals(2, state.blocks.single().roundCount)
        assertEquals(2, state.workSets[0].sets.size)
        assertEquals(2, state.workSets[1].sets.size)

        // Warm-up applies to the whole round; drop sets are rejected
        state = state.setSetTypeAt(0, 0, SetType.WARMUP)
        assertEquals(SetType.WARMUP, state.workSets[0].sets[0].setType)
        assertEquals(SetType.WARMUP, state.workSets[1].sets[0].setType)
        assertEquals(1, state.blocks.single().workingRoundCount)

        val unchangedDrop = state.setSetTypeAt(0, 1, SetType.DROP)
        assertEquals(SetType.NORMAL, unchangedDrop.workSets[0].sets[1].setType)
        assertEquals(SetType.NORMAL, unchangedDrop.workSets[1].sets[1].setType)

        // Removing round 0 removes from both A & B; cannot remove the last remaining round
        state = state.removeSetAt(0, 0)
        assertEquals(1, state.blocks.single().roundCount)
        val cannotRemoveLast = state.removeSetAt(0, 0)
        assertEquals(1, cannotRemoveLast.blocks.single().roundCount)
    }

    @Test
    fun routinePairWithNewExerciseInheritsSetsAndDemotesDrops() {
        val state = RoutineDetailUiState(
            loading = false,
            workSets = listOf(
                DraftWorkSet(
                    id = 1L,
                    exercise = squat,
                    sets = listOf(
                        DraftSet(weight = "40", reps = "8", setType = SetType.WARMUP),
                        DraftSet(weight = "100", reps = "5", setType = SetType.NORMAL),
                        DraftSet(weight = "80", reps = "8", setType = SetType.DROP),
                    ),
                ),
            ),
        ).pairWithNewExercise(workSetIndex = 0, idB = 2L, exerciseB = plank, unit = WeightUnit.METRIC)

        assertEquals(1, state.blocks.size)
        val block = state.blocks.single()
        assertTrue(block.isSuperset)
        assertEquals(3, block.roundCount)
        assertEquals(listOf(SetType.WARMUP, SetType.NORMAL, SetType.NORMAL), block.workSetA.sets.map { it.setType })
        assertEquals(listOf(SetType.WARMUP, SetType.NORMAL, SetType.NORMAL), block.workSetB!!.sets.map { it.setType })
    }

    @Test
    fun routinePairWithExistingHandlesBothDirectionsPadsAndFiltersPairables() {
        val initial = RoutineDetailUiState(
            loading = false,
            workSets = listOf(
                DraftWorkSet(id = 1L, exercise = squat, sets = listOf(DraftSet(reps = "5"), DraftSet(reps = "5"))),
                DraftWorkSet(id = 2L, exercise = bench, sets = listOf(DraftSet(reps = "10"))),
                DraftWorkSet(id = 3L, exercise = plank, sets = listOf(DraftSet(duration = "1:00"))),
            ),
        )

        // Excludes self (0)
        assertEquals(listOf(2L, 3L), initial.pairableStandaloneWorkSets(0).map { it.exercise.id })

        // Pair index 2 (plank, 1 set) with index 0 (squat, 2 sets) -> indexB < indexA
        val paired = initial.pairWithExistingExercise(indexA = 2, indexB = 0, unit = WeightUnit.METRIC)
        assertEquals(2, paired.blocks.size)
        assertFalse(paired.blocks[0].isSuperset) // bench at 0
        assertTrue(paired.blocks[1].isSuperset)  // plank + squat
        assertEquals(plank.id, paired.blocks[1].workSetA.exercise.id)
        assertEquals(squat.id, paired.blocks[1].workSetB!!.exercise.id)
        assertEquals(2, paired.blocks[1].roundCount)
        assertEquals(emptyList(), paired.pairableStandaloneWorkSets(1))

        // Swap, moveBlock, separate, removeSuperset
        val swapped = paired.swapSuperset(1)
        assertEquals(squat.id, swapped.blocks[1].workSetA.exercise.id)
        assertEquals(plank.id, swapped.blocks[1].workSetB!!.exercise.id)

        val moved = swapped.moveBlock(1, 0)
        assertTrue(moved.blocks[0].isSuperset)
        assertFalse(moved.blocks[1].isSuperset)

        val separated = moved.separateSuperset(0)
        assertEquals(3, separated.blocks.size)
        assertTrue(separated.blocks.none { it.isSuperset })

        val removed = moved.removeSupersetAt(0)
        assertEquals(1, removed.blocks.size)
        assertEquals(bench.id, removed.blocks[0].workSetA.exercise.id)
    }

    @Test
    fun sessionSupersetRestTimerWaitsForBothSetsAndCancelsOrShiftsProperly() {
        var state = WorkoutSessionUiState(
            loading = false,
            exercises = listOf(
                DraftSessionExercise(
                    id = 10L,
                    exercise = squat,
                    sets = listOf(
                        DraftSessionSet(actualWeight = "100", actualReps = "5"),
                        DraftSessionSet(actualWeight = "100", actualReps = "5"),
                    ),
                    supersetGroup = 1,
                ),
                DraftSessionExercise(
                    id = 11L,
                    exercise = bench,
                    sets = listOf(
                        DraftSessionSet(actualWeight = "30", actualReps = "10"),
                        DraftSessionSet(actualWeight = "30", actualReps = "10"),
                    ),
                    supersetGroup = 1,
                ),
            ),
        )

        // Completing 1A alone does NOT start rest timer
        state = state.toggleCompletedAt(exerciseIndex = 0, setIndex = 0, now = 1_000L, durationSeconds = 120L)
        assertTrue(state.exercises[0].sets[0].completed)
        assertNull(state.restTimer)

        // Completing 1B next starts rest timer anchored on (exB.id = 11L, setIndex = 0)
        state = state.toggleCompletedAt(exerciseIndex = 1, setIndex = 0, now = 2_000L, durationSeconds = 120L)
        assertNotNull(state.restTimer)
        assertTrue(state.isRestTimerOn(exerciseId = 11L, setIndex = 0))

        // Unchecking 1A cancels round 0 rest timer
        val afterUncheckA = state.toggleCompletedAt(exerciseIndex = 0, setIndex = 0, now = 3_000L)
        assertFalse(afterUncheckA.exercises[0].sets[0].completed)
        assertNull(afterUncheckA.restTimer)

        // Completing 1B first on round 1 does NOT start timer; completing 1A next starts it on exB
        var reverseOrder = afterUncheckA
            .toggleCompletedAt(exerciseIndex = 1, setIndex = 0, now = 3_500L) // uncheck 1B first
            .toggleCompletedAt(exerciseIndex = 1, setIndex = 1, now = 4_000L) // check 2B
        assertNull(reverseOrder.restTimer)
        reverseOrder = reverseOrder.toggleCompletedAt(exerciseIndex = 0, setIndex = 1, now = 5_000L) // check 2A
        assertTrue(reverseOrder.isRestTimerOn(exerciseId = 11L, setIndex = 1))

        // Invalidating required field on 2A cancels timer
        val invalidated = reverseOrder.updateActualFieldAt(0, 1) { it.copy(actualReps = "") }
        assertNull(invalidated.restTimer)

        // Swapping A & B while timer is active re-anchors timer to new B (id = 10L)
        val swapped = reverseOrder.swapSuperset(0)
        assertTrue(swapped.isRestTimerOn(exerciseId = 10L, setIndex = 1))

        // Removing round 0 shifts timer from round 1 to round 0; removing round 0 again removes superset and timer
        val shifted = swapped.removeSetAt(0, 0)
        assertTrue(shifted.isRestTimerOn(exerciseId = 10L, setIndex = 0))

        val emptied = shifted.removeSetAt(0, 0)
        assertTrue(emptied.exercises.isEmpty())
        assertNull(emptied.restTimer)
    }

    @Test
    fun sessionPairWithExistingAndMoveBlockPreserveStructure() {
        val state = WorkoutSessionUiState(
            loading = false,
            exercises = listOf(
                DraftSessionExercise(id = 10L, exercise = squat, sets = listOf(DraftSessionSet(actualReps = "5"))),
                DraftSessionExercise(id = 11L, exercise = row, sets = listOf(DraftSessionSet(actualReps = "8"))),
                DraftSessionExercise(id = 12L, exercise = plank, sets = listOf(DraftSessionSet(actualDuration = "1:00"))),
            ),
        )
        val paired = state.pairWithExistingExercise(0, 2, WeightUnit.METRIC)
        assertEquals(2, paired.blocks.size)
        assertTrue(paired.blocks[0].isSuperset)
        assertEquals(squat.id, paired.blocks[0].exerciseA.exercise.id)
        assertEquals(plank.id, paired.blocks[0].exerciseB!!.exercise.id)
        assertFalse(paired.blocks[1].isSuperset)
        assertEquals(row.id, paired.blocks[1].exerciseA.exercise.id)

        val reordered = paired.moveBlock(0, 1)
        assertFalse(reordered.blocks[0].isSuperset)
        assertTrue(reordered.blocks[1].isSuperset)
    }
}

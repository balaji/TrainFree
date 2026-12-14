package dev.balaji.moonrose.trainfree.db

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.WeightUnit

/**
 * One set of a routine's structure as offered for "update routine from
 * workout": the set type plus reps/duration. Weight and distance are
 * deliberately absent — the updated routine leaves them empty.
 */
internal data class RoutineTemplateSet(
    val setType: SetType,
    val reps: Int?,
    val durationSeconds: Int?,
)

internal data class RoutineTemplateExercise(
    val exerciseId: Long,
    val sets: List<RoutineTemplateSet>,
    val supersetGroup: Int? = null,
)

/**
 * Groups a session's details (flat, position ordered, same-exercise/group rows
 * adjacent) into the routine structure the user ended the workout with.
 * Reps/duration prefer what was logged and fall back to the routine target,
 * so a set the user left untouched keeps its prescribed value.
 */
internal fun sessionRoutineTemplate(details: List<WorkoutSessionDetailEntity>): List<RoutineTemplateExercise> {
    val raw = mutableListOf<RoutineTemplateExercise>()
    for (detail in details.sortedBy { it.position }) {
        val set = RoutineTemplateSet(
            setType = detail.setType,
            reps = detail.actualReps ?: detail.targetReps,
            durationSeconds = detail.actualDuration ?: detail.targetDuration,
        )
        val last = raw.lastOrNull()
        if (last != null && last.exerciseId == detail.exerciseId && last.supersetGroup == detail.supersetGroup) {
            raw[raw.lastIndex] = last.copy(sets = last.sets + set)
        } else {
            raw += RoutineTemplateExercise(detail.exerciseId, listOf(set), detail.supersetGroup)
        }
    }
    return normalizeTemplateSupersetGroups(raw)
}

/**
 * The routine's current structure in the same shape as [sessionRoutineTemplate].
 * A work set with no details becomes one blank normal set, mirroring the
 * single empty logging row `startFromRoutine` creates for it.
 */
internal suspend fun AppDatabase.routineTemplate(routineId: Long): List<RoutineTemplateExercise> {
    val raw = workSetDao().getForRoutine(routineId).map { ws ->
        val details = workSetDetailDao().getForWorkSet(ws.id)
        RoutineTemplateExercise(
            exerciseId = ws.exerciseId,
            sets = if (details.isEmpty()) {
                listOf(RoutineTemplateSet(SetType.NORMAL, reps = null, durationSeconds = null))
            } else {
                details.map { RoutineTemplateSet(it.setType, it.targetReps, it.targetDuration) }
            },
            supersetGroup = ws.supersetGroup,
        )
    }
    return normalizeTemplateSupersetGroups(raw)
}

private fun normalizeTemplateSupersetGroups(
    entries: List<RoutineTemplateExercise>,
): List<RoutineTemplateExercise> {
    val normalized = mutableListOf<RoutineTemplateExercise>()
    var nextGroup = 1
    var i = 0
    while (i < entries.size) {
        val first = entries[i]
        val group = first.supersetGroup
        val second = entries.getOrNull(i + 1)
        if (group != null && second != null && second.supersetGroup == group) {
            val gid = nextGroup++
            normalized += first.copy(supersetGroup = gid)
            normalized += second.copy(supersetGroup = gid)
            i += 2
        } else {
            normalized += first.copy(supersetGroup = null)
            i += 1
        }
    }
    return normalized
}

/**
 * Replaces [routineId]'s exercises and sets with [template] in one
 * transaction. Target weight and distance are left empty. Historical
 * session rows pointing at the old work set details are nulled by the FK.
 */
internal suspend fun AppDatabase.replaceRoutineStructure(
    routineId: Long,
    template: List<RoutineTemplateExercise>,
    weightUnit: WeightUnit,
    now: Long,
) {
    useWriterConnection { transactor ->
        transactor.immediateTransaction {
            if (routineDao().findById(routineId) == null) return@immediateTransaction
            workSetDao().deleteForRoutine(routineId)
            template.forEachIndexed { wsIdx, exercise ->
                val workSetId = workSetDao().insert(
                    WorkSetEntity(
                        routineId = routineId,
                        exerciseId = exercise.exerciseId,
                        position = wsIdx + 1,
                        createdAt = now,
                        updatedAt = now,
                        supersetGroup = exercise.supersetGroup,
                    ),
                )
                exercise.sets.forEachIndexed { setIdx, set ->
                    workSetDetailDao().insert(
                        WorkSetDetailEntity(
                            workSetId = workSetId,
                            position = setIdx + 1,
                            targetWeight = null,
                            targetReps = set.reps,
                            targetDuration = set.durationSeconds,
                            targetDistance = null,
                            setType = set.setType,
                            weightUnit = weightUnit,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                }
            }
        }
    }
}

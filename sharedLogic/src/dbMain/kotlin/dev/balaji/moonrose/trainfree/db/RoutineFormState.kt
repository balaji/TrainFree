package dev.balaji.moonrose.trainfree.db

import dev.balaji.moonrose.trainfree.model.Exercise
import dev.balaji.moonrose.trainfree.model.ExerciseType
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.WeightUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class DraftSet(
    val weight: String = "",
    val reps: String = "",
    // Single h:mm box text, e.g. "1:30" or bare minutes "45".
    val duration: String = "",
    val distance: String = "",
    val setType: SetType = SetType.NORMAL,
    internal val rawWeight: Double? = null,
    internal val rawDistance: Double? = null,
    internal val recordedUnit: WeightUnit = WeightUnit.METRIC,
)

internal fun DraftSet.formattedFor(unit: WeightUnit): DraftSet = copy(
    weight = rawWeight?.let { WeightUnit.formatWeight(it, recordedUnit, unit) } ?: weight,
    distance = rawDistance?.let { WeightUnit.formatDistance(it, recordedUnit, unit) } ?: distance,
)

data class DraftWorkSet(
    val id: Long,
    val exercise: Exercise,
    val sets: List<DraftSet> = listOf(DraftSet()),
) {
    /** Which measured fields this exercise's sets take; unrecognized types fall back to strength (reps). */
    val type: ExerciseType get() = ExerciseType.fromValue(exercise.exerciseType) ?: ExerciseType.STRENGTH

    /** Count of normal working sets (excluding warm-up and drop sets), used by read-only routine summaries ("3 x Bench Press"). */
    val workingSetCount: Int get() = sets.count { it.setType == SetType.NORMAL }

    /**
     * Whether a rest timer runs after the set at [setIndex] during a session.
     * Suppressed when the next set is a drop set (performed immediately with no rest).
     */
    fun hasRestTimerAfter(setIndex: Int): Boolean =
        setIndex in sets.indices && sets.getOrNull(setIndex + 1)?.setType != SetType.DROP

    /**
     * Whether the set at [setIndex] may be marked as a drop set.
     * A drop set must immediately follow a working set ([SetType.NORMAL] or [SetType.DROP]),
     * so the first set and sets directly after a warm-up cannot be drop sets.
     */
    fun canBeDropSet(setIndex: Int): Boolean {
        if (setIndex !in sets.indices) return false
        val prevType = sets.getOrNull(setIndex - 1)?.setType ?: return false
        return prevType == SetType.NORMAL || prevType == SetType.DROP
    }
}

data class RoutineDetailUiState(
    val loading: Boolean = true,
    val name: String = "",
    val workSets: List<DraftWorkSet> = emptyList(),
    val saving: Boolean = false,
) {
    internal fun setSetTypeAt(
        workSetIndex: Int,
        setIndex: Int,
        setType: SetType,
        displayUnit: WeightUnit = WeightUnit.METRIC,
    ): RoutineDetailUiState {
        val ws = workSets.getOrNull(workSetIndex) ?: return this
        val set = ws.sets.getOrNull(setIndex) ?: return this
        if (set.setType == setType) return this
        if (setType == SetType.DROP && !ws.canBeDropSet(setIndex)) return this

        var nextSet = set.copy(setType = setType)
        if (setType == SetType.DROP && set.weight.isBlank() && set.rawWeight == null) {
            val prev = ws.sets.getOrNull(setIndex - 1)?.takeIf { it.setType != SetType.WARMUP }
            val prevWeight = prev?.let { p ->
                (p.rawWeight ?: p.weight.toDoubleOrNull())?.let { p.recordedUnit.convertWeight(it, displayUnit) }
            }
            val suggested = prevWeight?.let { suggestDropSetWeight(it, displayUnit) }
            if (suggested != null) {
                val convertedDistance = if (nextSet.recordedUnit != displayUnit) {
                    nextSet.rawDistance?.let { nextSet.recordedUnit.convertDistance(it, displayUnit) }
                } else {
                    nextSet.rawDistance
                }
                nextSet = nextSet.copy(
                    weight = WeightUnit.formatWeight(suggested, displayUnit, displayUnit),
                    rawWeight = suggested,
                    rawDistance = convertedDistance,
                    recordedUnit = displayUnit,
                )
            }
        }
        return copy(
            workSets = workSets.mapIndexed { i, item ->
                if (i == workSetIndex) {
                    item.copy(
                        sets = item.sets
                            .mapIndexed { sIdx, s -> if (sIdx == setIndex) nextSet else s }
                            .demoteOrphanedDropSets(),
                    )
                } else {
                    item
                }
            },
        )
    }

    internal fun removeSetAt(workSetIndex: Int, setIndex: Int): RoutineDetailUiState {
        val ws = workSets.getOrNull(workSetIndex) ?: return this
        if (setIndex !in ws.sets.indices) return this
        return copy(
            workSets = workSets.mapIndexed { i, item ->
                if (i == workSetIndex) {
                    item.copy(
                        sets = item.sets
                            .filterIndexed { idx, _ -> idx != setIndex }
                            .demoteOrphanedDropSets(),
                    )
                } else {
                    item
                }
            },
        )
    }

    private fun List<DraftSet>.demoteOrphanedDropSets(): List<DraftSet> {
        var prevType: SetType? = null
        return map { set ->
            val normalized = if (
                set.setType == SetType.DROP &&
                prevType != SetType.NORMAL &&
                prevType != SetType.DROP
            ) {
                set.copy(setType = SetType.NORMAL)
            } else {
                set
            }
            prevType = normalized.setType
            normalized
        }
    }
}

class RoutineFormState(private val routineId: Long, initialName: String) {
    private val _uiState = MutableStateFlow(RoutineDetailUiState(name = initialName))
    val uiState: StateFlow<RoutineDetailUiState> = _uiState.asStateFlow()
    private var nextId = 0L
    private var currentWeightUnit: WeightUnit = WeightUnit.METRIC
    private val scope = CoroutineScope(Dispatchers.Main)

    // Revision of ProgramRepository.routineStructureRevision the loaded
    // work sets reflect, and whether the user has changed anything since —
    // a refresh never discards their in-progress edits.
    private var loadedRevision = ProgramRepository.routineStructureRevision.value
    private var userEdited = false

    init {
        scope.launch {
            currentWeightUnit = UserSettingsRepository.settings.first().weightUnit
            loadWorkSets()
        }
    }

    /**
     * Reloads the routine's exercises and sets if they were rewritten
     * elsewhere since this state loaded them, unless the user has unsaved
     * edits here. Call while the routine screen is visible.
     */
    fun refreshIfStale() {
        if (ProgramRepository.routineStructureRevision.value == loadedRevision) return
        val current = _uiState.value
        if (userEdited || current.loading || current.saving) return
        scope.launch { loadWorkSets() }
    }

    private suspend fun loadWorkSets() {
        loadedRevision = ProgramRepository.routineStructureRevision.value
        val workSets = AppDb.db.workSetDao().getForRoutine(routineId)
        val draftWorkSets = workSets.mapNotNull { ws ->
            val exercise = ExerciseRepository.findById(ws.exerciseId) ?: return@mapNotNull null
            val details = AppDb.db.workSetDetailDao().getForWorkSet(ws.id)
            DraftWorkSet(
                id = nextId++,
                exercise = exercise,
                sets = if (details.isEmpty()) {
                    listOf(DraftSet(recordedUnit = currentWeightUnit))
                } else {
                    details.map { d ->
                        DraftSet(
                            reps = d.targetReps?.toString() ?: "",
                            duration = formatDurationText(d.targetDuration),
                            setType = d.setType,
                            rawWeight = d.targetWeight,
                            rawDistance = d.targetDistance,
                            recordedUnit = d.weightUnit,
                        ).formattedFor(currentWeightUnit)
                    }
                },
            )
        }
        // A refresh that lands after the user started editing keeps their edits.
        if (userEdited && !_uiState.value.loading) return
        _uiState.value = _uiState.value.copy(loading = false, workSets = draftWorkSets)
    }

    /** Updates the display unit for all unedited sets without losing precision. */
    fun setDisplayUnit(unit: WeightUnit) {
        if (unit == currentWeightUnit) return
        currentWeightUnit = unit
        val current = _uiState.value
        if (current.loading) return
        _uiState.value = current.copy(
            workSets = current.workSets.map { ws ->
                ws.copy(sets = ws.sets.map { it.formattedFor(unit) })
            },
        )
    }

    fun updateName(value: String) {
        userEdited = true
        _uiState.value = _uiState.value.copy(name = filterProgramName(value))
    }

    fun addExercise(exercise: Exercise) {
        userEdited = true
        val current = _uiState.value
        _uiState.value = current.copy(
            workSets = current.workSets + DraftWorkSet(
                id = nextId++,
                exercise = exercise,
                sets = listOf(DraftSet(recordedUnit = currentWeightUnit)),
            ),
        )
    }

    fun addSet(workSetIndex: Int) {
        updateWorkSet(workSetIndex) { ws ->
            ws.copy(sets = ws.sets + DraftSet(recordedUnit = currentWeightUnit))
        }
    }

    fun updateWeight(workSetIndex: Int, setIndex: Int, value: String) {
        val weight = value.filterDecimal()
        val unit = currentWeightUnit
        updateWorkSet(workSetIndex) { ws ->
            ws.copy(
                sets = ws.sets.mapIndexed { i, s ->
                    if (i != setIndex) {
                        s
                    } else {
                        val convertedDistance = if (s.recordedUnit != unit) {
                            s.rawDistance?.let { s.recordedUnit.convertDistance(it, unit) }
                        } else {
                            s.rawDistance
                        }
                        s.copy(
                            weight = weight,
                            rawWeight = weight.toDoubleOrNull(),
                            rawDistance = convertedDistance,
                            recordedUnit = unit,
                        )
                    }
                },
            )
        }
    }

    fun updateReps(workSetIndex: Int, setIndex: Int, value: String) {
        val reps = value.filterDigits()
        updateWorkSet(workSetIndex) { ws ->
            ws.copy(sets = ws.sets.mapIndexed { i, s -> if (i == setIndex) s.copy(reps = reps) else s })
        }
    }

    fun updateDuration(workSetIndex: Int, setIndex: Int, value: String) {
        val duration = value.filterDurationText()
        updateWorkSet(workSetIndex) { ws ->
            ws.copy(sets = ws.sets.mapIndexed { i, s -> if (i == setIndex) s.copy(duration = duration) else s })
        }
    }

    fun updateDistance(workSetIndex: Int, setIndex: Int, value: String) {
        val distance = value.filterDistance()
        val unit = currentWeightUnit
        updateWorkSet(workSetIndex) { ws ->
            ws.copy(
                sets = ws.sets.mapIndexed { i, s ->
                    if (i != setIndex) {
                        s
                    } else {
                        val convertedWeight = if (s.recordedUnit != unit) {
                            s.rawWeight?.let { s.recordedUnit.convertWeight(it, unit) }
                        } else {
                            s.rawWeight
                        }
                        s.copy(
                            distance = distance,
                            rawDistance = distance.toDoubleOrNull(),
                            rawWeight = convertedWeight,
                            recordedUnit = unit,
                        )
                    }
                },
            )
        }
    }

    fun setSetType(workSetIndex: Int, setIndex: Int, setType: SetType) {
        userEdited = true
        _uiState.value = _uiState.value.setSetTypeAt(workSetIndex, setIndex, setType, currentWeightUnit)
    }

    fun moveExercise(from: Int, to: Int) {
        userEdited = true
        val current = _uiState.value
        val list = current.workSets.toMutableList()
        val item = list.removeAt(from)
        list.add(to.coerceIn(0, list.size), item)
        _uiState.value = current.copy(workSets = list)
    }

    fun removeExercise(workSetIndex: Int) {
        userEdited = true
        val current = _uiState.value
        _uiState.value = current.copy(
            workSets = current.workSets.filterIndexed { i, _ -> i != workSetIndex },
        )
    }

    fun removeSet(workSetIndex: Int, setIndex: Int) {
        userEdited = true
        _uiState.value = _uiState.value.removeSetAt(workSetIndex, setIndex)
    }

    fun save(onSaved: () -> Unit) {
        val state = _uiState.value
        _uiState.value = state.copy(saving = true)
        CoroutineScope(Dispatchers.Main).launch {
            val now = nowMillis()
            ProgramRepository.renameRoutine(
                routineId,
                filterProgramName(state.name).trim().ifBlank { "Routine" },
            )
            AppDb.db.workSetDao().deleteForRoutine(routineId)
            state.workSets.forEachIndexed { wsIdx, draft ->
                val wsId = AppDb.db.workSetDao().insert(
                    WorkSetEntity(
                        routineId = routineId,
                        exerciseId = draft.exercise.id,
                        position = wsIdx + 1,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
                draft.sets.forEachIndexed { sIdx, set ->
                    AppDb.db.workSetDetailDao().insert(
                        WorkSetDetailEntity(
                            workSetId = wsId,
                            position = sIdx + 1,
                            targetWeight = set.rawWeight ?: set.weight.toDoubleOrNull(),
                            targetReps = set.reps.toIntOrNull(),
                            targetDuration = parseDurationSeconds(set.duration),
                            targetDistance = set.rawDistance ?: set.distance.toDoubleOrNull(),
                            setType = set.setType,
                            weightUnit = set.recordedUnit,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                }
            }
            _uiState.value = _uiState.value.copy(saving = false)
            onSaved()
        }
    }

    private fun updateWorkSet(index: Int, transform: (DraftWorkSet) -> DraftWorkSet) {
        userEdited = true
        val current = _uiState.value
        _uiState.value = current.copy(
            workSets = current.workSets.mapIndexed { i, ws -> if (i == index) transform(ws) else ws },
        )
    }
}

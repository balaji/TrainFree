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
    val supersetGroup: Int? = null,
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
        if (supersetGroup != null) return false
        if (setIndex !in sets.indices) return false
        val prevType = sets.getOrNull(setIndex - 1)?.setType ?: return false
        return prevType == SetType.NORMAL || prevType == SetType.DROP
    }
}

/** Standalone exercise option offered when pairing an existing exercise into a superset. */
data class PairableExerciseOption(
    val index: Int,
    val exercise: Exercise,
)

/** Visual block in a routine: either a standalone [DraftWorkSet] or a paired A+B superset. */
data class RoutineBlock(
    val key: Long,
    val indexA: Int,
    val workSetA: DraftWorkSet,
    val indexB: Int? = null,
    val workSetB: DraftWorkSet? = null,
    val supersetGroup: Int? = null,
) {
    val isSuperset: Boolean get() = workSetB != null && indexB != null && supersetGroup != null

    val roundCount: Int
        get() = if (isSuperset) minOf(workSetA.sets.size, workSetB!!.sets.size) else workSetA.sets.size

    val workingRoundCount: Int
        get() = (0 until roundCount).count { workSetA.sets[it].setType == SetType.NORMAL }

    fun workingRoundNumber(roundIndex: Int): Int {
        if (roundIndex !in 0 until roundCount) return 0
        return (0..roundIndex).count { workSetA.sets[it].setType == SetType.NORMAL }
    }
}

data class RoutineDetailUiState(
    val loading: Boolean = true,
    val name: String = "",
    val workSets: List<DraftWorkSet> = emptyList(),
    val saving: Boolean = false,
) {
    val blocks: List<RoutineBlock>
        get() {
            val result = mutableListOf<RoutineBlock>()
            var i = 0
            while (i < workSets.size) {
                val first = workSets[i]
                val group = first.supersetGroup
                val second = workSets.getOrNull(i + 1)
                if (group != null && second != null && second.supersetGroup == group) {
                    result += RoutineBlock(
                        key = first.id,
                        indexA = i,
                        workSetA = first,
                        indexB = i + 1,
                        workSetB = second,
                        supersetGroup = group,
                    )
                    i += 2
                } else {
                    result += RoutineBlock(
                        key = first.id,
                        indexA = i,
                        workSetA = if (group != null) first.copy(supersetGroup = null) else first,
                    )
                    i += 1
                }
            }
            return result
        }

    fun pairableStandaloneWorkSets(excludingWorkSetIndex: Int): List<PairableExerciseOption> {
        val target = workSets.getOrNull(excludingWorkSetIndex) ?: return emptyList()
        if (target.supersetGroup != null) return emptyList()
        return blocks.mapNotNull { block ->
            if (block.isSuperset) return@mapNotNull null
            if (block.indexA == excludingWorkSetIndex) return@mapNotNull null
            if (block.workSetA.exercise.id == target.exercise.id) return@mapNotNull null
            PairableExerciseOption(index = block.indexA, exercise = block.workSetA.exercise)
        }
    }

    internal fun supersetPartnerIndex(workSetIndex: Int): Int? {
        val target = workSets.getOrNull(workSetIndex) ?: return null
        val group = target.supersetGroup ?: return null
        if (workSets.getOrNull(workSetIndex + 1)?.supersetGroup == group &&
            workSets.getOrNull(workSetIndex - 1)?.supersetGroup != group
        ) {
            return workSetIndex + 1
        }
        if (workSets.getOrNull(workSetIndex - 1)?.supersetGroup == group &&
            workSets.getOrNull(workSetIndex - 2)?.supersetGroup != group
        ) {
            return workSetIndex - 1
        }
        return null
    }

    private fun nextSupersetGroupId(): Int =
        (workSets.mapNotNull { it.supersetGroup }.maxOrNull() ?: 0) + 1

    internal fun addSuperset(
        idA: Long,
        idB: Long,
        exerciseA: Exercise,
        exerciseB: Exercise,
        unit: WeightUnit,
    ): RoutineDetailUiState {
        if (exerciseA.id == exerciseB.id) return this
        val groupId = nextSupersetGroupId()
        val wsA = DraftWorkSet(
            id = idA,
            exercise = exerciseA,
            sets = listOf(DraftSet(recordedUnit = unit)),
            supersetGroup = groupId,
        )
        val wsB = DraftWorkSet(
            id = idB,
            exercise = exerciseB,
            sets = listOf(DraftSet(recordedUnit = unit)),
            supersetGroup = groupId,
        )
        return copy(workSets = workSets + wsA + wsB)
    }

    internal fun pairWithNewExercise(
        workSetIndex: Int,
        idB: Long,
        exerciseB: Exercise,
        unit: WeightUnit,
    ): RoutineDetailUiState {
        val target = workSets.getOrNull(workSetIndex) ?: return this
        if (target.supersetGroup != null || target.exercise.id == exerciseB.id) return this
        val groupId = nextSupersetGroupId()
        val normalizedSetsA = target.sets.ifEmpty { listOf(DraftSet(recordedUnit = unit)) }
            .map { if (it.setType == SetType.DROP) it.copy(setType = SetType.NORMAL) else it }
        val wsA = target.copy(sets = normalizedSetsA, supersetGroup = groupId)
        val wsB = DraftWorkSet(
            id = idB,
            exercise = exerciseB,
            sets = normalizedSetsA.map { DraftSet(setType = it.setType, recordedUnit = unit) },
            supersetGroup = groupId,
        )
        val nextList = workSets.toMutableList()
        nextList[workSetIndex] = wsA
        nextList.add(workSetIndex + 1, wsB)
        return copy(workSets = nextList)
    }

    internal fun pairWithExistingExercise(
        indexA: Int,
        indexB: Int,
        unit: WeightUnit,
    ): RoutineDetailUiState {
        if (indexA == indexB) return this
        val targetA = workSets.getOrNull(indexA) ?: return this
        val targetB = workSets.getOrNull(indexB) ?: return this
        if (targetA.supersetGroup != null || targetB.supersetGroup != null) return this
        if (targetA.exercise.id == targetB.exercise.id) return this

        val groupId = nextSupersetGroupId()
        val baseA = targetA.sets.ifEmpty { listOf(DraftSet(recordedUnit = unit)) }
            .map { if (it.setType == SetType.DROP) it.copy(setType = SetType.NORMAL) else it }
        val baseB = targetB.sets.ifEmpty { listOf(DraftSet(recordedUnit = unit)) }
            .map { if (it.setType == SetType.DROP) it.copy(setType = SetType.NORMAL) else it }
        val roundCount = maxOf(baseA.size, baseB.size)

        val paddedA = List(roundCount) { idx ->
            baseA.getOrNull(idx) ?: DraftSet(setType = baseB[idx].setType, recordedUnit = unit)
        }
        val paddedB = List(roundCount) { idx ->
            val setType = paddedA[idx].setType
            (baseB.getOrNull(idx) ?: DraftSet(recordedUnit = unit)).copy(setType = setType)
        }

        val wsA = targetA.copy(sets = paddedA, supersetGroup = groupId)
        val wsB = targetB.copy(sets = paddedB, supersetGroup = groupId)

        val nextList = workSets.toMutableList()
        nextList[indexA] = wsA
        nextList.removeAt(indexB)
        val insertIndex = if (indexB < indexA) indexA else indexA + 1
        nextList.add(insertIndex, wsB)
        return copy(workSets = nextList)
    }

    internal fun swapSuperset(indexA: Int): RoutineDetailUiState {
        val partner = supersetPartnerIndex(indexA) ?: return this
        val firstIdx = minOf(indexA, partner)
        val secondIdx = firstIdx + 1
        val nextList = workSets.toMutableList()
        val a = nextList[firstIdx]
        val b = nextList[secondIdx]
        nextList[firstIdx] = b
        nextList[secondIdx] = a
        return copy(workSets = nextList)
    }

    internal fun separateSuperset(indexA: Int): RoutineDetailUiState {
        val partner = supersetPartnerIndex(indexA) ?: return this
        val firstIdx = minOf(indexA, partner)
        val secondIdx = firstIdx + 1
        return copy(
            workSets = workSets.mapIndexed { i, ws ->
                if (i == firstIdx || i == secondIdx) ws.copy(supersetGroup = null) else ws
            },
        )
    }

    internal fun removeSupersetAt(indexA: Int): RoutineDetailUiState {
        val partner = supersetPartnerIndex(indexA) ?: return this
        val firstIdx = minOf(indexA, partner)
        val secondIdx = firstIdx + 1
        return copy(
            workSets = workSets.filterIndexed { i, _ -> i != firstIdx && i != secondIdx },
        )
    }

    internal fun moveBlock(fromBlock: Int, toBlock: Int): RoutineDetailUiState {
        val currentBlocks = blocks
        if (fromBlock !in currentBlocks.indices || toBlock !in currentBlocks.indices || fromBlock == toBlock) {
            return this
        }
        val reordered = currentBlocks.toMutableList()
        val moved = reordered.removeAt(fromBlock)
        reordered.add(toBlock, moved)
        return copy(
            workSets = reordered.flatMap { block ->
                if (block.isSuperset) listOf(block.workSetA, block.workSetB!!) else listOf(block.workSetA)
            },
        )
    }

    internal fun addSetAt(workSetIndex: Int, unit: WeightUnit): RoutineDetailUiState {
        val ws = workSets.getOrNull(workSetIndex) ?: return this
        val partner = supersetPartnerIndex(workSetIndex)
        return copy(
            workSets = workSets.mapIndexed { i, item ->
                if (i == workSetIndex || i == partner) {
                    item.copy(sets = item.sets + DraftSet(recordedUnit = unit))
                } else {
                    item
                }
            },
        )
    }

    internal fun setSetTypeAt(
        workSetIndex: Int,
        setIndex: Int,
        setType: SetType,
        displayUnit: WeightUnit = WeightUnit.METRIC,
    ): RoutineDetailUiState {
        val ws = workSets.getOrNull(workSetIndex) ?: return this
        val set = ws.sets.getOrNull(setIndex) ?: return this
        val partner = supersetPartnerIndex(workSetIndex)
        if (partner != null) {
            if (setType == SetType.DROP) return this
            val partnerWs = workSets[partner]
            if (set.setType == setType && partnerWs.sets.getOrNull(setIndex)?.setType == setType) {
                return this
            }
            return copy(
                workSets = workSets.mapIndexed { i, item ->
                    if (i == workSetIndex || i == partner) {
                        item.copy(
                            sets = item.sets.mapIndexed { sIdx, s ->
                                if (sIdx == setIndex) s.copy(setType = setType) else s
                            },
                        )
                    } else {
                        item
                    }
                },
            )
        }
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
        val partner = supersetPartnerIndex(workSetIndex)
        if (partner != null) {
            val minSize = minOf(ws.sets.size, workSets[partner].sets.size)
            if (minSize <= 1) return this
            return copy(
                workSets = workSets.mapIndexed { i, item ->
                    if (i == workSetIndex || i == partner) {
                        item.copy(sets = item.sets.filterIndexed { idx, _ -> idx != setIndex })
                    } else {
                        item
                    }
                },
            )
        }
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
        val rawDrafts = workSets.mapNotNull { ws ->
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
                supersetGroup = ws.supersetGroup,
            )
        }
        val draftWorkSets = normalizeLoadedDraftWorkSets(rawDrafts, currentWeightUnit)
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

    fun addSuperset(exerciseA: Exercise, exerciseB: Exercise) {
        userEdited = true
        val idA = nextId++
        val idB = nextId++
        _uiState.value = _uiState.value.addSuperset(idA, idB, exerciseA, exerciseB, currentWeightUnit)
    }

    fun pairWithNewExercise(workSetIndex: Int, exerciseB: Exercise) {
        userEdited = true
        val idB = nextId++
        _uiState.value = _uiState.value.pairWithNewExercise(workSetIndex, idB, exerciseB, currentWeightUnit)
    }

    fun pairWithExistingExercise(indexA: Int, indexB: Int) {
        userEdited = true
        _uiState.value = _uiState.value.pairWithExistingExercise(indexA, indexB, currentWeightUnit)
    }

    fun swapSuperset(indexA: Int) {
        userEdited = true
        _uiState.value = _uiState.value.swapSuperset(indexA)
    }

    fun separateSuperset(indexA: Int) {
        userEdited = true
        _uiState.value = _uiState.value.separateSuperset(indexA)
    }

    fun removeSuperset(indexA: Int) {
        userEdited = true
        _uiState.value = _uiState.value.removeSupersetAt(indexA)
    }

    fun addSet(workSetIndex: Int) {
        userEdited = true
        _uiState.value = _uiState.value.addSetAt(workSetIndex, currentWeightUnit)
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

    fun moveBlock(fromBlock: Int, toBlock: Int) {
        userEdited = true
        _uiState.value = _uiState.value.moveBlock(fromBlock, toBlock)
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
            val normalized = normalizeWorkSetsForPersistence(state.workSets)
            normalized.forEachIndexed { wsIdx, draft ->
                val wsId = AppDb.db.workSetDao().insert(
                    WorkSetEntity(
                        routineId = routineId,
                        exerciseId = draft.exercise.id,
                        position = wsIdx + 1,
                        createdAt = now,
                        updatedAt = now,
                        supersetGroup = draft.supersetGroup,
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

internal fun normalizeLoadedDraftWorkSets(
    raw: List<DraftWorkSet>,
    unit: WeightUnit,
): List<DraftWorkSet> {
    val result = mutableListOf<DraftWorkSet>()
    var nextGroup = 1
    var i = 0
    while (i < raw.size) {
        val first = raw[i]
        val group = first.supersetGroup
        val second = raw.getOrNull(i + 1)
        if (group != null && second != null && second.supersetGroup == group) {
            val gid = nextGroup++
            val baseA = first.sets.ifEmpty { listOf(DraftSet(recordedUnit = unit)) }
                .map { if (it.setType == SetType.DROP) it.copy(setType = SetType.NORMAL) else it }
            val baseB = second.sets.ifEmpty { listOf(DraftSet(recordedUnit = unit)) }
                .map { if (it.setType == SetType.DROP) it.copy(setType = SetType.NORMAL) else it }
            val count = maxOf(baseA.size, baseB.size)
            val paddedA = List(count) { idx ->
                baseA.getOrNull(idx) ?: DraftSet(setType = baseB[idx].setType, recordedUnit = unit)
            }
            val paddedB = List(count) { idx ->
                (baseB.getOrNull(idx) ?: DraftSet(recordedUnit = unit)).copy(setType = paddedA[idx].setType)
            }
            result += first.copy(sets = paddedA, supersetGroup = gid)
            result += second.copy(sets = paddedB, supersetGroup = gid)
            i += 2
        } else {
            result += first.copy(supersetGroup = null)
            i += 1
        }
    }
    return result
}

private fun normalizeWorkSetsForPersistence(workSets: List<DraftWorkSet>): List<DraftWorkSet> {
    val result = mutableListOf<DraftWorkSet>()
    var nextGroup = 1
    var i = 0
    while (i < workSets.size) {
        val first = workSets[i]
        val group = first.supersetGroup
        val second = workSets.getOrNull(i + 1)
        if (group != null && second != null && second.supersetGroup == group) {
            val gid = nextGroup++
            result += first.copy(supersetGroup = gid)
            result += second.copy(supersetGroup = gid)
            i += 2
        } else {
            result += first.copy(supersetGroup = null)
            i += 1
        }
    }
    return result
}

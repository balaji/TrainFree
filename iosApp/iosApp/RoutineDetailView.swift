import SwiftUI
import SharedUI

private struct PairSourceTarget: Identifiable {
    let id: Int
}

struct RoutineDetailView: View {
    @Environment(\.dismiss) private var dismiss
    let routineId: Int64
    let isNew: Bool
    let onStartWorkout: (WorkoutSessionTarget) -> Void
    @State private var isEditing: Bool
    @State private var formState: RoutineFormState
    @State private var uiState: RoutineDetailUiState
    @State private var formVersion = 0
    @State private var nameBeforeEdit = ""
    @State private var showExercisePicker = false
    @State private var showSupersetPicker = false
    @State private var pairTarget: PairSourceTarget?
    @State private var weightUnit: WeightUnit = .metric
    @State private var restTimerDurationSeconds: Int = Int(WorkoutSessionFormStateKt.REST_TIMER_DURATION_SECONDS)
    @State private var pendingWorkoutTarget: WorkoutSessionTarget?
    @State private var hasActiveSession = WorkoutSessionRepository.shared.activeSession.value != nil

    @State private var reorder = ExerciseReorderModel()

    init(
        routineId: Int64,
        title: String,
        isNew: Bool = false,
        onStartWorkout: @escaping (WorkoutSessionTarget) -> Void = { _ in }
    ) {
        self.routineId = routineId
        self.isNew = isNew
        self.onStartWorkout = onStartWorkout
        let state = RoutineFormState(routineId: routineId, initialName: title)
        _formState = State(initialValue: state)
        _uiState = State(initialValue: state.uiState.value)
        _isEditing = State(initialValue: isNew)
    }

    var body: some View {
        ZStack {
            if uiState.loading {
                ProgressView()
            } else if isEditing {
                routineForm
            } else {
                routineReadOnly
            }
            if isEditing && reorder.activeIndex != nil {
                ExerciseReorderOverlay(
                    model: $reorder,
                    names: uiState.blocks.map { block in
                        if let workSetB = block.workSetB, block.isSuperset {
                            return L10n.supersetTitle(block.workSetA.exercise.name, workSetB.exercise.name)
                        }
                        return block.workSetA.exercise.name
                    }
                )
                    .transition(.opacity)
                    .zIndex(1)
            }
        }
        .navigationTitle(uiState.name.isEmpty ? L10n.routine : uiState.name)
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(isEditing && !isNew)
        .workoutInProgressAlert(pendingTarget: $pendingWorkoutTarget, onProceed: onStartWorkout)
        .toolbar {
            if isEditing {
                if !isNew {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(L10n.cancel) {
                            formState = RoutineFormState(routineId: routineId, initialName: nameBeforeEdit)
                            formVersion += 1
                            isEditing = false
                        }
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    if uiState.saving {
                        ProgressView()
                    } else {
                        Button(L10n.save) {
                            let trimmed = uiState.name.trimmingCharacters(in: .whitespaces)
                            let savedName = trimmed.isEmpty ? L10n.routine : trimmed
                            formState.save {
                                formState = RoutineFormState(routineId: routineId, initialName: savedName)
                                formVersion += 1
                                isEditing = false
                            }
                        }
                    }
                }
            } else {
                ToolbarItem(placement: .primaryAction) {
                    Button(L10n.edit) {
                        nameBeforeEdit = uiState.name
                        isEditing = true
                    }
                }
            }
        }
        .sheet(isPresented: $showExercisePicker) {
            NavigationStack {
                ExercisesView(onExerciseSelected: { exercise in
                    formState.addExercise(exercise: exercise)
                    showExercisePicker = false
                })
                .navigationTitle(L10n.addExercise)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(L10n.cancel) { showExercisePicker = false }
                    }
                }
            }
        }
        .sheet(isPresented: $showSupersetPicker) {
            SupersetExercisePickerView { exerciseA, exerciseB in
                formState.addSuperset(exerciseA: exerciseA, exerciseB: exerciseB)
            }
        }
        .sheet(item: $pairTarget) { target in
            if let workSet = uiState.workSets[safe: target.id] {
                PairSupersetPickerView(
                    exerciseA: workSet.exercise,
                    pairableOptions: uiState.pairableStandaloneWorkSets(excludingWorkSetIndex: Int32(target.id)),
                    pairSectionTitle: L10n.supersetPairExistingRoutineSection,
                    onPairExisting: { indexB in
                        formState.pairWithExistingExercise(indexA: Int32(target.id), indexB: Int32(indexB))
                    },
                    onPairNew: { exerciseB in
                        formState.pairWithNewExercise(workSetIndex: Int32(target.id), exerciseB: exerciseB)
                    }
                )
            }
        }
        .task(id: formVersion) {
            formState.setDisplayUnit(unit: weightUnit)
            for await state in formState.uiState {
                uiState = state
            }
        }
        // Picks up "update routine" from the workout-complete pop-up. Restarts
        // when this view reappears, and the StateFlow replays its current
        // value, so a bump made while it was covered is still caught.
        .task(id: formVersion) {
            for await _ in ProgramRepository.shared.routineStructureRevision {
                formState.refreshIfStale()
            }
        }
        .task {
            for await settings in UserSettingsRepository.shared.settings {
                weightUnit = settings.weightUnit
                restTimerDurationSeconds = Int(settings.restTimerDurationSeconds)
                formState.setDisplayUnit(unit: settings.weightUnit)
            }
        }
        .task {
            for await session in WorkoutSessionRepository.shared.activeSession {
                hasActiveSession = (session != nil)
            }
        }
    }

    // MARK: - Read-only view

    private var routineReadOnly: some View {
        ZStack(alignment: .bottom) {
            List {
                let blocks = uiState.blocks
                if blocks.isEmpty {
                    Text(L10n.routineNoExercises)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(blocks, id: \.key) { block in
                        if block.isSuperset, let workSetB = block.workSetB {
                            Text(L10n.setsBySuperset(Int(block.workingRoundCount), block.workSetA.exercise.name, workSetB.exercise.name))
                        } else {
                            Text(L10n.setsByExercise(Int(block.workSetA.workingSetCount), block.workSetA.exercise.name))
                        }
                    }
                }
            }

            if !uiState.workSets.isEmpty {
                Button {
                    requestStartWorkout(
                        WorkoutSessionTarget(
                            routineId: routineId,
                            title: uiState.name.isEmpty ? L10n.workout : uiState.name
                        ),
                        pendingTarget: $pendingWorkoutTarget,
                        onProceed: onStartWorkout
                    )
                } label: {
                    Image(systemName: "play.fill")
                        .font(.title2)
                        .foregroundStyle(.white)
                        .frame(width: 56, height: 56)
                        .background(Color.appIconBackground)
                        .clipShape(Circle())
                        .shadow(color: Color.appIconBackground.opacity(0.3), radius: 8, y: 4)
                }
                .padding(.bottom, hasActiveSession ? 92 : 24)
                .animation(.easeInOut(duration: 0.2), value: hasActiveSession)
            }
        }
    }

    // MARK: - Editable form

    private var routineForm: some View {
        List {
            Section {
                TextField(L10n.name, text: Binding(
                    get: { uiState.name },
                    set: { formState.updateName(value: $0) }
                ))
            }

            let blocks = uiState.blocks
            ForEach(Array(blocks.enumerated()), id: \.element.key) { blockIdx, block in
                if block.isSuperset {
                    SupersetCardView(
                        block: block,
                        formState: formState,
                        weightUnit: weightUnit,
                        restTimerDurationSeconds: restTimerDurationSeconds,
                        onReorderStart: { startY in
                            withAnimation(.easeOut(duration: 0.15)) {
                                reorder.begin(index: blockIdx, fingerY: startY)
                            }
                            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                        },
                        onReorderChanged: { y in reorder.update(fingerY: y) },
                        onReorderEnded: { commitReorder() }
                    )
                    .listRowInsets(EdgeInsets(top: 6, leading: 12, bottom: 6, trailing: 12))
                    .listRowSeparator(.hidden)
                    .swipeActions(edge: .trailing) {
                        Button(role: .destructive) {
                            formState.removeSuperset(indexA: block.indexA)
                        } label: {
                            Label(L10n.delete, systemImage: "trash")
                        }
                    }
                } else {
                    let wsIndex = Int(block.indexA)
                    ExerciseCardView(
                        wsIndex: wsIndex,
                        workSet: block.workSetA,
                        formState: formState,
                        weightUnit: weightUnit,
                        restTimerDurationSeconds: restTimerDurationSeconds,
                        onCreateSuperset: {
                            pairTarget = PairSourceTarget(id: wsIndex)
                        },
                        onDelete: {
                            formState.removeExercise(workSetIndex: Int32(wsIndex))
                        },
                        onReorderStart: { startY in
                            withAnimation(.easeOut(duration: 0.15)) {
                                reorder.begin(index: blockIdx, fingerY: startY)
                            }
                            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                        },
                        onReorderChanged: { y in reorder.update(fingerY: y) },
                        onReorderEnded: { commitReorder() }
                    )
                    .swipeActions(edge: .trailing) {
                        Button(role: .destructive) {
                            formState.removeExercise(workSetIndex: Int32(wsIndex))
                        } label: {
                            Label(L10n.delete, systemImage: "trash")
                        }
                    }
                }
            }

            Button {
                showExercisePicker = true
            } label: {
                Label(L10n.addExercise, systemImage: "plus")
            }

            Button {
                showSupersetPicker = true
            } label: {
                Label(L10n.addSuperset, systemImage: "plus.square.on.square")
            }
        }
        .scrollDisabled(reorder.activeIndex != nil)
    }

    private func commitReorder() {
        if let from = reorder.activeIndex,
           let to = reorder.targetIndex(count: uiState.blocks.count),
           from != to {
            formState.moveBlock(fromBlock: Int32(from), toBlock: Int32(to))
        }
        withAnimation(.easeIn(duration: 0.2)) {
            reorder.activeIndex = nil
        }
    }
}

// MARK: - Editable exercise card

private struct ExerciseCardView: View {
    let wsIndex: Int
    let workSet: DraftWorkSet
    let formState: RoutineFormState
    let weightUnit: WeightUnit
    let restTimerDurationSeconds: Int
    let onCreateSuperset: () -> Void
    let onDelete: () -> Void
    var onReorderStart: (CGFloat) -> Void
    var onReorderChanged: (CGFloat) -> Void
    var onReorderEnded: () -> Void

    /// Only normal sets take a number; warm-up and drop sets show a marker.
    private func workingSetNumber(_ setIdx: Int) -> Int {
        workSet.sets.prefix(setIdx + 1).filter { $0.setType == .normal }.count
    }

    private var fields: [SetField] { SetFieldColumns.fields(for: workSet.type) }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(workSet.exercise.name)
                    .font(.headline)
                    .foregroundStyle(Color.accentColor)
                    .padding(.vertical, 6)
                    .reorderHandle(
                        onStart: onReorderStart,
                        onChanged: onReorderChanged,
                        onEnded: onReorderEnded
                    )
                Spacer()
                Menu {
                    Button(action: onCreateSuperset) {
                        Label(L10n.createSuperset, systemImage: "plus.square.on.square")
                    }
                    Button(role: .destructive, action: onDelete) {
                        Label(L10n.deleteExercise, systemImage: "trash")
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .foregroundStyle(.secondary)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
            }

            HStack {
                Text(L10n.columnSet)
                    .frame(width: 28)
                Text(weightUnit == .imperial ? L10n.columnLb : L10n.columnKg)
                    .frame(maxWidth: .infinity)
                ForEach(fields, id: \.self) { field in
                    Text(SetFieldColumns.label(for: field, weightUnit: weightUnit))
                        .frame(maxWidth: .infinity)
                }
                Spacer().frame(width: 36)
            }
            .font(.caption)
            .foregroundStyle(.secondary)
            .padding(.bottom, 4)

            ForEach(Array(workSet.sets.enumerated()), id: \.offset) { setIdx, set in
                HStack(spacing: 8) {
                    SetTypeCell(
                        setType: set.setType,
                        workingSetNumber: workingSetNumber(setIdx),
                        width: 28,
                        allowDropSet: workSet.canBeDropSet(setIndex: Int32(setIdx)),
                        onSetTypeChange: { setType in
                            formState.setSetType(
                                workSetIndex: Int32(wsIndex),
                                setIndex: Int32(setIdx),
                                setType: setType
                            )
                        }
                    )

                    TextField(
                        "0",
                        text: Binding(
                            get: { set.weight },
                            set: {
                                formState.updateWeight(
                                    workSetIndex: Int32(wsIndex),
                                    setIndex: Int32(setIdx),
                                    value: $0
                                )
                            }
                        )
                    )
                    .keyboardType(.decimalPad)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
                    .background(Color(.secondarySystemBackground))
                    .clipShape(RoundedRectangle(cornerRadius: 6))

                    ForEach(fields, id: \.self) { field in
                        fieldInput(field, setIdx: setIdx, set: set)
                    }

                    Button {
                        formState.removeSet(
                            workSetIndex: Int32(wsIndex),
                            setIndex: Int32(setIdx)
                        )
                    } label: {
                        Image(systemName: "minus.circle")
                            .foregroundStyle(
                                workSet.sets.count > 1 ? Color.secondary : Color.secondary.opacity(0.3)
                            )
                    }
                    .buttonStyle(.borderless)
                    .disabled(workSet.sets.count <= 1)
                    .frame(width: 32)
                }
                .padding(.vertical, 4)

                RestTimerIndicatorRow(
                    durationSeconds: restTimerDurationSeconds,
                    showLabel: workSet.hasRestTimerAfter(setIndex: Int32(setIdx))
                )
            }

            Button {
                formState.addSet(workSetIndex: Int32(wsIndex))
            } label: {
                Label(L10n.addSet, systemImage: "plus")
                    .font(.subheadline)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
            }
            .buttonStyle(.borderless)
            .foregroundStyle(Color.accentColor)
        }
        .padding(.vertical, 4)
    }

    /// The input cell for one measured column of a set row. Duration is a
    /// single h:mm box — the colon is auto-inserted by the shared filter, so
    /// the number pad suffices.
    @ViewBuilder
    private func fieldInput(_ field: SetField, setIdx: Int, set: DraftSet) -> some View {
        switch field {
        case .duration:
            TextField(
                L10n.durationPlaceholder,
                text: Binding(
                    get: { set.duration },
                    set: {
                        formState.updateDuration(
                            workSetIndex: Int32(wsIndex),
                            setIndex: Int32(setIdx),
                            value: $0
                        )
                    }
                )
            )
            .keyboardType(.numberPad)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 6))
        case .distance:
            TextField(
                "0",
                text: Binding(
                    get: { set.distance },
                    set: {
                        formState.updateDistance(
                            workSetIndex: Int32(wsIndex),
                            setIndex: Int32(setIdx),
                            value: $0
                        )
                    }
                )
            )
            .keyboardType(.decimalPad)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 6))
        default:
            TextField(
                "0",
                text: Binding(
                    get: { set.reps },
                    set: {
                        formState.updateReps(
                            workSetIndex: Int32(wsIndex),
                            setIndex: Int32(setIdx),
                            value: $0
                        )
                    }
                )
            )
            .keyboardType(.numberPad)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 6))
        }
    }

}

private struct SupersetCardView: View {
    let block: RoutineBlock
    let formState: RoutineFormState
    let weightUnit: WeightUnit
    let restTimerDurationSeconds: Int
    var onReorderStart: (CGFloat) -> Void
    var onReorderChanged: (CGFloat) -> Void
    var onReorderEnded: () -> Void

    var body: some View {
        if let workSetB = block.workSetB {
            let workSetA = block.workSetA
            let sameType = workSetA.type == workSetB.type
            let roundCount = Int(block.roundCount)
            HStack(spacing: 0) {
                Rectangle()
                    .fill(Color.accentColor)
                    .frame(width: 4)
                VStack(alignment: .leading, spacing: 0) {
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            SupersetPillBadge()
                            Spacer()
                            Menu {
                                Button {
                                    formState.swapSuperset(indexA: block.indexA)
                                } label: {
                                    Label(L10n.swapSuperset, systemImage: "arrow.up.arrow.down")
                                }
                                Button {
                                    formState.separateSuperset(indexA: block.indexA)
                                } label: {
                                    Label(L10n.separateSuperset, systemImage: "rectangle.split.2x1")
                                }
                                Button(role: .destructive) {
                                    formState.removeSuperset(indexA: block.indexA)
                                } label: {
                                    Label(L10n.deleteSuperset, systemImage: "trash")
                                }
                            } label: {
                                Image(systemName: "ellipsis.circle")
                                    .foregroundStyle(.secondary)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(.borderless)
                        }

                        HStack(spacing: 8) {
                            SupersetLetterBadge(letter: "A", color: SupersetStyle.tagAColor)
                            Text(workSetA.exercise.name)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(Color.accentColor)
                                .lineLimit(1)
                        }
                        HStack(spacing: 8) {
                            SupersetLetterBadge(letter: "B", color: SupersetStyle.tagBColor)
                            Text(workSetB.exercise.name)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(Color.accentColor)
                                .lineLimit(1)
                        }
                    }
                    .padding(.vertical, 6)
                    .reorderHandle(
                        onStart: onReorderStart,
                        onChanged: onReorderChanged,
                        onEnded: onReorderEnded
                    )

                    HStack {
                        Text(L10n.columnSet)
                            .frame(width: 32)
                        Text(weightUnit == .imperial ? L10n.columnLb : L10n.columnKg)
                            .frame(maxWidth: .infinity)
                        if sameType {
                            ForEach(SetFieldColumns.fields(for: workSetA.type), id: \.self) { field in
                                Text(SetFieldColumns.label(for: field, weightUnit: weightUnit))
                                    .frame(maxWidth: .infinity)
                            }
                        } else {
                            Spacer().frame(maxWidth: .infinity)
                        }
                        Spacer().frame(width: 32)
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.bottom, 4)

                    ForEach(0..<roundCount, id: \.self) { roundIdx in
                        let setA = workSetA.sets[roundIdx]
                        let setB = workSetB.sets[roundIdx]
                        let roundNum = Int(block.workingRoundNumber(roundIndex: Int32(roundIdx)))
                        let canDelete = roundCount > 1

                        HStack(alignment: .center, spacing: 8) {
                            VStack(spacing: 0) {
                                supersetSetRow(
                                    wsIndex: Int(block.indexA),
                                    roundIdx: roundIdx,
                                    set: setA,
                                    fields: SetFieldColumns.fields(for: workSetA.type),
                                    label: SetFieldColumns.supersetRoundLabel(setType: setA.setType, workingRoundNumber: roundNum, tag: "A"),
                                    tint: SupersetStyle.tagAColor,
                                    showFieldHints: !sameType
                                )

                                if let indexB = block.indexB {
                                    supersetSetRow(
                                        wsIndex: Int(indexB),
                                        roundIdx: roundIdx,
                                        set: setB,
                                        fields: SetFieldColumns.fields(for: workSetB.type),
                                        label: SetFieldColumns.supersetRoundLabel(setType: setB.setType, workingRoundNumber: roundNum, tag: "B"),
                                        tint: SupersetStyle.tagBColor,
                                        showFieldHints: !sameType
                                    )
                                }
                            }

                            Button {
                                formState.removeSet(
                                    workSetIndex: block.indexA,
                                    setIndex: Int32(roundIdx)
                                )
                            } label: {
                                Image(systemName: "minus.circle")
                                    .foregroundStyle(
                                        canDelete ? Color.secondary : Color.secondary.opacity(0.3)
                                    )
                            }
                            .buttonStyle(.borderless)
                            .disabled(!canDelete)
                            .frame(width: 32)
                        }

                        RestTimerIndicatorRow(
                            durationSeconds: restTimerDurationSeconds,
                            showLabel: true
                        )
                    }

                    Button {
                        formState.addSet(workSetIndex: block.indexA)
                    } label: {
                        Label(L10n.addSet, systemImage: "plus")
                            .font(.subheadline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.borderless)
                    .foregroundStyle(Color.accentColor)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
            }
            .background(Color.accentColor.opacity(0.06))
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .overlay(
                RoundedRectangle(cornerRadius: 12)
                    .stroke(Color.secondary.opacity(0.25), lineWidth: 1)
            )
        }
    }

    @ViewBuilder
    private func supersetSetRow(
        wsIndex: Int,
        roundIdx: Int,
        set: DraftSet,
        fields: [SetField],
        label: String,
        tint: Color,
        showFieldHints: Bool
    ) -> some View {
        HStack(spacing: 8) {
            SetTypeCell(
                setType: set.setType,
                workingSetNumber: 1,
                width: 32,
                allowDropSet: false,
                labelOverride: label,
                normalTintOverride: tint,
                onSetTypeChange: { setType in
                    formState.setSetType(
                        workSetIndex: block.indexA,
                        setIndex: Int32(roundIdx),
                        setType: setType
                    )
                }
            )

            TextField(
                "0",
                text: Binding(
                    get: { set.weight },
                    set: {
                        formState.updateWeight(
                            workSetIndex: Int32(wsIndex),
                            setIndex: Int32(roundIdx),
                            value: $0
                        )
                    }
                )
            )
            .keyboardType(.decimalPad)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 6))

            ForEach(fields, id: \.self) { field in
                supersetFieldInput(field, wsIndex: wsIndex, roundIdx: roundIdx, set: set, showFieldHints: showFieldHints)
            }
        }
        .padding(.vertical, 3)
    }

    @ViewBuilder
    private func supersetFieldInput(
        _ field: SetField,
        wsIndex: Int,
        roundIdx: Int,
        set: DraftSet,
        showFieldHints: Bool
    ) -> some View {
        let hint = showFieldHints ? SetFieldColumns.hintPlaceholder(for: field, weightUnit: weightUnit) : nil
        switch field {
        case .duration:
            TextField(
                hint ?? L10n.durationPlaceholder,
                text: Binding(
                    get: { set.duration },
                    set: {
                        formState.updateDuration(
                            workSetIndex: Int32(wsIndex),
                            setIndex: Int32(roundIdx),
                            value: $0
                        )
                    }
                )
            )
            .keyboardType(.numberPad)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 6))
        case .distance:
            TextField(
                hint ?? "0",
                text: Binding(
                    get: { set.distance },
                    set: {
                        formState.updateDistance(
                            workSetIndex: Int32(wsIndex),
                            setIndex: Int32(roundIdx),
                            value: $0
                        )
                    }
                )
            )
            .keyboardType(.decimalPad)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 6))
        default:
            TextField(
                hint ?? "0",
                text: Binding(
                    get: { set.reps },
                    set: {
                        formState.updateReps(
                            workSetIndex: Int32(wsIndex),
                            setIndex: Int32(roundIdx),
                            value: $0
                        )
                    }
                )
            )
            .keyboardType(.numberPad)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 6))
        }
    }
}

private extension Array {
    subscript(safe index: Int) -> Element? {
        indices.contains(index) ? self[index] : nil
    }
}

import SwiftUI
import SharedUI

/// Native SwiftUI workout session screen. Supports live workouts (creates or
/// resumes an in-progress session) as well as timerless logging/editing of
/// completed workouts from the Journal calendar.
struct WorkoutSessionView: View {
    enum Mode: Hashable {
        case live(routineId: Int64, title: String)
        case logCompleted(epochDay: Int64, title: String)
        case editCompleted(sessionId: Int64, title: String)

        var defaultTitle: String {
            switch self {
            case .live(_, let title),
                 .logCompleted(_, let title),
                 .editCompleted(_, let title):
                return title
            }
        }

        var isLive: Bool {
            if case .live = self { return true }
            return false
        }

        var allowsRoutineTemplate: Bool {
            if case .logCompleted = self { return true }
            return false
        }
    }

    @Environment(\.dismiss) private var dismiss
    let mode: Mode

    init(routineId: Int64, title: String) {
        self.mode = .live(routineId: routineId, title: title)
    }

    init(mode: Mode) {
        self.mode = mode
    }

    @State private var sessionId: Int64?
    @State private var formState: WorkoutSessionFormState?
    @State private var uiState: WorkoutSessionUiState = WorkoutSessionUiState(
        loading: true,
        exercises: [],
        saving: false,
        finished: false,
        discarded: false,
        deleted: false,
        startedAt: 0,
        restTimer: nil,
        isLiveSession: true,
        isEditingExisting: false,
        hasUnsavedChanges: false,
        sessionTitle: nil
    )
    @State private var showExercisePicker = false
    @State private var showSupersetPicker = false
    @State private var pairTarget: SessionPairTarget?
    @State private var selectedExerciseId: Int64?
    @State private var showRoutinePicker = false
    @State private var showDiscardConfirm = false
    @State private var showDiscardChangesConfirm = false
    @State private var showDeleteConfirm = false
    @State private var showNothingToSave = false
    @State private var ownSessionObserved = false
    @State private var reorder = ExerciseReorderModel()
    @State private var plateKeyboard: BarbellKeyboardState?
    @State private var plateNumericMode = false
    @State private var weightUnit: WeightUnit = .metric
    @State private var restTimerDurationSeconds: Int = Int(WorkoutSessionFormStateKt.REST_TIMER_DURATION_SECONDS)
    @State private var restRemainingSeconds = 0
    @State private var activeRowID: SessionSetRowID?
    @State private var focusTrigger = 0

    private var effectiveTitle: String {
        if let custom = uiState.sessionTitle, !custom.isEmpty {
            return custom
        }
        return mode.defaultTitle
    }

    private var sessionStartDate: Date? {
        guard mode.isLive, uiState.isLiveSession, uiState.startedAt > 0 else { return nil }
        return Date(timeIntervalSince1970: Double(uiState.startedAt) / 1000)
    }

    var body: some View {
        ZStack {
            if let formState, !uiState.loading {
                sessionBody(formState: formState)
            } else {
                ProgressView()
            }
            if reorder.activeIndex != nil {
                ExerciseReorderOverlay(
                    model: $reorder,
                    names: uiState.blocks.map { block in
                        if let exerciseB = block.exerciseB, block.isSuperset {
                            return L10n.supersetTitle(block.exerciseA.exercise.name, exerciseB.exercise.name)
                        }
                        return block.exerciseA.exercise.name
                    }
                )
                    .transition(.opacity)
                    .zIndex(1)
            }
        }
        .task { await bootstrap() }
        .task(id: sessionId) { await followActiveSession() }
        .task(id: plateKeyboard != nil) { await followPlateKeyboard() }
        .task {
            for await settings in UserSettingsRepository.shared.settings {
                weightUnit = settings.weightUnit
                restTimerDurationSeconds = Int(settings.restTimerDurationSeconds)
            }
        }
        .task(id: uiState.restTimer?.startedAtMillis) {
            await followRestTimer()
        }
        .navigationTitle(effectiveTitle)
        .navigationBarTitleDisplayMode(.inline)
        .interactiveDismissDisabled(!mode.isLive && uiState.hasUnsavedChanges)
        .onAppear {
            if mode.isLive {
                WorkoutSessionPresentation.shared.sessionScreenDidAppear()
            }
        }
        .onDisappear {
            if mode.isLive {
                WorkoutSessionPresentation.shared.sessionScreenDidDisappear()
            }
        }
        .toolbar {
            ToolbarItem(placement: .principal) {
                VStack(spacing: 0) {
                    Text(effectiveTitle)
                        .font(.headline)
                    if let sessionStartDate {
                        Text(sessionStartDate, style: .timer)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .monospacedDigit()
                    }
                }
            }
            if formState != nil {
                ToolbarItem(placement: .cancellationAction) {
                    if mode.isLive {
                        Button(role: .destructive) {
                            // The plate keyboard's weight field is a raw UIKit
                            // UITextField (opaque to SwiftUI's focus system), so
                            // presenting .alert() while it's still first
                            // responder can leave the alert stuck behind the
                            // custom keyboard, unresponsive to taps. Resign
                            // first responder first so the alert always shows on top.
                            dismissKeyboard()
                            activeRowID = nil
                            showDiscardConfirm = true
                        } label: {
                            Image(systemName: "xmark")
                        }
                        .tint(.red)
                    } else {
                        Button(L10n.cancel) {
                            dismissKeyboard()
                            activeRowID = nil
                            if uiState.hasUnsavedChanges {
                                showDiscardChangesConfirm = true
                            } else {
                                dismiss()
                            }
                        }
                    }
                }
                if !mode.isLive, uiState.isEditingExisting {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button(role: .destructive) {
                            dismissKeyboard()
                            activeRowID = nil
                            showDeleteConfirm = true
                        } label: {
                            Image(systemName: "trash")
                        }
                        .tint(.red)
                    }
                }
                ToolbarItem(placement: .primaryAction) {
                    if mode.isLive {
                        Button {
                            dismissKeyboard()
                            activeRowID = nil
                            if uiState.hasCompletedSets {
                                // Dismissal happens via followActiveSession() once
                                // the session leaves the in-progress state.
                                formState?.finish { }
                            } else {
                                showNothingToSave = true
                            }
                        } label: {
                            if uiState.saving {
                                ProgressView()
                            } else {
                                Image(systemName: "checkmark")
                            }
                        }
                        .disabled(uiState.saving || uiState.loading)
                    } else {
                        Button(L10n.save) {
                            dismissKeyboard()
                            activeRowID = nil
                            formState?.saveCompleted { }
                        }
                        .disabled(!uiState.canSaveCompleted)
                    }
                }
            }
        }
        .sheet(isPresented: $showExercisePicker) {
            NavigationStack {
                ExercisesView(onExerciseSelected: { exercise in
                    formState?.addExercise(exercise: exercise)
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
                formState?.addSuperset(exerciseA: exerciseA, exerciseB: exerciseB)
            }
        }
        .sheet(item: $pairTarget) { target in
            if target.id >= 0, target.id < uiState.exercises.count {
                let source = uiState.exercises[target.id]
                PairSupersetPickerView(
                    exerciseA: source.exercise,
                    pairableOptions: uiState.pairableStandaloneExercises(excludingExerciseIndex: Int32(target.id)),
                    pairSectionTitle: L10n.supersetPairExistingWorkoutSection,
                    onPairExisting: { indexB in
                        formState?.pairWithExistingExercise(indexA: Int32(target.id), indexB: Int32(indexB))
                    },
                    onPairNew: { exerciseB in
                        formState?.pairWithNewExercise(exerciseIndex: Int32(target.id), exerciseB: exerciseB)
                    }
                )
            }
        }
        .sheet(isPresented: $showRoutinePicker) {
            RoutineTemplatePickerSheet { routineId in
                formState?.loadRoutine(routineId: routineId)
                showRoutinePicker = false
            }
        }
        .navigationDestination(item: $selectedExerciseId) { exerciseId in
            ExerciseDetailView(exerciseId: exerciseId)
        }
        .alert(L10n.discardWorkoutTitle, isPresented: $showDiscardConfirm) {
            Button(L10n.discard, role: .destructive) {
                // Dismissal happens via followActiveSession() once the
                // session row is deleted.
                formState?.discard { }
            }
            Button(L10n.cancel, role: .cancel) {}
        } message: {
            Text(L10n.discardWorkoutMessage)
        }
        .alert(L10n.discardChangesTitle, isPresented: $showDiscardChangesConfirm) {
            Button(L10n.discard, role: .destructive) {
                dismiss()
            }
            Button(L10n.keepEditing, role: .cancel) {}
        } message: {
            Text(L10n.discardChangesMessage)
        }
        .alert(L10n.deleteWorkoutTitle, isPresented: $showDeleteConfirm) {
            Button(L10n.delete, role: .destructive) {
                formState?.deleteCompletedSession { }
            }
            Button(L10n.cancel, role: .cancel) {}
        } message: {
            Text(L10n.deleteWorkoutMessage)
        }
        .alert(L10n.nothingToSaveTitle, isPresented: $showNothingToSave) {
            Button(L10n.yes, role: .destructive) {
                formState?.discard { }
            }
            Button(L10n.no, role: .cancel) {}
        } message: {
            Text(L10n.nothingToSaveMessage)
        }
    }

    private func bootstrap() async {
        // `.task` restarts on every appearance (tab switches included); only
        // the first run may create/resume a session. Re-running resumeOrStart
        // after the session was discarded elsewhere would silently start a
        // brand-new session from a screen the user is trying to leave.
        if formState == nil {
            switch mode {
            case .live(let routineId, _):
                do {
                    let id = try await WorkoutSessionRepository.shared.resumeOrStart(routineId: routineId)
                    sessionId = id.int64Value
                    let state = WorkoutSessionRepository.shared.formState(sessionId: id.int64Value)
                    formState = state
                    uiState = state.uiState.value
                    updateRemainingSeconds(for: uiState.restTimer)
                    plateKeyboard = BarbellKeyboardState(formState: state)
                } catch {
                    // Bootstrap failure is fatal for this screen; falling back to
                    // dismiss is friendlier than showing a broken state.
                    dismiss()
                    return
                }
            case .logCompleted(let epochDay, _):
                let state = WorkoutSessionRepository.shared.doNewCompletedLogFormState(epochDay: epochDay)
                formState = state
                uiState = state.uiState.value
                plateKeyboard = BarbellKeyboardState(formState: state)
            case .editCompleted(let targetSessionId, _):
                let state = WorkoutSessionRepository.shared.editCompletedFormState(sessionId: targetSessionId)
                formState = state
                uiState = state.uiState.value
                plateKeyboard = BarbellKeyboardState(formState: state)
            }
        }
        guard let formState else { return }
        for await value in formState.uiState {
            uiState = value
            updateRemainingSeconds(for: value.restTimer)
            if value.finished || value.discarded || value.deleted {
                dismiss()
                return
            }
        }
    }

    private func updateRemainingSeconds(for timer: RestTimerTarget?) {
        guard let timer else {
            restRemainingSeconds = 0
            return
        }
        let nowMillis = Int64(Date().timeIntervalSince1970 * 1000)
        let remainingMs = timer.endsAtMillis - nowMillis
        restRemainingSeconds = max(0, Int((remainingMs + 999) / 1000))
    }

    /// Mirrors the plate keyboard's mode so each `PlateWeightField` swaps
    /// between the plate panel and the system decimal pad.
    private func followPlateKeyboard() async {
        guard let plateKeyboard else { return }
        for await state in plateKeyboard.uiState {
            plateNumericMode = state.numericMode
        }
    }

    /// Pops this screen as soon as its session stops being the in-progress
    /// one — whether it was finished or discarded here, from the mini bar on
    /// another screen, or while this instance sat off-screen in the
    /// navigation stack. Sole dismissal path for finish/discard, so the
    /// screen and the mini bar both follow the same repository state.
    /// Only acts once it has seen its own session, so an emission for an
    /// unrelated older session can't pop a screen that's still bootstrapping.
    private func followActiveSession() async {
        guard mode.isLive, let sessionId else { return }
        for await session in WorkoutSessionRepository.shared.activeSession {
            if session?.sessionId == sessionId {
                ownSessionObserved = true
            } else if ownSessionObserved {
                dismiss()
                return
            }
        }
    }

    /// Ticks the 2-minute rest countdown display under the completed set while
    /// this screen is visible; completion alerts and background notifications
    /// are owned at the app root (`ContentView`) so navigating away doesn't
    /// interrupt the timer.
    private func followRestTimer() async {
        guard mode.isLive, let timer = uiState.restTimer else {
            restRemainingSeconds = 0
            return
        }
        while !Task.isCancelled {
            let nowMillis = Int64(Date().timeIntervalSince1970 * 1000)
            let remainingMs = timer.endsAtMillis - nowMillis
            if remainingMs <= 0 {
                restRemainingSeconds = 0
                break
            }
            restRemainingSeconds = Int((remainingMs + 999) / 1000)
            try? await Task.sleep(nanoseconds: 250_000_000)
        }
    }

    @ViewBuilder
    private func sessionBody(formState: WorkoutSessionFormState) -> some View {
        ScrollViewReader { proxy in
            List {
                Section(L10n.workoutTitle) {
                    TextField(
                        L10n.workoutTitle,
                        text: Binding(
                            get: { uiState.sessionTitle ?? "" },
                            set: { formState.updateTitle(title: $0) }
                        )
                    )
                }

                let blocks = uiState.blocks
                ForEach(Array(blocks.enumerated()), id: \.element.key) { blockIdx, block in
                    if block.isSuperset, let exerciseB = block.exerciseB, let indexB = block.indexB {
                        Section {
                            SessionSupersetSection(
                                block: block,
                                exIndexA: Int(block.indexA),
                                exIndexB: Int(indexB.int32Value),
                                exerciseA: block.exerciseA,
                                exerciseB: exerciseB,
                                formState: formState,
                                plateKeyboard: plateKeyboard,
                                plateNumericMode: plateNumericMode,
                                weightUnit: weightUnit,
                                isLiveSession: mode.isLive,
                                restTimerRoundIndex: (mode.isLive && uiState.restTimer?.exerciseId == exerciseB.id && restRemainingSeconds > 0)
                                    ? Int(uiState.restTimer!.setIndex)
                                    : nil,
                                restRemainingSeconds: restRemainingSeconds,
                                restTotalSeconds: Int(uiState.restTimer?.durationSeconds ?? WorkoutSessionFormStateKt.REST_TIMER_DURATION_SECONDS),
                                restTimerDurationSeconds: restTimerDurationSeconds,
                                onActivateRow: { rowExerciseId, roundIdx in
                                    activeRowID = SessionSetRowID(exerciseId: rowExerciseId, setIndex: roundIdx)
                                    focusTrigger += 1
                                },
                                onClearActiveRow: {
                                    activeRowID = nil
                                }
                            )
                        } header: {
                            HStack(alignment: .top) {
                                VStack(alignment: .leading, spacing: 4) {
                                    SupersetPillBadge()
                                    Button {
                                        dismissKeyboard()
                                        activeRowID = nil
                                        selectedExerciseId = block.exerciseA.exercise.id
                                    } label: {
                                        HStack(spacing: 6) {
                                            SupersetLetterBadge(letter: "A", color: SupersetStyle.tagAColor)
                                            Text(block.exerciseA.exercise.name)
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(Color.accentColor)
                                                .textCase(nil)
                                                .lineLimit(1)
                                        }
                                    }
                                    .buttonStyle(.plain)
                                    Button {
                                        dismissKeyboard()
                                        activeRowID = nil
                                        selectedExerciseId = exerciseB.exercise.id
                                    } label: {
                                        HStack(spacing: 6) {
                                            SupersetLetterBadge(letter: "B", color: SupersetStyle.tagBColor)
                                            Text(exerciseB.exercise.name)
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(Color.accentColor)
                                                .textCase(nil)
                                                .lineLimit(1)
                                        }
                                    }
                                    .buttonStyle(.plain)
                                }
                                .reorderHandle(
                                    onStart: { startY in
                                        activeRowID = nil
                                        withAnimation(.easeOut(duration: 0.15)) {
                                            reorder.begin(index: blockIdx, fingerY: startY)
                                        }
                                        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                                    },
                                    onChanged: { y in reorder.update(fingerY: y) },
                                    onEnded: { commitReorder() }
                                )
                                Spacer()
                                Menu {
                                    Button {
                                        dismissKeyboard()
                                        activeRowID = nil
                                        plateKeyboard?.close()
                                        formState.swapSuperset(indexA: block.indexA)
                                    } label: {
                                        Label(L10n.swapSuperset, systemImage: "arrow.up.arrow.down")
                                    }
                                    Button {
                                        dismissKeyboard()
                                        activeRowID = nil
                                        plateKeyboard?.close()
                                        formState.separateSuperset(indexA: block.indexA)
                                    } label: {
                                        Label(L10n.separateSuperset, systemImage: "rectangle.split.2x1")
                                    }
                                    Button(role: .destructive) {
                                        dismissKeyboard()
                                        activeRowID = nil
                                        plateKeyboard?.close()
                                        formState.removeSuperset(indexA: block.indexA)
                                    } label: {
                                        Label(L10n.deleteSuperset, systemImage: "trash")
                                    }
                                } label: {
                                    Image(systemName: "ellipsis.circle")
                                        .foregroundStyle(.secondary)
                                        .contentShape(Rectangle())
                                }
                                .textCase(nil)
                            }
                        }
                    } else {
                        let exIndex = Int(block.indexA)
                        let exercise = block.exerciseA
                        Section {
                            SessionExerciseSection(
                                exIndex: exIndex,
                                exercise: exercise,
                                formState: formState,
                                plateKeyboard: plateKeyboard,
                                plateNumericMode: plateNumericMode,
                                weightUnit: weightUnit,
                                isLiveSession: mode.isLive,
                                restTimerSetIndex: (mode.isLive && uiState.restTimer?.exerciseId == exercise.id && restRemainingSeconds > 0)
                                    ? Int(uiState.restTimer!.setIndex)
                                    : nil,
                                restRemainingSeconds: restRemainingSeconds,
                                restTotalSeconds: Int(uiState.restTimer?.durationSeconds ?? WorkoutSessionFormStateKt.REST_TIMER_DURATION_SECONDS),
                                restTimerDurationSeconds: restTimerDurationSeconds,
                                onActivateRow: { setIdx in
                                    activeRowID = SessionSetRowID(exerciseId: exercise.id, setIndex: setIdx)
                                    focusTrigger += 1
                                },
                                onClearActiveRow: {
                                    activeRowID = nil
                                }
                            )
                        } header: {
                            HStack {
                                Button {
                                    dismissKeyboard()
                                    activeRowID = nil
                                    selectedExerciseId = exercise.exercise.id
                                } label: {
                                    Text(exercise.exercise.name)
                                        .font(.headline)
                                        .foregroundStyle(Color.accentColor)
                                        .textCase(nil)
                                }
                                .buttonStyle(.plain)
                                .reorderHandle(
                                        onStart: { startY in
                                            activeRowID = nil
                                            withAnimation(.easeOut(duration: 0.15)) {
                                                reorder.begin(index: blockIdx, fingerY: startY)
                                            }
                                            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                                        },
                                        onChanged: { y in reorder.update(fingerY: y) },
                                        onEnded: { commitReorder() }
                                    )
                                Spacer()
                                Menu {
                                    Button {
                                        dismissKeyboard()
                                        activeRowID = nil
                                        plateKeyboard?.close()
                                        pairTarget = SessionPairTarget(id: exIndex)
                                    } label: {
                                        Label(L10n.createSuperset, systemImage: "plus.square.on.square")
                                    }
                                    Button(role: .destructive) {
                                        plateKeyboard?.close()
                                        formState.removeExercise(exerciseIndex: Int32(exIndex))
                                    } label: {
                                        Label(L10n.deleteExercise, systemImage: "trash")
                                    }
                                } label: {
                                    Image(systemName: "ellipsis.circle")
                                        .foregroundStyle(.secondary)
                                        // Enlarges the tap target without growing the header.
                                        .contentShape(Rectangle())
                                }
                                .textCase(nil)
                            }
                        }
                    }
                }

                Section {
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
                    if mode.allowsRoutineTemplate {
                        Button {
                            showRoutinePicker = true
                        } label: {
                            Label(L10n.copyFromRoutine, systemImage: "list.bullet.rectangle")
                        }
                    }
                }
            }
            .environment(\.defaultMinListRowHeight, 1)
            .scrollDisabled(reorder.activeIndex != nil)
            .onChange(of: focusTrigger) { _, _ in
                if let activeRowID {
                    withAnimation(.easeOut(duration: 0.25)) {
                        proxy.scrollTo(activeRowID)
                    }
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in
                if let activeRowID {
                    withAnimation(.easeOut(duration: 0.2)) {
                        proxy.scrollTo(activeRowID)
                    }
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidChangeFrameNotification)) { _ in
                if let activeRowID {
                    withAnimation(.easeOut(duration: 0.2)) {
                        proxy.scrollTo(activeRowID)
                    }
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
                activeRowID = nil
            }
        }
    }

    private func commitReorder() {
        if let from = reorder.activeIndex,
           let to = reorder.targetIndex(count: uiState.blocks.count),
           from != to {
            formState?.moveBlock(fromBlock: Int32(from), toBlock: Int32(to))
        }
        withAnimation(.easeIn(duration: 0.2)) {
            reorder.activeIndex = nil
        }
    }
}

private struct SessionPairTarget: Identifiable {
    let id: Int
}

private struct SessionSetRowID: Hashable {
    let exerciseId: Int64
    let setIndex: Int
}

private struct SessionSupersetSection: View {
    let block: SessionBlock
    let exIndexA: Int
    let exIndexB: Int
    let exerciseA: DraftSessionExercise
    let exerciseB: DraftSessionExercise
    let formState: WorkoutSessionFormState
    let plateKeyboard: BarbellKeyboardState?
    let plateNumericMode: Bool
    let weightUnit: WeightUnit
    let isLiveSession: Bool
    let restTimerRoundIndex: Int?
    let restRemainingSeconds: Int
    let restTotalSeconds: Int
    let restTimerDurationSeconds: Int
    let onActivateRow: (Int64, Int) -> Void
    let onClearActiveRow: () -> Void

    private var sameType: Bool { exerciseA.type == exerciseB.type }
    private var supersetRowTint: Color { Color.accentColor.opacity(0.06) }

    var body: some View {
        let roundCount = Int(block.roundCount)
        Group {
            HStack(spacing: 8) {
                Text(L10n.columnSet).frame(width: 32)
                Text(L10n.columnPrevious).frame(maxWidth: .infinity)
                Text(weightUnit == .imperial ? L10n.columnLb : L10n.columnKg).frame(maxWidth: .infinity)
                if sameType {
                    ForEach(SetFieldColumns.fields(for: exerciseA.type), id: \.self) { field in
                        Text(SetFieldColumns.label(for: field, weightUnit: weightUnit))
                            .frame(maxWidth: .infinity)
                    }
                } else {
                    Spacer().frame(maxWidth: .infinity)
                }
                if isLiveSession {
                    Spacer().frame(width: 28)
                }
            }
            .font(.caption)
            .foregroundStyle(.secondary)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets(top: 10, leading: 16, bottom: 4, trailing: 16))
            .listRowBackground(supersetRowTint)

            ForEach(0..<roundCount, id: \.self) { roundIdx in
                let setA = exerciseA.sets[roundIdx]
                let setB = exerciseB.sets[roundIdx]
                let roundNum = Int(block.workingRoundNumber(roundIndex: Int32(roundIdx)))

                VStack(spacing: 0) {
                    SessionSetRow(
                        workingSetNumber: roundNum,
                        previous: exerciseA.previousSet(setIndex: Int32(roundIdx)),
                        set: setA,
                        fields: SetFieldColumns.fields(for: exerciseA.type),
                        isLiveSession: isLiveSession,
                        readyToComplete: exerciseA.isSetReadyToComplete(setIndex: Int32(roundIdx)),
                        canBeDropSet: false,
                        plateKeyboard: exerciseA.usesPlateKeyboard ? plateKeyboard : nil,
                        plateNumericMode: plateNumericMode,
                        labelOverride: SetFieldColumns.supersetRoundLabel(setType: setA.setType, workingRoundNumber: roundNum, tag: "A"),
                        normalTintOverride: SupersetStyle.tagAColor,
                        weightUnit: weightUnit,
                        showFieldUnitPlaceholders: !sameType,
                        setColumnWidth: 32,
                        onOpenPlateKeypad: {
                            onActivateRow(exerciseA.id, roundIdx)
                            plateKeyboard?.open(
                                exerciseIndex: Int32(exIndexA),
                                setIndex: Int32(roundIdx),
                                exerciseId: exerciseA.exercise.id,
                                currentValue: setA.actualWeight
                            )
                        },
                        onFieldFocused: { onActivateRow(exerciseA.id, roundIdx) },
                        onSetTypeChange: { setType in
                            formState.setSetType(
                                exerciseIndex: Int32(exIndexA),
                                setIndex: Int32(roundIdx),
                                setType: setType
                            )
                        },
                        onWeightChange: {
                            formState.updateActualWeight(exerciseIndex: Int32(exIndexA), setIndex: Int32(roundIdx), value: $0)
                        },
                        onRepsChange: {
                            formState.updateActualReps(exerciseIndex: Int32(exIndexA), setIndex: Int32(roundIdx), value: $0)
                        },
                        onDurationChange: {
                            formState.updateActualDuration(exerciseIndex: Int32(exIndexA), setIndex: Int32(roundIdx), value: $0)
                        },
                        onDistanceChange: {
                            formState.updateActualDistance(exerciseIndex: Int32(exIndexA), setIndex: Int32(roundIdx), value: $0)
                        },
                        onToggleCompleted: {
                            dismissKeyboard()
                            onClearActiveRow()
                            plateKeyboard?.close()
                            formState.toggleCompleted(exerciseIndex: Int32(exIndexA), setIndex: Int32(roundIdx))
                        }
                    )

                    SessionSetRow(
                        workingSetNumber: roundNum,
                        previous: exerciseB.previousSet(setIndex: Int32(roundIdx)),
                        set: setB,
                        fields: SetFieldColumns.fields(for: exerciseB.type),
                        isLiveSession: isLiveSession,
                        readyToComplete: exerciseB.isSetReadyToComplete(setIndex: Int32(roundIdx)),
                        canBeDropSet: false,
                        plateKeyboard: exerciseB.usesPlateKeyboard ? plateKeyboard : nil,
                        plateNumericMode: plateNumericMode,
                        labelOverride: SetFieldColumns.supersetRoundLabel(setType: setB.setType, workingRoundNumber: roundNum, tag: "B"),
                        normalTintOverride: SupersetStyle.tagBColor,
                        weightUnit: weightUnit,
                        showFieldUnitPlaceholders: !sameType,
                        setColumnWidth: 32,
                        onOpenPlateKeypad: {
                            onActivateRow(exerciseA.id, roundIdx)
                            plateKeyboard?.open(
                                exerciseIndex: Int32(exIndexB),
                                setIndex: Int32(roundIdx),
                                exerciseId: exerciseB.exercise.id,
                                currentValue: setB.actualWeight
                            )
                        },
                        onFieldFocused: { onActivateRow(exerciseA.id, roundIdx) },
                        onSetTypeChange: { setType in
                            formState.setSetType(
                                exerciseIndex: Int32(exIndexA),
                                setIndex: Int32(roundIdx),
                                setType: setType
                            )
                        },
                        onWeightChange: {
                            formState.updateActualWeight(exerciseIndex: Int32(exIndexB), setIndex: Int32(roundIdx), value: $0)
                        },
                        onRepsChange: {
                            formState.updateActualReps(exerciseIndex: Int32(exIndexB), setIndex: Int32(roundIdx), value: $0)
                        },
                        onDurationChange: {
                            formState.updateActualDuration(exerciseIndex: Int32(exIndexB), setIndex: Int32(roundIdx), value: $0)
                        },
                        onDistanceChange: {
                            formState.updateActualDistance(exerciseIndex: Int32(exIndexB), setIndex: Int32(roundIdx), value: $0)
                        },
                        onToggleCompleted: {
                            dismissKeyboard()
                            onClearActiveRow()
                            plateKeyboard?.close()
                            formState.toggleCompleted(exerciseIndex: Int32(exIndexB), setIndex: Int32(roundIdx))
                        }
                    )

                    if isLiveSession {
                        if restTimerRoundIndex == roundIdx {
                            RestTimerCountdownRow(
                                remainingSeconds: restRemainingSeconds,
                                totalSeconds: restTotalSeconds
                            )
                        } else {
                            RestTimerIndicatorRow(
                                durationSeconds: restTimerDurationSeconds,
                                showLabel: true
                            )
                            .padding(.horizontal, 16)
                        }
                    }
                }
                .id(SessionSetRowID(exerciseId: exerciseA.id, setIndex: roundIdx))
                .listRowSeparator(.hidden)
                .listRowInsets(EdgeInsets())
                .listRowBackground(supersetRowTint)
                .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                    Button(role: .destructive) {
                        plateKeyboard?.close()
                        formState.removeSet(exerciseIndex: Int32(exIndexA), setIndex: Int32(roundIdx))
                    } label: {
                        Label(L10n.delete, systemImage: "trash")
                    }
                }
            }

            Button {
                formState.addSet(exerciseIndex: Int32(exIndexA))
            } label: {
                Label(L10n.addSet, systemImage: "plus")
                    .font(.subheadline)
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderless)
            .foregroundStyle(Color.accentColor)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 10, trailing: 16))
            .listRowBackground(supersetRowTint)
        }
    }
}

private struct SessionExerciseSection: View {
    let exIndex: Int
    let exercise: DraftSessionExercise
    let formState: WorkoutSessionFormState
    let plateKeyboard: BarbellKeyboardState?
    let plateNumericMode: Bool
    let weightUnit: WeightUnit
    let isLiveSession: Bool
    let restTimerSetIndex: Int?
    let restRemainingSeconds: Int
    let restTotalSeconds: Int
    let restTimerDurationSeconds: Int
    let onActivateRow: (Int) -> Void
    let onClearActiveRow: () -> Void

    /// Only normal sets take a number; warm-up and drop sets show a marker.
    private func workingSetNumber(_ setIdx: Int) -> Int {
        Int(exercise.workingSetNumber(setIndex: Int32(setIdx)))
    }

    private func previousLabel(_ setIdx: Int) -> String? {
        exercise.previousSet(setIndex: Int32(setIdx))
    }

    private var fields: [SetField] { SetFieldColumns.fields(for: exercise.type) }

    var body: some View {
        Group {
            HStack(spacing: 8) {
                Text(L10n.columnSet).frame(width: 28)
                Text(L10n.columnPrevious).frame(maxWidth: .infinity)
                Text(weightUnit == .imperial ? L10n.columnLb : L10n.columnKg).frame(maxWidth: .infinity)
                ForEach(fields, id: \.self) { field in
                    Text(SetFieldColumns.label(for: field, weightUnit: weightUnit))
                        .frame(maxWidth: .infinity)
                }
                if isLiveSession {
                    Spacer().frame(width: 28)
                }
            }
            .font(.caption)
            .foregroundStyle(.secondary)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets(top: 10, leading: 16, bottom: 4, trailing: 16))

            ForEach(Array(exercise.sets.enumerated()), id: \.offset) { setIdx, set in
                VStack(spacing: 0) {
                    SessionSetRow(
                        workingSetNumber: workingSetNumber(setIdx),
                        previous: previousLabel(setIdx),
                        set: set,
                        fields: fields,
                        isLiveSession: isLiveSession,
                        readyToComplete: exercise.isSetReadyToComplete(setIndex: Int32(setIdx)),
                        canBeDropSet: exercise.canBeDropSet(setIndex: Int32(setIdx)),
                        plateKeyboard: exercise.usesPlateKeyboard ? plateKeyboard : nil,
                        plateNumericMode: plateNumericMode,
                        onOpenPlateKeypad: {
                            onActivateRow(setIdx)
                            plateKeyboard?.open(
                                exerciseIndex: Int32(exIndex),
                                setIndex: Int32(setIdx),
                                exerciseId: exercise.exercise.id,
                                currentValue: set.actualWeight
                            )
                        },
                        onFieldFocused: {
                            onActivateRow(setIdx)
                        },
                        onSetTypeChange: { setType in
                            formState.setSetType(
                                exerciseIndex: Int32(exIndex),
                                setIndex: Int32(setIdx),
                                setType: setType
                            )
                        },
                        onWeightChange: {
                            formState.updateActualWeight(exerciseIndex: Int32(exIndex), setIndex: Int32(setIdx), value: $0)
                        },
                        onRepsChange: {
                            formState.updateActualReps(exerciseIndex: Int32(exIndex), setIndex: Int32(setIdx), value: $0)
                        },
                        onDurationChange: {
                            formState.updateActualDuration(
                                exerciseIndex: Int32(exIndex),
                                setIndex: Int32(setIdx),
                                value: $0
                            )
                        },
                        onDistanceChange: {
                            formState.updateActualDistance(
                                exerciseIndex: Int32(exIndex),
                                setIndex: Int32(setIdx),
                                value: $0
                            )
                        },
                        onToggleCompleted: {
                            dismissKeyboard()
                            onClearActiveRow()
                            plateKeyboard?.close()
                            formState.toggleCompleted(exerciseIndex: Int32(exIndex), setIndex: Int32(setIdx))
                        }
                    )

                    if isLiveSession {
                        if restTimerSetIndex == setIdx {
                            RestTimerCountdownRow(
                                remainingSeconds: restRemainingSeconds,
                                totalSeconds: restTotalSeconds
                            )
                        } else {
                            RestTimerIndicatorRow(
                                durationSeconds: restTimerDurationSeconds,
                                showLabel: exercise.hasRestTimerAfter(setIndex: Int32(setIdx))
                            )
                            .padding(.horizontal, 16)
                        }
                    }
                }
                .id(SessionSetRowID(exerciseId: exercise.id, setIndex: setIdx))
                .listRowSeparator(.hidden)
                .listRowInsets(EdgeInsets())
                .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                    Button(role: .destructive) {
                        formState.removeSet(exerciseIndex: Int32(exIndex), setIndex: Int32(setIdx))
                    } label: {
                        Label(L10n.delete, systemImage: "trash")
                    }
                }
            }

            Button {
                formState.addSet(exerciseIndex: Int32(exIndex))
            } label: {
                Label(L10n.addSet, systemImage: "plus")
                    .font(.subheadline)
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderless)
            .foregroundStyle(Color.accentColor)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 10, trailing: 16))
        }
    }
}

/// One set row: set-type cell, previous performance, weight and reps inputs,
/// and a completion checkbox. Turns green and briefly pops when checked.
private struct SessionSetRow: View {
    let workingSetNumber: Int
    let previous: String?
    let set: DraftSessionSet
    /// Measured columns for the owning exercise's type, in display order.
    let fields: [SetField]
    let isLiveSession: Bool
    /// Whether the set holds every value its type requires (from the shared
    /// `DraftSessionExercise.isSetReadyToComplete`, so the gating rule lives
    /// in Kotlin).
    let readyToComplete: Bool
    let canBeDropSet: Bool
    /// Non-nil only for barbell exercises; switches the weight input to the
    /// custom plate keyboard.
    let plateKeyboard: BarbellKeyboardState?
    let plateNumericMode: Bool
    var labelOverride: String? = nil
    var normalTintOverride: Color? = nil
    var weightUnit: WeightUnit = .metric
    var showFieldUnitPlaceholders: Bool = false
    var setColumnWidth: CGFloat = 28
    let onOpenPlateKeypad: () -> Void
    let onFieldFocused: () -> Void
    let onSetTypeChange: (SetType) -> Void
    let onWeightChange: (String) -> Void
    let onRepsChange: (String) -> Void
    let onDurationChange: (String) -> Void
    let onDistanceChange: (String) -> Void
    let onToggleCompleted: () -> Void

    private enum FocusedColumn: Hashable {
        case weight
        case field(SetField)
    }

    @FocusState private var focusedColumn: FocusedColumn?
    @State private var pop = false

    var body: some View {
        HStack(spacing: 8) {
            SetTypeCell(
                setType: set.setType,
                workingSetNumber: workingSetNumber,
                width: setColumnWidth,
                allowDropSet: canBeDropSet,
                labelOverride: labelOverride,
                normalTintOverride: normalTintOverride,
                onSetTypeChange: onSetTypeChange
            )

            Text(previous ?? "—")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .frame(maxWidth: .infinity)

            Group {
                if let plateKeyboard {
                    PlateWeightField(
                        placeholder: set.targetWeight.isEmpty ? "0" : set.targetWeight,
                        text: set.actualWeight,
                        numericMode: plateNumericMode,
                        keyboard: plateKeyboard,
                        onOpen: onOpenPlateKeypad,
                        onTextChange: onWeightChange
                    )
                } else {
                    TextField(
                        set.targetWeight.isEmpty ? "0" : set.targetWeight,
                        text: Binding(get: { set.actualWeight }, set: onWeightChange)
                    )
                    .keyboardType(.decimalPad)
                    .multilineTextAlignment(.center)
                    .focused($focusedColumn, equals: .weight)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 6))

            ForEach(fields, id: \.self) { field in
                fieldInput(field)
            }

            // A set needs every field its exercise type requires before it
            if isLiveSession {
                // can be completed; stays enabled while checked so stale rows
                // can be unchecked.
                let canComplete = set.completed || readyToComplete
                Button(action: onToggleCompleted) {
                    Image(systemName: set.completed ? "checkmark.square.fill" : "square")
                        .foregroundStyle(
                            set.completed
                                ? Color.green
                                : Color.secondary.opacity(canComplete ? 1 : 0.3)
                        )
                }
                .buttonStyle(.borderless)
                .disabled(!canComplete)
                .frame(width: 28)
            }
        }
        .scaleEffect(pop ? 1.04 : 1)
        .padding(.horizontal, 16)
        .padding(.vertical, 4)
        .background(completedRowBackground ?? Color.clear)
        .onChange(of: focusedColumn) { _, newValue in
            if newValue != nil {
                onFieldFocused()
            }
        }
        .onChange(of: set.completed) { _, completed in
            guard completed else { return }
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            withAnimation(.easeOut(duration: 0.12)) { pop = true }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) {
                withAnimation(.easeOut(duration: 0.18)) { pop = false }
            }
        }
    }

    private var completedRowBackground: Color? {
        guard isLiveSession && set.completed else { return nil }
        switch set.setType {
        case .warmup: return Color.purple.opacity(0.15)
        case .drop: return Color.red.opacity(0.15)
        default: return Color.green.opacity(0.15)
        }
    }

    /// The input cell for one measured column. Duration is a single h:mm box
    /// — the colon is auto-inserted by the shared filter, so the number pad
    /// suffices; the routine's target shows as the placeholder.
    @ViewBuilder
    private func fieldInput(_ field: SetField) -> some View {
        let hint = showFieldUnitPlaceholders ? SetFieldColumns.hintPlaceholder(for: field, weightUnit: weightUnit) : nil
        switch field {
        case .duration:
            actualBox(
                field: field,
                placeholder: set.targetDuration.isEmpty ? (hint ?? L10n.durationPlaceholder) : set.targetDuration,
                value: set.actualDuration,
                keyboard: .numberPad,
                onChange: onDurationChange
            )
        case .distance:
            actualBox(
                field: field,
                placeholder: set.targetDistance.isEmpty ? (hint ?? "0") : set.targetDistance,
                value: set.actualDistance,
                keyboard: .decimalPad,
                onChange: onDistanceChange
            )
        default:
            actualBox(
                field: field,
                placeholder: set.targetReps.isEmpty ? (hint ?? "0") : set.targetReps,
                value: set.actualReps,
                keyboard: .numberPad,
                onChange: onRepsChange
            )
        }
    }

    private func actualBox(
        field: SetField,
        placeholder: String,
        value: String,
        keyboard: UIKeyboardType,
        onChange: @escaping (String) -> Void
    ) -> some View {
        TextField(placeholder, text: Binding(get: { value }, set: onChange))
            .keyboardType(keyboard)
            .multilineTextAlignment(.center)
            .focused($focusedColumn, equals: .field(field))
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 6))
    }
}

/// Compact countdown row shown directly under the completed set while the
/// between-set rest timer is running.
private struct RestTimerCountdownRow: View {
    let remainingSeconds: Int
    let totalSeconds: Int

    private var formattedCountdown: String {
        let clamped = max(0, remainingSeconds)
        let minutes = clamped / 60
        let seconds = clamped % 60
        return String(format: "%d:%02d", minutes, seconds)
    }

    private var progress: Double {
        let total = Double(max(1, totalSeconds))
        return min(max(Double(remainingSeconds) / total, 0), 1)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Image(systemName: "bell.fill")
                    .font(.caption)
                    .foregroundStyle(Color.accentColor)
                Text(L10n.restTimerCountdown(formattedCountdown))
                    .font(.caption.weight(.medium))
                    .foregroundStyle(Color.accentColor)
                    .monospacedDigit()
                Spacer()
            }
            ProgressView(value: progress)
                .progressViewStyle(.linear)
                .tint(Color.accentColor)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
        .background(Color.green.opacity(0.08))
    }
}

/// Thin non-interactive divider row shown below a set to indicate the
/// configured rest timer duration (e.g. `---------- Rest timer: 2:00 ----------`),
/// or a plain divider line when `showLabel` is false (e.g. before a drop set).
struct RestTimerIndicatorRow: View {
    let durationSeconds: Int
    var showLabel: Bool = true

    private var formattedDuration: String {
        let clamped = max(0, durationSeconds)
        let minutes = clamped / 60
        let seconds = clamped % 60
        return String(format: "%d:%02d", minutes, seconds)
    }

    var body: some View {
        HStack(spacing: 8) {
            line
            if showLabel {
                Text(L10n.restTimerIndicator(formattedDuration))
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .monospacedDigit()
                    .lineLimit(1)
                line
            }
        }
        .padding(.vertical, showLabel ? 2 : 8)
    }

    private var line: some View {
        Rectangle()
            .fill(Color.secondary.opacity(0.3))
            .frame(height: 1)
    }
}

private struct RoutineTemplatePickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    let onRoutineSelected: (Int64) -> Void

    @State private var programs: [Program] = []
    @State private var routines: [Routine] = []

    var body: some View {
        NavigationStack {
            Group {
                if routines.isEmpty {
                    ContentUnavailableView(L10n.noProgramsYet, systemImage: "list.bullet.rectangle")
                } else {
                    List {
                        ForEach(programs, id: \.id) { program in
                            let programRoutines = routines.filter { $0.programId == program.id }
                            if !programRoutines.isEmpty {
                                Section(program.name) {
                                    ForEach(programRoutines, id: \.id) { routine in
                                        Button(routine.name) {
                                            onRoutineSelected(routine.id)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle(L10n.copyFromRoutine)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.cancel) { dismiss() }
                }
            }
            .task {
                for await list in ProgramRepository.shared.programs {
                    programs = list
                }
            }
            .task {
                for await list in ProgramRepository.shared.routines {
                    routines = list
                }
            }
        }
    }
}

/// Resigns whatever text field is currently first responder — including
/// the plate keyboard's UIKit-backed field, which SwiftUI's own focus
/// system doesn't know about and so won't resign on its own before an
/// `.alert()` presents.
private func dismissKeyboard() {
    UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
}

import SwiftUI
import SharedUI

/// Native SwiftUI replacement for the Compose `ExercisesScreen`, bound to
/// `ExerciseRepository`'s shared `Flow<List<Exercise>>` via SKIE.
struct ExercisesView: View {
    var onExerciseSelected: ((Exercise) -> Void)? = nil
    var excludedExerciseIds: Set<Int64> = []
    var pairableSectionTitle: String? = nil
    var pairableOptions: [PairableExerciseOption] = []
    var onPairExisting: ((Int) -> Void)? = nil

    @State private var exercises: [Exercise]?
    @State private var setCountsByExercise: [Int64: Int]?
    @State private var searchText = ""
    @State private var selectedBodyPart: String?
    @State private var selectedEquipment: String?
    @State private var showingCreateSheet = false
    @State private var deleteTarget: Exercise?
    @State private var deleteErrorMessage: String?
    @FocusState private var isSearchFocused: Bool

    private var bodyParts: [String] {
        Array(Set((exercises ?? []).compactMap(\.bodyPart))).sorted()
    }

    private var equipmentOptions: [String] {
        Array(Set((exercises ?? []).compactMap(\.equipment))).sorted()
    }

    private var filtered: [Exercise] {
        let matching = (exercises ?? []).filter { exercise in
            !excludedExerciseIds.contains(exercise.id) &&
                (selectedBodyPart == nil || exercise.bodyPart == selectedBodyPart) &&
                (selectedEquipment == nil || exercise.equipment == selectedEquipment) &&
                (searchText.isEmpty || exercise.name.localizedCaseInsensitiveContains(searchText))
        }
        guard let counts = setCountsByExercise else { return matching }
        return matching.sorted { lhs, rhs in
            let lhsCount = max(0, counts[lhs.id] ?? 0)
            let rhsCount = max(0, counts[rhs.id] ?? 0)
            if lhsCount != rhsCount {
                return lhsCount > rhsCount
            }
            return lhs.name.localizedCaseInsensitiveCompare(rhs.name) == .orderedAscending
        }
    }

    private var customFiltered: [Exercise] {
        filtered.filter { !$0.builtin }
    }

    private var builtinFiltered: [Exercise] {
        filtered.filter(\.builtin)
    }

    private var hasActiveFilters: Bool {
        selectedBodyPart != nil || selectedEquipment != nil
    }

    var body: some View {
        Group {
            if exercises != nil {
                if filtered.isEmpty {
                    ContentUnavailableView(L10n.noExercisesMatch, systemImage: "magnifyingglass")
                } else {
                    List {
                        if let pairTitle = pairableSectionTitle,
                           !pairableOptions.isEmpty,
                           let onPairExisting,
                           searchText.isEmpty,
                           !hasActiveFilters {
                            Section(pairTitle) {
                                ForEach(pairableOptions, id: \.index) { option in
                                    Button {
                                        onPairExisting(Int(option.index))
                                    } label: {
                                        ExerciseRowLabel(
                                            exercise: option.exercise,
                                            setCount: setCountsByExercise?[option.exercise.id] ?? 0
                                        )
                                    }
                                    .foregroundStyle(.primary)
                                }
                            }
                        }
                        if customFiltered.isEmpty {
                            if !pairableOptions.isEmpty {
                                Section(L10n.supersetAllExercisesSection) {
                                    exerciseRows(filtered)
                                }
                            } else {
                                exerciseRows(filtered)
                            }
                        } else {
                            Section(L10n.myExercises) {
                                exerciseRows(customFiltered)
                            }
                            if !builtinFiltered.isEmpty {
                                Section(L10n.allExercises) {
                                    exerciseRows(builtinFiltered)
                                }
                            }
                        }
                    }
                    .scrollDismissesKeyboard(.interactively)
                    .floatingWorkoutMenuClearance()
                }
            } else {
                ProgressView()
            }
        }
        .navigationDestination(for: Int64.self) { id in
            ExerciseDetailView(exerciseId: id)
        }
        .safeAreaBar(edge: .top, spacing: 0) {
            searchAndFilterBar
        }
        .toolbar {
            if onExerciseSelected == nil {
                ToolbarItem(placement: .primaryAction) {
                    Button(L10n.addNew) {
                        showingCreateSheet = true
                    }
                    .accessibilityLabel(L10n.addExercise)
                }
            }
        }
        .sheet(isPresented: $showingCreateSheet) {
            ExerciseCreateView()
        }
        .alert(L10n.deleteExerciseTitle, isPresented: Binding(
            get: { deleteTarget != nil },
            set: { if !$0 { deleteTarget = nil } }
        ), presenting: deleteTarget) { exercise in
            Button(L10n.delete, role: .destructive) { delete(exercise) }
            Button(L10n.cancel, role: .cancel) {}
        } message: { exercise in
            Text(L10n.deleteExerciseMessage(exercise.name))
        }
        .alert(L10n.cannotDelete, isPresented: Binding(
            get: { deleteErrorMessage != nil },
            set: { if !$0 { deleteErrorMessage = nil } }
        )) {
            Button(L10n.ok) { deleteErrorMessage = nil }
        } message: {
            Text(deleteErrorMessage ?? "")
        }
        .task {
            for await list in ExerciseRepository.shared.exercises {
                exercises = list
            }
        }
        .task {
            for await counts in InsightsRepository.shared.observeCompletedSetCountsByExercise() {
                setCountsByExercise = Dictionary(
                    uniqueKeysWithValues: counts.map { ($0.exerciseId, Int($0.setCount)) }
                )
            }
        }
    }

    private var searchAndFilterBar: some View {
        GlassEffectContainer(spacing: 10) {
            HStack(spacing: 10) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(.secondary)
                        .onTapGesture {
                            isSearchFocused = true
                        }
                    TextField(L10n.searchExercises, text: $searchText)
                        .padding(.vertical, 10)
                        .focused($isSearchFocused)
                        .submitLabel(.search)
                        .autocorrectionDisabled()
                    if !searchText.isEmpty {
                        Button {
                            searchText = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(L10n.clearSearch)
                    }
                }
                .padding(.horizontal, 14)
                .frame(minHeight: 44)
                .glassEffect(.regular.interactive(), in: .capsule)

                filterMenu
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 4)
        .padding(.bottom, 8)
    }

    private var filterMenu: some View {
        Menu {
            Menu(L10n.bodyPart) {
                Button(L10n.any) { selectedBodyPart = nil }
                ForEach(bodyParts, id: \.self) { option in
                    Button {
                        selectedBodyPart = option
                    } label: {
                        if selectedBodyPart == option {
                            Label(L10n.exerciseCatalogLabel(option), systemImage: "checkmark")
                        } else {
                            Text(L10n.exerciseCatalogLabel(option))
                        }
                    }
                }
            }
            Menu(L10n.equipment) {
                Button(L10n.any) { selectedEquipment = nil }
                ForEach(equipmentOptions, id: \.self) { option in
                    Button {
                        selectedEquipment = option
                    } label: {
                        if selectedEquipment == option {
                            Label(L10n.exerciseCatalogLabel(option), systemImage: "checkmark")
                        } else {
                            Text(L10n.exerciseCatalogLabel(option))
                        }
                    }
                }
            }
        } label: {
            Image(systemName: hasActiveFilters
                ? "line.3.horizontal.decrease.circle.fill"
                : "line.3.horizontal.decrease.circle")
                .font(.title3)
                .foregroundStyle(hasActiveFilters ? Color.accentColor : Color.primary)
                .frame(width: 44, height: 44)
                .glassEffect(.regular.interactive(), in: .circle)
        }
    }

    @ViewBuilder
    private func exerciseRows(_ exercises: [Exercise]) -> some View {
        ForEach(exercises, id: \.id) { exercise in
            Group {
                if let onSelect = onExerciseSelected {
                    Button {
                        onSelect(exercise)
                    } label: {
                        ExerciseRowLabel(exercise: exercise, setCount: setCountsByExercise?[exercise.id] ?? 0)
                    }
                    .foregroundStyle(.primary)
                } else {
                    NavigationLink(value: exercise.id) {
                        ExerciseRowLabel(exercise: exercise, setCount: setCountsByExercise?[exercise.id] ?? 0)
                    }
                }
            }
            .swipeActions(edge: .trailing) {
                // Only user-created exercises are deletable, and only when
                // browsing (not while picking an exercise for a workout).
                if !exercise.builtin && onExerciseSelected == nil {
                    Button(role: .destructive) { deleteTarget = exercise } label: {
                        Label(L10n.delete, systemImage: "trash")
                    }
                }
            }
        }
    }

    private func delete(_ exercise: Exercise) {
        Task {
            do {
                let error = try await ExerciseRepository.shared.delete(id: exercise.id)
                if error == .inUse {
                    deleteErrorMessage = L10n.exerciseInUse(exercise.name)
                }
            } catch {
                deleteErrorMessage = error.localizedDescription
            }
        }
    }
}

/// Modal creation form presented from the "+" toolbar button, backed by a
/// shared `ExerciseFormState` in create mode (no exercise id).
private struct ExerciseCreateView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var formState: ExerciseFormState
    @State private var uiState: ExerciseFormUiState

    init() {
        let state = ExerciseFormState()
        _formState = State(initialValue: state)
        _uiState = State(initialValue: state.uiState.value)
    }

    var body: some View {
        NavigationStack {
            ExerciseEditForm(uiState: uiState, formState: formState, onDone: { dismiss() })
                .navigationTitle(L10n.newExercise)
                .toolbarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(L10n.cancel) { dismiss() }
                    }
                }
        }
        .task {
            for await state in formState.uiState {
                uiState = state
            }
        }
    }
}

private struct ExerciseRowLabel: View {
    let exercise: Exercise
    var setCount: Int = 0

    var body: some View {
        HStack {
            VStack(alignment: .leading) {
                Text(exercise.name)
                let details = [exercise.bodyPart, exercise.equipment].compactMap { $0 }
                    .map(L10n.exerciseCatalogLabel)
                if !details.isEmpty {
                    Text(details.joined(separator: " • "))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            Spacer()
            if setCount > 0 {
                Text(L10n.exerciseSetCount(setCount))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }
}

struct SupersetExercisePickerView: View {
    @Environment(\.dismiss) private var dismiss
    let onSupersetSelected: (Exercise, Exercise) -> Void

    @State private var firstExercise: Exercise?

    var body: some View {
        NavigationStack {
            ExercisesView(
                onExerciseSelected: { picked in
                    if let first = firstExercise {
                        if first.id != picked.id {
                            onSupersetSelected(first, picked)
                            dismiss()
                        }
                    } else {
                        firstExercise = picked
                    }
                },
                excludedExerciseIds: firstExercise.map { [$0.id] } ?? []
            )
            .safeAreaInset(edge: .top, spacing: 0) {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 8) {
                        SupersetLetterBadge(letter: "A", color: SupersetStyle.tagAColor)
                        Text(firstExercise?.name ?? L10n.supersetPickFirst)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(firstExercise != nil ? Color.primary : Color.accentColor)
                            .lineLimit(1)
                        Spacer()
                        if firstExercise != nil {
                            Button {
                                firstExercise = nil
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    HStack(spacing: 8) {
                        SupersetLetterBadge(letter: "B", color: SupersetStyle.tagBColor)
                        Text(L10n.supersetPickSecond)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(firstExercise != nil ? Color.accentColor : Color.secondary)
                            .lineLimit(1)
                        Spacer()
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .background(.bar)
            }
            .navigationTitle(L10n.addSuperset)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.cancel) { dismiss() }
                }
            }
        }
    }
}

struct PairSupersetPickerView: View {
    @Environment(\.dismiss) private var dismiss
    let exerciseA: Exercise
    let pairableOptions: [PairableExerciseOption]
    let pairSectionTitle: String
    let onPairExisting: (Int) -> Void
    let onPairNew: (Exercise) -> Void

    var body: some View {
        NavigationStack {
            ExercisesView(
                onExerciseSelected: { exerciseB in
                    onPairNew(exerciseB)
                    dismiss()
                },
                excludedExerciseIds: [exerciseA.id],
                pairableSectionTitle: pairSectionTitle,
                pairableOptions: pairableOptions,
                onPairExisting: { indexB in
                    onPairExisting(indexB)
                    dismiss()
                }
            )
            .navigationTitle(L10n.supersetPairWith(exerciseA.name))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.cancel) { dismiss() }
                }
            }
        }
    }
}

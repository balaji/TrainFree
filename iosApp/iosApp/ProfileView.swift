import SwiftUI
import SharedUI
import HealthKit
import UserNotifications

/// Native SwiftUI replacement for the Compose `ProfileScreen`: shows the
/// saved profile with an Edit link that swaps in `ProfileFormView`. Owns the
/// Edit / Back nav-bar buttons for switching between view and edit mode.
struct ProfileView: View {
    @Environment(\.scenePhase) private var scenePhase
    @State private var profile: Profile?
    @State private var settings: UserSettings?
    @State private var editing = false
    #if DEBUG
    @State private var testSessionCount = 0
    @State private var showGenerateAlert = false
    @State private var showDeleteAlert = false
    @State private var generateDaysText = "90"
    @State private var working = false
    #endif
    @State private var showOneRmCalculator = false
    @State private var showBmiCalculator = false
    @State private var showNotificationsDeniedAlert = false
    @State private var showHealthDeniedAlert = false
    @State private var syncingHealthWeight = false
    @State private var healthSyncImportedCount: Int?
    @State private var backupController = BackupTransferController()
    @State private var driveController = GoogleDriveBackupController()
    @State private var markdownController = MarkdownSyncController()
    @State private var showMarkdownHelp = false

    private static let feedbackEmail = "hello@balaji.dev"
    private static let feedbackMailtoURL = URL(string: "mailto:hello@balaji.dev?subject=Train%20Free%20Feedback")!

    private static var appVersionText: String? {
        guard let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String,
              !version.isEmpty else { return nil }
        return "v\(version)"
    }

    var body: some View {
        Group {
            if let profile {
                if editing {
                    ProfileFormView(initial: profile, unit: unit, onSaved: { editing = false })
                        .toolbar {
                            // Back exits edit mode only; the profile sheet
                            // stays up. Done reappears in view mode.
                            ToolbarItem(placement: .topBarLeading) {
                                Button(L10n.back) { editing = false }
                            }
                        }
                } else {
                    List {
                        Section {
                            LabeledContent(L10n.age, value: profile.age.map { "\($0)" } ?? "—")
                            LabeledContent(L10n.gender, value: profile.gender.map(L10n.genderLabel) ?? "—")
                            LabeledContent(L10n.weight, value: profile.weight.map { weightValueText($0.doubleValue) } ?? "—")
                            LabeledContent(L10n.height, value: profile.height.map { heightValueText($0.doubleValue) } ?? "—")
                        }
                        if let settings {
                            // Standalone calculators (1RM, BMI) and general
                            // workout/app preferences (week start, appearance,
                            // weight units, rest timer) sitting above Settings.
                            Section(L10n.tools) {
                                toolRow(L10n.oneRmCalculator, value: formulaName(settings.oneRmFormula)) {
                                    showOneRmCalculator = true
                                }
                                toolRow(L10n.bmiCalculator, value: bmiFormulaName(settings.bmiFormula)) {
                                    showBmiCalculator = true
                                }
                                segmentedSettingRow(
                                    L10n.weekStartsOn,
                                    current: settings.weekStart,
                                    save: { try await UserSettingsRepository.shared.setWeekStart(weekStart: $0) }
                                ) {
                                    Text(L10n.weekdaySunShort).tag(WeekStart.sunday)
                                    Text(L10n.weekdayMonShort).tag(WeekStart.monday)
                                }
                                segmentedSettingRow(
                                    L10n.appearance,
                                    current: settings.appearance,
                                    save: { try await UserSettingsRepository.shared.setAppearance(appearance: $0) }
                                ) {
                                    Image(systemName: "sun.max.fill").tag(Appearance.light)
                                    Image(systemName: "moon.fill").tag(Appearance.dark)
                                    Image(systemName: "iphone").tag(Appearance.system)
                                }
                                segmentedSettingRow(
                                    L10n.weightUnits,
                                    current: settings.weightUnit,
                                    save: { try await UserSettingsRepository.shared.setWeightUnit(weightUnit: $0) }
                                ) {
                                    Text(L10n.unitsMetric).tag(WeightUnit.metric)
                                    Text(L10n.unitsImperial).tag(WeightUnit.imperial)
                                }
                                VStack(alignment: .leading, spacing: 6) {
                                    LabeledContent(
                                        L10n.restTimerDuration,
                                        value: formatRestTimerDuration(Int(settings.restTimerDurationSeconds))
                                    )
                                    Slider(
                                        value: Binding(
                                            get: { Double(settings.restTimerDurationSeconds) },
                                            set: { raw in
                                                let snapped = Int32(UserSettingsKt.clampRestTimerSeconds(seconds: Int32(raw.rounded())))
                                                if snapped != settings.restTimerDurationSeconds {
                                                    Task {
                                                        try? await UserSettingsRepository.shared.setRestTimerDurationSeconds(seconds: snapped)
                                                    }
                                                }
                                            }
                                        ),
                                        in: Double(UserSettingsKt.MIN_REST_TIMER_SECONDS)...Double(UserSettingsKt.MAX_REST_TIMER_SECONDS),
                                        step: Double(UserSettingsKt.REST_TIMER_STEP_SECONDS)
                                    )
                                }
                                Picker(L10n.restTimerSound, selection: Binding(
                                    get: { settings.restTimerSound },
                                    set: { newSound in
                                        RestTimerSoundPlayer.play(sound: newSound, vibrate: false)
                                        Task {
                                            try? await UserSettingsRepository.shared.setRestTimerSound(sound: newSound)
                                        }
                                    }
                                )) {
                                    ForEach(RestTimerSound.allCases, id: \.self) { sound in
                                        Text(L10n.restTimerSoundLabel(sound)).tag(sound)
                                    }
                                }
                            }
                            // Always-editable app settings backed by
                            // user_settings; each change saves immediately, no
                            // Edit mode. Display labels live only here — the DB
                            // stores language-neutral keys, so they can be
                            // regionalized later.
                            Section(L10n.settings) {
                                // Opting in first asks the OS for notification
                                // permission and only persists as on when the
                                // grant succeeds; the repository echo snaps the
                                // toggle back off after a denied prompt. When
                                // permission was already denied (iOS never
                                // re-prompts), point the user at Settings.
                                Toggle(L10n.sendNotifications, isOn: settingBinding(settings.notificationsEnabled, save: { enabled in
                                    var granted = false
                                    if enabled {
                                        let center = UNUserNotificationCenter.current()
                                        switch await center.notificationSettings().authorizationStatus {
                                        case .notDetermined:
                                            granted = (try? await center
                                                .requestAuthorization(options: [.alert, .badge, .sound])) ?? false
                                        case .denied:
                                            showNotificationsDeniedAlert = true
                                        default:
                                            granted = true
                                        }
                                    }
                                    try await UserSettingsRepository.shared.setNotificationsEnabled(enabled: granted)
                                }))
                            }
                            Section(L10n.backupSection) {
                                Button(backupController.uiState.working && backupController.uiState.pendingImport == nil ? L10n.exporting : L10n.exportBackup) {
                                    backupController.startExport()
                                }
                                .disabled(backupController.uiState.working)
                                Button(L10n.importBackup) {
                                    backupController.startImport()
                                }
                                .disabled(backupController.uiState.working)
                                Toggle(
                                    L10n.googleDriveAutoBackup,
                                    isOn: Binding(
                                        get: { settings.googleDriveSyncEnabled },
                                        set: { enabled in
                                            if enabled {
                                                driveController.startEnable()
                                            } else {
                                                driveController.disable()
                                            }
                                        }
                                    )
                                )
                                .disabled(driveController.uiState.working)
                                if settings.googleDriveSyncEnabled {
                                    if let email = settings.googleDriveAccountEmail {
                                        Text(email)
                                            .font(.footnote)
                                            .foregroundStyle(.secondary)
                                    }
                                    let needsReconnect = settings.googleDriveLastError == .authRequired
                                    if driveController.busy {
                                        Text(L10n.googleDriveSyncing)
                                            .font(.footnote)
                                            .foregroundStyle(.secondary)
                                    } else if needsReconnect {
                                        Text(L10n.googleDriveReconnectNeeded)
                                            .font(.footnote)
                                            .foregroundStyle(.red)
                                    } else if settings.googleDrivePendingSync {
                                        Text(L10n.googleDrivePendingSync)
                                            .font(.footnote)
                                            .foregroundStyle(.secondary)
                                    } else if let syncedAt = settings.googleDriveLastSyncedAt?.int64Value {
                                        Text(L10n.googleDriveLastSynced(GoogleDriveBackupController.formatTimestamp(syncedAt)))
                                            .font(.footnote)
                                            .foregroundStyle(.secondary)
                                    }
                                    Button(needsReconnect ? L10n.googleDriveReconnect : L10n.googleDriveSyncNow) {
                                        if needsReconnect {
                                            driveController.startReconnect()
                                        } else {
                                            driveController.syncNow()
                                        }
                                    }
                                    .disabled(driveController.busy)
                                    Button(L10n.googleDriveRestore) {
                                        driveController.startRestore(fromOnboarding: false)
                                    }
                                    .disabled(driveController.busy)
                                }
                                VStack(alignment: .leading, spacing: 10) {
                                    HStack(alignment: .center) {
                                        VStack(alignment: .leading, spacing: 2) {
                                            if markdownController.uiState.folderName == nil {
                                                HStack(spacing: 4) {
                                                    Text(L10n.markdownSyncSection)
                                                    Button {
                                                        showMarkdownHelp = true
                                                    } label: {
                                                        Image(systemName: "questionmark.circle")
                                                            .font(.subheadline)
                                                            .foregroundStyle(.secondary)
                                                    }
                                                    .buttonStyle(.borderless)
                                                    .accessibilityLabel(L10n.markdownSyncHelpLabel)
                                                    .popover(isPresented: $showMarkdownHelp) {
                                                        Text(L10n.markdownSyncHelpTooltip)
                                                            .font(.footnote)
                                                            .fixedSize(horizontal: false, vertical: true)
                                                            .frame(maxWidth: 260)
                                                            .padding()
                                                            .presentationCompactAdaptation(.popover)
                                                    }
                                                }
                                            } else {
                                                Text(L10n.markdownSyncFolder)
                                            }
                                            Text(markdownController.uiState.folderName ?? L10n.markdownFolderNotSelected)
                                                .font(.footnote)
                                                .foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                        Button(
                                            markdownController.uiState.folderName != nil
                                                ? L10n.markdownChangeFolder
                                                : L10n.markdownChooseFolder
                                        ) {
                                            markdownController.pickFolder()
                                        }
                                        .buttonStyle(.bordered)
                                        .controlSize(.small)
                                        .disabled(markdownController.busy)
                                    }

                                    if markdownController.uiState.folderName != nil {
                                        Toggle(
                                            L10n.markdownAutoSync,
                                            isOn: Binding(
                                                get: { settings.markdownSyncEnabled },
                                                set: { enabled in
                                                    markdownController.state.setEnabled(enabled: enabled)
                                                }
                                            )
                                        )
                                        .disabled(markdownController.busy)

                                        let activeError = markdownController.uiState.error ?? settings.markdownLastError
                                        if let progress = markdownController.uiState.backfillProgress {
                                            Text(L10n.markdownSyncingProgress(Int(progress.completed), Int(progress.total)))
                                                .font(.footnote)
                                                .foregroundStyle(.secondary)
                                        } else if markdownController.busy {
                                            Text(L10n.markdownSyncing)
                                                .font(.footnote)
                                                .foregroundStyle(.secondary)
                                        } else if let error = activeError {
                                            Text(L10n.markdownErrorLabel(error))
                                                .font(.footnote)
                                                .foregroundStyle(.red)
                                        } else if let syncedAt = settings.markdownLastSyncedAt?.int64Value {
                                            Text(L10n.markdownLastSynced(GoogleDriveBackupController.formatTimestamp(syncedAt)))
                                                .font(.footnote)
                                                .foregroundStyle(.secondary)
                                        }

                                        HStack(spacing: 12) {
                                            Button(L10n.markdownSyncPastWorkouts) {
                                                markdownController.state.syncPastWorkouts()
                                            }
                                            .buttonStyle(.bordered)
                                            .disabled(markdownController.busy)

                                            Button(L10n.markdownDisconnect, role: .destructive) {
                                                markdownController.state.disconnect()
                                            }
                                            .buttonStyle(.bordered)
                                            .disabled(markdownController.busy)
                                        }
                                    } else if settings.markdownSyncEnabled, let error = settings.markdownLastError {
                                        Text(L10n.markdownErrorLabel(error))
                                            .font(.footnote)
                                            .foregroundStyle(.red)
                                        Button(L10n.markdownDisconnect, role: .destructive) {
                                            markdownController.state.disconnect()
                                        }
                                        .buttonStyle(.bordered)
                                        .disabled(markdownController.busy)
                                    }
                                }
                                .padding(.vertical, 2)
                            }
                        }
                        if HKHealthStore.isHealthDataAvailable(), let settings {
                            Section(L10n.healthSyncSection) {
                                Toggle(L10n.healthSyncWorkouts, isOn: settingBinding(settings.healthSyncWorkouts, save: { enabled in
                                    var granted = false
                                    if enabled {
                                        granted = await IosHealthSyncProvider.shared.requestWorkoutAuthorization()
                                        if !granted { showHealthDeniedAlert = true }
                                    }
                                    try await UserSettingsRepository.shared.setHealthSyncWorkouts(enabled: granted)
                                }))
                                Toggle(L10n.healthSyncWeight, isOn: settingBinding(settings.healthSyncWeight, save: { enabled in
                                    var granted = false
                                    if enabled {
                                        granted = await IosHealthSyncProvider.shared.requestWeightAuthorization()
                                        if !granted { showHealthDeniedAlert = true }
                                    } else {
                                        healthSyncImportedCount = nil
                                    }
                                    try await UserSettingsRepository.shared.setHealthSyncWeight(enabled: granted)
                                    if granted {
                                        syncingHealthWeight = true
                                        defer { syncingHealthWeight = false }
                                        let count = (try? await HealthSyncManager.shared.syncBodyWeightsFromHealth(lookbackDays: 90))?.intValue ?? 0
                                        healthSyncImportedCount = count
                                    }
                                }))
                                if settings.healthSyncWeight {
                                    Button(syncingHealthWeight ? L10n.healthSyncWeightSyncing : L10n.healthSyncWeightNow) {
                                        Task {
                                            syncingHealthWeight = true
                                            defer { syncingHealthWeight = false }
                                            let count = (try? await HealthSyncManager.shared.syncBodyWeightsFromHealth(lookbackDays: 90))?.intValue ?? 0
                                            healthSyncImportedCount = count
                                        }
                                    }
                                    .disabled(syncingHealthWeight)
                                    if let count = healthSyncImportedCount {
                                        Text(count > 0 ? L10n.healthSyncWeightImported(count) : L10n.healthSyncWeightUpToDate)
                                            .font(.footnote)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                            }
                        }
                        #if DEBUG
                        // Test-data tooling for development, gated behind
                        // DEBUG (hidden in release builds).
                        // Generated rows carry the test_data flag so Delete
                        // only removes what Generate created.
                        Section(L10n.developer) {
                            Button(L10n.generateTestDataButton) { showGenerateAlert = true }
                                .disabled(working)
                            Button(L10n.deleteTestDataTitle, role: .destructive) { showDeleteAlert = true }
                                .disabled(working || testSessionCount == 0)
                        }
                        #endif
                        Section {
                            Link(destination: Self.feedbackMailtoURL) {
                                LabeledContent {
                                    Text(Self.feedbackEmail)
                                        .foregroundStyle(.secondary)
                                } label: {
                                    Label(L10n.sendFeedback, systemImage: "envelope")
                                        .foregroundStyle(Color.accentColor)
                                }
                            }
                        } footer: {
                            if let versionText = Self.appVersionText {
                                HStack {
                                    Spacer()
                                    Text(versionText)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                    .floatingWorkoutMenuClearance()
                    .backupTransferSupport(backupController)
                    .googleDriveBackupSupport(driveController)
                    .markdownSyncSupport(markdownController)
                    .alert(L10n.notificationsDeniedTitle, isPresented: $showNotificationsDeniedAlert) {
                        Button(L10n.openSettings) {
                            if let url = URL(string: UIApplication.openNotificationSettingsURLString) {
                                UIApplication.shared.open(url)
                            }
                        }
                        Button(L10n.cancel, role: .cancel) {}
                    } message: {
                        Text(L10n.notificationsDeniedMessage)
                    }
                    .alert(L10n.healthSyncDeniedTitle, isPresented: $showHealthDeniedAlert) {
                        Button(L10n.openSettings) {
                            if let url = URL(string: UIApplication.openSettingsURLString) {
                                UIApplication.shared.open(url)
                            }
                        }
                        Button(L10n.cancel, role: .cancel) {}
                    } message: {
                        Text(L10n.healthSyncDeniedMessage)
                    }
                    #if DEBUG
                    .alert(L10n.generateTestDataTitle, isPresented: $showGenerateAlert) {
                        TextField(L10n.daysOfHistory, text: $generateDaysText)
                            .keyboardType(.numberPad)
                        Button(L10n.generate) {
                            guard let days = Int32(generateDaysText), days > 0 else { return }
                            working = true
                            Task {
                                defer { working = false }
                                try? await TestDataRepository.shared.generate(days: days)
                            }
                        }
                        Button(L10n.cancel, role: .cancel) {}
                    } message: {
                        Text(L10n.generateTestDataMessage)
                    }
                    .alert(L10n.deleteTestDataTitle, isPresented: $showDeleteAlert) {
                        Button(L10n.delete, role: .destructive) {
                            working = true
                            Task {
                                defer { working = false }
                                try? await TestDataRepository.shared.deleteAll()
                            }
                        }
                        Button(L10n.cancel, role: .cancel) {}
                    } message: {
                        Text(L10n.deleteTestDataMessage(testSessionCount))
                    }
                    #endif
                    .sheet(isPresented: $showOneRmCalculator) {
                        if let settings {
                            NavigationStack {
                                OneRmCalculatorView(settings: settings)
                                    .navigationTitle(L10n.oneRmCalculator)
                                    .navigationBarTitleDisplayMode(.inline)
                            }
                            // Partial bottom sheet, matching the Android
                            // ModalBottomSheet rather than a full-height cover.
                            .presentationDetents([.medium, .large])
                        }
                    }
                    .sheet(isPresented: $showBmiCalculator) {
                        if let settings {
                            NavigationStack {
                                BmiCalculatorView(settings: settings, profile: profile)
                                    .navigationTitle(L10n.bmiCalculator)
                                    .navigationBarTitleDisplayMode(.inline)
                            }
                            // Full-height cover: the inputs plus the formula and
                            // classification groups don't fit a partial sheet.
                            .presentationDetents([.large])
                        }
                    }
                    .toolbar {
                        ToolbarItem(placement: .primaryAction) {
                            Button(L10n.edit) { editing = true }
                        }
                    }
                }
            } else {
                ProgressView()
            }
        }
        .task {
            for await value in ProfileRepository.shared.profile {
                profile = value
            }
        }
        .task {
            for await value in UserSettingsRepository.shared.settings {
                settings = value
                if !value.healthSyncWeight {
                    healthSyncImportedCount = nil
                }
            }
        }
        .task {
            try? await HealthSyncManager.shared.reconcilePermissions()
            try? await MarkdownSyncManager.shared.reconcileFolderAccess()
            markdownController.refreshFolder()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                Task {
                    try? await HealthSyncManager.shared.reconcilePermissions()
                    try? await MarkdownSyncManager.shared.reconcileFolderAccess()
                    markdownController.refreshFolder()
                }
            }
        }
        #if DEBUG
        .task {
            for await value in TestDataRepository.shared.testSessionCount {
                testSessionCount = value.intValue
            }
        }
        #endif
    }

    /// Tappable row for standalone tools: shows the current default formula in
    /// the accent color beside a disclosure chevron to signal it opens a sheet.
    private func toolRow(_ label: String, value: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            LabeledContent {
                HStack(spacing: 6) {
                    Text(value)
                        .foregroundStyle(Color.accentColor)
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.tertiary)
                }
            } label: {
                Text(label)
                    .foregroundStyle(Color.primary)
            }
        }
        .tint(.primary)
    }

    /// Binding whose setter persists the new value; the repository flow echoes
    /// the change back into `settings`, which refreshes the getter.
    private func settingBinding<T>(_ current: T, save: @escaping (T) async throws -> Void) -> Binding<T> {
        Binding(
            get: { current },
            set: { newValue in Task { try? await save(newValue) } }
        )
    }

    /// Inline settings row with the label on the left and a uniform-width
    /// segmented picker on the right, matching Android's `SegmentedSettingRow`.
    @ViewBuilder
    private func segmentedSettingRow<T: Hashable, Content: View>(
        _ label: String,
        current: T,
        save: @escaping (T) async throws -> Void,
        @ViewBuilder options: () -> Content
    ) -> some View {
        LabeledContent(label) {
            Picker(label, selection: settingBinding(current, save: save), content: options)
                .pickerStyle(.segmented)
                .labelsHidden()
                .frame(width: 176)
        }
    }

    private var unit: WeightUnit { settings?.weightUnit ?? .metric }

    private func formatRestTimerDuration(_ seconds: Int) -> String {
        let minutes = seconds / 60
        let rem = seconds % 60
        return String(format: "%d:%02d", minutes, rem)
    }

    /// Stored kilograms rendered in the display unit: "82 kg" / "180.8 lb".
    private func weightValueText(_ kg: Double) -> String {
        unit == .imperial
            ? L10n.weightLbValue(InsightMath.shared.formatNumber(value: unit.fromKilograms(kg: kg), maxDecimals: 1))
            : L10n.weightKgValue(InsightMath.shared.formatNumber(value: kg, maxDecimals: 1))
    }

    /// Stored centimeters rendered in the display unit: "180 cm" / "5 ft 11 in".
    private func heightValueText(_ cm: Double) -> String {
        if unit == .imperial {
            let fi = HeightConversion.shared.cmToFeetInches(cm: cm)
            return L10n.heightFtInValue("\(fi.feet)", "\(fi.inches)")
        }
        return L10n.heightCmValue(InsightMath.shared.formatNumber(value: cm, maxDecimals: 1))
    }
}

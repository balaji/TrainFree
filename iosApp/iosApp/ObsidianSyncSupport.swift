import SwiftUI
import SharedUI
import UniformTypeIdentifiers

@Observable
final class ObsidianSyncController {
    let state = ObsidianSyncState()
    var uiState = ObsidianSyncUiState(
        folderName: nil,
        working: false,
        backfillProgress: nil,
        lastBackfillCount: nil,
        error: nil,
        notice: nil
    )
    var managerSyncing = false
    var showFolderPicker = false

    var busy: Bool { uiState.working || managerSyncing }

    func pickFolder() {
        showFolderPicker = true
    }

    func refreshFolder() {
        state.refreshFolder()
    }
}

private struct ObsidianSyncModifier: ViewModifier {
    @Bindable var controller: ObsidianSyncController

    func body(content: Content) -> some View {
        content
            .task {
                for await value in controller.state.uiState {
                    controller.uiState = value
                }
            }
            .task {
                for await value in ObsidianSyncManager.shared.isSyncing {
                    controller.managerSyncing = value.boolValue
                }
            }
            .fileImporter(
                isPresented: $controller.showFolderPicker,
                allowedContentTypes: [.folder]
            ) { result in
                switch result {
                case .success(let url):
                    let ok = IosObsidianVaultProvider.shared.savePickedFolder(url: url)
                    controller.state.onFolderPicked(success: ok)
                case .failure:
                    controller.state.onFolderPicked(success: false)
                }
            }
            .background {
                Color.clear
                    .alert(
                        L10n.obsidianErrorTitle,
                        isPresented: Binding(
                            get: { controller.uiState.error != nil },
                            set: { if !$0 { controller.state.dismissError() } }
                        )
                    ) {
                        Button(L10n.ok, role: .cancel) {
                            controller.state.dismissError()
                        }
                    } message: {
                        if let error = controller.uiState.error {
                            Text(L10n.obsidianErrorLabel(error))
                        }
                    }
            }
            .background {
                Color.clear
                    .alert(
                        "",
                        isPresented: Binding(
                            get: { controller.uiState.notice != nil },
                            set: { if !$0 { controller.state.dismissNotice() } }
                        )
                    ) {
                        Button(L10n.ok, role: .cancel) {
                            controller.state.dismissNotice()
                        }
                    } message: {
                        if let notice = controller.uiState.notice {
                            let count = Int(controller.uiState.lastBackfillCount?.intValue ?? 0)
                            Text(L10n.obsidianNoticeLabel(notice, count))
                        }
                    }
            }
    }
}

extension View {
    func obsidianSyncSupport(_ controller: ObsidianSyncController) -> some View {
        modifier(ObsidianSyncModifier(controller: controller))
    }
}

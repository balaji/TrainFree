import SwiftUI
import SharedUI
import UniformTypeIdentifiers

@Observable
final class MarkdownSyncController {
    let state = MarkdownSyncState()
    var uiState = MarkdownSyncUiState(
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

private struct MarkdownSyncModifier: ViewModifier {
    @Bindable var controller: MarkdownSyncController

    func body(content: Content) -> some View {
        content
            .task {
                for await value in controller.state.uiState {
                    controller.uiState = value
                }
            }
            .task {
                for await value in MarkdownSyncManager.shared.isSyncing {
                    controller.managerSyncing = value.boolValue
                }
            }
            .fileImporter(
                isPresented: $controller.showFolderPicker,
                allowedContentTypes: [.folder]
            ) { result in
                switch result {
                case .success(let url):
                    let ok = IosMarkdownFolderProvider.shared.savePickedFolder(url: url)
                    controller.state.onFolderPicked(success: ok)
                case .failure:
                    controller.state.onFolderPicked(success: false)
                }
            }
            .background {
                Color.clear
                    .alert(
                        L10n.markdownErrorTitle,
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
                            Text(L10n.markdownErrorLabel(error))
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
                            Text(L10n.markdownNoticeLabel(notice, count))
                        }
                    }
            }
    }
}

extension View {
    func markdownSyncSupport(_ controller: MarkdownSyncController) -> some View {
        modifier(MarkdownSyncModifier(controller: controller))
    }
}

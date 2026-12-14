import SwiftUI
import SharedUI

/// The leading cell of a set row: a working-set number, or a marker for the
/// warm-up and drop sets that don't take one. Tapping it opens the set-type
/// menu — the only way to change a set's type, in both the routine editor and
/// a live session. Mirrors the Compose `SetTypeCell`.
struct SetTypeCell: View {
    let setType: SetType
    let workingSetNumber: Int
    let width: CGFloat
    var allowDropSet: Bool = true
    var labelOverride: String? = nil
    var normalTintOverride: Color? = nil
    let onSetTypeChange: (SetType) -> Void

    /// Listed explicitly rather than read off the Kotlin enum, which doesn't
    /// bridge its entries to Swift; a new SetType has to be added here too.
    private static let options: [SetType] = [.normal, .warmup, .drop]

    private var availableOptions: [SetType] {
        if allowDropSet || setType == .drop {
            return Self.options
        }
        return Self.options.filter { $0 != .drop }
    }

    var body: some View {
        Menu {
            ForEach(availableOptions, id: \.name) { option in
                Button {
                    onSetTypeChange(option)
                } label: {
                    if option == setType {
                        Label(L10n.setTypeLabel(option), systemImage: "checkmark")
                    } else {
                        Text(L10n.setTypeLabel(option))
                    }
                }
            }
        } label: {
            Text(labelOverride ?? L10n.setTypeMarker(setType) ?? "\(workingSetNumber)")
                .foregroundStyle(Self.tint(setType, normalTintOverride: normalTintOverride))
                .frame(width: width)
        }
        .buttonStyle(.borderless)
        .accessibilityLabel(L10n.setType)
    }

    private static func tint(_ setType: SetType, normalTintOverride: Color? = nil) -> Color {
        switch setType {
        case .warmup: return .orange
        case .drop: return .purple
        default: return normalTintOverride ?? .secondary
        }
    }
}

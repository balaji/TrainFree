import SwiftUI
import SharedUI

/// Column helpers for the per-exercise-type set rows, mirroring
/// SetColumns.kt on Compose.
enum SetFieldColumns {
    /// The measured-value columns a set row shows, in display order; weight
    /// always renders first and is not listed. Mirrors
    /// `ExerciseType.displaySetFields` in sharedLogic — keep the two in sync.
    static func fields(for type: ExerciseType) -> [SetField] {
        switch type {
        case .duration: return [.duration]
        case .distance: return [.distance]
        case .repsDuration: return [.reps, .duration]
        case .repsDistance: return [.reps, .distance]
        case .distanceDuration: return [.duration, .distance]
        default: return [.reps]
        }
    }

    /// Header label for one column. Distance follows the weight unit setting —
    /// label only, values are stored as entered, like the weight column's kg/lb.
    static func label(for field: SetField, weightUnit: WeightUnit) -> String {
        switch field {
        case .duration: return L10n.columnTime
        case .distance: return weightUnit == .imperial ? L10n.columnMi : L10n.columnKm
        default: return L10n.columnReps
        }
    }

    static func hintPlaceholder(for field: SetField, weightUnit: WeightUnit) -> String {
        switch field {
        case .duration: return L10n.durationPlaceholder
        case .distance: return (weightUnit == .imperial ? L10n.columnMi : L10n.columnKm).lowercased()
        default: return L10n.placeholderReps
        }
    }

    static func supersetRoundLabel(setType: SetType, workingRoundNumber: Int, tag: String) -> String {
        let prefix = setType == .warmup ? L10n.warmupMarker : "\(workingRoundNumber)"
        return "\(prefix)\(tag)"
    }
}

enum SupersetStyle {
    static let tagAColor = Color.blue
    static let tagBColor = Color.orange
}

struct SupersetLetterBadge: View {
    let letter: String
    let color: Color

    var body: some View {
        Text(letter)
            .font(.caption2.bold())
            .foregroundStyle(color)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(color.opacity(0.16))
            .clipShape(RoundedRectangle(cornerRadius: 4))
    }
}

struct SupersetPillBadge: View {
    var body: some View {
        Text(L10n.supersetBadge)
            .font(.caption2.bold())
            .foregroundStyle(Color.accentColor)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(Color.accentColor.opacity(0.14))
            .clipShape(RoundedRectangle(cornerRadius: 4))
    }
}

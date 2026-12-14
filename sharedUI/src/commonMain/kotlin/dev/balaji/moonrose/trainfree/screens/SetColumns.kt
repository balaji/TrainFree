package dev.balaji.moonrose.trainfree.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.balaji.moonrose.trainfree.model.SetField
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.WeightUnit
import dev.balaji.moonrose.trainfree.sharedui.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Header label for one measured-value column of a set row, shared by the
 * routine editor and the session screen. Distance follows the weight unit
 * setting — label only, values are stored as entered, matching how the
 * weight column already treats kg/lb.
 */
@Composable
internal fun setFieldColumnLabel(field: SetField, weightUnit: WeightUnit): String = when (field) {
    SetField.REPS -> stringResource(Res.string.column_reps)
    SetField.DURATION -> stringResource(Res.string.column_time)
    SetField.DISTANCE -> stringResource(
        when (weightUnit) {
            WeightUnit.METRIC -> Res.string.column_km
            WeightUnit.IMPERIAL -> Res.string.column_mi
        },
    )
}

@Composable
internal fun setFieldHintPlaceholder(field: SetField, weightUnit: WeightUnit): String = when (field) {
    SetField.REPS -> stringResource(Res.string.placeholder_reps)
    SetField.DURATION -> stringResource(Res.string.duration_placeholder)
    SetField.DISTANCE -> stringResource(
        when (weightUnit) {
            WeightUnit.METRIC -> Res.string.column_km
            WeightUnit.IMPERIAL -> Res.string.column_mi
        },
    ).lowercase()
}

@Composable
internal fun supersetRoundSetLabel(
    setType: SetType,
    workingRoundNumber: Int,
    tag: String,
): String {
    val prefix = if (setType == SetType.WARMUP) {
        stringResource(Res.string.warmup_marker)
    } else {
        "$workingRoundNumber"
    }
    return "$prefix$tag"
}

internal val SupersetTagAColor = Color(0xFF1E88E5)
internal val SupersetTagBColor = Color(0xFFFB8C00)

@Composable
internal fun SupersetLetterBadge(
    letter: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = letter,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = color,
        )
    }
}

/**
 * Alpha applied to `onSurfaceVariant` for placeholder text in compact set-input
 * cells. Full-alpha `onSurfaceVariant` is too close in brightness to `onSurface`
 * in Material 3 dark mode; `0.38f` aligns with Material 3 subdued text alpha
 * and iOS's native `placeholderText` contrast in both light and dark themes.
 */
internal const val SetInputPlaceholderAlpha = 0.38f

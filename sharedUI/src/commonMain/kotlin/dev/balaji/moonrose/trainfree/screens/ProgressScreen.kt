package dev.balaji.moonrose.trainfree.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.balaji.moonrose.trainfree.db.InsightNarrationState
import dev.balaji.moonrose.trainfree.db.ProgressScreenState
import dev.balaji.moonrose.trainfree.insights.BodyPartSlice
import dev.balaji.moonrose.trainfree.insights.InsightCard
import dev.balaji.moonrose.trainfree.insights.InsightMath
import dev.balaji.moonrose.trainfree.insights.SparkPoint
import dev.balaji.moonrose.trainfree.insights.SparkSeries
import dev.balaji.moonrose.trainfree.insights.llm.CardNarration
import dev.balaji.moonrose.trainfree.navigation.LocalBottomFabPadding
import dev.balaji.moonrose.trainfree.navigation.LocalUseNativeNavigation
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import org.jetbrains.compose.resources.stringResource
import dev.balaji.moonrose.trainfree.sharedui.resources.*

/**
 * Progress tab: deterministic insight cards narrated by the on-device language
 * model when available, plus body-weight logging.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgressScreen() {
    val state = remember { ProgressScreenState() }
    val provider = rememberInsightGenerationProvider()
    val narrationState = remember(provider) { InsightNarrationState(provider) }

    if (LocalUseNativeNavigation.current) {
        ProgressContent(state, narrationState, Modifier.padding(WindowInsets.safeDrawing.asPaddingValues()))
    } else {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(Res.string.tab_progress)) },
                )
            },
        ) { padding ->
            ProgressContent(state, narrationState, Modifier.padding(padding))
        }
    }
}

@Composable
private fun ProgressContent(
    state: ProgressScreenState,
    narrationState: InsightNarrationState,
    modifier: Modifier = Modifier,
) {
    val uiState by state.uiState.collectAsState()
    val narrations by narrationState.narrations.collectAsState()
    var showLogWeight by remember { mutableStateOf(false) }
    var reportingCardId by remember { mutableStateOf<String?>(null) }

    if (uiState.loading) return

    val unitLabel = weightUnitLabel(uiState.weightUnit)
    if (uiState.cards.isEmpty()) {
        EmptyProgress(onLogWeight = { showLogWeight = true }, modifier)
    } else {
        // Hide the body_weight card until at least 2 points exist so we don't
        // duplicate the log-weight row without a graph.
        val visibleCards = uiState.cards.filter { it.kind != "body_weight" || it.spark.size >= 2 }
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 16.dp,
                end = 16.dp,
                bottom = 16.dp + LocalBottomFabPadding.current,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (uiState.bodyPartBreakdown.isNotEmpty()) {
                item(key = "body_parts") {
                    BodyPartBreakdownCard(uiState.bodyPartBreakdown)
                }
            }
            val lastProgressionIndex = visibleCards.indexOfLast { it.kind in PROGRESSION_KINDS }
            visibleCards.forEachIndexed { index, card ->
                item(key = card.id) {
                    val narration = narrations[card.id]
                    if (card.kind in PROGRESSION_KINDS) {
                        val slot = card.id.substringAfter(PROGRESSION_ID_PREFIX).toIntOrNull() ?: 0
                        ProgressionCard(
                            card = card,
                            selected = uiState.progressionConfigs.getOrNull(slot)?.exercises
                                ?: card.series.map { it.name },
                            options = uiState.progressionOptions,
                            unitLabel = unitLabel,
                            canRemove = uiState.progressionConfigs.size > 1,
                            narration = narration,
                            onSetExercises = { state.setProgressionCardExercises(slot, it) },
                            onToggleAxis = { state.toggleProgressionAxis(slot) },
                            onRemove = { state.removeProgressionCard(slot) },
                            onReportNarration = { reportingCardId = card.id },
                        )
                    } else {
                        InsightCardRow(
                            card = card,
                            unitLabel = unitLabel,
                            narration = narration,
                            onRefreshNarration = { narrationState.refresh(card.id) },
                            onReportNarration = { reportingCardId = card.id },
                        )
                    }
                }
                if (index == lastProgressionIndex && uiState.progressionConfigs.size < 3) {
                    val unused = uiState.progressionOptions.firstOrNull { option ->
                        uiState.progressionConfigs.none { option in it.exercises }
                    } ?: uiState.progressionOptions.firstOrNull()
                    if (unused != null) {
                        item(key = "add_progression") {
                            TextButton(onClick = { state.addProgressionCard(unused) }) {
                                Text(stringResource(Res.string.insight_add_comparison))
                            }
                        }
                    }
                }
            }
            item(key = "log_weight") {
                LogWeightRow(
                    latest = uiState.latestBodyWeight,
                    unitLabel = unitLabel,
                    onLogWeight = { showLogWeight = true },
                )
            }
        }
    }

    if (showLogWeight) {
        LogWeightDialog(
            unitLabel = unitLabel,
            onConfirm = { text ->
                state.logWeight(text)
                showLogWeight = false
            },
            onDismiss = { showLogWeight = false },
        )
    }

    reportingCardId?.let { cardId ->
        AiContentReportDialog(
            onSubmit = { reasonKey, note ->
                narrationState.report(cardId, reasonKey, note)
                reportingCardId = null
            },
            onDismiss = { reportingCardId = null },
        )
    }
}

@Composable
private fun EmptyProgress(onLogWeight: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.TrendingUp,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(stringResource(Res.string.no_progress_yet), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(Res.string.progress_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        OutlinedButton(onClick = onLogWeight, modifier = Modifier.padding(top = 8.dp)) {
            Text(stringResource(Res.string.log_body_weight))
        }
    }
}

@Composable
private fun LogWeightRow(latest: String, unitLabel: String, onLogWeight: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.body_weight), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                if (latest.isEmpty()) stringResource(Res.string.not_logged_yet) else "$latest $unitLabel",
                style = MaterialTheme.typography.titleMedium,
            )
        }
        OutlinedButton(onClick = onLogWeight) { Text(stringResource(Res.string.log_weight)) }
    }
}

@Composable
private fun InsightCardRow(
    card: InsightCard,
    unitLabel: String,
    narration: CardNarration?,
    onRefreshNarration: () -> Unit,
    onReportNarration: () -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    insightCardTitle(card),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                TrendIcon(card.trend)
            }
            Text(insightHeadline(card, unitLabel), style = MaterialTheme.typography.titleMedium)
            Text(
                insightDetail(card, unitLabel),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (card.kind == "frequency" && card.spark.isNotEmpty()) {
                WeeklyVisitBars(
                    card.spark,
                    Modifier.fillMaxWidth().padding(top = 12.dp).height(40.dp),
                )
            } else if (card.kind == "volume" && card.spark.isNotEmpty()) {
                WeeklyVolumeBars(
                    points = card.spark,
                    referenceValue = card.referenceValue,
                    modifier = Modifier.fillMaxWidth().height(116.dp).padding(top = 12.dp),
                )
            } else if (card.spark.size >= 2) {
                Sparkline(
                    card.spark,
                    Modifier.fillMaxWidth().height(140.dp).padding(top = 12.dp),
                )
            }
            if (narration != null && narration.status != "failed") {
                InsightNarrationRow(
                    narration = narration,
                    onRefresh = onRefreshNarration,
                    onReport = onReportNarration,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

private const val PROGRESSION_ID_PREFIX = "progression:slot"
private val PROGRESSION_KINDS = setOf("progression", "plateau", "progression_multi")
private const val MAX_COMPARED_EXERCISES = 3

/**
 * A user-configurable progression card: an exercise multi-select (up to
 * three exercises overlaid on one est-1RM chart), a %-change axis toggle,
 * and a remove action. Single-exercise cards keep the classic headline,
 * detail, and narration; comparisons render one legend row per series and
 * are never narrated.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProgressionCard(
    card: InsightCard,
    selected: List<String>,
    options: List<String>,
    unitLabel: String,
    canRemove: Boolean,
    narration: CardNarration?,
    onSetExercises: (List<String>) -> Unit,
    onToggleAxis: () -> Unit,
    onRemove: () -> Unit,
    onReportNarration: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val optionGroups = remember(options, selected) {
        InsightMath.groupProgressionOptions(options, selected)
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                stringResource(Res.string.insight_title_1rm),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = it },
            ) {
                OutlinedTextField(
                    value = selected.joinToString(", "),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(Res.string.insight_exercises)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(),
                )
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                ) {
                    optionGroups.selected.forEach { option ->
                        // The menu stays open: picking a comparison set is a
                        // multi-toggle interaction, not a single choice.
                        DropdownMenuItem(
                            text = { Text(option) },
                            leadingIcon = { Checkbox(checked = true, onCheckedChange = null) },
                            enabled = selected.size > 1,
                            onClick = { onSetExercises(selected - option) },
                        )
                    }
                    if (optionGroups.selected.isNotEmpty() && optionGroups.unselected.isNotEmpty()) {
                        HorizontalDivider()
                    }
                    optionGroups.unselected.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option) },
                            leadingIcon = { Checkbox(checked = false, onCheckedChange = null) },
                            enabled = selected.size < MAX_COMPARED_EXERCISES,
                            onClick = { onSetExercises(selected + option) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (card.series.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    card.series.forEachIndexed { i, series ->
                        SeriesLegendRow(series, seriesColor(i), unitLabel)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        insightHeadline(card, unitLabel),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TrendIcon(card.trend)
                }
                Text(
                    insightDetail(card, unitLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (card.series.isNotEmpty() && card.series.any { it.points.size >= 2 }) {
                ProgressionChart(
                    series = card.series,
                    showPctChange = card.showPctChange,
                    modifier = Modifier.fillMaxWidth().height(140.dp).padding(top = 12.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = card.showPctChange,
                    onClick = onToggleAxis,
                    label = { Text(stringResource(Res.string.insight_axis_pct_change)) },
                )
                Spacer(Modifier.weight(1f))
                if (canRemove) {
                    IconButton(onClick = onRemove) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(Res.string.insight_remove_card),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (narration != null && narration.status != "failed") {
                InsightNarrationRow(
                    narration = narration,
                    onReport = onReportNarration,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun InsightNarrationRow(
    narration: CardNarration,
    modifier: Modifier = Modifier,
    onRefresh: (() -> Unit)? = null,
    onReport: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Default.AutoAwesome,
            contentDescription = null,
            modifier = Modifier.padding(top = 2.dp).size(14.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        if (narration.status == "loading") {
            val transition = rememberInfiniteTransition()
            val alpha by transition.animateFloat(
                initialValue = 0.9f,
                targetValue = 0.4f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 900),
                    repeatMode = RepeatMode.Reverse,
                ),
            )
            Text(
                text = stringResource(Res.string.insight_narration_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).alpha(alpha),
            )
        } else if (narration.status == "reported") {
            Text(
                text = stringResource(Res.string.ai_report_insight_hidden),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (narration.canRefresh && onRefresh != null) {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(Res.string.insight_narration_refresh),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            Text(
                text = narration.text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (narration.isAiGenerated && onReport != null) {
                IconButton(
                    onClick = onReport,
                    modifier = Modifier.size(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Flag,
                        contentDescription = stringResource(Res.string.ai_report_action),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (narration.canRefresh && onRefresh != null) {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(Res.string.insight_narration_refresh),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SeriesLegendRow(series: SparkSeries, color: Color, unitLabel: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(series.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            stringResource(Res.string.insight_est_1rm, InsightMath.formatNumber(series.latest), unitLabel),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(
                Res.string.insight_series_slope,
                (if (series.slopePerWeek >= 0) "+" else "") + InsightMath.formatNumber(series.slopePerWeek),
                unitLabel,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}


@Composable
private fun TrendIcon(trend: String) {
    val (icon, tint, label) = when (trend) {
        "up" -> Triple(Icons.AutoMirrored.Filled.TrendingUp, MaterialTheme.colorScheme.primary, stringResource(Res.string.trend_up))
        "down" -> Triple(Icons.AutoMirrored.Filled.TrendingDown, MaterialTheme.colorScheme.tertiary, stringResource(Res.string.trend_down))
        "flat" -> Triple(Icons.AutoMirrored.Filled.TrendingFlat, MaterialTheme.colorScheme.onSurfaceVariant, stringResource(Res.string.trend_flat))
        else -> return
    }
    Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp), tint = tint)
}

internal data class VisitBlockRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

internal fun weeklyVisitBlockRects(
    counts: List<Int>,
    canvasWidth: Float,
    canvasHeight: Float,
    colGapPx: Float,
    rowGapPx: Float,
    maxSingleBarWidthPx: Float,
): List<VisitBlockRect> {
    if (counts.isEmpty() || canvasWidth <= 0f || canvasHeight <= 0f) return emptyList()
    val sanitized = counts.map { it.coerceAtLeast(0) }
    val maxCount = sanitized.maxOrNull() ?: 0
    if (maxCount == 0) return emptyList()

    // Keep at least 3 vertical slots so 1- or 2-workout weeks render as
    // compact blocks rather than stretched full-height pillars.
    val rows = maxCount.coerceAtLeast(3)
    val unitHeight = canvasHeight / rows
    val rowGap = if (rows > 1) minOf(rowGapPx, unitHeight * 0.25f) else 0f
    val blockHeight = ((canvasHeight - rowGap * (rows - 1)) / rows).coerceAtLeast(1f)

    val slotCount = sanitized.size
    val colGap = if (slotCount > 1) minOf(colGapPx, canvasWidth / (slotCount * 4f)) else 0f
    val barWidth = if (slotCount == 1) {
        minOf(canvasWidth, maxSingleBarWidthPx)
    } else {
        ((canvasWidth - colGap * (slotCount - 1)) / slotCount).coerceAtLeast(1f)
    }

    return buildList {
        sanitized.forEachIndexed { colIndex, count ->
            val left = colIndex * (barWidth + colGap)
            for (blockIndex in 0 until count) {
                val top = canvasHeight - (blockIndex + 1) * blockHeight - blockIndex * rowGap
                add(VisitBlockRect(left = left, top = top, width = barWidth, height = blockHeight))
            }
        }
    }
}

/**
 * Sessions per week as a stack of one block per workout, one slot per week
 * on the fixed weekly time axis (zero-workout weeks keep an empty slot).
 */
@Composable
private fun WeeklyVisitBars(points: List<SparkPoint>, modifier: Modifier = Modifier) {
    val barColor = MaterialTheme.colorScheme.primary
    val counts = remember(points) { points.map { it.value.roundToInt().coerceAtLeast(0) } }
    Canvas(modifier) {
        val blocks = weeklyVisitBlockRects(
            counts = counts,
            canvasWidth = size.width,
            canvasHeight = size.height,
            colGapPx = 6.dp.toPx(),
            rowGapPx = 2.5.dp.toPx(),
            maxSingleBarWidthPx = 24.dp.toPx(),
        )
        if (blocks.isEmpty()) return@Canvas
        val radius = minOf(3.dp.toPx(), blocks.first().height * 0.25f, blocks.first().width * 0.25f)
        val cornerRadius = CornerRadius(radius, radius)
        for (block in blocks) {
            drawRoundRect(
                color = barColor,
                topLeft = Offset(block.left, block.top),
                size = Size(block.width, block.height),
                cornerRadius = cornerRadius,
            )
        }
    }
}


/** A pie can carry at most this many slices; smaller shares fold into "Other". */
private const val MAX_PIE_SLICES = 8

private data class PieEntry(val label: String, val color: Color, val setCount: Int)

@Composable
private fun BodyPartBreakdownCard(slices: List<BodyPartSlice>) {
    val total = slices.sumOf { it.setCount }
    if (total <= 0) return
    val palette = if (isSystemInDarkTheme()) PieColorsDark else PieColorsLight
    val shown = if (slices.size > MAX_PIE_SLICES) slices.take(MAX_PIE_SLICES - 1) else slices
    val entries = buildList {
        shown.forEachIndexed { i, slice ->
            add(PieEntry(exerciseCatalogLabel(slice.bodyPart), palette[i], slice.setCount))
        }
        val rest = total - shown.sumOf { it.setCount }
        if (rest > 0) add(PieEntry(stringResource(Res.string.body_part_other), PieOtherColor, rest))
    }

    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                stringResource(Res.string.insight_title_body_parts),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BodyPartPie(entries, total, Modifier.size(112.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    entries.forEach { entry ->
                        BodyPartLegendRow(entry, pct = (entry.setCount * 100f / total).roundToInt())
                    }
                }
            }
        }
    }
}

@Composable
private fun BodyPartPie(entries: List<PieEntry>, total: Int, modifier: Modifier = Modifier) {
    // The pie itself carries no text; the legend rows alongside are the
    // accessible reading of the same data.
    val separator = MaterialTheme.colorScheme.surface
    Canvas(modifier) {
        var start = -90f
        entries.forEach { entry ->
            val sweep = entry.setCount * 360f / total
            drawArc(entry.color, startAngle = start, sweepAngle = sweep, useCenter = true)
            start += sweep
        }
        if (entries.size > 1) {
            val radius = size.minDimension / 2f
            var angle = -90f
            entries.forEach { entry ->
                val rad = angle * PI.toFloat() / 180f
                drawLine(
                    color = separator,
                    start = center,
                    end = center + Offset(cos(rad), sin(rad)) * radius,
                    strokeWidth = 2.dp.toPx(),
                )
                angle += entry.setCount * 360f / total
            }
        }
    }
}

@Composable
private fun BodyPartLegendRow(entry: PieEntry, pct: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(10.dp).clip(CircleShape).background(entry.color))
        Spacer(Modifier.width(8.dp))
        Text(entry.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            stringResource(Res.string.insight_body_part_share, entry.setCount.toString(), pct.toString()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LogWeightDialog(
    unitLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.log_body_weight)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { value -> text = value.filter { it.isDigit() || it == '.' } },
                label = { Text(stringResource(Res.string.weight)) },
                suffix = { Text(unitLabel) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        },
        confirmButton = {
            TextButton(
                enabled = (text.toDoubleOrNull() ?: 0.0) > 0.0,
                onClick = { onConfirm(text) },
            ) { Text(stringResource(Res.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
        },
    )
}

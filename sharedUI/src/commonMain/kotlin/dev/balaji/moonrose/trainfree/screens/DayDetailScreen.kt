package dev.balaji.moonrose.trainfree.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.balaji.moonrose.trainfree.chat.ChatSeedContext
import dev.balaji.moonrose.trainfree.db.DayDetailState
import dev.balaji.moonrose.trainfree.db.DayDetailUiState
import dev.balaji.moonrose.trainfree.db.DaySession
import dev.balaji.moonrose.trainfree.db.DaySessionBlock
import dev.balaji.moonrose.trainfree.db.DaySessionExercise
import dev.balaji.moonrose.trainfree.db.DaySessionSet
import dev.balaji.moonrose.trainfree.db.filterWorkoutTitle
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.WeightUnit
import dev.balaji.moonrose.trainfree.navigation.DayDetailRoute
import dev.balaji.moonrose.trainfree.navigation.LocalBottomFabPadding
import dev.balaji.moonrose.trainfree.navigation.LocalUseNativeNavigation
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import dev.balaji.moonrose.trainfree.sharedui.resources.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayDetailScreen(
    route: DayDetailRoute,
    onGoBack: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenChat: ((ChatSeedContext) -> Unit)? = null,
    onLogWorkout: () -> Unit = {},
    onEditSession: (Long) -> Unit = {},
) {
    val title = formatDayTitle(route.epochDay)
    if (LocalUseNativeNavigation.current) {
        DayDetailContent(
            route = route,
            onLogWorkout = onLogWorkout,
            onEditSession = onEditSession,
            modifier = Modifier.padding(WindowInsets.safeDrawing.asPaddingValues()),
        )
    } else {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        IconButton(onClick = onGoBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                        }
                    },
                )
            },
        ) { padding ->
            DayDetailContent(
                route = route,
                onLogWorkout = onLogWorkout,
                onEditSession = onEditSession,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
private fun DayDetailContent(
    route: DayDetailRoute,
    onLogWorkout: () -> Unit,
    onEditSession: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = remember(route.epochDay) { DayDetailState(route.epochDay) }
    val uiState by state.uiState.collectAsState(initial = DayDetailUiState())
    val scope = rememberCoroutineScope()
    var sessionPendingDelete by remember { mutableStateOf<DaySession?>(null) }
    var sessionPendingRename by remember { mutableStateOf<DaySession?>(null) }
    var renameDraft by remember { mutableStateOf("") }

    if (uiState.loading) {
        CenteredMessage(PaddingValues(0.dp)) { CircularProgressIndicator() }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            top = 16.dp,
            end = 16.dp,
            bottom = 16.dp + LocalBottomFabPadding.current,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (!uiState.isFuture) {
            item(key = "log_workout") {
                OutlinedButton(
                    onClick = onLogWorkout,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.log_completed_workout))
                }
            }
        }

        if (uiState.sessions.isEmpty()) {
            item(key = "empty_workouts") {
                Text(
                    stringResource(Res.string.no_workouts_this_day),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
            }
        } else {
            items(uiState.sessions, key = { it.id }) { session ->
                SessionSummaryCard(
                    session = session,
                    weightUnit = uiState.weightUnit,
                    onRename = {
                        sessionPendingRename = session
                        renameDraft = session.title
                    },
                    onEdit = { onEditSession(session.id) },
                    onDelete = { sessionPendingDelete = session },
                )
            }
        }
    }

    sessionPendingRename?.let { target ->
        AlertDialog(
            onDismissRequest = { sessionPendingRename = null },
            title = { Text(stringResource(Res.string.rename_workout)) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = filterWorkoutTitle(it) },
                    label = { Text(stringResource(Res.string.workout_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val nextTitle = renameDraft
                        scope.launch {
                            state.renameSession(target.id, nextTitle)
                            sessionPendingRename = null
                        }
                    },
                ) {
                    Text(stringResource(Res.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionPendingRename = null }) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }

    sessionPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { sessionPendingDelete = null },
            title = { Text(stringResource(Res.string.delete_workout_title)) },
            text = { Text(stringResource(Res.string.delete_workout_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            state.deleteSession(target.id)
                            sessionPendingDelete = null
                        }
                    },
                ) {
                    Text(stringResource(Res.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionPendingDelete = null }) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun SessionSummaryCard(
    session: DaySession,
    weightUnit: WeightUnit,
    onRename: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                session.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onRename)
                    .padding(vertical = 4.dp),
            )
            IconButton(onClick = onEdit) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = stringResource(Res.string.edit_workout_title),
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(Res.string.delete_workout),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
        session.blocks.forEach { block ->
            if (block.isSuperset) {
                SupersetSummaryRow(block, weightUnit)
            } else {
                ExerciseSummaryRow(block.exerciseA, weightUnit)
            }
        }
        HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun SupersetSummaryRow(block: DaySessionBlock, weightUnit: WeightUnit) {
    val exerciseA = block.exerciseA
    val exerciseB = block.exerciseB ?: return
    val roundCount = minOf(exerciseA.sets.size, exerciseB.sets.size)
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            stringResource(Res.string.superset_title, exerciseA.name, exerciseB.name),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        var workingRoundNumber = 0
        for (idx in 0 until roundCount) {
            val setA = exerciseA.sets[idx]
            val setB = exerciseB.sets[idx]
            if (setA.setType == SetType.NORMAL) workingRoundNumber++
            DaySetSummaryLine(
                label = supersetRoundSetLabel(setA.setType, workingRoundNumber, "A"),
                set = setA,
                weightUnit = weightUnit,
            )
            DaySetSummaryLine(
                label = supersetRoundSetLabel(setB.setType, workingRoundNumber, "B"),
                set = setB,
                weightUnit = weightUnit,
            )
        }
    }
}

@Composable
internal fun ExerciseSummaryRow(exercise: DaySessionExercise, weightUnit: WeightUnit) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            exercise.name,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        var workingSetNumber = 0
        exercise.sets.forEach { set ->
            if (set.setType == SetType.NORMAL) workingSetNumber++
            val label = if (set.setType == SetType.NORMAL) {
                stringResource(Res.string.set_number, workingSetNumber)
            } else {
                setTypeLabel(set.setType)
            }
            DaySetSummaryLine(label = label, set = set, weightUnit = weightUnit)
        }
    }
}

@Composable
private fun DaySetSummaryLine(
    label: String,
    set: DaySessionSet,
    weightUnit: WeightUnit,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        val weight = set.actualWeight.ifBlank { set.targetWeight }
        val reps = set.actualReps.ifBlank { set.targetReps }
        val duration = set.actualDuration.ifBlank { set.targetDuration }
        val distance = set.actualDistance.ifBlank { set.targetDistance }
        val weightRes = if (weightUnit == WeightUnit.METRIC) Res.string.weight_kg_value else Res.string.weight_lb_value
        val distanceRes = if (weightUnit == WeightUnit.METRIC) Res.string.distance_km_value else Res.string.distance_mi_value
        Text(
            listOfNotNull(
                weight.takeIf { it.isNotBlank() }?.let { stringResource(weightRes, it) },
                reps.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.reps_value, it) },
                duration.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.duration_value, it) },
                distance.takeIf { it.isNotBlank() }?.let { stringResource(distanceRes, it) },
            ).joinToString(" · ").ifBlank { "—" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
        )
    }
}

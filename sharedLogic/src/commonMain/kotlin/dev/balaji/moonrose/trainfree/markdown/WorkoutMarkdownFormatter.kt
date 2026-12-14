package dev.balaji.moonrose.trainfree.markdown

import dev.balaji.moonrose.trainfree.model.ExerciseType
import dev.balaji.moonrose.trainfree.model.SetField
import dev.balaji.moonrose.trainfree.model.SetType
import dev.balaji.moonrose.trainfree.model.WeightUnit
import dev.balaji.moonrose.trainfree.model.displaySetFields

data class MarkdownSetEntry(
    val setType: SetType,
    val weight: Double?,
    val weightUnit: WeightUnit,
    val reps: Int?,
    val durationSeconds: Int?,
    val distance: Double?,
)

data class MarkdownExerciseEntry(
    val name: String,
    val exerciseType: ExerciseType,
    val bodyPart: String?,
    val sets: List<MarkdownSetEntry>,
    val supersetGroup: Int? = null,
)

data class MarkdownWorkoutSnapshot(
    val sessionId: Long,
    val title: String,
    val performedAtMillis: Long,
    val completedAtMillis: Long,
    val dateIso: String,
    val programName: String?,
    val routineName: String?,
    val displayUnit: WeightUnit,
    val exercises: List<MarkdownExerciseEntry>,
)

private val UNSAFE_FILENAME_CHARS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|', '#', '^', '[', ']')
private const val MAX_TITLE_LENGTH = 80

/**
 * Builds a filesystem- and wikilink-safe `.md` filename for a workout session.
 */
fun sanitizeMarkdownFileName(
    baseTitle: String,
    dateIso: String,
    collisionIndex: Int = 1,
): String {
    val cleaned = buildString(baseTitle.length) {
        for (ch in baseTitle) {
            if (ch.code < 0x20 || ch.code == 0x7F || ch in UNSAFE_FILENAME_CHARS) {
                append(' ')
            } else {
                append(ch)
            }
        }
    }
        .replace(Regex("\\s+"), " ")
        .trim()
        .trim('.')
        .trim()
        .take(MAX_TITLE_LENGTH)
        .trim()
        .trim('.')
        .trim()

    val safeTitle = cleaned.ifEmpty { "Workout" }
    return if (collisionIndex <= 1) {
        "$dateIso - $safeTitle.md"
    } else {
        "$dateIso - $safeTitle ($collisionIndex).md"
    }
}

/**
 * Formats a completed workout session snapshot as a Markdown note with YAML
 * frontmatter and per-exercise set tables.
 */
fun formatWorkoutMarkdown(snapshot: MarkdownWorkoutSnapshot): String {
    val durationMinutes = if (snapshot.completedAtMillis > snapshot.performedAtMillis) {
        ((snapshot.completedAtMillis - snapshot.performedAtMillis) / 60_000L).toInt()
    } else {
        null
    }

    val allSets = snapshot.exercises.flatMap { it.sets }
    val nonWarmupCount = allSets.count { it.setType != SetType.WARMUP }
    val totalSets = if (nonWarmupCount > 0) nonWarmupCount else allSets.size

    return buildString {
        appendLine("---")
        appendLine("date: ${snapshot.dateIso}")
        appendLine("workout: ${yamlQuote(snapshot.title)}")
        snapshot.programName?.takeIf { it.isNotBlank() }?.let {
            appendLine("program: ${yamlQuote(it)}")
        }
        snapshot.routineName?.takeIf { it.isNotBlank() }?.let {
            appendLine("routine: ${yamlQuote(it)}")
        }
        if (durationMinutes != null) {
            appendLine("duration_minutes: $durationMinutes")
        }
        appendLine("total_sets: $totalSets")
        if (snapshot.exercises.isEmpty()) {
            appendLine("exercises: []")
        } else {
            appendLine("exercises:")
            for (exercise in snapshot.exercises) {
                appendLine("  - ${yamlQuote(exercise.name)}")
            }
        }
        appendLine("tags: [workout, trainfree]")
        appendLine("trainfree_session_id: ${snapshot.sessionId}")
        appendLine("---")
        appendLine()
        appendLine("# ${snapshot.title}")
        appendLine()

        val metaParts = buildList {
            add("**Date:** ${snapshot.dateIso}")
            if (durationMinutes != null) {
                add("**Duration:** $durationMinutes min")
            }
            snapshot.programName?.takeIf { it.isNotBlank() }?.let {
                add("**Program:** $it")
            }
            snapshot.routineName?.takeIf { it.isNotBlank() }?.let {
                add("**Routine:** $it")
            }
        }
        appendLine(metaParts.joinToString(" · "))

        var idx = 0
        while (idx < snapshot.exercises.size) {
            val first = snapshot.exercises[idx]
            val group = first.supersetGroup
            val second = snapshot.exercises.getOrNull(idx + 1)
            if (group != null && second != null && second.supersetGroup == group) {
                appendLine()
                appendLine("## Superset: ${first.name} & ${second.name}")
                appendLine()
                appendLine("### A: ${first.name}")
                appendLine()
                appendExerciseTable(this, first, snapshot.displayUnit)
                appendLine()
                appendLine("### B: ${second.name}")
                appendLine()
                appendExerciseTable(this, second, snapshot.displayUnit)
                idx += 2
            } else {
                appendLine()
                appendLine("## ${first.name}")
                appendLine()
                appendExerciseTable(this, first, snapshot.displayUnit)
                idx += 1
            }
        }
    }
}

private fun appendExerciseTable(
    out: StringBuilder,
    exercise: MarkdownExerciseEntry,
    displayUnit: WeightUnit,
) {
    val fields = exercise.exerciseType.displaySetFields()
    val includeWeight = exercise.exerciseType == ExerciseType.STRENGTH ||
        exercise.sets.any { it.weight != null }

    val headers = buildList {
        add("#")
        if (includeWeight) add("Weight")
        for (field in fields) {
            add(
                when (field) {
                    SetField.REPS -> "Reps"
                    SetField.DURATION -> "Duration"
                    SetField.DISTANCE -> "Distance"
                },
            )
        }
    }

    out.append("| ").append(headers.joinToString(" | ")).appendLine(" |")
    out.append("| ").append(headers.joinToString(" | ") { "---" }).appendLine(" |")

    val weightSuffix = if (displayUnit == WeightUnit.IMPERIAL) "lb" else "kg"
    val distanceSuffix = if (displayUnit == WeightUnit.IMPERIAL) "mi" else "km"
    var normalIndex = 0

    for (set in exercise.sets) {
        val setLabel = when (set.setType) {
            SetType.WARMUP -> "W"
            SetType.DROP -> "D"
            SetType.NORMAL -> {
                normalIndex++
                normalIndex.toString()
            }
        }
        val cells = buildList {
            add(setLabel)
            if (includeWeight) {
                val weightText = set.weight?.let {
                    "${WeightUnit.formatWeight(it, set.weightUnit, displayUnit)} $weightSuffix"
                } ?: "—"
                add(escapeTableCell(weightText))
            }
            for (field in fields) {
                val cellText = when (field) {
                    SetField.REPS -> set.reps?.toString() ?: "—"
                    SetField.DURATION -> set.durationSeconds?.let(::formatSetDuration) ?: "—"
                    SetField.DISTANCE -> set.distance?.let {
                        "${WeightUnit.formatDistance(it, set.weightUnit, displayUnit)} $distanceSuffix"
                    } ?: "—"
                }
                add(escapeTableCell(cellText))
            }
        }
        out.append("| ").append(cells.joinToString(" | ")).appendLine(" |")
    }
}

private fun formatSetDuration(totalSeconds: Int): String {
    val clamped = totalSeconds.coerceAtLeast(0)
    val hours = clamped / 3600
    val minutes = (clamped % 3600) / 60
    val seconds = clamped % 60
    return if (hours > 0) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}

private fun yamlQuote(value: String): String {
    val escaped = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
    return "\"$escaped\""
}

private fun escapeTableCell(value: String): String =
    value.replace("|", "\\|").replace('\n', ' ').replace('\r', ' ')

package dev.balaji.moonrose.trainfree.insights.llm

import dev.balaji.moonrose.trainfree.calendar.WeekMath
import dev.balaji.moonrose.trainfree.db.InsightsRepository
import dev.balaji.moonrose.trainfree.db.ProfileRepository
import dev.balaji.moonrose.trainfree.db.UserSettingsRepository
import dev.balaji.moonrose.trainfree.insights.InsightCard
import dev.balaji.moonrose.trainfree.insights.InsightMath.formatNumber
import dev.balaji.moonrose.trainfree.insights.WeeklyVolumePoint
import dev.balaji.moonrose.trainfree.model.WeightUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/**
 * Builds one-shot generation requests for insight cards. Kotlin is the
 * source of truth for both the numbers and the prompt: each card kind gets
 * its own instructions and a compact line-oriented context block, so a
 * ~4K-token on-device context is never at risk and every number carries its
 * unit label — the model has nothing to compute, only narrate.
 */
object InsightCardNarrator {
    /** Bump whenever prompt wording changes; invalidates every cached narration. */
    internal const val PROMPT_VERSION = 6

    private const val PREAMBLE =
        "You are a concise strength-training coach writing one short insight " +
            "inside a workout tracking app. Use ONLY the numbers provided; never " +
            "invent or recompute data. Write 2-3 plain sentences: no headings, " +
            "no bullet points, no emojis, no greetings. Mention at most two " +
            "numbers (or three if a comparison is provided). If the data is too " +
            "thin to conclude anything, say so briefly."

    /**
     * Assembles the request for one card, or null when the card kind has no
     * narration or its data is empty (the card then shows numbers only).
     * [variant] rotates through applicable prompt angles for cards that support
     * multiple insights (currently `"volume"`).
     */
    suspend fun buildRequest(card: InsightCard, variant: Int = 0): CardNarrationRequest? {
        if (card.kind != "volume") return null
        val volumePrompt = weeklyVolumePrompt(weeks = 8, variant = variant) ?: return null
        return requestFor(
            card = card,
            context = volumePrompt.context,
            profileLine = profileLine(),
            focusOverride = volumePrompt.focus,
            canRefresh = volumePrompt.canRefresh,
        )
    }

    /** Pure assembly; internal so tests can exercise prompts and hashing without a DB. */
    internal fun requestFor(
        card: InsightCard,
        context: String,
        profileLine: String,
        focusOverride: String? = null,
        canRefresh: Boolean = false,
    ): CardNarrationRequest {
        val (defaultFocus, taskLine) = when (card.kind) {
            "volume" ->
                "Focus on this week's training volume versus the recent weeks." to
                    "Weekly training volume, oldest week first:"
            "frequency" ->
                "Focus on training consistency and streaks. Be encouraging but honest." to
                    "Training frequency:"
            "progression" ->
                "Focus on how the user's strength on this exercise is trending, " +
                    "using the estimated 1RM series." to
                    "Weekly best estimated 1RM for ${card.exerciseName.orEmpty()}:"
            "plateau" ->
                "The user's estimated 1RM on this exercise has plateaued. Acknowledge " +
                    "the plateau without alarm and suggest exactly ONE simple, generic " +
                    "training change (for example varying rep ranges or a small " +
                    "deliberate load increase). No medical advice." to
                    "Weekly best estimated 1RM for ${card.exerciseName.orEmpty()}:"
            else ->
                "Describe the body-weight trend neutrally and factually. Do not give " +
                    "diet advice, do not praise or criticize weight changes, no health " +
                    "claims." to
                    "Logged body weight:"
        }
        val focus = focusOverride ?: defaultFocus
        val languageName = languageNameForTag()
        val instructions = "$PREAMBLE $focus Respond in $languageName, matching the app's current language."
        val prompt = "$taskLine\n\n$context\n\n$profileLine\nWrite the insight."
        return CardNarrationRequest(
            cardId = card.id,
            instructions = instructions,
            prompt = prompt,
            statsHash = fnv1a64("$instructions $prompt $PROMPT_VERSION"),
            canRefresh = canRefresh,
        )
    }

    /**
     * FNV-1a 64-bit as a hex string. Pure Kotlin so the hash is identical on
     * every platform (String.hashCode would be 32-bit and JS-hostile).
     */
    internal fun fnv1a64(text: String): String {
        var hash = -3750763034362895579L // FNV offset basis 14695981039346656037
        for (ch in text) {
            hash = hash xor ch.code.toLong()
            hash *= 1099511628211L // FNV prime
        }
        return hash.toULong().toString(16)
    }

    /** "User: age 30, male, 80 kg. Weights are in kg." (profile parts optional). */
    private suspend fun profileLine(): String {
        val weightUnit = UserSettingsRepository.settings.first().weightUnit
        val unit = unitLabel(weightUnit)
        val profile = ProfileRepository.profile.first() ?: return "Weights are in $unit."
        val parts = listOfNotNull(
            profile.age?.let { "age $it" },
            profile.gender,
            profile.weight?.let { "${formatNumber(weightUnit.fromKilograms(it))} $unit" },
        )
        return if (parts.isEmpty()) {
            "Weights are in $unit."
        } else {
            "User: ${parts.joinToString(", ")}. Weights are in $unit."
        }
    }

    private suspend fun unitLabel(): String =
        unitLabel(UserSettingsRepository.settings.first().weightUnit)

    private fun unitLabel(weightUnit: WeightUnit): String =
        when (weightUnit) {
            WeightUnit.METRIC -> "kg"
            WeightUnit.IMPERIAL -> "lb"
        }

    internal data class VolumePrompt(
        val context: String,
        val focus: String,
        val canRefresh: Boolean,
    )

    private suspend fun weeklyVolumePrompt(weeks: Int, variant: Int): VolumePrompt? {
        val weightUnit = UserSettingsRepository.settings.first().weightUnit
        val points = InsightsRepository.weeklyVolume(weeks.coerceIn(1, 12))
        if (points.all { it.setCount == 0 }) return null
        val bodyWeightInUnit = ProfileRepository.profile.first()?.weight?.let {
            weightUnit.fromKilograms(it)
        }
        val drivers = InsightsRepository.currentWeekVolumeDrivers()
        return volumePromptFor(
            points = points,
            weightUnit = weightUnit,
            bodyWeightInUnit = bodyWeightInUnit,
            drivers = drivers,
            variant = variant,
        )
    }

    internal fun volumePromptFor(
        points: List<WeeklyVolumePoint>,
        weightUnit: WeightUnit,
        bodyWeightInUnit: Double?,
        drivers: InsightsRepository.VolumeDriverStats?,
        variant: Int,
    ): VolumePrompt {
        val unit = unitLabel(weightUnit)
        val visiblePoints = points.dropWhile { it.totalVolume == 0.0 }.ifEmpty { listOf(points.last()) }
        val baseLines = visiblePoints.map { p ->
            "week of ${dayTitle(p.weekStartEpochDay)}: " +
                "${formatNumber(p.totalVolume, 0)} $unit, ${p.setCount} sets, ${p.sessionCount} sessions"
        }

        val thisWeek = visiblePoints.last()
        val priorActive = visiblePoints.dropLast(1).filter { it.totalVolume > 0.0 }
        val priorAvg = if (priorActive.isEmpty()) 0.0 else priorActive.map { it.totalVolume }.average()
        val pctVsPrior = if (priorAvg > 0.0) {
            (thisWeek.totalVolume - priorAvg) / priorAvg * 100.0
        } else {
            null
        }
        val priorLabel = when (priorActive.size) {
            1 -> "prior week"
            else -> "prior ${priorActive.size}-week average"
        }
        val priorLine = pctVsPrior?.let { pct ->
            val sign = if (pct >= 0) "+" else ""
            "$priorLabel: ${formatNumber(priorAvg, 0)} $unit " +
                "($sign${formatNumber(pct, 0)}% this week)"
        }

        val isPeak = visiblePoints.size >= 2 && thisWeek.totalVolume > 0.0 &&
            visiblePoints.dropLast(1).all { thisWeek.totalVolume > it.totalVolume }

        data class Angle(val focus: String, val extraLines: List<String>)

        val angles = mutableListOf<Angle>()

        // 1. Trend & active-week average overview (always applicable).
        val overviewFocus = when {
            pctVsPrior != null && pctVsPrior <= -20.0 ->
                "Focus on this week's training volume compared to the $priorLabel. " +
                    "Because volume dipped noticeably, frame it encouragingly as a lighter " +
                    "or recovery week if sets or sessions are also lower."
            pctVsPrior != null ->
                "Focus on this week's training volume compared to the $priorLabel " +
                    "and the ${visiblePoints.size}-week trend."
            else ->
                "Focus on this week's training volume, sets, and sessions. Note briefly " +
                    "that this is the first week of logged volume so there is no prior comparison yet."
        }
        val overviewExtras = buildList {
            priorLine?.let { add(it) }
            if (isPeak) add("${visiblePoints.size}-week rank: #1 highest volume week")
        }
        angles += Angle(overviewFocus, overviewExtras)

        // 2. Fun animal / superhero weight comparison (applicable when this week has volume).
        if (thisWeek.totalVolume > 0.0) {
            val volumeKg = when (weightUnit) {
                WeightUnit.METRIC -> thisWeek.totalVolume
                WeightUnit.IMPERIAL -> weightUnit.convertWeight(thisWeek.totalVolume, WeightUnit.METRIC)
            }
            volumeComparisonLabel(volumeKg)?.let { comparison ->
                val funExtras = buildList {
                    add("fun comparison: $comparison")
                    priorLine?.let { add(it) }
                }
                angles += Angle(
                    focus = "Include the provided fun weight comparison (using the exact " +
                        "number and item given) in a playful, motivating way, alongside " +
                        "how this week compares to recent weeks.",
                    extraLines = funExtras,
                )
            }
        }

        // 3. Bodyweight multiple (applicable when body weight is logged and this week has volume).
        if (thisWeek.totalVolume > 0.0 && bodyWeightInUnit != null && bodyWeightInUnit > 0.0) {
            val multiple = thisWeek.totalVolume / bodyWeightInUnit
            val bwExtras = buildList {
                add("bodyweight multiple: ~${formatNumber(multiple, 0)}x your body weight")
                priorLine?.let { add(it) }
            }
            angles += Angle(
                focus = "Highlight how many times their own body weight the user lifted " +
                    "this week, and tie it to their recent volume trend.",
                extraLines = bwExtras,
            )
        }

        // 4. Session & top-driver breakdown (applicable when sessions or top driver data exist).
        if (thisWeek.totalVolume > 0.0 && (thisWeek.sessionCount > 0 || drivers != null)) {
            val driverExtras = buildList {
                if (thisWeek.sessionCount > 0) {
                    val avgPerSession = thisWeek.totalVolume / thisWeek.sessionCount
                    add("avg volume per session: ${formatNumber(avgPerSession, 0)} $unit")
                }
                drivers?.let {
                    add("top exercise this week: ${it.topExerciseName} (${it.topExercisePct}% of volume)")
                    it.topBodyPart?.let { part -> add("top body part this week: $part") }
                }
                priorLine?.let { add(it) }
            }
            angles += Angle(
                focus = "Focus on what drove this week's volume, such as the average " +
                    "volume per session and the top contributing exercise or body part.",
                extraLines = driverExtras,
            )
        }

        val index = variant.mod(angles.size)
        val chosen = angles[index]
        val context = (baseLines + chosen.extraLines).joinToString("\n")
        return VolumePrompt(
            context = context,
            focus = chosen.focus,
            canRefresh = angles.size > 1,
        )
    }

    /**
     * Maps a weekly volume in kg to a scale-matched animal or superhero weight
     * comparison so the count stays in a readable range (~1.5 to ~500).
     */
    internal fun volumeComparisonLabel(volumeKg: Double): String? {
        if (volumeKg <= 0.0) return null
        val target = VOLUME_COMPARISONS.lastOrNull { volumeKg / it.kg >= 2.0 }
            ?: VOLUME_COMPARISONS.first()
        val count = volumeKg / target.kg
        val formatted = if (count < 10.0) {
            val rounded = (count * 10.0).roundToInt() / 10.0
            formatNumber(rounded, if (rounded % 1.0 == 0.0) 0 else 1)
        } else {
            formatNumber(count.roundToInt().toDouble(), 0)
        }
        return "$formatted ${target.label}"
    }

    private data class WeightReference(val kg: Double, val label: String)

    private val VOLUME_COMPARISONS = listOf(
        WeightReference(30.0, "golden retrievers"),
        WeightReference(100.0, "adult pandas"),
        WeightReference(200.0, "Iron Man suits"),
        WeightReference(350.0, "grizzly bears"),
        WeightReference(1_200.0, "small cars"),
        WeightReference(5_000.0, "African elephants"),
        WeightReference(7_000.0, "T-Rexes"),
        WeightReference(10_000.0, "school buses"),
    )
}

/**
 * English "Jul 7, 2026", fine here because this text is consumed by the
 * language model rather than shown in the UI; the UI layers localize dates
 * themselves from [WeekMath.dayParts].
 */
private fun dayTitle(epochDay: Long): String {
    val parts = WeekMath.dayParts(epochDay)
    return "${MONTH_ABBREVIATIONS[parts.monthOfYear - 1]} ${parts.dayOfMonth}, ${parts.year}"
}

private val MONTH_ABBREVIATIONS =
    listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

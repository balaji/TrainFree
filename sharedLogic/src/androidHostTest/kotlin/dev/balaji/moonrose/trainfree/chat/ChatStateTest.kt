package dev.balaji.moonrose.trainfree.chat

import dev.balaji.moonrose.trainfree.model.Exercise
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel

private class FakeChatProvider(
    private val toolCalling: Boolean = true,
) : ChatGenerationProvider {
    var availability = "available"
    var prewarms = 0
    val requests = mutableListOf<ChatRequest>()
    val calls = mutableListOf<Call>()

    class Call(
        val request: ChatRequest,
        val onPartial: (String) -> Unit,
        val onComplete: (String, List<ChatSourceRef>) -> Unit,
        val onError: (String, String) -> Unit,
    ) : ChatStreamHandle {
        var cancelled = false
        var finished = false
        override fun cancel() { cancelled = true }
    }

    override fun availability() = availability
    override fun supportsToolCalling() = toolCalling
    override fun prewarm() { prewarms++ }

    override fun generate(
        request: ChatRequest,
        onPartial: (String) -> Unit,
        onComplete: (String, List<ChatSourceRef>) -> Unit,
        onError: (String, String) -> Unit,
    ): ChatStreamHandle {
        requests += request
        return Call(request, onPartial, onComplete, onError).also { calls += it }
    }

    fun partial(text: String) = activeCall().onPartial(text)

    fun complete(text: String, sources: List<ChatSourceRef> = emptyList()) {
        val c = activeCall()
        c.finished = true
        c.onComplete(text, sources)
    }

    fun fail(errorKey: String, debug: String = "err") {
        val c = activeCall()
        c.finished = true
        c.onError(errorKey, debug)
    }

    private fun activeCall() = calls.last { !it.finished && !it.cancelled }
}

class ChatStateTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val bench = Exercise(1L, "Barbell Bench Press", "strength", "chest", "barbell", true)

    private val router = ChatContextRouter(
        toolbox = object : ChatToolboxPort {
            override suspend fun getTrainingSummary(weeks: Int) =
                ToolOutput("Volume: 4000 kg", listOf(ChatSourceRef("progress", "Progress overview")))
            override suspend fun getProgressReview(days: Int) =
                ToolOutput("Progress review", listOf(ChatSourceRef("progress", "Progress overview")))
            override suspend fun getPersonalRecords(exerciseQuery: String?, limit: Int) =
                ToolOutput("PR: 100 kg x 5", listOf(ChatSourceRef("exercise", "Barbell Bench Press", 1L)))
            override suspend fun getExerciseProgression(exerciseQuery: String, weeks: Int) =
                ToolOutput("Progression: +2 kg/wk", listOf(ChatSourceRef("exercise", "Barbell Bench Press", 1L)))
            override suspend fun getRecentWorkouts(
                limit: Int,
                routineQuery: String?,
                days: Int?,
                exerciseQuery: String?,
                startDate: String?,
                endDate: String?,
            ) = ToolOutput("Recent workout", listOf(ChatSourceRef("day", "Nov 10", epochDay = 20_000L)))
            override suspend fun getWorkoutsForDay(epochDay: Long?, date: String?) =
                ToolOutput("Day ${epochDay ?: date} workout", listOf(ChatSourceRef("day", "Nov 10", epochDay = epochDay ?: 20_000L)))
            override suspend fun getProgramsAndRoutines(routineQuery: String?, programQuery: String?) = ToolOutput("PPL")
            override suspend fun searchExercises(query: String?, bodyPart: String?, equipment: String?, limit: Int) =
                ToolOutput("Search")
            override suspend fun getBodyMetricsAndProfile(days: Int) = ToolOutput("Body")
            override suspend fun createExercise(
                name: String,
                bodyPart: String,
                equipment: String?,
                exerciseType: String?,
                otherBodyParts: List<String>,
            ) = ToolOutput("Created $name")
            override suspend fun createProgram(programName: String, routines: List<AiRoutineInput>) =
                ToolOutput("Created $programName")
            override suspend fun addRoutineToProgram(
                routineName: String,
                exercises: List<AiExerciseInput>,
                programName: String?,
            ) = ToolOutput("Added $routineName")
            override suspend fun updateRoutine(
                routineName: String,
                programName: String?,
                newRoutineName: String?,
                addExercises: List<AiExerciseInput>,
                replaceExercises: List<AiReplaceExerciseInput>,
                updateExercises: List<AiExerciseInput>,
                removeExercises: List<String>,
            ) = ToolOutput("Updated $routineName")
        },
        loadExercises = { listOf(bench) },
        loadTrainedCounts = { mapOf(1L to 20) },
        loadRoutineNames = { emptyList() },
        loadProgramNames = { emptyList() },
    )

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private fun newState(
        provider: ChatGenerationProvider?,
        topExercise: String? = "Barbell Bench Press",
        saveReport: suspend (AiContentReport) -> Unit = {},
        clockMillis: () -> Long = { 123_456L },
    ) = ChatState(
        provider = provider,
        router = router,
        loadTopTrainedExercise = { topExercise },
        saveReport = saveReport,
        clockMillis = clockMillis,
        scope = scope,
    )

    @Test
    fun `openWithSeed prewarms, populates exercise chip, and resets when seed changes`() {
        val provider = FakeChatProvider()
        val state = newState(provider)
        state.openWithSeed(ChatSeedContext())
        assertEquals(1, provider.prewarms)
        assertTrue(
            state.uiState.value.suggestedPrompts.any {
                it.key == ChatSuggestedPrompt.KEY_EXERCISE_PROGRESSION && it.arg == "Barbell Bench Press"
            },
        )

        state.sendMessage("How am I doing?")
        provider.complete("You trained 3 times this week.")
        assertEquals(2, state.uiState.value.messages.size)

        state.openWithSeed(ChatSeedContext(kind = "exercise", exerciseId = 1L, exerciseName = "Barbell Bench Press"))
        assertTrue(state.uiState.value.messages.isEmpty())
        assertEquals(
            listOf(
                ChatSuggestedPrompt.KEY_EXERCISE_PROGRESSION,
                ChatSuggestedPrompt.KEY_EXERCISE_FORM,
                ChatSuggestedPrompt.KEY_EXERCISE_SUBSTITUTES,
            ),
            state.uiState.value.suggestedPrompts.map { it.key },
        )
    }

    @Test
    fun `streams partials and merges tool sources on completion`() {
        val provider = FakeChatProvider(toolCalling = true)
        val state = newState(provider)
        state.openWithSeed()

        state.sendMessage("What is my bench PR?")
        assertTrue(state.uiState.value.isGenerating)
        assertEquals("", provider.requests.single().preloadedContext)
        assertTrue(provider.requests.single().resetSession)

        provider.partial("Your best bench")
        assertEquals("Your best bench", state.uiState.value.messages.last().text)
        assertEquals(ChatMessage.STATUS_STREAMING, state.uiState.value.messages.last().status)

        val ref = ChatSourceRef("exercise", "Barbell Bench Press", exerciseId = 1L)
        provider.complete("  Your best bench is 100 kg x 5.  ", listOf(ref))

        val last = state.uiState.value.messages.last()
        assertFalse(state.uiState.value.isGenerating)
        assertEquals(ChatMessage.STATUS_COMPLETE, last.status)
        assertEquals("Your best bench is 100 kg x 5.", last.text)
        assertEquals(listOf(ref), last.sources)
    }

    @Test
    fun `fallback provider receives routed preloaded context and sources`() {
        val provider = FakeChatProvider(toolCalling = false)
        val state = newState(provider)
        state.openWithSeed()

        state.sendMessage("What is my bench PR?")
        assertTrue(provider.requests.single().preloadedContext.contains("PR: 100 kg x 5"))
        provider.complete("Your bench PR is 100 kg x 5.")

        val last = state.uiState.value.messages.last()
        assertEquals(1L, last.sources.single().exerciseId)
    }

    @Test
    fun `context too long compacts history and retries once automatically`() {
        val provider = FakeChatProvider(toolCalling = true)
        val state = newState(provider)
        state.openWithSeed()

        state.sendMessage("First question")
        provider.complete("First answer")

        state.sendMessage("Follow up question")
        assertEquals(2, provider.requests.last().history.size)
        assertFalse(provider.requests.last().resetSession)

        provider.fail(ChatMessage.ERROR_CONTEXT_TOO_LONG)
        // Retried automatically with cleared history and resetSession = true.
        assertEquals(3, provider.requests.size)
        assertTrue(provider.requests.last().history.isEmpty())
        assertTrue(provider.requests.last().resetSession)

        provider.complete("Compacted answer")
        assertEquals("Compacted answer", state.uiState.value.messages.last().text)
        assertEquals(ChatMessage.STATUS_COMPLETE, state.uiState.value.messages.last().status)
    }

    @Test
    fun `cancelGeneration preserves partial text and drops empty placeholders`() {
        val provider = FakeChatProvider()
        val state = newState(provider)

        state.sendMessage("First")
        state.cancelGeneration()
        // Empty assistant placeholder dropped; only user message remains.
        assertEquals(1, state.uiState.value.messages.size)
        assertFalse(state.uiState.value.isGenerating)

        state.sendMessage("Second")
        provider.partial("Partial answer")
        state.cancelGeneration()
        val last = state.uiState.value.messages.last()
        assertEquals(ChatMessage.STATUS_CANCELLED, last.status)
        assertEquals("Partial answer", last.text)
    }

    @Test
    fun `retryLast resends failed prompt and unavailable provider surfaces error`() {
        val provider = FakeChatProvider()
        val state = newState(provider)
        state.sendMessage("Check volume")
        provider.fail(ChatMessage.ERROR_GENERATION_FAILED)
        assertEquals(ChatMessage.STATUS_ERROR, state.uiState.value.messages.last().status)

        state.retryLast()
        provider.complete("4000 kg this week.")
        assertEquals(2, state.uiState.value.messages.size)
        assertEquals(ChatMessage.STATUS_COMPLETE, state.uiState.value.messages.last().status)

        val unavailableState = newState(provider = null)
        unavailableState.sendMessage("Hello")
        val err = unavailableState.uiState.value.messages.last()
        assertEquals(ChatMessage.STATUS_ERROR, err.status)
        assertEquals(ChatMessage.ERROR_UNAVAILABLE, err.errorKey)
    }

    @Test
    fun `prompt builder respects language tag and sliding window caps`() {
        val svInstructions = ChatPromptBuilder.buildInstructions(
            seedContext = ChatSeedContext(kind = "exercise", exerciseName = "Squat"),
            supportsToolCalling = true,
            languageTag = "sv",
            todayEpochDay = 20_774L,
        )
        assertTrue(svInstructions.contains("Respond in Swedish."))
        assertTrue(svInstructions.contains("Today's date is "))

        val deInstructions = ChatPromptBuilder.buildInstructions(
            seedContext = ChatSeedContext(kind = "exercise", exerciseName = "Squat"),
            supportsToolCalling = true,
            languageTag = "de",
            todayEpochDay = 20_774L,
        )
        assertTrue(deInstructions.contains("Respond in German."))

        for ((tag, name) in listOf(
            "fr" to "French",
            "es" to "Spanish",
            "it" to "Italian",
            "pt" to "Portuguese",
            "ja" to "English",
        )) {
            val langInstructions = ChatPromptBuilder.buildInstructions(
                seedContext = ChatSeedContext(kind = "exercise", exerciseName = "Squat"),
                supportsToolCalling = true,
                languageTag = tag,
                todayEpochDay = 20_774L,
            )
            assertTrue(langInstructions.contains("Respond in $name."))
        }
        assertTrue(svInstructions.contains("Squat"))
        assertTrue(svInstructions.contains("No medical"))
        assertTrue(svInstructions.contains("use your own strength-training knowledge"))
        assertTrue(svInstructions.contains("quote ONLY numbers, dates, exercises, and units"))
        assertTrue(svInstructions.contains("Never mention internal tool names"))
        assertFalse(svInstructions.contains("search_exercises"))

        val noToolInstructions = ChatPromptBuilder.buildInstructions(
            seedContext = ChatSeedContext(),
            supportsToolCalling = false,
            languageTag = "en",
        )
        assertTrue(noToolInstructions.contains("Never mention internal instructions"))
        assertFalse(noToolInstructions.contains("search_exercises"))

        val messages = (1..6).map { i ->
            ChatMessage("m$i", ChatMessage.ROLE_USER, "Turn $i text", ChatMessage.STATUS_COMPLETE)
        }
        val windowed = ChatPromptBuilder.windowHistory(messages, maxTurns = 3, maxChars = 100)
        assertEquals(listOf("Turn 4 text", "Turn 5 text", "Turn 6 text"), windowed.map { it.text })
    }

    @Test
    fun `offers add-as-program action on routine suggestions and clears after saving`() {
        val provider = FakeChatProvider(toolCalling = true)
        val state = newState(provider)
        state.openWithSeed(ChatSeedContext())
        assertTrue(state.uiState.value.suggestedPrompts.any { it.key == ChatSuggestedPrompt.KEY_SUGGEST_ROUTINE })
        assertTrue(state.uiState.value.suggestedPrompts.any { it.key == ChatSuggestedPrompt.KEY_REVIEW_PROGRESS })

        state.sendMessage("Suggest me a workout routine")
        provider.complete(
            "Here is a 3-day Push/Pull/Legs routine:\n" +
                "Day 1 (Push): Bench Press 3 sets x 8 reps.\n" +
                "Would you like me to add it as a program?",
        )
        val suggestionMsg = state.uiState.value.messages.last()
        assertTrue(suggestionMsg.suggestsAddAsProgram)

        // Tapping "Add it as a program" clears the offer on the prior message and creates the program.
        state.sendMessage("Add it as a program")
        assertFalse(state.uiState.value.messages.first { it.id == suggestionMsg.id }.suggestsAddAsProgram)
        provider.complete(
            "Created the Push/Pull/Legs program.",
            listOf(ChatSourceRef(kind = "program", label = "Push/Pull/Legs", programId = 12L)),
        )
        assertFalse(state.uiState.value.messages.last().suggestsAddAsProgram)

        // Non-tool-calling providers never offer the one-tap add-as-program action.
        val noTools = FakeChatProvider(toolCalling = false)
        val noToolsState = newState(noTools)
        noToolsState.sendMessage("Suggest me a workout routine")
        noTools.complete("Day 1 Push: 3 sets x 8 reps. Would you like me to add it as a program?")
        assertFalse(noToolsState.uiState.value.messages.last().suggestsAddAsProgram)
    }

    @Test
    fun `read-only form tips seed auto-dispatches once, disables tools, and omits chips or sources`() {
        val provider = FakeChatProvider(toolCalling = true)
        val state = newState(provider)
        val benchSeed = ChatSeedContext(
            kind = "exercise",
            exerciseId = 1L,
            exerciseName = "Barbell Bench Press",
            autoPrompt = "Form tips for Barbell Bench Press",
            readOnly = true,
        )

        state.openWithSeed(benchSeed)
        assertTrue(state.uiState.value.suggestedPrompts.isEmpty())
        assertTrue(state.uiState.value.isGenerating)
        assertEquals(0, provider.prewarms)
        assertEquals(1, provider.requests.size)
        assertFalse(provider.requests.single().allowTools)
        assertEquals("Form tips for Barbell Bench Press", provider.requests.single().userMessage)

        val ref = ChatSourceRef("exercise", "Barbell Bench Press", exerciseId = 1L)
        provider.complete(
            "Retract shoulder blades and plant your feet.\nWould you like me to add it as a program?",
            listOf(ref),
        )

        val completedMsg = state.uiState.value.messages.last()
        assertFalse(state.uiState.value.isGenerating)
        assertEquals(ChatMessage.STATUS_COMPLETE, completedMsg.status)
        assertTrue(completedMsg.sources.isEmpty())
        assertFalse(completedMsg.suggestsAddAsProgram)

        // Re-opening the same read-only seed while a completed reply exists does not re-generate.
        state.openWithSeed(benchSeed)
        assertEquals(1, provider.requests.size)
        assertEquals(2, state.uiState.value.messages.size)

        // Opening a different exercise resets and starts a fresh read-only inference.
        val squatSeed = benchSeed.copy(exerciseId = 2L, exerciseName = "Squat", autoPrompt = "Form tips for Squat")
        state.openWithSeed(squatSeed)
        assertEquals(2, provider.requests.size)
        assertTrue(state.uiState.value.isGenerating)

        // Cancelling and re-opening the same read-only seed automatically retries.
        state.cancelGeneration()
        assertFalse(state.uiState.value.isGenerating)
        state.openWithSeed(squatSeed)
        assertEquals(3, provider.requests.size)
        assertTrue(state.uiState.value.isGenerating)

        // Failing and re-opening the same read-only seed also resets and retries.
        provider.fail(ChatMessage.ERROR_GENERATION_FAILED)
        assertEquals(ChatMessage.STATUS_ERROR, state.uiState.value.messages.last().status)
        state.openWithSeed(squatSeed)
        assertEquals(4, provider.requests.size)
        assertTrue(state.uiState.value.isGenerating)

        // Opening when unavailable does not emit an error bubble or call generate().
        provider.availability = "apple_intelligence_disabled"
        val unavailableSeed = squatSeed.copy(exerciseId = 3L, exerciseName = "Deadlift", autoPrompt = "Form tips for Deadlift")
        state.openWithSeed(unavailableSeed)
        assertEquals(4, provider.requests.size)
        assertTrue(state.uiState.value.messages.isEmpty())
        assertFalse(state.uiState.value.isGenerating)
    }

    @Test
    fun `prompt builder uses focused read-only form tips instructions without tool or follow-up clauses`() {
        val enInstructions = ChatPromptBuilder.buildInstructions(
            seedContext = ChatSeedContext(
                kind = "exercise",
                exerciseId = 1L,
                exerciseName = "Barbell Bench Press",
                autoPrompt = "Form tips for Barbell Bench Press",
                readOnly = true,
            ),
            supportsToolCalling = false,
            languageTag = "en",
        )
        assertTrue(enInstructions.contains("Barbell Bench Press"))
        assertTrue(enInstructions.contains("Do not invoke tools, do not ask follow-up questions"))
        assertTrue(enInstructions.contains("Respond in English."))
        assertFalse(enInstructions.contains("Today's date is"))

        val svInstructions = ChatPromptBuilder.buildInstructions(
            seedContext = ChatSeedContext(
                kind = "exercise",
                exerciseId = 1L,
                exerciseName = "Knäböj",
                autoPrompt = "Tekniktips för Knäböj",
                readOnly = true,
            ),
            supportsToolCalling = false,
            languageTag = "sv",
        )
        assertTrue(svInstructions.contains("Knäböj"))
        assertTrue(svInstructions.contains("Respond in Swedish."))
    }

    @Test
    fun `reportMessage scrubs reply, records local report, excludes from history, and resets session`() {
        val recorded = mutableListOf<AiContentReport>()
        val provider = FakeChatProvider(toolCalling = true)
        val state = newState(
            provider = provider,
            saveReport = { recorded += it },
            clockMillis = { 9_999L },
        )
        state.openWithSeed()

        state.sendMessage("Suggest a routine")
        provider.complete(
            "  Day 1 Push: Bench Press 3 sets x 8 reps. Would you like me to add it as a program?  ",
            sources = listOf(ChatSourceRef("exercise", "Bench Press", exerciseId = 1L)),
        )

        val userMsg = state.uiState.value.messages.first()
        val assistantMsg = state.uiState.value.messages.last()
        assertTrue(assistantMsg.suggestsAddAsProgram)
        assertTrue(assistantMsg.sources.isNotEmpty())

        // Reporting ignores user messages and unknown IDs.
        state.reportMessage(userMsg.id, AiContentReportReason.OFFENSIVE, "ignored")
        state.reportMessage("missing-id", AiContentReportReason.OFFENSIVE, "ignored")
        assertTrue(recorded.isEmpty())

        // Reporting the assistant reply hides content and saves a bounded local report.
        state.reportMessage(assistantMsg.id, AiContentReportReason.UNSAFE_ADVICE, "  Bad cue  ")
        val updated = state.uiState.value.messages.last()
        assertTrue(updated.reported)
        assertEquals(AiContentReportReason.UNSAFE_ADVICE, updated.reportReasonKey)
        assertEquals("", updated.text)
        assertTrue(updated.sources.isEmpty())
        assertFalse(updated.suggestsAddAsProgram)

        val report = recorded.single()
        assertEquals(AiContentReportSource.CHAT, report.source)
        assertEquals(assistantMsg.id, report.contentId)
        assertEquals(AiContentReportReason.UNSAFE_ADVICE, report.reasonKey)
        assertEquals("Bad cue", report.note)
        assertTrue(report.contentExcerpt.startsWith("Day 1 Push"))
        assertEquals(9_999L, report.reportedAtMillis)

        // Duplicate reports on the same message are ignored.
        state.reportMessage(assistantMsg.id, AiContentReportReason.OTHER, "again")
        assertEquals(1, recorded.size)

        // Flagged replies are dropped from prompt history and force a fresh session on next turn.
        val windowed = ChatPromptBuilder.windowHistory(state.uiState.value.messages)
        assertEquals(listOf("Suggest a routine"), windowed.map { it.text })
        state.sendMessage("Next question")
        assertTrue(provider.requests.last().resetSession)
        assertEquals(1, provider.requests.last().history.size)
        assertTrue(provider.requests.last().history.none { it.role == ChatMessage.ROLE_ASSISTANT })
        provider.complete("Clean answer.")
    }

    @Test
    fun `reportMessage ignores streaming replies and allows read-only form tips to regenerate on reopen`() {
        val recorded = mutableListOf<AiContentReport>()
        val provider = FakeChatProvider(toolCalling = true)
        val state = newState(provider = provider, saveReport = { recorded += it })
        val benchSeed = ChatSeedContext(
            kind = "exercise",
            exerciseId = 1L,
            exerciseName = "Barbell Bench Press",
            autoPrompt = "Form tips for Barbell Bench Press",
            readOnly = true,
        )

        state.openWithSeed(benchSeed)
        provider.partial("Streaming partial")
        val streamingId = state.uiState.value.messages.last().id
        state.reportMessage(streamingId, AiContentReportReason.OFFENSIVE)
        assertTrue(recorded.isEmpty())
        assertFalse(state.uiState.value.messages.last().reported)

        provider.complete("Bad form tips.")
        val completedId = state.uiState.value.messages.last().id
        state.reportMessage(completedId, AiContentReportReason.INACCURATE)
        assertEquals(1, recorded.size)
        assertTrue(state.uiState.value.messages.last().reported)
        assertEquals("", state.uiState.value.messages.last().text)

        // Reopening the same read-only seed regenerates cleanly instead of keeping the empty reported shell.
        state.openWithSeed(benchSeed)
        assertEquals(2, provider.requests.size)
        assertTrue(state.uiState.value.isGenerating)
    }
}

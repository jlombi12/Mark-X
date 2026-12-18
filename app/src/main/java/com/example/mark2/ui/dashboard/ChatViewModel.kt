package com.example.mark2.ui.dashboard

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.InjectedCard
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.PrepArtifact
import com.example.mark2.data.SessionTurn
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.synapse.NoteIndexEntity
import com.example.mark2.data.synapse.SynapseDatabase
import com.example.mark2.domain.CoreMemoryManager
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.domain.ProposalEngine
import com.example.mark2.domain.ResponseHydrator
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.domain.StationContextBuilder
import com.example.mark2.domain.Tier0FastPath
import com.example.mark2.domain.VaultUndoManager
import android.util.Log
import com.example.mark2.domain.agent.skills.DispatchedTicket
import com.example.mark2.domain.agent.skills.MarkStationToolFactory
import com.example.mark2.domain.agent.skills.ToolTurnTracker
import com.example.mark2.domain.agent.skills.ToolTurnVerifier
import com.example.mark2.llm.BrigadeLane
import com.example.mark2.llm.ContextTier
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.MarkVoiceEngine
import com.google.ai.edge.litertlm.ToolProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.UUID

data class ChatBubbleItem(
    val id: Long = System.currentTimeMillis(),
    val sender: String,
    val visibleText: String,
    val thoughtText: String = "",
    val isStreaming: Boolean = false,
    val linkedArtifactId: String? = null,
    val toolTraceSummary: String = "",
    val mutatedFiles: List<String> = emptyList(),
    val injectedCards: List<InjectedCard> = emptyList(),
    val laneBadge: String = ""
)

data class ChatUiState(
    val messages: List<ChatBubbleItem> = listOf(
        ChatBubbleItem(
            id = 1L,
            sender = "Mark",
            visibleText = "Ready when you are. What's on your mind?"
        )
    ),
    val isGenerating: Boolean = false,
    val liveStatusText: String = "",
    val pendingBackgroundTickets: Int = 0,
    val activeTicketLabel: String = "",
    val undoneSnapshotIds: Set<String> = emptySet(),
    val undoToastMessage: String? = null
)

class ChatViewModel(
    private val appContext: Context,
    private val repository: VaultRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val stationTrackers = mutableMapOf<MarkStation, ToolTurnTracker>()
    private val stationToolBindings = mutableMapOf<MarkStation, List<ToolProvider>>()
    private val ticketRunnerMutex = Mutex()

    private var lastBoundSessionId: String? = null
    private var lastKnownTurnSignature: String = ""

    private fun computeTurnSignature(sessionId: String?, turns: List<SessionTurn>): String {
        val last = turns.lastOrNull()
        return "${sessionId.orEmpty()}|${turns.size}|${last?.timestamp ?: 0L}|${last?.role.orEmpty()}"
    }

    private fun hasFcParseError(rawOutput: String): Boolean =
        Regex(
            """(Status Code:\s*3|Failed to parse (FC )?tool calls|ParseCancelledError|NoViableAltError|InputMismatchError)""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(rawOutput)

    private fun hasLoopAbort(rawOutput: String): Boolean =
        rawOutput.contains("Thinking repetition loop aborted", ignoreCase = true)

    private fun stripInternalNoise(text: String): String = text
        .replace(Regex("""\[Stream interrupted:[\s\S]*$""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""<\|tool_call\|?>[\s\S]*$"""), "")
        .replace(Regex("""call:[a-zA-Z0-9_]+\{[\s\S]*$"""), "")
        .trim()

    private fun getOrBuildStationTools(
        station: MarkStation,
        pointerIndex: SituationCompiler.PointerIndex,
        userPrompt: String = ""
    ): Pair<ToolTurnTracker, List<ToolProvider>> {
        val tracker = stationTrackers.getOrPut(station) { ToolTurnTracker(station) }
        tracker.resetForNewTurn(pointerIndex, userPrompt)
        val tools = stationToolBindings.getOrPut(station) {
            MarkStationToolFactory.buildToolsForStation(
                context = appContext,
                station = station,
                repository = repository,
                tracker = tracker,
                pointerIndex = pointerIndex
            )
        }
        return tracker to tools
    }

    fun syncFromSession(sessionId: String?, turns: List<SessionTurn>) {
        if (_uiState.value.isGenerating) return
        val newSig = computeTurnSignature(sessionId, turns)
        // Clear cached KV if user switched threads OR a background cron/Odysseus proactive message arrived
        if (sessionId != lastBoundSessionId || (lastKnownTurnSignature.isNotEmpty() && newSig != lastKnownTurnSignature)) {
            lastBoundSessionId = sessionId
            lastKnownTurnSignature = newSig
            viewModelScope.launch { LlmEngine.clearConversationCache() }
        } else if (lastKnownTurnSignature.isEmpty()) {
            lastBoundSessionId = sessionId
            lastKnownTurnSignature = newSig
        }

        val mapped = if (turns.isNotEmpty()) {
            turns.mapIndexed { idx, turn ->
                val (savedThought, savedVisible) = if (turn.role != "user") {
                    LlmEngine.splitThoughtAndReply(turn.text)
                } else {
                    "" to turn.text
                }
                ChatBubbleItem(
                    id = turn.timestamp + idx,
                    sender = if (turn.role == "user") "You" else "Mark",
                    visibleText = savedVisible.ifEmpty { turn.text },
                    thoughtText = savedThought,
                    toolTraceSummary = turn.toolTraceSummary,
                    mutatedFiles = turn.mutatedFiles,
                    injectedCards = turn.injectedCards
                )
            }
        } else {
            listOf(
                ChatBubbleItem(
                    id = 1L,
                    sender = "Mark",
                    visibleText = "Ready when you are. What's on your mind?"
                )
            )
        }
        _uiState.update { it.copy(messages = mapped) }
    }

    fun clearUndoToast() {
        _uiState.update { it.copy(undoToastMessage = null) }
    }

    fun undoAction(snapshotId: String) {
        if (snapshotId.isBlank() || snapshotId in _uiState.value.undoneSnapshotIds) return
        viewModelScope.launch(Dispatchers.IO) {
            val (ok, msg) = VaultUndoManager.restore(snapshotId, repository)
            _uiState.update { state ->
                state.copy(
                    undoneSnapshotIds = if (ok) state.undoneSnapshotIds + snapshotId else state.undoneSnapshotIds,
                    undoToastMessage = msg
                )
            }
        }
    }

    fun approveProposal(proposalId: String, onResult: (String) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val (_, msg) = ProposalEngine.approveProposal(
                context = appContext,
                proposalId = proposalId,
                repository = repository,
                onLaunchResearch = { topic ->
                    repository.appendAiProactiveMessage(
                        sessionId = MarkStation.ODYSSEUS.sessionFileName,
                        markText = "🔎 Approved research brief queued: $topic. Open Odysseus Hub or reply 'go' to run it now.",
                        title = MarkStation.ODYSSEUS.title
                    )
                }
            )
            withContext(Dispatchers.Main) { onResult(msg) }
        }
    }

    fun dismissProposal(proposalId: String, onResult: (String) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val (_, msg) = ProposalEngine.dismissProposal(proposalId, repository)
            withContext(Dispatchers.Main) { onResult(msg) }
        }
    }

    fun sendMessage(
        rawUserPrompt: String,
        activeStation: MarkStation,
        activeSessionId: String?,
        recentSession: List<SessionTurn>,
        preferences: MarkPreferences,
        attachedArtifactId: String? = null,
        attachedFile: File? = null,
        audioWavBytes: ByteArray? = null,
        audioDurationSec: Int = 0,
        onFinishedAck: () -> Unit = {}
    ) {
        if (_uiState.value.isGenerating) return
        val hasAudio = audioWavBytes != null && audioWavBytes.isNotEmpty()
        val trimmed = rawUserPrompt.trim()
        val effectiveStation = if (activeStation == MarkStation.TASKER) MarkStation.OPS else activeStation
        if (trimmed.isEmpty() && attachedFile == null && attachedArtifactId == null && !hasAudio) return

        var promptToSend = if (hasAudio && trimmed.isEmpty()) {
            "Listen directly to the user's attached voice audio and respond naturally as their active station assistant. Use your bound tools if they asked to update tasks, schedule, inventory, groceries, or recipes."
        } else {
            trimmed
        }

        if (attachedArtifactId != null) {
            val attachedJson = repository.artifacts.value.find { it.id == attachedArtifactId }?.let {
                Json.encodeToString(PrepArtifact.serializer(), it)
            } ?: "{}"
            promptToSend += "\n\n[ATTACHED ARTIFACT JSON]:\n$attachedJson\n\nUpdate this artifact based on my request and describe the changes."
        }
        if (attachedFile != null) {
            promptToSend += "\n\n[ATTACHED FILE]: ${attachedFile.name}\nPath:${attachedFile.absolutePath}"
        }

        val displayUserText = when {
            hasAudio && trimmed.isNotEmpty() -> "🎙️ (${audioDurationSec}s) $trimmed"
            hasAudio -> "🎙️ Offline Voice Message (${audioDurationSec}s)"
            trimmed.isNotEmpty() -> trimmed
            else -> "Sent an attachment."
        }

        val now = System.currentTimeMillis()
        val userBubble = ChatBubbleItem(
            id = now,
            sender = "You",
            visibleText = displayUserText,
            linkedArtifactId = attachedArtifactId
        )
        val markMsgId = now + 1L

        _uiState.update {
            it.copy(
                messages = it.messages + userBubble + ChatBubbleItem(
                    id = markMsgId,
                    sender = "Mark",
                    visibleText = "",
                    isStreaming = true
                ),
                isGenerating = true,
                liveStatusText = if (hasAudio) "Encoding offline audio (${audioDurationSec}s)..." else "Compiling live situation..."
            )
        }

        viewModelScope.launch {
            try {
                // 1. Deterministic Situation Compiler (<5ms, 0 GPU tokens)
                val situation = withContext(Dispatchers.IO) {
                    SituationCompiler.compileForStation(
                        station = effectiveStation,
                        repository = repository,
                        userPrompt = trimmed
                    )
                }

                // 2. Tier-0 Zero-LLM Fast Path (<10ms, 0 GPU tokens; bypassed for audio/attachments)
                if (attachedFile == null && attachedArtifactId == null && !hasAudio) {
                    val fastHit = withContext(Dispatchers.IO) {
                        Tier0FastPath.tryExecute(
                            userPrompt = trimmed,
                            station = effectiveStation,
                            repository = repository,
                            pointerIndex = situation.pointerIndex
                        )
                    }
                    if (fastHit != null) {
                        val hydratedFast = ResponseHydrator.hydrate(fastHit.replyText, situation.hydrationSlots)
                        repository.appendSessionExchange(
                            userText = displayUserText,
                            markText = hydratedFast,
                            targetSessionId = activeSessionId,
                            toolTraceSummary = fastHit.traceLabel,
                            mutatedFiles = fastHit.mutatedFiles,
                            injectedCards = fastHit.injectedCards
                        )
                        val latestAfterFast = repository.chatSessions.value
                            .find { it.id == (activeSessionId ?: effectiveStation.sessionFileName) }
                            ?.turns
                            .orEmpty()
                        lastKnownTurnSignature = computeTurnSignature(activeSessionId, latestAfterFast)

                        _uiState.update { state ->
                            state.copy(
                                messages = state.messages.map { m ->
                                    if (m.id == markMsgId) {
                                        m.copy(
                                            visibleText = hydratedFast,
                                            isStreaming = false,
                                            toolTraceSummary = fastHit.traceLabel,
                                            mutatedFiles = fastHit.mutatedFiles,
                                            injectedCards = fastHit.injectedCards,
                                            laneBadge = "⚡ Tier-0 (0 tok)"
                                        )
                                    } else m
                                },
                                isGenerating = false,
                                liveStatusText = ""
                            )
                        }
                        if (preferences.voiceOutputEnabled && hydratedFast.isNotBlank()) {
                            MarkVoiceEngine.beginNewStream()
                            MarkVoiceEngine.flushStreamingText(
                                finalVisibleText = hydratedFast,
                                station = effectiveStation,
                                preferences = preferences
                            )
                        }
                        onFinishedAck()
                        return@launch
                    }
                }

                // 3. Dual-Lane Routing (Audio & tool actions run on Deep E4B + capped Think)
                val targetLane = if (hasAudio) {
                    BrigadeLane.DEEP_E4B
                } else {
                    LlmEngine.classifyLane(
                        userPrompt = trimmed,
                        station = effectiveStation,
                        hasAttachment = (attachedFile != null || attachedArtifactId != null)
                    )
                }
                val resolvedSessionKey = activeSessionId ?: effectiveStation.sessionFileName

                _uiState.update {
                    it.copy(
                        liveStatusText = if (hasAudio) {
                            if (effectiveStation == MarkStation.MAIN) {
                                "Listening offline (Gemma 4 Audio)..."
                            } else {
                                "Listening offline (Gemma 4 Audio + Think)..."
                            }
                        } else {
                            "Routing to ${targetLane.label}..."
                        }
                    )
                }

                // 4. Strictly Gated Selective RAG + Single-Pass Attachment Extraction
                val (ragTrace, ragContext, attachmentExcerpt) = withContext(Dispatchers.IO) {
                    val shouldRunRag = (effectiveStation == MarkStation.MAIN || effectiveStation == MarkStation.ODYSSEUS) &&
                            (!hasAudio || trimmed.isNotEmpty())
                    val (trace, rag) = if (shouldRunRag) {
                        runCatching {
                            val db = SynapseDatabase.getDatabase(appContext)
                            LlmEngine.buildSelectiveContext(db, promptToSend)
                        }.getOrDefault("" to "")
                    } else {
                        "" to ""
                    }
                    val docExcerpt = attachedFile?.let { extractSinglePassAttachmentContext(it, trimmed) }.orEmpty()
                    Triple(trace, rag, docExcerpt)
                }

                // Force MAIN (Chief of Staff) to No-Think routing by default to avoid LiteRT-LM thinking-rewind duplicate calls
                val enableThinking = (effectiveStation != MarkStation.MAIN) && (targetLane == BrigadeLane.DEEP_E4B)
                val (toolTracker, stationTools) = getOrBuildStationTools(effectiveStation, situation.pointerIndex, trimmed)
                val staticPrefix = StationContextBuilder.buildStaticPrefixForStation(effectiveStation, enableThinking)
                val liveTail = StationContextBuilder.buildLiveContextTailForStation(
                    context = appContext,
                    station = effectiveStation,
                    repository = repository,
                    userMessage = promptToSend,
                    compiledSituation = situation,
                    includeCoreMemory = true,
                    contextTier = ContextTier.TIER_2_INTERACTIVE_CHAT
                )
                val combinedRag = listOf(attachmentExcerpt, ragContext).filter { it.isNotBlank() }.joinToString("\n\n")

                suspend fun collectPass(
                    passPrompt: String,
                    passLane: BrigadeLane,
                    passAudio: ByteArray?,
                    passRag: String,
                    statusPrefix: String
                ): String {
                    MarkVoiceEngine.beginNewStream()
                    var raw = ""
                    val passEnableThinking = (effectiveStation != MarkStation.MAIN) && (passLane == BrigadeLane.DEEP_E4B)
                    val passStaticPrefix = if (passEnableThinking == enableThinking) {
                        staticPrefix
                    } else {
                        StationContextBuilder.buildStaticPrefixForStation(effectiveStation, passEnableThinking)
                    }
                    LlmEngine.generateChatStream(
                        prompt = passPrompt,
                        systemInstruction = passStaticPrefix,
                        recentTurns = recentSession,
                        ragAndWebContext = passRag,
                        enableThinking = passEnableThinking,
                        tools = stationTools,
                        liveContextBlock = liveTail,
                        sessionKey = resolvedSessionKey,
                        station = effectiveStation,
                        lane = passLane,
                        audioWavBytes = passAudio,
                        contextTier = ContextTier.TIER_2_INTERACTIVE_CHAT
                    ).collect { chunk ->
                        raw += chunk
                        val (thought, rawVisible) = LlmEngine.splitThoughtAndReply(raw)
                        val cleanVisible = stripInternalNoise(rawVisible)
                        val hydratedVisible = ResponseHydrator.hydrate(cleanVisible, situation.hydrationSlots)

                        if (preferences.voiceOutputEnabled && hydratedVisible.isNotBlank()) {
                            MarkVoiceEngine.feedStreamingVisibleText(
                                fullVisibleSoFar = hydratedVisible,
                                station = effectiveStation,
                                preferences = preferences
                            )
                        }

                        val status = if (hydratedVisible.isEmpty() && thought.isNotEmpty()) {
                            "$statusPrefix reasoning..."
                        } else {
                            "$statusPrefix streaming..."
                        }

                        _uiState.update { state ->
                            state.copy(
                                liveStatusText = status,
                                messages = state.messages.map { m ->
                                    if (m.id == markMsgId) {
                                        m.copy(
                                            thoughtText = stripInternalNoise(thought),
                                            visibleText = hydratedVisible,
                                            isStreaming = true,
                                            toolTraceSummary = ragTrace
                                        )
                                    } else m
                                }
                            )
                        }
                    }
                    return raw
                }

                var accumulatedRaw = collectPass(
                    passPrompt = promptToSend,
                    passLane = targetLane,
                    passAudio = audioWavBytes,
                    passRag = combinedRag,
                    statusPrefix = if (hasAudio) "Audio E4B" else targetLane.label
                )

                var (finalThought, rawFinalVisible) = LlmEngine.splitThoughtAndReply(accumulatedRaw)
                val cleanFirstThought = stripInternalNoise(finalThought)
                var hydratedFinal = ResponseHydrator.hydrate(
                    stripInternalNoise(rawFinalVisible),
                    situation.hydrationSlots
                )

                // 5. Silent Verifier & Auto-Recovery (FC parse crash, loop abort, tool error, or phantom claim)
                val firstHadFcError = hasFcParseError(accumulatedRaw)
                val firstHadLoop = hasLoopAbort(accumulatedRaw)
                val retryPrompt: String? = when {
                    firstHadFcError || firstHadLoop -> {
                        val reqContext = when {
                            trimmed.isNotBlank() -> "Original user request: \"$trimmed\"\n"
                            cleanFirstThought.isNotBlank() -> "User's spoken request (understood as):\n${cleanFirstThought.take(750)}\n"
                            else -> {
                                val m = LlmEngine.lastMetrics.value
                                "⚠️ Couldn't finish cleanly (in≈${m.estimatedPromptTokens}, out=${m.totalTokens}) — try once more."
                            }
                        }
                        buildString {
                            appendLine("[SILENT RECOVERY — 1 CLEAN RETRY]")
                            append(reqContext)
                            if (firstHadFcError) {
                                appendLine("Your previous tool call failed to parse due to missing quotes or commas.")
                                append("Think briefly (2-3 lines max), issue valid quoted tool call(s), omit unnecessary optional params, and confirm briefly after OK:.")
                            } else {
                                appendLine("Your previous reasoning repeated itself.")
                                append("Think in 2 short lines, call the required tool(s) immediately, and reply concisely.")
                            }
                        }
                    }
                    else -> ToolTurnVerifier.buildSilentRetryPrompt(
                        originalUserText = trimmed,
                        visibleReply = hydratedFinal,
                        tracker = toolTracker
                    )
                }

                var verifierRetried = false
                if (retryPrompt != null) {
                    verifierRetried = true
                    if (preferences.voiceOutputEnabled) MarkVoiceEngine.stopSpeaking()
                    if (firstHadFcError || firstHadLoop) {
                        LlmEngine.clearConversationCache()
                    }
                    _uiState.update { it.copy(liveStatusText = "↻ Verifying & retrying cleanly...") }

                    accumulatedRaw = collectPass(
                        passPrompt = retryPrompt,
                        passLane = BrigadeLane.DEEP_E4B,
                        passAudio = null,
                        passRag = attachmentExcerpt, // Drop vector RAG noise on recovery
                        statusPrefix = "↻ Recovery"
                    )
                    val (retryThought, retryVisible) = LlmEngine.splitThoughtAndReply(accumulatedRaw)
                    finalThought = listOf(cleanFirstThought, stripInternalNoise(retryThought))
                        .filter { it.isNotBlank() }
                        .joinToString("\n---\n")
                    hydratedFinal = ResponseHydrator.hydrate(
                        stripInternalNoise(retryVisible),
                        situation.hydrationSlots
                    )
                } else {
                    finalThought = cleanFirstThought
                }

                // Clean output & honesty guards (never dump raw thoughts or FC stack traces into chat)
                val finalHadError = hasFcParseError(accumulatedRaw) || hasLoopAbort(accumulatedRaw)
                if (hydratedFinal.isBlank()) {
                    hydratedFinal = when {
                        toolTracker.injectedCards.isNotEmpty() ->
                            "Done — queued and confirmed below."
                        toolTracker.executedLogs.isNotEmpty() ->
                            toolTracker.executedLogs.joinToString(" ")
                        finalHadError ->
                            "⚠️ Hit a tool-syntax hiccup on that turn — try sending it once more."
                        finalThought.isBlank() ->
                            stripInternalNoise(LlmEngine.sanitizeVisibleOutput(accumulatedRaw)).ifBlank {
                                val m = LlmEngine.lastMetrics.value
                                "⚠️ Couldn't finish cleanly (in≈${m.estimatedPromptTokens}, out=${m.totalTokens}) — try once more."
                            }
                        else -> {
                            val m = LlmEngine.lastMetrics.value
                            "⚠️ Couldn't finish cleanly (in≈${m.estimatedPromptTokens}, out=${m.totalTokens}) — try once more."
                        }
                    }
                } else if (toolTracker.toolTraces.isEmpty() && ToolTurnVerifier.detectPhantomClaim(hydratedFinal)) {
                    hydratedFinal = "⚠️ Nothing was saved (no tool executed): $hydratedFinal"
                }

                val metrics = LlmEngine.lastMetrics.value
                val kvTag = if (metrics.kvCacheHit) " • KV⚡" else ""
                val verifyTag = if (verifierRetried) " • ↻Verified" else ""
                val speedStr = if (metrics.tokensPerSec > 0.0) " (${String.format(Locale.US, "%.1f", metrics.tokensPerSec)} tok/s)" else ""
                val laneSummary = "${metrics.laneUsed}$kvTag$verifyTag$speedStr"

                val combinedTrace = (listOf(ragTrace) + toolTracker.toolTraces)
                    .filter { it.isNotBlank() }
                    .joinToString(" • ")

                val extractedFiles = Regex("""\[FILE:([^\]]+)]""")
                    .findAll((toolTracker.executedLogs.joinToString(" ") + " " + hydratedFinal))
                    .map { it.groupValues[1] }
                    .toList()
                val combinedMutatedFiles = (toolTracker.mutatedFiles + extractedFiles).distinct()
                val cards = toolTracker.injectedCards
                val queuedTickets = toolTracker.dispatchedTickets

                val persistedMarkText = if (finalThought.isNotBlank()) {
                    "<think>\n$finalThought\n</think>\n$hydratedFinal"
                } else {
                    hydratedFinal
                }

                repository.appendSessionExchange(
                    userText = displayUserText,
                    markText = persistedMarkText,
                    targetSessionId = activeSessionId,
                    toolTraceSummary = combinedTrace,
                    mutatedFiles = combinedMutatedFiles,
                    injectedCards = cards
                )
                val latestTurnsAfterSend = repository.chatSessions.value
                    .find { it.id == resolvedSessionKey }
                    ?.turns
                    .orEmpty()
                lastKnownTurnSignature = computeTurnSignature(activeSessionId, latestTurnsAfterSend)

                _uiState.update { state ->
                    state.copy(
                        messages = state.messages.map { m ->
                            if (m.id == markMsgId) {
                                m.copy(
                                    thoughtText = finalThought,
                                    visibleText = hydratedFinal,
                                    isStreaming = false,
                                    toolTraceSummary = combinedTrace.ifBlank { m.toolTraceSummary },
                                    mutatedFiles = combinedMutatedFiles,
                                    injectedCards = cards,
                                    laneBadge = laneSummary
                                )
                            } else m
                        },
                        isGenerating = false,
                        liveStatusText = ""
                    )
                }

                if (queuedTickets.isNotEmpty()) {
                    launchDispatchedTickets(
                        tickets = queuedTickets,
                        originSessionId = activeSessionId ?: MarkStation.MAIN.sessionFileName
                    )
                }

                viewModelScope.launch(Dispatchers.IO) {
                    CoreMemoryManager.maybeRunPreCompactionFlush(
                        sessionId = resolvedSessionKey,
                        turns = latestTurnsAfterSend,
                        repository = repository
                    )
                }

                if (preferences.voiceOutputEnabled && hydratedFinal.isNotBlank()) {
                    MarkVoiceEngine.flushStreamingText(
                        finalVisibleText = hydratedFinal,
                        station = effectiveStation,
                        preferences = preferences
                    )
                }

                val executedWebSearchThisTurn = toolTracker.toolTraces.any {
                    it.contains("web_search", ignoreCase = true)
                } || toolTracker.executedLogs.any {
                    it.contains("web_search", ignoreCase = true)
                }
                val explicitTopic = toolTracker.researchTopicToLaunch
                    ?.let { OdysseusEngine.cleanTopicText(it) }
                    ?.takeIf { it.isNotBlank() }
                val topic = explicitTopic
                    ?: if (!executedWebSearchThisTurn) {
                        OdysseusEngine.detectResearchTopic(trimmed, hydratedFinal, "")
                    } else null
                if (!topic.isNullOrBlank()) {
                    val sid = activeSessionId ?: repository.activeSessionId.value ?: UUID.randomUUID().toString()
                    val searchKeys = repository.searchApiKeys.value
                    OdysseusEngine.launchResearchJob(
                        context = appContext,
                        topic = topic,
                        sessionId = sid,
                        vaultDir = MarkConfig.VAULT_ROOT,
                        apiKey = searchKeys.firecrawl,
                        tavilyKey = searchKeys.tavily,
                        exaKey = searchKeys.exa,
                        llmGenerate = { p -> LlmEngine.generateChat(p) },
                        onSaveVaultNote = { _, content, file ->
                            VaultFileStore.atomicWriteText(file, content)
                            repository.recordFileMutation("04_Library/${file.name}")
                            viewModelScope.launch(Dispatchers.IO) {
                                val db = SynapseDatabase.getDatabase(appContext)
                                val embedding = LlmEngine.generateEmbedding(content, title = file.nameWithoutExtension)
                                db.synapseDao().insertNote(
                                    NoteIndexEntity(
                                        path = file.absolutePath,
                                        title = file.nameWithoutExtension,
                                        folder = file.parentFile?.name ?: "04_Library",
                                        mtime = file.lastModified(),
                                        content = content,
                                        embedding = embedding.joinToString(",")
                                    )
                                )
                            }
                        },
                        onDeliverChatFollowUp = { targetSid, followUpMessage ->
                            val followUpFiles = Regex("""\[FILE:([^\]]+)]""")
                                .findAll(followUpMessage)
                                .map { it.groupValues[1].trim() }
                                .filter { it.isNotBlank() }
                                .distinct()
                                .toList()
                            // Single assistant brief turn (no synthetic [Odysseus Research Complete] user turn
                            // and no manual duplicate bubble append; StationChatDrawer syncs directly from session).
                            repository.appendAiProactiveMessage(
                                sessionId = targetSid,
                                markText = followUpMessage,
                                toolTraceSummary = "Odysseus Grounded Brief",
                                mutatedFiles = followUpFiles
                            )
                        }
                    )
                }
            } catch (e: Exception) {
                val errText = "Engine error: ${e.message ?: "Unable to complete turn"}"
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages.map { m ->
                            if (m.id == markMsgId) m.copy(visibleText = errText, isStreaming = false) else m
                        },
                        isGenerating = false,
                        liveStatusText = ""
                    )
                }
            } finally {
                onFinishedAck()
            }
        }
    }

    private fun launchDispatchedTickets(
        tickets: List<DispatchedTicket>,
        originSessionId: String = MarkStation.MAIN.sessionFileName
    ) {
        if (tickets.isEmpty()) return
        val normalizedOrigin = if (originSessionId == "station_tasker.json") {
            MarkStation.MAIN.sessionFileName
        } else {
            originSessionId
        }

        _uiState.update { state ->
            state.copy(pendingBackgroundTickets = state.pendingBackgroundTickets + tickets.size)
        }

        viewModelScope.launch(Dispatchers.IO) {
            ticketRunnerMutex.withLock {
                for (ticket in tickets) {
                    _uiState.update { state ->
                        state.copy(
                            activeTicketLabel = "${ticket.targetStation.title}: ${ticket.instruction.take(36)}"
                        )
                    }
                    val workerStartMs = System.currentTimeMillis()
                    val workerTracker = ToolTurnTracker(ticket.targetStation)
                    var workerOk = false
                    var workerOutcomeReceipt = ""
                    try {
                        runCatching {
                            val compiled = SituationCompiler.compileForStation(
                                station = ticket.targetStation,
                                repository = repository,
                                userPrompt = ticket.instruction
                            )
                            workerTracker.resetForNewTurn(
                                newPointerIndex = compiled.pointerIndex,
                                userPrompt = ticket.sourceUserPrompt.ifBlank { ticket.instruction }
                            )
                            val workerTools = MarkStationToolFactory.buildToolsForStation(
                                context = appContext,
                                station = ticket.targetStation,
                                repository = repository,
                                tracker = workerTracker,
                                pointerIndex = compiled.pointerIndex
                            )
                            val workerPrefix = StationContextBuilder.buildStaticPrefixForStation(
                                station = ticket.targetStation,
                                enableThinking = false
                            )
                            val workerTail = StationContextBuilder.buildLiveContextTailForStation(
                                context = appContext,
                                station = ticket.targetStation,
                                repository = repository,
                                userMessage = ticket.sourceUserPrompt.ifBlank { ticket.instruction },
                                compiledSituation = compiled,
                                includeCoreMemory = false,
                                contextTier = ContextTier.TIER_1_MECHANICAL_WORKER
                            )

                            val verbatimPromptBlock = ticket.sourceUserPrompt.trim()
                                .takeIf { it.isNotBlank() }
                                ?.let { "User's Verbatim Message: \"$it\"\n" }
                                .orEmpty()

                            var rawWorkerOutput = ""
                            LlmEngine.generateChatStream(
                                prompt = "[Chief of Staff Ticket]\n${verbatimPromptBlock}Reason: ${ticket.reason}\nInstruction: ${ticket.instruction}\nExecute the required tool call(s) now and reply in 1 concise confirmation sentence.",
                                systemInstruction = workerPrefix,
                                recentTurns = emptyList(),
                                enableThinking = false,
                                tools = workerTools,
                                liveContextBlock = workerTail,
                                sessionKey = null,
                                station = ticket.targetStation,
                                lane = BrigadeLane.DEEP_E4B,
                                contextTier = ContextTier.TIER_1_MECHANICAL_WORKER
                            ).collect { chunk ->
                                rawWorkerOutput += chunk
                            }

                            val sanitized = stripInternalNoise(LlmEngine.sanitizeVisibleOutput(rawWorkerOutput))
                            val hydrated = ResponseHydrator.hydrate(sanitized, compiled.hydrationSlots)
                            val cleanWorkerReply = hydrated.ifBlank {
                                when {
                                    workerTracker.injectedCards.isNotEmpty() -> "Completed — see receipt below."
                                    workerTracker.executedLogs.isNotEmpty() -> workerTracker.executedLogs.joinToString(" ")
                                    else -> "Ticket processed."
                                }
                            }

                            val formattedReply = "[${ticket.targetStation.title}] $cleanWorkerReply"
                            val workerTraceSummary = workerTracker.toolTraces.joinToString(" • ")
                            val workerMutatedFiles = workerTracker.mutatedFiles

                            repository.appendAiProactiveMessage(
                                sessionId = normalizedOrigin,
                                markText = formattedReply,
                                injectedCards = workerTracker.injectedCards,
                                toolTraceSummary = workerTraceSummary,
                                mutatedFiles = workerMutatedFiles
                            )

                            val currentSessionId = repository.activeSessionId.value
                                ?: lastBoundSessionId
                                ?: MarkStation.MAIN.sessionFileName
                            if (currentSessionId == normalizedOrigin) {
                                val updatedTurns = repository.chatSessions.value
                                    .find { it.id == normalizedOrigin }
                                    ?.turns
                                    .orEmpty()
                                if (!_uiState.value.isGenerating && updatedTurns.isNotEmpty()) {
                                    syncFromSession(normalizedOrigin, updatedTurns)
                                } else {
                                    val receiptBubble = ChatBubbleItem(
                                        id = System.currentTimeMillis(),
                                        sender = "Mark",
                                        visibleText = formattedReply,
                                        toolTraceSummary = workerTraceSummary,
                                        mutatedFiles = workerMutatedFiles,
                                        injectedCards = workerTracker.injectedCards,
                                        laneBadge = "⚡ ${ticket.targetStation.badge}"
                                    )
                                    _uiState.update { state ->
                                        val streamingIdx = state.messages.indexOfLast { it.isStreaming }
                                        val nextMessages = if (streamingIdx >= 0) {
                                            state.messages.toMutableList().apply { add(streamingIdx, receiptBubble) }
                                        } else {
                                            state.messages + receiptBubble
                                        }
                                        state.copy(messages = nextMessages)
                                    }
                                }
                            }

                            workerOk = workerTracker.unresolvedFailures.isEmpty() && !hasFcParseError(rawWorkerOutput)
                            workerOutcomeReceipt = buildString {
                                append(if (workerOk) "OK" else "WARN")
                                append(": ")
                                append(cleanWorkerReply.take(140))
                                if (workerMutatedFiles.isNotEmpty()) {
                                    append(" | files=")
                                    append(workerMutatedFiles.joinToString(","))
                                }
                            }
                        }.onFailure { err ->
                            workerOk = false
                            workerOutcomeReceipt = "ERROR: ${err.message ?: err.javaClass.simpleName}"
                            Log.e("ChatViewModel", "Background ticket ${ticket.id} (${ticket.targetStation}) failed", err)
                        }
                    } finally {
                        val workerLatencyMs = (System.currentTimeMillis() - workerStartMs).coerceAtLeast(0L)
                        runCatching {
                            workerTracker.appendTelemetry(
                                toolName = "worker_turn_outcome",
                                argsSummary = "${ticket.targetStation.stationId}: ${ticket.instruction.take(80)}",
                                ok = workerOk,
                                latencyMs = workerLatencyMs,
                                receipt = workerOutcomeReceipt.ifBlank { "No outcome recorded" }
                            )
                        }
                        _uiState.update { state ->
                            val remaining = (state.pendingBackgroundTickets - 1).coerceAtLeast(0)
                            state.copy(
                                pendingBackgroundTickets = remaining,
                                activeTicketLabel = if (remaining == 0) "" else state.activeTicketLabel
                            )
                        }
                    }
                }
            }
        }
    }

    private fun extractSinglePassAttachmentContext(file: File, userQuery: String): String {
        if (!file.exists()) return ""
        val rawText = when (file.extension.lowercase(Locale.US)) {
            "pdf" -> extractPdfTextQuick(file)
            "md", "txt", "json", "csv", "kt", "py", "html" -> VaultFileStore.readTextSafe(file)
            else -> "Attached binary file: ${file.name} (${file.length() / 1024} KB)"
        }
        if (rawText.isBlank()) return ""

        val packed = if (rawText.length <= 3200) {
            rawText
        } else {
            val qTokens = userQuery.lowercase(Locale.US).split(Regex("""\W+""")).filter { it.length >= 3 }.toSet()
            val paragraphs = rawText.split(Regex("""\n\s*\n""")).map { it.trim() }.filter { it.isNotBlank() }
            paragraphs
                .sortedByDescending { p ->
                    val l = p.lowercase(Locale.US)
                    qTokens.count { l.contains(it) }
                }
                .take(5)
                .joinToString("\n\n")
                .take(3200)
        }
        return "<attached_document name=\"${file.name}\">\n$packed\n</attached_document>"
    }

    private fun extractPdfTextQuick(pdfFile: File): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return ""
        return runCatching {
            val sb = StringBuilder()
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val pages = renderer.pageCount.coerceAtMost(8)
                    for (i in 0 until pages) {
                        renderer.openPage(i).use { page ->
                            val txt = page.textContents.joinToString("\n") { it.text }.trim()
                            if (txt.isNotBlank()) sb.appendLine(txt).appendLine()
                        }
                    }
                }
            }
            sb.toString().trim()
        }.getOrDefault("")
    }

    class Factory(
        private val context: Context,
        private val repository: VaultRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ChatViewModel(context.applicationContext, repository) as T
        }
    }
}
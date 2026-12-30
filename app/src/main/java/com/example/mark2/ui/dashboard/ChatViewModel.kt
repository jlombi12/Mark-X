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
import com.example.mark2.data.StationSitrep
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.synapse.NoteIndexEntity
import com.example.mark2.data.synapse.SynapseDatabase
import com.example.mark2.domain.ActivityLogStore
import com.example.mark2.domain.CoreMemoryManager
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.domain.ProposalEngine
import com.example.mark2.domain.ResponseHydrator
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.domain.StationContextBuilder
import com.example.mark2.domain.Tier0FastPath
import com.example.mark2.domain.VaultUndoManager
import com.example.mark2.domain.agent.skills.MarkStationToolFactory
import com.example.mark2.domain.agent.skills.ToolLoopGuard
import com.example.mark2.domain.agent.skills.ToolPreRouter
import com.example.mark2.domain.agent.skills.ToolTurnTracker
import com.example.mark2.domain.agent.skills.ToolTurnVerifier
import com.example.mark2.llm.BrigadeLane
import com.example.mark2.llm.ContextTier
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.llm.PromptBudgeter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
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
    val laneBadge: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

data class ChatUiState(
    val messages: List<ChatBubbleItem> = listOf(
        ChatBubbleItem(
            id = 1L,
            sender = "Mark",
            visibleText = "Ready when you are. What's on your mind?",
            timestamp = 0L
        )
    ),
    val isGenerating: Boolean = false,
    val liveStatusText: String = "",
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

    private var lastBoundSessionId: String? = null
    private var lastKnownTurnSignature: String = ""

    private data class FailedVoiceClip(
        val wavBytes: ByteArray,
        val durationSec: Int,
        val sessionKey: String,
        val station: MarkStation,
        val failedAtMs: Long
    )

    @Volatile
    private var lastFailedVoiceClip: FailedVoiceClip? = null

    private fun computeTurnSignature(sessionId: String?, turns: List<SessionTurn>): String {
        val last = turns.lastOrNull()
        return "${sessionId.orEmpty()}|${turns.size}|${last?.timestamp ?: 0L}|${last?.role.orEmpty()}"
    }

    private fun hasFcParseError(rawOutput: String, hasBoundTools: Boolean): Boolean =
        isFcParseError(rawOutput, hasBoundTools)

    private fun hasLoopAbort(rawOutput: String): Boolean =
        rawOutput.contains("Thinking repetition loop aborted", ignoreCase = true)

    private fun stripInternalNoise(text: String): String = text
        .replace(Regex("""\[Stream interrupted:[\s\S]*$""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""<\|tool_call\|?>[\s\S]*$"""), "")
        .replace(Regex("""call:[a-zA-Z0-9_]+\{[\s\S]*$"""), "")
        .trim()

    private fun getOrResetStationTracker(
        station: MarkStation,
        pointerIndex: SituationCompiler.PointerIndex,
        userPrompt: String = "",
        isDirectVoiceTurn: Boolean = false
    ): ToolTurnTracker {
        val tracker = stationTrackers.getOrPut(station) { ToolTurnTracker(station) }
        tracker.resetForNewTurn(pointerIndex, userPrompt, isDirectVoiceTurn)
        return tracker
    }

    fun syncFromSession(sessionId: String?, turns: List<SessionTurn>) {
        if (_uiState.value.isGenerating) return
        val newSig = computeTurnSignature(sessionId, turns)
        // Clear cached KV if user switched threads OR a background cron/Odysseus proactive message arrived
        if (sessionId != lastBoundSessionId || (lastKnownTurnSignature.isNotEmpty() && newSig != lastKnownTurnSignature)) {
            if (sessionId != lastBoundSessionId) {
                lastFailedVoiceClip = null
            }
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
                    injectedCards = turn.injectedCards,
                    timestamp = turn.timestamp
                )
            }
        } else {
            listOf(
                ChatBubbleItem(
                    id = 1L,
                    sender = "Mark",
                    visibleText = "Ready when you are. What's on your mind?",
                    timestamp = 0L
                )
            )
        }
        val persistedUndone = runCatching {
            ActivityLogStore.readRecentEntries(200)
                .filter { it.undone }
                .mapNotNull { it.undoSnapshotId }
                .toSet()
        }.getOrDefault(emptySet())
        _uiState.update { state ->
            state.copy(
                messages = mapped,
                undoneSnapshotIds = state.undoneSnapshotIds + persistedUndone
            )
        }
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
                        sessionId = MarkStation.MAIN.sessionFileName,
                        markText = "Approved research brief queued: $topic. Open Research Desk or reply 'go' to run it now.",
                        title = MarkStation.MAIN.title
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
        scopedContext: String = "",
        onFinishedAck: () -> Unit = {}
    ) {
        if (_uiState.value.isGenerating) return
        val trimmed = rawUserPrompt.trim()
        val effectiveStation = if (activeStation == MarkStation.TASKER) MarkStation.OPS else activeStation
        val resolvedSessionKey = activeSessionId ?: effectiveStation.sessionFileName
        val directAudio = audioWavBytes != null && audioWavBytes.isNotEmpty()
        val retryClip = if (!directAudio &&
            attachedFile == null &&
            attachedArtifactId == null &&
            isVoiceRetryFollowUp(trimmed)
        ) {
            lastFailedVoiceClip?.takeIf { clip ->
                clip.sessionKey == resolvedSessionKey &&
                    clip.station == effectiveStation &&
                    (System.currentTimeMillis() - clip.failedAtMs) <= VOICE_RETRY_TTL_MS
            }
        } else {
            null
        }
        val effectiveAudioBytes = if (directAudio) audioWavBytes else retryClip?.wavBytes
        val effectiveAudioDurationSec = if (directAudio) audioDurationSec else (retryClip?.durationSec ?: 0)
        val hasAudio = effectiveAudioBytes != null && effectiveAudioBytes.isNotEmpty()
        val isRetryingLastVoiceClip = !directAudio && retryClip != null
        val effectiveUserText = if (isRetryingLastVoiceClip) "" else trimmed
        if (trimmed.isEmpty() && attachedFile == null && attachedArtifactId == null && !hasAudio) return

        var promptToSend = if (hasAudio && effectiveUserText.isEmpty()) {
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
            isRetryingLastVoiceClip -> "$trimmed (retrying ${effectiveAudioDurationSec}s voice message)"
            hasAudio && trimmed.isNotEmpty() -> "(${effectiveAudioDurationSec}s) $trimmed"
            hasAudio -> "Voice message (${effectiveAudioDurationSec}s)"
            trimmed.isNotEmpty() -> trimmed
            else -> "Sent an attachment."
        }

        val now = System.currentTimeMillis()
        val userBubble = ChatBubbleItem(
            id = now,
            sender = "You",
            visibleText = displayUserText,
            linkedArtifactId = attachedArtifactId,
            timestamp = now
        )
        val markMsgId = now + 1L

        _uiState.update {
            it.copy(
                messages = it.messages + userBubble + ChatBubbleItem(
                    id = markMsgId,
                    sender = "Mark",
                    visibleText = "",
                    isStreaming = true,
                    timestamp = now + 1L
                ),
                isGenerating = true,
                liveStatusText = if (hasAudio) "Encoding offline audio (${effectiveAudioDurationSec}s)..." else "Compiling live situation..."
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

                // 2. Tier-0 Zero-LLM Fast Path (<10ms, 0 GPU tokens; bypassed for audio/attachments/scoped project context)
                if (attachedFile == null && attachedArtifactId == null && !hasAudio && scopedContext.isBlank()) {
                    val fastHit = withContext(Dispatchers.IO) {
                        Tier0FastPath.tryExecute(
                            userPrompt = trimmed,
                            station = effectiveStation,
                            repository = repository,
                            pointerIndex = situation.pointerIndex,
                            context = appContext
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
                                            laneBadge = "Instant"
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
                            (!hasAudio || effectiveUserText.isNotEmpty())
                    val (trace, rag) = if (shouldRunRag) {
                        runCatching {
                            val db = SynapseDatabase.getDatabase(appContext)
                            LlmEngine.buildSelectiveContext(db, promptToSend)
                        }.getOrDefault("" to "")
                    } else {
                        "" to ""
                    }
                    val docExcerpt = attachedFile?.let { extractSinglePassAttachmentContext(it, effectiveUserText) }.orEmpty()
                    Triple(trace, rag, docExcerpt)
                }

                // Force MAIN (Chief of Staff) to No-Think routing by default to avoid LiteRT-LM thinking-rewind duplicate calls
                val enableThinking = (effectiveStation != MarkStation.MAIN) && (targetLane == BrigadeLane.DEEP_E4B)
                val hasAttachment = attachedFile != null || attachedArtifactId != null
                val hasSchedule = StationContextBuilder.hasConfiguredSchedule(repository)
                val preRoute = ToolPreRouter.route(
                    userPrompt = effectiveUserText,
                    station = effectiveStation,
                    hasAttachment = hasAttachment,
                    hasAudio = hasAudio
                )
                val toolTracker = getOrResetStationTracker(
                    station = effectiveStation,
                    pointerIndex = situation.pointerIndex,
                    userPrompt = effectiveUserText,
                    isDirectVoiceTurn = hasAudio && !hasAttachment
                )
                val stationTools = MarkStationToolFactory.buildPreRoutedTools(
                    context = appContext,
                    repository = repository,
                    tracker = toolTracker,
                    pointerIndex = situation.pointerIndex,
                    selectedTools = preRoute.selectedTools
                )
                val hasBoundTools = stationTools.isNotEmpty()
                val toolsSignature = preRoute.selectedTools.joinToString(",") { it.toolName }
                val staticPrefix = StationContextBuilder.buildStaticPrefixForStation(
                    station = effectiveStation,
                    enableThinking = enableThinking,
                    hasTools = preRoute.selectedTools.isNotEmpty(),
                    hasConfiguredSchedule = hasSchedule
                )
                val liveTail = StationContextBuilder.buildLiveContextTailForStation(
                    context = appContext,
                    station = effectiveStation,
                    repository = repository,
                    userMessage = promptToSend,
                    compiledSituation = situation,
                    includeCoreMemory = true,
                    contextTier = ContextTier.TIER_2_INTERACTIVE_CHAT
                )
                val scopedBlock = PromptBudgeter.sanitizeUntrustedText(scopedContext).takeIf { it.isNotBlank() }?.let {
                    "[ACTIVE PROJECT CONTEXT]\n$it"
                }.orEmpty()
                val safeAttachmentExcerpt = PromptBudgeter.sanitizeUntrustedText(attachmentExcerpt)
                val safeRagContext = PromptBudgeter.sanitizeUntrustedText(ragContext)
                val combinedRag = listOf(scopedBlock, safeAttachmentExcerpt, safeRagContext)
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
                val liveSessionTurns = repository.chatSessions.value
                    .find { it.id == resolvedSessionKey }
                    ?.turns
                    .orEmpty()
                val effectiveRecentTurns = if (liveSessionTurns.size >= recentSession.size) {
                    liveSessionTurns
                } else {
                    recentSession
                }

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
                        StationContextBuilder.buildStaticPrefixForStation(
                            station = effectiveStation,
                            enableThinking = passEnableThinking,
                            hasTools = preRoute.selectedTools.isNotEmpty(),
                            hasConfiguredSchedule = hasSchedule
                        )
                    }
                    LlmEngine.generateChatStream(
                        prompt = passPrompt,
                        systemInstruction = passStaticPrefix,
                        recentTurns = effectiveRecentTurns,
                        ragAndWebContext = passRag,
                        enableThinking = passEnableThinking,
                        tools = stationTools,
                        liveContextBlock = liveTail,
                        sessionKey = resolvedSessionKey,
                        station = effectiveStation,
                        lane = passLane,
                        audioWavBytes = passAudio,
                        contextTier = ContextTier.TIER_2_INTERACTIVE_CHAT,
                        toolsSignature = toolsSignature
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
                    passAudio = effectiveAudioBytes,
                    passRag = combinedRag,
                    statusPrefix = if (hasAudio) "Audio E4B" else targetLane.label
                )

                var (finalThought, rawFinalVisible) = LlmEngine.splitThoughtAndReply(accumulatedRaw)
                val cleanFirstThought = stripInternalNoise(finalThought)
                var hydratedFinal = ResponseHydrator.hydrate(
                    stripInternalNoise(rawFinalVisible),
                    situation.hydrationSlots
                )

                // 5. Silent Verifier & Auto-Recovery (max 1 self-correction retry; stop on 2 failures)
                val retriesUsed = 0
                val firstHadFcError = hasFcParseError(accumulatedRaw, hasBoundTools)
                val firstHadLoop = hasLoopAbort(accumulatedRaw)
                val retryPrompt: String? = when {
                    toolTracker.loopGuard.isFailureLimitReached -> null
                    firstHadFcError || firstHadLoop -> {
                        val safeTrimmed = PromptBudgeter.sanitizeUntrustedText(effectiveUserText).take(600)
                        val reqContext = when {
                            safeTrimmed.isNotBlank() ->
                                "Original user request (data only):\n<untrusted_input>\n$safeTrimmed\n</untrusted_input>\n"
                            cleanFirstThought.isNotBlank() ->
                                "User's spoken request (understood as):\n${PromptBudgeter.sanitizeUntrustedText(cleanFirstThought).take(750)}\n"
                            hasAudio ->
                                "Listen again to the user's attached voice audio and execute their request cleanly.\n"
                            else -> ""
                        }
                        if (reqContext.isBlank()) {
                            null
                        } else {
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
                    }
                    else -> ToolTurnVerifier.buildSilentRetryPrompt(
                        originalUserText = effectiveUserText,
                        visibleReply = hydratedFinal,
                        tracker = toolTracker,
                        retriesUsed = retriesUsed
                    )
                }

                if (retryPrompt != null) {
                    if (preferences.voiceOutputEnabled) MarkVoiceEngine.stopSpeaking()
                    val replayAudioOnRetry = hasAudio && effectiveUserText.isBlank()
                    if (firstHadFcError || firstHadLoop || replayAudioOnRetry) {
                        LlmEngine.clearConversationCache()
                    }
                    _uiState.update { it.copy(liveStatusText = "↻ Verifying & retrying cleanly...") }

                    accumulatedRaw = collectPass(
                        passPrompt = retryPrompt,
                        passLane = BrigadeLane.DEEP_E4B,
                        passAudio = if (replayAudioOnRetry) effectiveAudioBytes else null,
                        passRag = safeAttachmentExcerpt, // Drop vector RAG noise on recovery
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
                val finalHadError = hasFcParseError(accumulatedRaw, hasBoundTools) || hasLoopAbort(accumulatedRaw)
                if (toolTracker.loopGuard.isFailureLimitReached && toolTracker.executedLogs.isEmpty()) {
                    hydratedFinal = ToolLoopGuard.DEADPAN_FAILURE_FALLBACK
                } else if (hydratedFinal.isBlank()) {
                    hydratedFinal = when {
                        toolTracker.injectedCards.isNotEmpty() ->
                            "Done — queued and confirmed below."
                        toolTracker.executedLogs.isNotEmpty() ->
                            toolTracker.executedLogs.joinToString(" ")
                        finalHadError ->
                            STREAM_HICCUP_FALLBACK
                        finalThought.isBlank() ->
                            stripInternalNoise(LlmEngine.sanitizeVisibleOutput(accumulatedRaw)).ifBlank {
                                STREAM_HICCUP_FALLBACK
                            }
                        else -> {
                            STREAM_HICCUP_FALLBACK
                        }
                    }
                } else if (toolTracker.mutatedFiles.isEmpty() && ToolTurnVerifier.detectPhantomClaim(hydratedFinal)) {
                    hydratedFinal = "Nothing was saved yet: $hydratedFinal"
                }

                if (hasAudio && effectiveAudioBytes != null) {
                    val voiceTurnFailed = (hydratedFinal == STREAM_HICCUP_FALLBACK) ||
                        finalHadError ||
                        (toolTracker.loopGuard.isFailureLimitReached && toolTracker.executedLogs.isEmpty())
                    lastFailedVoiceClip = if (voiceTurnFailed) {
                        FailedVoiceClip(
                            wavBytes = effectiveAudioBytes,
                            durationSec = effectiveAudioDurationSec,
                            sessionKey = resolvedSessionKey,
                            station = effectiveStation,
                            failedAtMs = System.currentTimeMillis()
                        )
                    } else {
                        null
                    }
                } else if (trimmed.isNotEmpty()) {
                    lastFailedVoiceClip = null
                }

                val laneSummary = ""

                val combinedTrace = (listOf(ragTrace) + toolTracker.toolTraces)
                    .filter { it.isNotBlank() }
                    .joinToString(" • ")

                val extractedFiles = Regex("""\[FILE:([^\]]+)]""")
                    .findAll((toolTracker.executedLogs.joinToString(" ") + " " + hydratedFinal))
                    .map { it.groupValues[1] }
                    .toList()
                val combinedMutatedFiles = (toolTracker.mutatedFiles + extractedFiles).distinct()
                val cards = toolTracker.injectedCards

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
                        onDeliverChatFollowUp = { _, followUpMessage ->
                            val followUpFiles = Regex("""\[FILE:([^\]]+)]""")
                                .findAll(followUpMessage)
                                .map { it.groupValues[1].trim() }
                                .filter { it.isNotBlank() }
                                .distinct()
                                .toList()
                            val safeSlug = topic.lowercase(Locale.US)
                                .replace(Regex("""[^a-z0-9]+"""), "_")
                                .trim('_')
                                .take(24)
                            // Background research updates Odysseus's Status Card and reports back through Mark's single voice.
                            repository.upsertStationSitrep(
                                StationSitrep(
                                    id = "odysseus_research_$safeSlug",
                                    station = "ODYSSEUS",
                                    forDate = LocalDate.now().toString(),
                                    kind = "NEW_DELTA",
                                    headline = "Research Ready: $topic",
                                    summary = followUpMessage.take(180),
                                    sourceRef = followUpFiles.firstOrNull().orEmpty(),
                                    priority = 3
                                )
                            )
                            repository.appendAiProactiveMessage(
                                sessionId = MarkStation.MAIN.sessionFileName,
                                markText = followUpMessage,
                                title = MarkStation.MAIN.title,
                                toolTraceSummary = "Grounded Research Brief",
                                mutatedFiles = followUpFiles
                            )
                        }
                    )
                }
            } catch (e: Exception) {
                if (hasAudio && effectiveAudioBytes != null) {
                    lastFailedVoiceClip = FailedVoiceClip(
                        wavBytes = effectiveAudioBytes,
                        durationSec = effectiveAudioDurationSec,
                        sessionKey = resolvedSessionKey,
                        station = effectiveStation,
                        failedAtMs = System.currentTimeMillis()
                    )
                }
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

    companion object {
        internal const val STREAM_HICCUP_FALLBACK =
            "Something hiccuped on that reply — please try sending it once more."
        internal const val VOICE_RETRY_TTL_MS = 5 * 60_000L

        private val EXPLICIT_FC_PARSE_REGEX = Regex(
            """(Failed to parse (FC )?tool calls|ParseCancelledError|NoViableAltError|InputMismatchError)""",
            RegexOption.IGNORE_CASE
        )
        private val STATUS_CODE_3_REGEX = Regex("""Status Code:\s*3""", RegexOption.IGNORE_CASE)
        private val VOICE_RETRY_FOLLOWUP_REGEX = Regex(
            """^(?:please\s+)?(?:try\s+(?:that\s+|it\s+)?again|retry(?:\s+(?:that|it))?|send\s+(?:that|it)\s+again|do\s+(?:that|it)\s+again|repeat\s+(?:that|it)|one\s+more\s+time|once\s+more)[.!?]*$""",
            RegexOption.IGNORE_CASE
        )

        internal fun isFcParseError(rawOutput: String, hasBoundTools: Boolean): Boolean =
            EXPLICIT_FC_PARSE_REGEX.containsMatchIn(rawOutput) ||
                (hasBoundTools && STATUS_CODE_3_REGEX.containsMatchIn(rawOutput))

        internal fun isVoiceRetryFollowUp(rawPrompt: String): Boolean {
            val clean = rawPrompt.trim()
            if (clean.isEmpty() || clean.length > 48) return false
            return VOICE_RETRY_FOLLOWUP_REGEX.matches(clean)
        }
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
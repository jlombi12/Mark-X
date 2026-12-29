package com.example.mark2.domain

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.mark2.core.MarkNotificationHelper
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.agent.skills.MarkStationToolFactory
import com.example.mark2.domain.agent.skills.ToolPreRouter
import com.example.mark2.domain.agent.skills.ToolTurnTracker
import com.example.mark2.llm.ContextTier
import com.example.mark2.llm.LlmEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class NotificationReplyWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val userReply = inputData.getString(KEY_USER_REPLY)?.trim().orEmpty()
        if (userReply.isBlank()) return@withContext Result.success()

        // Single-voice Chief-of-Staff execution: Mark runs specialist tools directly.
        val station = MarkStation.MAIN
        val sessionId = MarkStation.MAIN.sessionFileName

        val repository = VaultRepository.getInstance(applicationContext)
        repository.awaitInitialized()

        return@withContext try {
            val existingTurns = repository.chatSessions.value
                .firstOrNull { it.id == sessionId }
                ?.turns
                ?.takeLast(6)
                .orEmpty()

            val situation = SituationCompiler.compileForStation(
                station = station,
                repository = repository,
                userPrompt = userReply
            )
            val preRoute = ToolPreRouter.route(
                userPrompt = userReply,
                station = station,
                hasAttachment = false
            )
            val tracker = ToolTurnTracker(station).apply {
                resetForNewTurn(situation.pointerIndex, userReply)
            }
            val tools = MarkStationToolFactory.buildPreRoutedTools(
                context = applicationContext,
                repository = repository,
                tracker = tracker,
                pointerIndex = situation.pointerIndex,
                selectedTools = preRoute.selectedTools
            )
            val staticPrefix = StationContextBuilder.buildStaticPrefixForStation(
                station = station,
                enableThinking = false,
                hasTools = preRoute.selectedTools.isNotEmpty(),
                hasConfiguredSchedule = StationContextBuilder.hasConfiguredSchedule(repository)
            )
            val liveTail = StationContextBuilder.buildLiveContextTailForStation(
                context = applicationContext,
                station = station,
                repository = repository,
                userMessage = userReply,
                compiledSituation = situation,
                includeCoreMemory = false,
                contextTier = ContextTier.TIER_1_MECHANICAL_WORKER
            )

            val historyContext = if (existingTurns.isNotEmpty()) {
                existingTurns.joinToString("\n") { t ->
                    val speaker = if (t.role == "user") "User" else station.title
                    val clean = t.text.replace(Regex("<think>[\\s\\S]*?</think>"), "").trim()
                    "$speaker: $clean"
                }
            } else ""

            val fullPrompt = buildString {
                if (liveTail.isNotBlank()) {
                    appendLine(liveTail)
                    appendLine()
                }
                if (historyContext.isNotBlank()) {
                    appendLine("Recent thread context:")
                    appendLine(historyContext)
                    appendLine()
                }
                appendLine("User replied directly from a mobile notification:")
                appendLine(userReply)
                appendLine()
                append("Use your bound native tools directly for any needed mutations, then respond naturally in 1 to 3 short sentences suitable for a text notification.")
            }

            val rawOutput = LlmEngine.generateChat(
                prompt = fullPrompt,
                systemInstruction = staticPrefix,
                enableThinking = false,
                tools = tools
            )
            val sanitized = LlmEngine.sanitizeVisibleOutput(rawOutput)
            val hydrated = ResponseHydrator.hydrate(sanitized, situation.hydrationSlots)

            val finalReply = hydrated.ifBlank {
                if (tracker.executedLogs.isNotEmpty()) "Done — updated your workspace." else "Got it."
            }

            repository.appendSessionExchange(
                userText = userReply,
                markText = finalReply,
                targetSessionId = sessionId,
                toolTraceSummary = tracker.toolTraces.joinToString(" • "),
                mutatedFiles = tracker.mutatedFiles,
                injectedCards = tracker.injectedCards
            )

            val updatedTurns = repository.chatSessions.value
                .firstOrNull { it.id == sessionId }
                ?.turns
                ?.takeLast(4)
                .orEmpty()

            MarkNotificationHelper.notifyAgentMessage(
                context = applicationContext,
                station = station,
                sessionId = sessionId,
                latestMessage = finalReply,
                recentTurns = updatedTurns
            )

            Result.success()
        } catch (e: Exception) {
            e.printStackTrace()
            MarkNotificationHelper.notifyAgentMessage(
                context = applicationContext,
                station = station,
                sessionId = sessionId,
                latestMessage = "Saved your reply. Open Mark to continue if the local model is still waking up."
            )
            Result.success()
        }
    }

    companion object {
        const val KEY_SESSION_ID = "session_id"
        const val KEY_STATION_ID = "station_id"
        const val KEY_USER_REPLY = "user_reply"
    }
}

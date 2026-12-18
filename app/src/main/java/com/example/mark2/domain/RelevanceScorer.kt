package com.example.mark2.domain

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultSatelliteStateStore
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.RuntimeHygieneMonitor
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.math.exp
import kotlin.math.sqrt

enum class TodayCardId(val displayLabel: String) {
    ACTIONS("Action List"),
    SCHEDULE("Schedule"),
    MEALS("Meals"),
    GROCERIES("Groceries"),
    RADAR("Horizon Radar");

    companion object {
        fun fromNameOrNull(raw: String?): TodayCardId? =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

@Serializable
data class RelevanceStateData(
    @SerialName("card_interactions") val cardInteractions: Map<String, Long> = emptyMap(),
    @SerialName("workspace_interactions") val workspaceInteractions: Map<String, Long> = emptyMap(),
    @SerialName("last_card_order") val lastCardOrder: List<String> = emptyList(),
    @SerialName("last_spotlight_card") val lastSpotlightCard: String = ""
)

data class BoardLiveSignals(
    val openActionCount: Int = 0,
    val todayEventCount: Int = 0,
    val plannedMealCount: Int = 0,
    val uncheckedGroceryCount: Int = 0,
    val upcomingRadarCount: Int = 0,
    val isWorkday: Boolean = false,
    val activeFocusQuery: String = ""
)

data class ScoredBentoCard(
    val cardId: TodayCardId,
    val score: Double,
    val phaseScore: Double,
    val recencyScore: Double,
    val embeddingNudge: Double,
    val reason: String
)

data class TodayBoardSnapshot(
    val phase: DayPhase,
    val orderedCards: List<ScoredBentoCard>,
    val spotlightCardId: TodayCardId,
    val spotlightReason: String,
    val reorderedFromPrevious: Boolean
)

/**
 * Decayed Relevance Scorer + Anti-Jump Hysteresis for the Today Bento Board.
 *
 * - Interaction timestamps decay exponentially over a 7-day window: `exp(-ageDays / 7.0)`.
 * - Combines phase relevance (work shift vs. off-day), decayed recency, and a capped
 *   EmbeddingGemma similarity nudge (`<= 0.20` weight).
 * - Applies anti-jump hysteresis requiring a `>= 0.15` score margin before reordering
 *   or changing the Spotlight card so UI order adapts smoothly without jumping between taps.
 */
object RelevanceScorer {
    const val DECAY_WINDOW_DAYS = 7.0
    const val RECENCY_WEIGHT = 0.25
    const val MAX_EMBEDDING_NUDGE_WEIGHT = 0.20
    const val HYSTERESIS_MARGIN = 0.15

    private val cardSemanticAnchors: Map<TodayCardId, String> = mapOf(
        TodayCardId.ACTIONS to "tasks chores errands to-do checklist action items work deadlines",
        TodayCardId.SCHEDULE to "work shift calendar events appointments meetings timing schedule",
        TodayCardId.MEALS to "dinner breakfast lunch meal plan cooking recipes kitchen food",
        TodayCardId.GROCERIES to "grocery shopping list supermarket produce ingredients buy store",
        TodayCardId.RADAR to "upcoming milestones deadlines birthdays travel packages future countdown"
    )

    /**
     * 7-day exponential decay curve: `exp(-ageDays / 7.0)` in `[0.0, 1.0]`.
     */
    fun computeRecencyDecay(lastInteractionMs: Long?, nowMs: Long): Double {
        if (lastInteractionMs == null || lastInteractionMs <= 0L) return 0.0
        val ageMs = (nowMs - lastInteractionMs).coerceAtLeast(0L)
        val ageDays = ageMs.toDouble() / 86_400_000.0
        return exp(-ageDays / DECAY_WINDOW_DAYS)
    }

    /**
     * Caps raw EmbeddingGemma cosine similarity into `[0.0, MAX_EMBEDDING_NUDGE_WEIGHT]` (<= 0.20).
     */
    fun computeCappedEmbeddingNudge(rawCosineSimilarity: Float?): Double {
        if (rawCosineSimilarity == null || rawCosineSimilarity.isNaN()) return 0.0
        val clampedCos = rawCosineSimilarity.coerceIn(0f, 1f).toDouble()
        return (clampedCos * MAX_EMBEDDING_NUDGE_WEIGHT).coerceIn(0.0, MAX_EMBEDDING_NUDGE_WEIGHT)
    }

    /**
     * Deterministic phase relevance baseline (work shift vs. off-day from [SchedulePhaseResolver]).
     */
    fun computePhaseScore(
        cardId: TodayCardId,
        phase: DayPhase,
        signals: BoardLiveSignals
    ): Pair<Double, String> {
        return when (phase) {
            DayPhase.PRE_SHIFT_RAMP, DayPhase.ACTIVE_SHIFT -> when (cardId) {
                TodayCardId.SCHEDULE -> 0.56 to "Shift window active"
                TodayCardId.ACTIONS -> (if (signals.openActionCount > 0) 0.44 else 0.22) to "Open actions today"
                TodayCardId.MEALS -> (if (signals.plannedMealCount > 0) 0.34 else 0.18) to "Shift meal prep"
                TodayCardId.RADAR -> (if (signals.upcomingRadarCount > 0) 0.24 else 0.10) to "Upcoming radar"
                TodayCardId.GROCERIES -> (if (signals.uncheckedGroceryCount > 0) 0.20 else 0.08) to "Grocery queue"
            }

            DayPhase.MORNING_WINDOW -> when (cardId) {
                TodayCardId.SCHEDULE -> (if (signals.todayEventCount > 0 || signals.isWorkday) 0.54 else 0.40) to "Morning schedule check"
                TodayCardId.ACTIONS -> (if (signals.openActionCount > 0) 0.50 else 0.26) to "Morning priorities"
                TodayCardId.MEALS -> (if (signals.plannedMealCount > 0) 0.32 else 0.18) to "Meals on deck"
                TodayCardId.RADAR -> (if (signals.upcomingRadarCount > 0) 0.28 else 0.12) to "30-day radar"
                TodayCardId.GROCERIES -> (if (signals.uncheckedGroceryCount > 0) 0.24 else 0.10) to "Grocery list"
            }

            DayPhase.POST_SHIFT_WIND_DOWN -> when (cardId) {
                TodayCardId.MEALS -> (if (signals.plannedMealCount > 0) 0.54 else 0.36) to "Post-shift dinner & recovery"
                TodayCardId.ACTIONS -> (if (signals.openActionCount > 0) 0.42 else 0.20) to "Evening wrap-up"
                TodayCardId.SCHEDULE -> 0.36 to "Tomorrow lookahead"
                TodayCardId.GROCERIES -> (if (signals.uncheckedGroceryCount > 0) 0.28 else 0.12) to "Stock check"
                TodayCardId.RADAR -> (if (signals.upcomingRadarCount > 0) 0.22 else 0.10) to "Horizon check"
            }

            DayPhase.OFF_DAY_MORNING, DayPhase.OFF_DAY_AFTERNOON -> when (cardId) {
                TodayCardId.ACTIONS -> (if (signals.openActionCount > 0) 0.56 else 0.30) to "Off-day momentum"
                TodayCardId.GROCERIES -> (if (signals.uncheckedGroceryCount > 0) 0.48 else 0.16) to "Off-day grocery run"
                TodayCardId.MEALS -> (if (signals.plannedMealCount > 0) 0.40 else 0.24) to "Off-day kitchen plan"
                TodayCardId.SCHEDULE -> (if (signals.todayEventCount > 0) 0.46 else 0.24) to "Off-day events"
                TodayCardId.RADAR -> (if (signals.upcomingRadarCount > 0) 0.34 else 0.14) to "Upcoming milestones"
            }

            DayPhase.OFF_DAY_EVENING -> when (cardId) {
                TodayCardId.MEALS -> (if (signals.plannedMealCount > 0) 0.52 else 0.32) to "Evening meal on deck"
                TodayCardId.ACTIONS -> (if (signals.openActionCount > 0) 0.46 else 0.24) to "Evening checklist"
                TodayCardId.SCHEDULE -> (if (signals.todayEventCount > 0) 0.40 else 0.30) to "Evening & next-day plan"
                TodayCardId.RADAR -> (if (signals.upcomingRadarCount > 0) 0.32 else 0.14) to "Horizon lookahead"
                TodayCardId.GROCERIES -> (if (signals.uncheckedGroceryCount > 0) 0.26 else 0.12) to "Grocery prep"
            }

            DayPhase.SLEEP_WINDOW -> when (cardId) {
                TodayCardId.SCHEDULE -> 0.48 to "Rest window • next day"
                TodayCardId.ACTIONS -> (if (signals.openActionCount > 0) 0.32 else 0.20) to "Light wrap-up"
                TodayCardId.MEALS -> 0.24 to "Tomorrow's meals"
                TodayCardId.RADAR -> 0.20 to "Upcoming radar"
                TodayCardId.GROCERIES -> 0.14 to "Grocery list"
            }
        }
    }

    /**
     * Pure deterministic scorer + anti-jump hysteresis engine.
     *
     * Requires a `>= 0.15` score margin before promoting a lower-ranked card ahead of an
     * earlier card in [state.lastCardOrder], preventing jarring card jumps between taps.
     */
    fun computeTodayBoardSnapshot(
        phase: DayPhase,
        visibleCards: List<TodayCardId>,
        signals: BoardLiveSignals,
        state: RelevanceStateData,
        embeddingSimilarities: Map<TodayCardId, Float> = emptyMap(),
        nowMs: Long = System.currentTimeMillis()
    ): TodayBoardSnapshot {
        val uniqueVisible = visibleCards.distinct().ifEmpty { listOf(TodayCardId.ACTIONS) }

        val scoredById = uniqueVisible.associateWith { cardId ->
            val (phaseScore, phaseReason) = computePhaseScore(cardId, phase, signals)
            val recencyDecay = computeRecencyDecay(state.cardInteractions[cardId.name], nowMs)
            val recencyContribution = recencyDecay * RECENCY_WEIGHT
            val embedNudge = computeCappedEmbeddingNudge(embeddingSimilarities[cardId])
            val total = phaseScore + recencyContribution + embedNudge
            ScoredBentoCard(
                cardId = cardId,
                score = total,
                phaseScore = phaseScore,
                recencyScore = recencyContribution,
                embeddingNudge = embedNudge,
                reason = phaseReason
            )
        }

        val previousValidOrder = state.lastCardOrder
            .mapNotNull { TodayCardId.fromNameOrNull(it) }
            .filter { it in scoredById }
            .distinct()

        val initialOrder = if (previousValidOrder.isEmpty()) {
            uniqueVisible.sortedByDescending { scoredById.getValue(it).score }
        } else {
            val newCards = uniqueVisible
                .filterNot { it in previousValidOrder }
                .sortedByDescending { scoredById.getValue(it).score }
            previousValidOrder + newCards
        }

        val stabilizedOrder = applyAntiJumpHysteresis(
            baselineOrder = initialOrder,
            scores = scoredById.mapValues { it.value.score },
            margin = HYSTERESIS_MARGIN
        )

        val orderedScored = stabilizedOrder.map { scoredById.getValue(it) }
        val spotlight = orderedScored.first()
        val reordered = previousValidOrder.isNotEmpty() &&
            stabilizedOrder.take(previousValidOrder.size) != previousValidOrder

        return TodayBoardSnapshot(
            phase = phase,
            orderedCards = orderedScored,
            spotlightCardId = spotlight.cardId,
            spotlightReason = spotlight.reason,
            reorderedFromPrevious = reordered
        )
    }

    /**
     * Anti-jump hysteresis: keeps [baselineOrder] intact unless a lower-ranked card exceeds
     * a preceding card by at least [margin] (default `0.15`), in which case it promotes smoothly.
     */
    fun applyAntiJumpHysteresis(
        baselineOrder: List<TodayCardId>,
        scores: Map<TodayCardId, Double>,
        margin: Double = HYSTERESIS_MARGIN
    ): List<TodayCardId> {
        if (baselineOrder.size <= 1) return baselineOrder
        val result = baselineOrder.toMutableList()
        var changed = true
        while (changed) {
            changed = false
            for (i in 1 until result.size) {
                val incumbent = result[i - 1]
                val challenger = result[i]
                val incScore = scores[incumbent] ?: 0.0
                val chalScore = scores[challenger] ?: 0.0
                if (chalScore - incScore >= margin) {
                    result[i - 1] = challenger
                    result[i] = incumbent
                    changed = true
                }
            }
        }
        return result
    }

    /**
     * Computes optional EmbeddingGemma cosine similarity nudges for the current phase + focus context.
     * Returns empty map safely when under thermal backoff or embeddings are unavailable.
     */
    suspend fun computeEmbeddingSimilarities(
        phase: DayPhase,
        signals: BoardLiveSignals,
        embedder: (suspend (String, String) -> List<Float>)? = null
    ): Map<TodayCardId, Float> {
        if (RuntimeHygieneMonitor.shouldPauseBackgroundJobs() || RuntimeHygieneMonitor.shouldDeferNonInteractive()) {
            return emptyMap()
        }
        val resolvedEmbedder: suspend (String, String) -> List<Float> = embedder
            ?: if (LlmEngine.isNativeEmbeddingActive.value) {
                { text, title -> LlmEngine.generateEmbedding(text, title) }
            } else {
                return emptyMap()
            }
        val queryText = buildString {
            append(phase.name.lowercase().replace('_', ' '))
            if (signals.isWorkday) append(" work shift") else append(" off day")
            if (signals.openActionCount > 0) append(" open tasks chores")
            if (signals.plannedMealCount > 0) append(" planned meals dinner")
            if (signals.uncheckedGroceryCount > 0) append(" grocery shopping")
            if (signals.upcomingRadarCount > 0) append(" upcoming milestones")
            if (signals.activeFocusQuery.isNotBlank()) append(" ${signals.activeFocusQuery}")
        }.trim()
        val queryVec = runCatching { resolvedEmbedder(queryText, "today_phase_query") }.getOrDefault(emptyList())
        if (queryVec.isEmpty()) return emptyMap()

        val result = linkedMapOf<TodayCardId, Float>()
        for ((cardId, anchorText) in cardSemanticAnchors) {
            val anchorVec = runCatching { resolvedEmbedder(anchorText, cardId.name) }.getOrDefault(emptyList())
            if (anchorVec.isNotEmpty()) {
                result[cardId] = cosineSimilarity(queryVec, anchorVec).coerceIn(0f, 1f)
            }
        }
        return result
    }

    suspend fun loadState(file: File = MarkConfig.RELEVANCE_STATE_JSON): RelevanceStateData {
        return VaultSatelliteStateStore.readState(
            file = file,
            serializer = RelevanceStateData.serializer(),
            defaultProvider = { RelevanceStateData() }
        ).data
    }

    suspend fun recordInteraction(
        key: String,
        isWorkspace: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        file: File = MarkConfig.RELEVANCE_STATE_JSON
    ): RelevanceStateData {
        val cleanKey = key.trim()
        if (cleanKey.isBlank()) return loadState(file)
        return VaultSatelliteStateStore.updateState(
            file = file,
            serializer = RelevanceStateData.serializer(),
            defaultProvider = { RelevanceStateData() }
        ) { current ->
            if (isWorkspace) {
                current.copy(workspaceInteractions = current.workspaceInteractions + (cleanKey to nowMs))
            } else {
                current.copy(cardInteractions = current.cardInteractions + (cleanKey to nowMs))
            }
        }.data
    }

    suspend fun saveBoardOrder(
        orderedCards: List<TodayCardId>,
        spotlightCardId: TodayCardId,
        file: File = MarkConfig.RELEVANCE_STATE_JSON
    ): RelevanceStateData {
        return VaultSatelliteStateStore.updateState(
            file = file,
            serializer = RelevanceStateData.serializer(),
            defaultProvider = { RelevanceStateData() }
        ) { current ->
            current.copy(
                lastCardOrder = orderedCards.map { it.name },
                lastSpotlightCard = spotlightCardId.name
            )
        }.data
    }

    internal fun cosineSimilarity(a: List<Float>, b: List<Float>): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 1e-8f) dot / denom else 0f
    }
}

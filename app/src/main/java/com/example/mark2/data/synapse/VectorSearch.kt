package com.example.mark2.data.synapse

import android.util.Log
import com.example.mark2.llm.LlmEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.exp
import kotlin.math.sqrt

data class SearchResult(
    val path: String,
    val title: String,
    val folder: String,
    val score: Double,
    val cosineScore: Double = 0.0,
    val daysAgo: Long = 0L,
    val snippet: String,
    val content: String
)

object VectorSearch {

    private const val MS_PER_DAY = 86_400_000L

    fun cosineSimilarity(v1: List<Float>, v2: List<Float>): Double {
        if (v1.isEmpty() || v2.isEmpty() || v1.size != v2.size) return 0.0
        var dot = 0.0
        var norm1 = 0.0
        var norm2 = 0.0
        for (i in v1.indices) {
            dot += v1[i] * v2[i]
            norm1 += v1[i] * v1[i]
            norm2 += v2[i] * v2[i]
        }
        if (norm1 == 0.0 || norm2 == 0.0) return 0.0
        return dot / (sqrt(norm1) * sqrt(norm2))
    }

    fun parseEmbedding(embeddingStr: String): List<Float> {
        if (embeddingStr.isEmpty() || embeddingStr == "[]") return emptyList()
        return try {
            val jsonArray = JSONArray(embeddingStr)
            List(jsonArray.length()) { i -> jsonArray.getDouble(i).toFloat() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Temporal relevance multiplier:
     * Notes modified in the last 14 days get up to a 1.25x boost (current focus).
     * Notes untouched for 45+ days gently decay to 0.80x so old topics fade to the backburner.
     */
    private fun computeTemporalWeight(mtimeMs: Long, nowMs: Long): Pair<Long, Double> {
        val ageDays = ((nowMs - mtimeMs).coerceAtLeast(0L)) / MS_PER_DAY
        // Exponential decay with a 21-day half-focus constant: ranges from 1.25 (today) down to 0.80 (old)
        val weight = 0.80 + 0.45 * exp(-ageDays.toDouble() / 21.0)
        return ageDays to weight
    }

    /**
     * Hybrid Search (FTS4 + Cosine Vector Similarity + Temporal Focus Decay)
     */
    suspend fun hybridSearch(
        db: SynapseDatabase,
        rawQuery: String,
        topK: Int = 6
    ): List<SearchResult> = withContext(Dispatchers.IO) {
        val cleanQuery = rawQuery.trim()
        if (cleanQuery.isEmpty()) return@withContext emptyList()

        // Line 68 in hybridSearch:
        val dao = db.synapseDao()
        val allNotes = runCatching { dao.getAllNotes() }.getOrDefault(emptyList())
        if (allNotes.isEmpty()) return@withContext emptyList()

        val nowMs = System.currentTimeMillis()

        val ftsTokens = cleanQuery.split(Regex("\\W+"))
            .filter { it.length > 2 }
            .joinToString(" OR ") { "$it*" }
        val ftsHits = if (ftsTokens.isNotEmpty()) {
            try {
                dao.searchFts(ftsTokens, limit = 10).map { it.path }.toSet()
            } catch (e: Exception) {
                Log.w("VectorSearch", "FTS query failed for '$ftsTokens': ${e.message}", e)
                emptySet()
            }
        } else emptySet()

        val queryVec = LlmEngine.generateEmbedding(cleanQuery)
        val queryWords = cleanQuery.lowercase().split(Regex("\\W+")).filter { it.length > 2 }

        val scored = allNotes.map { note ->
            val noteVec = parseEmbedding(note.embedding)
            val rawCosine = if (queryVec.isNotEmpty() && noteVec.isNotEmpty()) {
                cosineSimilarity(queryVec, noteVec)
            } else 0.0

            val ftsBoost = if (note.path in ftsHits) 0.30 else 0.0
            val wordHits = queryWords.count { w ->
                note.title.lowercase().contains(w) || note.content.lowercase().contains(w)
            }
            val lexicalScore = if (queryWords.isNotEmpty()) {
                (wordHits.toDouble() / queryWords.size) * 0.25
            } else 0.0

            val (ageDays, temporalMultiplier) = computeTemporalWeight(note.mtime, nowMs)
            val totalScore = (rawCosine + ftsBoost + lexicalScore) * temporalMultiplier
            val snippet = note.content.replace("\n", " ").take(180)

            SearchResult(
                path = note.path,
                title = note.title,
                folder = note.folder,
                score = totalScore,
                cosineScore = rawCosine,
                daysAgo = ageDays,
                snippet = snippet,
                content = note.content
            )
        }

        scored.filter { it.score > 0.05 }
            .sortedByDescending { it.score }
            .take(topK)
    }

    /**
     * Returns the most recently active notes (last 14 days) so Mark knows what is currently top-of-mind.
     */
    suspend fun getRecentFocusSummary(db: SynapseDatabase, limit: Int = 4): String = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        // Line 119 in getRecentFocusSummary:
        val recent = runCatching { db.synapseDao().getAllNotes() }
            .getOrDefault(emptyList())
            .sortedByDescending { it.mtime }
            .take(limit)
        if (recent.isEmpty()) return@withContext "No indexed vault notes yet."

        recent.joinToString("\n") { note ->
            val days = ((nowMs - note.mtime).coerceAtLeast(0L)) / MS_PER_DAY
            val recencyLabel = if (days == 0L) "today" else "${days}d ago"
            "- [${note.folder}] ${note.title} (touched $recencyLabel): ${note.content.replace("\n", " ").take(100)}"
        }
    }
}
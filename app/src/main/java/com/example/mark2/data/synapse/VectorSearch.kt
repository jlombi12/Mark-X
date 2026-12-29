package com.example.mark2.data.synapse

import android.util.Log
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultFileStore
import com.example.mark2.llm.LlmEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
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

@Serializable
data class CachedEmbeddingEntry(
    val path: String,
    val mtime: Long,
    val contentHash: String,
    val modelTag: String,
    val vector: List<Float>,
    val lastAccessedMs: Long = 0L
)

@Serializable
data class PersistedEmbeddingCache(
    val schemaVersion: Int = 1,
    val entries: List<CachedEmbeddingEntry> = emptyList()
)

/**
 * Thread-safe in-memory + disk-persisted embedding cache keyed by file path, modified timestamp,
 * and SHA-256 content hash so unchanged vault notes are never re-embedded across searches or restarts.
 */
class EmbeddingCacheStore(
    private val cacheFile: File?,
    private val maxEntries: Int = MAX_CACHE_ENTRIES
) {
    private val lock = Any()
    private val loaded = AtomicBoolean(false)
    private val byPath = ConcurrentHashMap<String, CachedEmbeddingEntry>()
    private val byHash = ConcurrentHashMap<String, List<Float>>()
    private val hits = AtomicLong(0L)
    private val misses = AtomicLong(0L)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val hitCount: Long get() = hits.get()
    val missCount: Long get() = misses.get()
    val size: Int get() = byPath.size

    private fun ensureLoaded() {
        if (loaded.get()) return
        synchronized(lock) {
            if (loaded.get()) return
            loaded.set(true)
            val file = cacheFile ?: return
            if (!file.exists()) return
            val raw = VaultFileStore.readTextSafe(file)
            if (raw.isBlank()) return
            runCatching {
                json.decodeFromString<PersistedEmbeddingCache>(raw)
            }.getOrNull()?.entries?.forEach { entry ->
                if (entry.path.isNotBlank() && entry.vector.isNotEmpty() && entry.contentHash.isNotBlank()) {
                    byPath[entry.path] = entry
                    byHash[hashKey(entry.contentHash, entry.modelTag)] = entry.vector
                }
            }
        }
    }

    private fun hashKey(contentHash: String, modelTag: String): String = "$modelTag|$contentHash"

    fun computeContentHash(title: String, content: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$title\n$content".toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(32)
        for (i in 0 until 16) {
            sb.append(String.format(Locale.US, "%02x", digest[i]))
        }
        return sb.toString()
    }

    suspend fun getOrCompute(
        path: String,
        title: String,
        content: String,
        mtime: Long,
        modelTag: String,
        precomputedJson: String = "",
        embedder: suspend (String, String) -> List<Float>
    ): List<Float> {
        ensureLoaded()
        val now = System.currentTimeMillis()

        // Fast path: path + mtime + modelTag match (no hashing or parsing required)
        byPath[path]?.let { existing ->
            if (existing.modelTag == modelTag && existing.mtime == mtime && existing.vector.isNotEmpty()) {
                hits.incrementAndGet()
                byPath[path] = existing.copy(lastAccessedMs = now)
                return existing.vector
            }
        }

        val contentHash = computeContentHash(title, content)
        val existingByPath = byPath[path]
        if (existingByPath != null &&
            existingByPath.modelTag == modelTag &&
            existingByPath.contentHash == contentHash &&
            existingByPath.vector.isNotEmpty()
        ) {
            hits.incrementAndGet()
            val refreshed = existingByPath.copy(mtime = mtime, lastAccessedMs = now)
            byPath[path] = refreshed
            persistLockedSafe()
            return refreshed.vector
        }

        val secondaryVec = byHash[hashKey(contentHash, modelTag)]
        if (secondaryVec != null && secondaryVec.isNotEmpty()) {
            hits.incrementAndGet()
            putEntry(
                CachedEmbeddingEntry(
                    path = path,
                    mtime = mtime,
                    contentHash = contentHash,
                    modelTag = modelTag,
                    vector = secondaryVec,
                    lastAccessedMs = now
                )
            )
            persistLockedSafe()
            return secondaryVec
        }

        if (precomputedJson.isNotBlank()) {
            val parsed = VectorSearch.parseEmbedding(precomputedJson)
            if (parsed.isNotEmpty()) {
                hits.incrementAndGet()
                putEntry(
                    CachedEmbeddingEntry(
                        path = path,
                        mtime = mtime,
                        contentHash = contentHash,
                        modelTag = modelTag,
                        vector = parsed,
                        lastAccessedMs = now
                    )
                )
                persistLockedSafe()
                return parsed
            }
        }

        misses.incrementAndGet()
        val computed = embedder(content, title)
        if (computed.isNotEmpty()) {
            putEntry(
                CachedEmbeddingEntry(
                    path = path,
                    mtime = mtime,
                    contentHash = contentHash,
                    modelTag = modelTag,
                    vector = computed,
                    lastAccessedMs = now
                )
            )
            persistLockedSafe()
        }
        return computed
    }

    private fun putEntry(entry: CachedEmbeddingEntry) {
        synchronized(lock) {
            byPath[entry.path] = entry
            byHash[hashKey(entry.contentHash, entry.modelTag)] = entry.vector
            if (byPath.size > maxEntries) {
                val evictKeys = byPath.values
                    .sortedBy { it.lastAccessedMs }
                    .take(byPath.size - maxEntries)
                    .map { it.path }
                evictKeys.forEach { key ->
                    val removed = byPath.remove(key)
                    if (removed != null) {
                        val hKey = hashKey(removed.contentHash, removed.modelTag)
                        val stillReferenced = byPath.values.any {
                            it.modelTag == removed.modelTag && it.contentHash == removed.contentHash
                        }
                        if (!stillReferenced) byHash.remove(hKey)
                    }
                }
            }
        }
    }

    fun evict(path: String) {
        ensureLoaded()
        var changed = false
        synchronized(lock) {
            val removed = byPath.remove(path)
            if (removed != null) {
                changed = true
                val stillReferenced = byPath.values.any {
                    it.modelTag == removed.modelTag && it.contentHash == removed.contentHash
                }
                if (!stillReferenced) {
                    byHash.remove(hashKey(removed.contentHash, removed.modelTag))
                }
            }
            if (changed) {
                persistInternalLocked()
            }
        }
    }

    fun clear(deleteDiskFile: Boolean = false) {
        synchronized(lock) {
            byPath.clear()
            byHash.clear()
            hits.set(0L)
            misses.set(0L)
            loaded.set(true)
            if (deleteDiskFile) {
                cacheFile?.let { runCatching { if (it.exists()) it.delete() } }
            }
        }
    }

    private fun persistLockedSafe() {
        synchronized(lock) {
            persistInternalLocked()
        }
    }

    private fun persistInternalLocked() {
        val file = cacheFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val payload = PersistedEmbeddingCache(entries = byPath.values.toList())
            VaultFileStore.atomicWriteText(file, json.encodeToString(payload), allowShrinkToEmpty = true)
        }
    }

    companion object {
        const val MAX_CACHE_ENTRIES = 512
    }
}

object VectorSearch {

    private const val MS_PER_DAY = 86_400_000L
    private const val MAX_QUERY_CACHE_SIZE = 64

    private val cacheLock = Any()
    @Volatile
    private var activeCachePath: String = ""
    @Volatile
    private var activeCacheStore: EmbeddingCacheStore? = null

    val defaultCache: EmbeddingCacheStore
        get() {
            val targetFile = File(MarkConfig.ARTIFACTS_ROOT, "vector_embedding_cache.json")
            val targetKey = targetFile.absolutePath
            val existing = activeCacheStore
            if (existing != null && activeCachePath == targetKey) return existing
            return synchronized(cacheLock) {
                val again = activeCacheStore
                if (again != null && activeCachePath == targetKey) {
                    again
                } else {
                    val created = EmbeddingCacheStore(targetFile)
                    activeCachePath = targetKey
                    activeCacheStore = created
                    created
                }
            }
        }

    private val queryVectorCache = ConcurrentHashMap<String, List<Float>>()

    /**
     * Clears all in-memory note & query vector caches (and optionally deletes the disk cache file)
     * when switching vault folders so previous-folder vectors never leak into the new workspace.
     */
    fun resetForWorkspaceSwitch(deleteDiskCache: Boolean = true) {
        synchronized(cacheLock) {
            activeCacheStore?.clear(deleteDiskFile = deleteDiskCache)
            activeCacheStore = null
            activeCachePath = ""
        }
        queryVectorCache.clear()
    }

    fun currentModelTag(): String =
        "${LlmEngine.activeEmbedModelName.value}|native=${LlmEngine.isNativeEmbeddingActive.value}"

    suspend fun getOrComputeNoteEmbedding(
        path: String,
        title: String,
        content: String,
        mtime: Long,
        precomputedJson: String = "",
        cache: EmbeddingCacheStore = defaultCache
    ): List<Float> = cache.getOrCompute(
        path = path,
        title = title,
        content = content,
        mtime = mtime,
        modelTag = currentModelTag(),
        precomputedJson = precomputedJson,
        embedder = { body, docTitle -> LlmEngine.generateEmbedding(body, title = docTitle) }
    )

    fun evictCachedNote(path: String) {
        defaultCache.evict(path)
    }

    private suspend fun getOrComputeQueryEmbedding(cleanQuery: String, modelTag: String): List<Float> {
        val key = "$modelTag|${cleanQuery.lowercase(Locale.US)}"
        queryVectorCache[key]?.let { return it }
        val vec = LlmEngine.generateEmbedding(cleanQuery)
        if (vec.isNotEmpty()) {
            if (queryVectorCache.size >= MAX_QUERY_CACHE_SIZE) {
                queryVectorCache.clear()
            }
            queryVectorCache[key] = vec
        }
        return vec
    }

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

        val dao = db.synapseDao()
        val allNotes = runCatching { dao.getAllNotes() }.getOrDefault(emptyList())
        if (allNotes.isEmpty()) return@withContext emptyList()

        val nowMs = System.currentTimeMillis()
        val modelTag = currentModelTag()

        val ftsTokenList = cleanQuery.split(Regex("\\W+"))
            .filter { it.length > 2 }
        val ftsTokens = ftsTokenList.joinToString(" OR ") { "$it*" }
        val ftsHits = if (ftsTokens.isNotEmpty()) {
            try {
                dao.searchFts(ftsTokens, limit = 10).map { it.path }.toSet()
            } catch (e: Exception) {
                Log.w("VectorSearch", "FTS query failed (tokens=${ftsTokenList.size}, error=${e.javaClass.simpleName})")
                emptySet()
            }
        } else emptySet()

        val queryVec = getOrComputeQueryEmbedding(cleanQuery, modelTag)
        val queryWords = cleanQuery.lowercase().split(Regex("\\W+")).filter { it.length > 2 }

        val scored = allNotes.map { note ->
            val noteVec = defaultCache.getOrCompute(
                path = note.path,
                title = note.title,
                content = note.content,
                mtime = note.mtime,
                modelTag = modelTag,
                precomputedJson = note.embedding,
                embedder = { body, docTitle -> LlmEngine.generateEmbedding(body, title = docTitle) }
            )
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

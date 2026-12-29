package com.example.mark2.data.synapse

import android.util.Log
import com.example.mark2.core.MarkConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

class VaultIndexer(private val db: SynapseDatabase) {

    companion object {
        private const val TAG = "VaultIndexer"
    }

    suspend fun syncVaultIndex(): Map<String, Int> = withContext(Dispatchers.IO) {
        var indexedCount = 0
        var skippedCount = 0
        var removedCount = 0

        val scanTargets = mutableListOf<Pair<File, String>>()

        // 1. Root living markdown docs
        MarkConfig.VAULT_ROOT.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".md", ignoreCase = true)) {
                scanTargets.add(Pair(file, "Root"))
            }
        }

        // 2. Canonical numbered Vault folders
        val canonicalRoots = listOf(
            MarkConfig.INBOX_DIR,
            MarkConfig.FOLDER_WEEKEND,
            MarkConfig.FOLDER_PROJECTS,
            MarkConfig.FOLDER_LIFE_ADMIN,
            MarkConfig.FOLDER_LIBRARY,
            MarkConfig.FOLDER_WORK
        )

        canonicalRoots.forEach { rootDir ->
            if (rootDir.exists()) {
                rootDir.walkTopDown()
                    .onEnter { it.name != "attachments" && !it.name.startsWith(".") }
                    .forEach { file ->
                        if (file.isFile && file.name.endsWith(".md", ignoreCase = true)) {
                            scanTargets.add(Pair(file, rootDir.name))
                        }
                    }
            }
        }

        val dao = db.synapseDao()
        val seenPaths = scanTargets.map { it.first.absolutePath }.toSet()

        // Prune deleted or moved files from index and embedding cache
        dao.getAllNotes().forEach { existing ->
            if (existing.path !in seenPaths) {
                dao.deleteNote(existing.path)
                VectorSearch.evictCachedNote(existing.path)
                removedCount++
            }
        }

        for ((file, folderLabel) in scanTargets) {
            try {
                val absolutePath = file.absolutePath
                val mtime = file.lastModified()

                val existingMtime = dao.getModifiedTime(absolutePath)
                if (existingMtime != null && kotlin.math.abs(existingMtime - mtime) < 1000) {
                    skippedCount++
                    continue
                }

                val content = file.readText().trim()
                if (content.isEmpty()) continue

                val title = file.nameWithoutExtension.replace("_", " ")
                val vectorList = VectorSearch.getOrComputeNoteEmbedding(
                    path = absolutePath,
                    title = title,
                    content = content,
                    mtime = mtime
                )
                val vectorJson = JSONArray(vectorList).toString()

                val entity = NoteIndexEntity(
                    path = absolutePath,
                    title = title,
                    folder = folderLabel,
                    mtime = mtime,
                    content = content,
                    embedding = vectorJson
                )

                dao.insertNote(entity)
                indexedCount++
            } catch (e: Exception) {
                Log.e(TAG, "Error indexing vault note (${e.javaClass.simpleName})")
            }
        }

        return@withContext mapOf(
            "indexed" to indexedCount,
            "unchanged" to skippedCount,
            "removed" to removedCount
        )
    }
}
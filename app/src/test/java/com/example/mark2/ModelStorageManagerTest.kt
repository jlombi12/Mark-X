package com.example.mark2

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.llm.ModelIntegrityVerifier
import com.example.mark2.llm.ModelStorageBackend
import com.example.mark2.llm.ModelStorageManager
import com.example.mark2.llm.StoredModelHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class ModelStorageManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun activeModelsLocationLabelPrioritizesCustomThenVaultModelsThenPublicDownloads() {
        assertEquals(
            "Downloads/${MarkConfig.PUBLIC_DOWNLOADS_MODELS_SUBPATH}",
            VaultStorageManager.resolveActiveModelsLocationLabel(
                vaultTreeUri = null,
                vaultFolderName = "",
                customModelsTreeUri = null,
                customModelsFolderName = ""
            )
        )
        assertEquals(
            "Second Brain/${MarkConfig.MODELS_SUBFOLDER_NAME}",
            VaultStorageManager.resolveActiveModelsLocationLabelForState(
                hasVaultFolder = true,
                vaultFolderName = "Second Brain",
                hasCustomModelsFolder = false,
                customModelsFolderName = ""
            )
        )
        assertEquals(
            "MyCustomAI",
            VaultStorageManager.resolveActiveModelsLocationLabelForState(
                hasVaultFolder = true,
                vaultFolderName = "Second Brain",
                hasCustomModelsFolder = true,
                customModelsFolderName = "MyCustomAI"
            )
        )
        assertEquals(
            "Custom Models Folder",
            VaultStorageManager.resolveActiveModelsLocationLabelForState(
                hasVaultFolder = false,
                vaultFolderName = "",
                hasCustomModelsFolder = true,
                customModelsFolderName = ""
            )
        )
    }

    @Test
    fun parsePrimaryExternalRelativePathValidatesAndBlocksTraversal() {
        assertEquals(
            "Second Brain/Models/gemma-4-E4B-it.litertlm",
            ModelStorageManager.parsePrimaryExternalRelativePath("primary:Second Brain/Models/gemma-4-E4B-it.litertlm")
        )
        assertEquals(
            "Download/Mark/Models/model.litertlm",
            ModelStorageManager.parsePrimaryExternalRelativePath("PRIMARY:Download\\Mark\\Models\\model.litertlm")
        )
        assertNull(ModelStorageManager.parsePrimaryExternalRelativePath(null))
        assertNull(ModelStorageManager.parsePrimaryExternalRelativePath(""))
        assertNull(ModelStorageManager.parsePrimaryExternalRelativePath("primary:"))
        assertNull(ModelStorageManager.parsePrimaryExternalRelativePath("home:Models/model.litertlm"))
        assertNull(ModelStorageManager.parsePrimaryExternalRelativePath("primary:../escape.litertlm"))
        assertNull(ModelStorageManager.parsePrimaryExternalRelativePath("primary:Models/../escape.litertlm"))
        assertNull(ModelStorageManager.parsePrimaryExternalRelativePath("primary:Models/bad\u0000.litertlm"))
        assertNull(ModelStorageManager.parsePrimaryExternalRelativePath("primary:Models/./model.litertlm"))
    }

    @Test
    fun normalizeModelDisplayNameHandlesLitertlmAndMediaProviderBinSuffix() {
        assertEquals(
            "gemma-4-E4B-it.litertlm",
            ModelStorageManager.normalizeModelDisplayName("gemma-4-E4B-it.litertlm")
        )
        assertEquals(
            "gemma-4-E4B-it.litertlm",
            ModelStorageManager.normalizeModelDisplayName("gemma-4-E4B-it.litertlm.bin")
        )
        assertEquals(
            "embeddinggemma-2-text-270m.litertlm",
            ModelStorageManager.normalizeModelDisplayName("embeddinggemma-2-text-270m.litertlm.BIN")
        )
        assertNull(ModelStorageManager.normalizeModelDisplayName(null))
        assertNull(ModelStorageManager.normalizeModelDisplayName(""))
        assertNull(ModelStorageManager.normalizeModelDisplayName("weights.bin"))
        assertNull(ModelStorageManager.normalizeModelDisplayName("weights.gguf"))
        assertNull(ModelStorageManager.normalizeModelDisplayName("../escape.litertlm.bin"))
        assertNull(ModelStorageManager.normalizeModelDisplayName("bad\u0000.litertlm"))
    }

    @Test
    fun deduplicateHandlesByPriorityRespectsStorageHierarchy() {
        val modelName = "gemma-4-E4B-it.litertlm"
        val legacy = StoredModelHandle(
            fileName = modelName,
            sizeBytes = 100L,
            lastModifiedMs = 1L,
            backend = ModelStorageBackend.LEGACY_APP_SCOPED,
            displayLocation = "App storage (Models)"
        )
        val downloads = legacy.copy(
            backend = ModelStorageBackend.PUBLIC_DOWNLOADS_MEDIASTORE,
            displayLocation = "Downloads/Mark/Models"
        )
        val vaultModels = legacy.copy(
            backend = ModelStorageBackend.USER_VAULT_MODELS_SAF,
            displayLocation = "Second Brain/Models"
        )
        val customModels = legacy.copy(
            backend = ModelStorageBackend.CUSTOM_MODELS_SAF,
            displayLocation = "MyModels"
        )
        val picked = legacy.copy(
            fileName = "GEMMA-4-E4B-IT.litertlm",
            backend = ModelStorageBackend.EXTERNAL_PICKED_URI,
            displayLocation = "Download"
        )

        val dedupAll = ModelStorageManager.deduplicateHandlesByPriority(
            listOf(legacy, downloads, vaultModels, customModels, picked)
        )
        assertEquals(1, dedupAll.size)
        assertEquals(ModelStorageBackend.EXTERNAL_PICKED_URI, dedupAll.first().backend)

        val dedupWithoutPicked = ModelStorageManager.deduplicateHandlesByPriority(
            listOf(legacy, downloads, vaultModels, customModels)
        )
        assertEquals(ModelStorageBackend.CUSTOM_MODELS_SAF, dedupWithoutPicked.first().backend)

        val dedupDefault = ModelStorageManager.deduplicateHandlesByPriority(
            listOf(legacy, downloads, vaultModels)
        )
        assertEquals(ModelStorageBackend.USER_VAULT_MODELS_SAF, dedupDefault.first().backend)

        val dedupFallback = ModelStorageManager.deduplicateHandlesByPriority(
            listOf(legacy, downloads)
        )
        assertEquals(ModelStorageBackend.PUBLIC_DOWNLOADS_MEDIASTORE, dedupFallback.first().backend)
    }

    @Test
    fun computeSha256StreamingInputStreamMatchesFileOverload() {
        val payload = "Mark2 device-accessible model storage verification payload".toByteArray(Charsets.UTF_8)
        val tempFile = tempFolder.newFile("sample.litertlm").apply { writeBytes(payload) }

        val (fileBytes, fileHash) = ModelIntegrityVerifier.computeSha256Streaming(tempFile)
        val (streamBytes, streamHash) = ByteArrayInputStream(payload).use {
            ModelIntegrityVerifier.computeSha256Streaming(it)
        }

        assertEquals(payload.size.toLong(), fileBytes)
        assertEquals(fileBytes, streamBytes)
        assertEquals(fileHash, streamHash)
    }

    @Test
    fun storageArchitectureCreatesModelsSubdirAndAvoidsAppPrivateDownloadTargets() {
        val vaultStorageText = locateMainFile("data/VaultStorageManager.kt").readText(Charsets.UTF_8)
        assertTrue(
            "VaultStorageManager must include Models subfolder in CANONICAL_SAF_DIRS",
            vaultStorageText.contains("MarkConfig.MODELS_SUBFOLDER_NAME")
        )

        val workerText = locateMainFile("worker/ModelDownloadWorker.kt").readText(Charsets.UTF_8)
        assertTrue(
            "ModelDownloadWorker must stream through ModelStorageManager.openDownloadSession",
            workerText.contains("ModelStorageManager.openDownloadSession(")
        )
        assertFalse(
            "ModelDownloadWorker must NOT write downloads into app-private MarkConfig.MODELS_DIR",
            workerText.contains("MarkConfig.MODELS_DIR")
        )

        val managerText = locateMainFile("llm/ModelDownloadManager.kt").readText(Charsets.UTF_8)
        assertTrue(
            "ModelDownloadManager must delegate picked URIs to ModelStorageManager.registerPickedModelUri",
            managerText.contains("ModelStorageManager.registerPickedModelUri(")
        )
    }

    private fun locateMainFile(relativeToMainPackage: String): File {
        val rel = "main/java/com/example/mark2/$relativeToMainPackage"
        return listOf(File("src/$rel"), File("app/src/$rel")).first { it.exists() }
    }
}

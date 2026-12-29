package com.example.mark2

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.DeskPillar
import com.example.mark2.data.DeskPillarsData
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultSatelliteStateStore
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.data.synapse.VectorSearch
import com.example.mark2.domain.CachedAiDailyBrief
import com.example.mark2.domain.DailyBriefEngine
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.ModelCatalogItem
import com.example.mark2.llm.ModelDownloadConfig
import com.example.mark2.llm.ModelDownloadManager
import com.example.mark2.llm.ModelDownloadStatus
import com.example.mark2.llm.ModelEngineState
import com.example.mark2.llm.ModelSlot
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

class Pass7AVaultBriefAndDownloadTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun vaultFolderSwitchClearsCachedStatePreservesModelAndRestoresPriorFolderIntact() = runBlocking {
        val folderA = tempFolder.newFolder("VaultProfileA")
        val folderB = tempFolder.newFolder("VaultProfileB")
        val sharedModelsDir = tempFolder.newFolder("AppModels")
        val installedModel = File(sharedModelsDir, MarkConfig.DEFAULT_CHAT_MODEL).apply {
            writeBytes(ByteArray(1024) { 7 })
        }

        try {
            MarkConfig.setModelsDirForTesting(sharedModelsDir)
            MarkConfig.setVaultRootForTesting(folderA)
            MarkConfig.ensureDirectoriesExist()

            val repo = VaultRepository(appContext = null, watchFiles = false)

            // Populate Folder A with tasks, desk pillar, project note, and cached vector embedding
            repo.saveTasks(listOf(TaskItem(title = "Finish Folder A budget", priority = "high")))
            VaultSatelliteStateStore.writeState(
                file = MarkConfig.DESK_PILLARS_JSON,
                serializer = DeskPillarsData.serializer(),
                data = DeskPillarsData(
                    pillars = listOf(
                        DeskPillar(id = "pillar_a", title = "Career A", subtitle = "Focus A", accentKey = "violet")
                    )
                )
            )
            val noteA = File(MarkConfig.FOLDER_PROJECTS, "Project_Alpha.md").apply {
                parentFile?.mkdirs()
                writeText("# Project Alpha\nOnly belongs to Folder A.")
            }
            // Reload Folder A so projectNotes + pillars + tasks are populated in-memory
            repo.executeFreshWorkspaceReload(syncFromSaf = false, clearMirrorBeforeSync = false)
            // Seed vector entry after reload to simulate indexed Folder A state
            VectorSearch.defaultCache.getOrCompute(
                path = noteA.absolutePath,
                title = "Project Alpha",
                content = "Only belongs to Folder A.",
                mtime = noteA.lastModified(),
                modelTag = "test-tag",
                embedder = { _, _ -> listOf(0.5f, 0.5f, 0.5f) }
            )

            assertTrue("Folder A task must be present", repo.activeTasks.value.any { it.title == "Finish Folder A budget" })
            assertTrue("Folder A pillar must be present", repo.deskPillars.value.any { it.title == "Career A" })
            assertTrue("Folder A project note must be present", repo.projectNotes.value.any { it.name == "Project_Alpha.md" })
            assertEquals(1, VectorSearch.defaultCache.size)

            // Switch to empty Folder B -> genuinely blank new-user workspace, model preserved
            MarkConfig.setVaultRootForTesting(folderB)
            repo.executeFreshWorkspaceReload(syncFromSaf = false, clearMirrorBeforeSync = false)

            assertTrue("Folder B must start with 0 tasks", repo.activeTasks.value.isEmpty())
            assertTrue("Folder B must start with 0 desk pillars", repo.deskPillars.value.isEmpty())
            assertTrue("Folder B must start with 0 project notes", repo.projectNotes.value.isEmpty())
            assertEquals("Vector cache must be cleared on folder switch", 0, VectorSearch.defaultCache.size)
            assertTrue("Installed AI model must remain intact across folder switches", installedModel.exists() && installedModel.length() == 1024L)

            // Switch back to Folder A -> all Folder A data reloads intact with zero loss
            MarkConfig.setVaultRootForTesting(folderA)
            repo.executeFreshWorkspaceReload(syncFromSaf = false, clearMirrorBeforeSync = false)

            assertTrue("Folder A task must restore intact", repo.activeTasks.value.any { it.title == "Finish Folder A budget" })
            assertTrue("Folder A pillar must restore intact", repo.deskPillars.value.any { it.title == "Career A" })
            assertTrue("Folder A project note must restore intact", repo.projectNotes.value.any { it.name == "Project_Alpha.md" })
            assertTrue("Installed AI model must still remain intact", installedModel.exists() && installedModel.length() == 1024L)
        } finally {
            VectorSearch.resetForWorkspaceSwitch(deleteDiskCache = false)
            MarkConfig.setVaultRootForTesting(null)
            MarkConfig.setModelsDirForTesting(null)
        }
    }

    @Test
    fun clearVaultMirrorPreservesModelFilesAndRestrictedFolderValidationGuidesUser() {
        val mirror = tempFolder.newFolder("MirrorRoot")
        val staleTaskFile = File(mirror, "active_tasks.json").apply { writeText("""[{"title":"Old"}]""") }
        val staleNote = File(mirror, "00_Inbox/old_note.md").apply {
            parentFile?.mkdirs()
            writeText("Old note")
        }
        val nestedModel = File(mirror, "Models/gemma-4-E4B-it.litertlm").apply {
            parentFile?.mkdirs()
            writeText("model-bytes")
        }
        val sysModel = File(mirror, "10_System/models/embeddinggemma-2-text-270m.litertlm").apply {
            parentFile?.mkdirs()
            writeText("embed-bytes")
        }

        VaultStorageManager.clearVaultMirrorPreservingModels(mirror)

        assertFalse("Stale tasks json must be deleted from mirror", staleTaskFile.exists())
        assertFalse("Stale inbox note must be deleted from mirror", staleNote.exists())
        assertTrue("Models/ .litertlm file must be preserved", nestedModel.exists())
        assertTrue("10_System/models/ .litertlm file must be preserved", sysModel.exists())

        // Restricted system folders caught cleanly with plain-English guidance
        val rootResult = VaultStorageManager.validateTreeUriSelection(
            uriString = "content://com.android.externalstorage.documents/tree/primary%3A",
            canRead = true,
            canWrite = true,
            probeWriteSucceeded = true
        )
        assertFalse(rootResult.allowed)
        assertTrue(rootResult.isSystemRestricted)
        assertEquals(VaultStorageManager.RESTRICTED_FOLDER_GUIDANCE, rootResult.userMessage)

        val downloadRoot = VaultStorageManager.validateTreeUriSelection(
            uriString = "content://com.android.externalstorage.documents/tree/primary%3ADownload",
            canRead = true,
            canWrite = true,
            probeWriteSucceeded = true
        )
        assertFalse(downloadRoot.allowed)
        assertEquals(VaultStorageManager.RESTRICTED_FOLDER_GUIDANCE, downloadRoot.userMessage)

        val deniedWrite = VaultStorageManager.validateTreeUriSelection(
            uriString = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FMyMark",
            canRead = true,
            canWrite = false,
            probeWriteSucceeded = false
        )
        assertFalse(deniedWrite.allowed)
        assertEquals(VaultStorageManager.RESTRICTED_FOLDER_GUIDANCE, deniedWrite.userMessage)

        val validFolder = VaultStorageManager.validateTreeUriSelection(
            uriString = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FMyMark",
            canRead = true,
            canWrite = true,
            probeWriteSucceeded = true
        )
        assertTrue(validFolder.allowed)
        assertNull(validFolder.userMessage)
    }

    @Test
    fun modelStatusStateMachineReturnsHonestStatesWithoutOfflineMislabeling() {
        val noModel = LlmEngine.resolveModelEngineState(
            hasInstalledChatModel = false,
            isChatModelLoaded = false,
            isWarmingUp = false
        )
        assertEquals(ModelEngineState.NO_MODEL_INSTALLED, noModel)
        assertEquals(
            "No local model yet · Set up in Settings",
            LlmEngine.statusBannerLabel(noModel)
        )

        // Model file exists on disk while engine is still loading -> WARMING_UP, never Offline
        val warmingUp = LlmEngine.resolveModelEngineState(
            hasInstalledChatModel = true,
            isChatModelLoaded = false,
            isWarmingUp = true
        )
        assertEquals(ModelEngineState.WARMING_UP, warmingUp)
        assertEquals("Waking up Mark on-device…", LlmEngine.statusBannerLabel(warmingUp))
        assertFalse(LlmEngine.statusBannerLabel(warmingUp)!!.contains("Offline", ignoreCase = true))

        // Loaded -> READY, clean silent null banner
        val ready = LlmEngine.resolveModelEngineState(
            hasInstalledChatModel = true,
            isChatModelLoaded = true,
            isWarmingUp = false
        )
        assertEquals(ModelEngineState.READY, ready)
        assertNull(LlmEngine.statusBannerLabel(ready))
    }

    @Test
    fun dailyBriefHandlesEmptyUserGreetingPriorityPillsStateHashCacheAndDebounce() = runBlocking {
        val todayIso = "2026-12-25"

        // 1. Brand-new empty user (0 tasks, 0 events, 0 notes) -> calm deadpan greeting, no zero counts
        val emptySnapshot = DailyBriefEngine.buildDeterministicBrief(
            dateIso = todayIso,
            todayTasks = emptyList(),
            todayEvents = emptyList(),
            todayChores = emptyList(),
            todayShift = "Off",
            totalNotesCount = 0,
            totalAllTasksCount = 0,
            totalAllEventsCount = 0
        )
        assertTrue(emptySnapshot.isBrandNewEmptyUser)
        assertTrue(emptySnapshot.priorityPills.isEmpty())
        assertEquals(DailyBriefEngine.BRAND_NEW_USER_GREETING, emptySnapshot.deterministicSummary)
        assertFalse(emptySnapshot.deterministicSummary.contains("0 tasks", ignoreCase = true))
        assertFalse(emptySnapshot.deterministicSummary.contains("0 events", ignoreCase = true))

        // 2. Populated day -> top 1-3 priority pills + crisp factual summary
        val tasks = listOf(
            TaskItem(title = "Pay electricity bill", priority = "urgent"),
            TaskItem(title = "Submit tax forms", priority = "high"),
            TaskItem(title = "Buy coffee beans", priority = "low")
        )
        val events = listOf(
            CalendarEventItem(id = "e1", title = "Dentist", date = todayIso, startTime = "14:00"),
            CalendarEventItem(id = "e2", title = "Dinner", date = todayIso, startTime = "18:30")
        )
        val activeSnapshot = DailyBriefEngine.buildDeterministicBrief(
            dateIso = todayIso,
            todayTasks = tasks,
            todayEvents = events,
            totalNotesCount = 3,
            totalAllTasksCount = tasks.size,
            totalAllEventsCount = events.size,
            is24Hour = false
        )
        assertFalse(activeSnapshot.isBrandNewEmptyUser)
        assertEquals("Priority pills must cap at 3", 3, activeSnapshot.priorityPills.size)
        assertTrue(activeSnapshot.deterministicSummary.contains("2 events"))
        assertTrue(activeSnapshot.deterministicSummary.contains("3 tasks"))

        // 3. State-hash disk cache hit & invalidation on edit
        val cacheFile = File(tempFolder.root, "daily_brief_cache.json")
        val aiSummary = "Busy Friday ahead — handle Pay electricity bill before your 2:00 PM Dentist visit."
        val saved = DailyBriefEngine.saveCachedAiBrief(
            CachedAiDailyBrief(
                dateIso = todayIso,
                stateHash = activeSnapshot.stateHash,
                summary = aiSummary,
                generatedAtMs = 1_700_000_000_000L
            ),
            cacheFile = cacheFile
        )
        assertTrue(saved)

        val loaded = DailyBriefEngine.loadCachedAiBrief(cacheFile)
        assertNotNull(loaded)
        val (hitSummary, isCacheHit) = DailyBriefEngine.resolveInstantBriefSummary(activeSnapshot, loaded)
        assertTrue("Matching state hash must return 0ms cached AI brief", isCacheHit)
        assertEquals(aiSummary, hitSummary)

        // Mutating a task invalidates the state hash -> immediate deterministic brief instead of stale AI text
        val updatedTasks = tasks.mapIndexed { idx, t -> if (idx == 0) t.copy(completed = true) else t }
        val editedSnapshot = DailyBriefEngine.buildDeterministicBrief(
            dateIso = todayIso,
            todayTasks = updatedTasks,
            todayEvents = events,
            totalNotesCount = 3,
            totalAllTasksCount = updatedTasks.size,
            totalAllEventsCount = events.size
        )
        assertNotEquals(activeSnapshot.stateHash, editedSnapshot.stateHash)
        val (missSummary, isHitAfterEdit) = DailyBriefEngine.resolveInstantBriefSummary(editedSnapshot, loaded)
        assertFalse("Changed state hash must invalidate cached AI brief", isHitAfterEdit)
        assertEquals(editedSnapshot.deterministicSummary, missSummary)

        // 4. Debounce coalesces 5 rapid edits into strictly 1 synthesis call
        val synthesizedHashes = CopyOnWriteArrayList<String>()
        val synthesizer = DailyBriefEngine.DebouncedBriefSynthesizer(scope = this, debounceMs = 120L)
        repeat(5) { idx ->
            synthesizer.schedule("hash_$idx") { hash ->
                synthesizedHashes.add(hash)
            }
            delay(20L)
        }
        delay(220L)
        assertEquals("5 rapid edits must coalesce into 1 AI run", listOf("hash_4"), synthesizedHashes)

        // Immediate manual refresh runs without debounce delay
        synthesizer.schedule("hash_manual", immediate = true) { hash ->
            synthesizedHashes.add(hash)
        }
        delay(30L)
        assertEquals(listOf("hash_4", "hash_manual"), synthesizedHashes)
    }

    @Test
    fun preflightChecksEnforceStorageAndMeteredWarningAndUnifiedBundleProgressCombinesModels() {
        // Universal embedding model SSOT alignment
        assertEquals(MarkConfig.UNIVERSAL_EMBED_MODEL, MarkConfig.DEFAULT_EMBED_MODEL)
        assertEquals(MarkConfig.UNIVERSAL_EMBED_MODEL, ModelDownloadConfig.UNIVERSAL_EMBED_FILE_NAME)

        val bundleBytes = 3_930_000_000L + 173_000_000L

        // Insufficient storage (< 4 GB)
        val lowSpace = ModelDownloadManager.evaluateDownloadPreflight(
            requiredBytes = bundleBytes,
            availableBytes = 2_500_000_000L,
            isMeteredNetwork = false,
            allowMeteredOverride = false
        )
        assertTrue(lowSpace is ModelDownloadManager.DownloadPreflightResult.InsufficientStorage)
        val storageMsg = (lowSpace as ModelDownloadManager.DownloadPreflightResult.InsufficientStorage).userMessage
        assertTrue("Storage error must mention current available space", storageMsg.contains("available", ignoreCase = true))

        // Sufficient storage on cellular/metered network -> Wi-Fi warning
        val meteredWarn = ModelDownloadManager.evaluateDownloadPreflight(
            requiredBytes = bundleBytes,
            availableBytes = 12_000_000_000L,
            isMeteredNetwork = true,
            allowMeteredOverride = false
        )
        assertTrue(meteredWarn is ModelDownloadManager.DownloadPreflightResult.MeteredNetworkWarning)
        assertEquals(
            "~3.3 GB download — Wi-Fi recommended",
            (meteredWarn as ModelDownloadManager.DownloadPreflightResult.MeteredNetworkWarning).warningMessage
        )

        // Metered network with "Download anyway" override -> Ready
        val meteredOverride = ModelDownloadManager.evaluateDownloadPreflight(
            requiredBytes = bundleBytes,
            availableBytes = 12_000_000_000L,
            isMeteredNetwork = true,
            allowMeteredOverride = true
        )
        assertTrue(meteredOverride is ModelDownloadManager.DownloadPreflightResult.Ready)

        // Wi-Fi with ample storage -> Ready
        val wifiReady = ModelDownloadManager.evaluateDownloadPreflight(
            requiredBytes = bundleBytes,
            availableBytes = 12_000_000_000L,
            isMeteredNetwork = false,
            allowMeteredOverride = false
        )
        assertTrue(wifiReady is ModelDownloadManager.DownloadPreflightResult.Ready)

        // Unified bundle progress combines Gemma 4 E4B + universal embedding into 1 progress bar
        val chatItem = ModelCatalogItem(
            slot = ModelSlot.DEEP_CHAT,
            repoId = ModelDownloadConfig.CHAT_REPO_ID,
            fileName = ModelDownloadConfig.CHAT_FILE_NAME,
            downloadUrl = ModelDownloadConfig.directChatDownloadUrl(),
            expectedSizeBytes = 3_800_000_000L,
            expectedSha256 = null,
            installedFile = null,
            installedSizeBytes = 0L,
            hasPartialDownload = false,
            partialBytes = 0L
        )
        val embedItem = ModelCatalogItem(
            slot = ModelSlot.EMBEDDING,
            repoId = ModelDownloadConfig.UNIVERSAL_EMBED_REPO_ID,
            fileName = ModelDownloadConfig.UNIVERSAL_EMBED_FILE_NAME,
            downloadUrl = ModelDownloadConfig.directUniversalEmbedDownloadUrl(),
            expectedSizeBytes = 200_000_000L,
            expectedSha256 = null,
            installedFile = null,
            installedSizeBytes = 0L,
            hasPartialDownload = false,
            partialBytes = 0L
        )
        val downloads = mapOf(
            ModelSlot.DEEP_CHAT.id to ModelDownloadStatus.Downloading(
                downloadedBytes = 1_900_000_000L,
                totalBytes = 3_800_000_000L,
                speedBytesPerSec = 10_000_000L
            ),
            ModelSlot.EMBEDDING.id to ModelDownloadStatus.Completed(
                fileName = embedItem.fileName,
                sizeBytes = 200_000_000L
            )
        )
        val unified = ModelDownloadManager.computeUnifiedBundleState(
            catalog = listOf(chatItem, embedItem),
            downloads = downloads
        )
        assertTrue(unified.isActive)
        assertFalse(unified.allInstalled)
        assertEquals(4_000_000_000L, unified.totalExpectedBytes)
        assertEquals(2_100_000_000L, unified.completedBytes)
        assertEquals(0.525f, unified.progressFraction, 0.001f)
    }
}

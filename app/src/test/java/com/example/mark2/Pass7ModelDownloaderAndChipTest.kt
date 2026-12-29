package com.example.mark2

import com.example.mark2.llm.ChipVendor
import com.example.mark2.llm.DeviceChipDetector
import com.example.mark2.llm.DeviceHardwareSnapshot
import com.example.mark2.llm.EmbeddingTier
import com.example.mark2.llm.HfRepoFile
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.LocalModelSlotKind
import com.example.mark2.llm.ModelDownloadManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Pass7ModelDownloaderAndChipTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun classifyDetectsQualcommTensorMediaTekExynosAndTabletVsPhoneTier() {
        val sm8850Tablet = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "SM8850",
                socManufacturer = "QTI",
                hardware = "qcom",
                board = "sun",
                deviceModel = "SM-X920",
                totalRamBytes = 12L * 1024L * 1024L * 1024L,
                isTablet = true,
                bundledNpuRuntimes = setOf(ChipVendor.QUALCOMM)
            )
        )
        assertEquals(ChipVendor.QUALCOMM, sm8850Tablet.vendor)
        assertEquals("SM8850", sm8850Tablet.canonicalChipCode)
        assertTrue(sm8850Tablet.hasMatchingNpuRuntime)
        assertEquals(EmbeddingTier.MULTIMODAL_740M, sm8850Tablet.recommendedEmbedTier)

        val sm8750Phone = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "SM8750-AB",
                socManufacturer = "Qualcomm",
                hardware = "qcom",
                board = "kalama",
                deviceModel = "SM-S938U",
                totalRamBytes = 12L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = setOf(ChipVendor.QUALCOMM)
            )
        )
        assertEquals(ChipVendor.QUALCOMM, sm8750Phone.vendor)
        assertEquals("SM8750", sm8750Phone.canonicalChipCode)
        assertEquals(EmbeddingTier.TEXT_270M, sm8750Phone.recommendedEmbedTier)

        val sm8650Phone = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "SM8650-AC",
                socManufacturer = "QTI",
                hardware = "qcom",
                board = "pineapple",
                deviceModel = "SM-S928U",
                totalRamBytes = 12L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = setOf(ChipVendor.QUALCOMM)
            )
        )
        assertEquals(ChipVendor.QUALCOMM, sm8650Phone.vendor)
        assertEquals("SM8650", sm8650Phone.canonicalChipCode)

        val sm8550Phone = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "SM8550",
                socManufacturer = "QTI",
                hardware = "qcom",
                board = "kalama",
                deviceModel = "SM-S918U",
                totalRamBytes = 8L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = setOf(ChipVendor.QUALCOMM)
            )
        )
        assertEquals(ChipVendor.QUALCOMM, sm8550Phone.vendor)
        assertEquals("SM8550", sm8550Phone.canonicalChipCode)

        val tensorG5 = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "Tensor G5",
                socManufacturer = "Google",
                hardware = "laguna",
                board = "laguna",
                deviceModel = "Pixel 10 Pro",
                totalRamBytes = 16L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = setOf(ChipVendor.QUALCOMM)
            )
        )
        assertEquals(ChipVendor.GOOGLE_TENSOR, tensorG5.vendor)
        assertEquals("Tensor_G5", tensorG5.canonicalChipCode)
        assertFalse(tensorG5.hasMatchingNpuRuntime)

        val tensorG6ByCodename = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "",
                socManufacturer = "Google",
                hardware = "malibu",
                board = "malibu",
                deviceModel = "Pixel 11",
                totalRamBytes = 16L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = emptySet()
            )
        )
        assertEquals(ChipVendor.GOOGLE_TENSOR, tensorG6ByCodename.vendor)
        assertEquals("Tensor_G6", tensorG6ByCodename.canonicalChipCode)

        val mediatek9400 = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "MT6991",
                socManufacturer = "MediaTek",
                hardware = "mt6991",
                board = "k6991v1",
                deviceModel = "Find X8",
                totalRamBytes = 12L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = setOf(ChipVendor.QUALCOMM)
            )
        )
        assertEquals(ChipVendor.MEDIATEK, mediatek9400.vendor)
        assertEquals("MT6991", mediatek9400.canonicalChipCode)

        val mediatek9500 = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "MT6993",
                socManufacturer = "MediaTek",
                hardware = "mt6993",
                board = "mt6993",
                deviceModel = "Phone",
                totalRamBytes = 16L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = emptySet()
            )
        )
        assertEquals(ChipVendor.MEDIATEK, mediatek9500.vendor)
        assertEquals("MT6993", mediatek9500.canonicalChipCode)

        val exynos = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "S5E9945",
                socManufacturer = "Samsung",
                hardware = "s5e9945",
                board = "s5e9945",
                deviceModel = "Galaxy S24",
                totalRamBytes = 8L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = emptySet()
            )
        )
        assertEquals(ChipVendor.SAMSUNG_EXYNOS, exynos.vendor)

        val generic = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "",
                socManufacturer = "",
                hardware = "ranchu",
                board = "goldfish_x86_64",
                deviceModel = "sdk_gphone64_x86_64",
                totalRamBytes = 4L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = emptySet()
            )
        )
        assertEquals(ChipVendor.OTHER, generic.vendor)
        assertEquals(EmbeddingTier.TEXT_270M, generic.recommendedEmbedTier)
    }

    @Test
    fun selectEmbeddingVariantMatchesExactNpuWhenBundledAndFallsBackSafelyOtherwise() {
        val repo740Files = listOf(
            HfRepoFile("embeddinggemma-2-740m-web.litertlm", 550_000_000L),
            HfRepoFile("embeddinggemma-2-740m.litertlm", 600_000_000L, "a".repeat(64)),
            HfRepoFile("embeddinggemma-2-740m_Qualcomm_SM8850.litertlm", 620_000_000L, "b".repeat(64)),
            HfRepoFile("embeddinggemma-2-740m_Google_Tensor_G5.litertlm", 610_000_000L, "c".repeat(64))
        )

        val sm8850 = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "SM8850",
                socManufacturer = "QTI",
                hardware = "qcom",
                board = "sun",
                deviceModel = "SM-X920",
                totalRamBytes = 12L * 1024L * 1024L * 1024L,
                isTablet = true,
                bundledNpuRuntimes = setOf(ChipVendor.QUALCOMM)
            )
        )
        val sm8850Sel = DeviceChipDetector.selectEmbeddingVariant(sm8850, EmbeddingTier.MULTIMODAL_740M, repo740Files)
        assertEquals("embeddinggemma-2-740m_Qualcomm_SM8850.litertlm", sm8850Sel.fileName)
        assertTrue(sm8850Sel.usesNpu)
        assertTrue(sm8850Sel.isChipSpecific)
        assertFalse(sm8850Sel.availableFiles.any { it.path.contains("-web") })

        // SM8550 is Qualcomm, but SM8550 is not in repo740Files -> must pick universal, never SM8850
        val sm8550 = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "SM8550",
                socManufacturer = "QTI",
                hardware = "qcom",
                board = "kalama",
                deviceModel = "SM-S918U",
                totalRamBytes = 8L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = setOf(ChipVendor.QUALCOMM)
            )
        )
        val sm8550Sel = DeviceChipDetector.selectEmbeddingVariant(sm8550, EmbeddingTier.MULTIMODAL_740M, repo740Files)
        assertEquals("embeddinggemma-2-740m.litertlm", sm8550Sel.fileName)
        assertFalse(sm8550Sel.usesNpu)
        assertFalse(sm8550Sel.isChipSpecific)

        // Tensor G5 when only Qualcomm NPU runtime is bundled -> must fall back to universal CPU/GPU
        val tensorWithoutRuntime = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "Tensor G5",
                socManufacturer = "Google",
                hardware = "laguna",
                board = "laguna",
                deviceModel = "Pixel 10",
                totalRamBytes = 12L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = setOf(ChipVendor.QUALCOMM)
            )
        )
        val tensorFallback = DeviceChipDetector.selectEmbeddingVariant(
            tensorWithoutRuntime,
            EmbeddingTier.MULTIMODAL_740M,
            repo740Files
        )
        assertEquals("embeddinggemma-2-740m.litertlm", tensorFallback.fileName)
        assertFalse(tensorFallback.usesNpu)

        // Tensor G5 when Tensor NPU runtime IS bundled -> selects _Google_Tensor_G5.litertlm
        val tensorWithRuntime = DeviceChipDetector.classify(
            DeviceHardwareSnapshot(
                socModel = "Tensor G5",
                socManufacturer = "Google",
                hardware = "laguna",
                board = "laguna",
                deviceModel = "Pixel 10",
                totalRamBytes = 12L * 1024L * 1024L * 1024L,
                isTablet = false,
                bundledNpuRuntimes = setOf(ChipVendor.GOOGLE_TENSOR)
            )
        )
        val tensorNpu = DeviceChipDetector.selectEmbeddingVariant(
            tensorWithRuntime,
            EmbeddingTier.MULTIMODAL_740M,
            repo740Files
        )
        assertEquals("embeddinggemma-2-740m_Google_Tensor_G5.litertlm", tensorNpu.fileName)
        assertTrue(tensorNpu.usesNpu)
        assertTrue(tensorNpu.isChipSpecific)
    }

    @Test
    fun parseHfTreeJsonPreserves64BitSizesAndFiltersNonAndroidFiles() {
        val sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val json = """
            [
              {
                "type": "directory",
                "path": "nested"
              },
              {
                "type": "file",
                "path": "README.md",
                "size": 4200
              },
              {
                "type": "file",
                "path": "gemma-4-E4B-it-web.litertlm",
                "size": 3930123456,
                "lfs": { "oid": "$sha", "size": 3930123456 }
              },
              {
                "type": "file",
                "path": "sub/ignored.litertlm",
                "size": 1000000
              },
              {
                "type": "file",
                "path": "gemma-4-E4B-it.litertlm",
                "size": 3930123456,
                "lfs": { "oid": "$sha", "size": 3930123456 }
              }
            ]
        """.trimIndent()

        val parsed = ModelDownloadManager.parseHfTreeJson(json)
        assertEquals(1, parsed.size)
        assertEquals("gemma-4-E4B-it.litertlm", parsed.first().path)
        assertEquals(3_930_123_456L, parsed.first().sizeBytes)
        assertEquals(sha, parsed.first().sha256)
    }

    @Test
    fun resolveSafeModelDestinationJailsToModelsDirAndRejectsTraversal() {
        val modelsDir = File(tempFolder.newFolder("Second Brain"), "Models").apply { mkdirs() }

        val valid = ModelDownloadManager.resolveSafeModelDestination(modelsDir, "gemma-4-E4B-it.litertlm")
        assertNotNull(valid)
        assertTrue(valid!!.canonicalFile.toPath().startsWith(modelsDir.canonicalFile.toPath()))

        assertNull(ModelDownloadManager.resolveSafeModelDestination(modelsDir, ""))
        assertNull(ModelDownloadManager.resolveSafeModelDestination(modelsDir, "   "))
        assertNull(ModelDownloadManager.resolveSafeModelDestination(modelsDir, "../escape.litertlm"))
        assertNull(ModelDownloadManager.resolveSafeModelDestination(modelsDir, "sub/escape.litertlm"))
        assertNull(ModelDownloadManager.resolveSafeModelDestination(modelsDir, "/etc/passwd"))
        assertNull(ModelDownloadManager.resolveSafeModelDestination(modelsDir, "not_a_model.bin"))
        assertNull(ModelDownloadManager.resolveSafeModelDestination(modelsDir, "bad\u0000.litertlm"))
    }

    @Test
    fun llmEngineFiltersChatCandidatesAndDetectsNpuEmbeddingFiles() {
        assertTrue(LlmEngine.isChatModelCandidate("gemma-4-E4B-it.litertlm"))
        assertTrue(LlmEngine.isChatModelCandidate("Gemma-4-e2b-it.litertlm"))
        assertFalse(LlmEngine.isChatModelCandidate("gemma-4-E2B-it.litertlm", excludeSubstring = "e2b"))
        assertFalse(LlmEngine.isChatModelCandidate("embeddinggemma-2-740m.litertlm"))
        assertFalse(LlmEngine.isChatModelCandidate("embeddinggemma-2-text-270m.litertlm"))
        assertFalse(LlmEngine.isChatModelCandidate("kokoro_int8_gpu_fp16.litertlm"))
        assertFalse(LlmEngine.isChatModelCandidate("gemma-4-E4B-it.litertlm.part"))

        assertTrue(LlmEngine.shouldPreferNpuForEmbeddingFile("embeddinggemma-2-740m_Qualcomm_SM8850.litertlm"))
        assertTrue(LlmEngine.shouldPreferNpuForEmbeddingFile("embeddinggemma-2-text-270m_Google_Tensor_G5.litertlm"))
        assertTrue(LlmEngine.shouldPreferNpuForEmbeddingFile("embeddinggemma-2-text-270m_MediaTek_MT6991.litertlm"))
        assertFalse(LlmEngine.shouldPreferNpuForEmbeddingFile("embeddinggemma-2-740m.litertlm"))
        assertFalse(LlmEngine.shouldPreferNpuForEmbeddingFile("embeddinggemma-2-text-270m.litertlm"))
    }

    @Test
    fun sanitizeAndClassifyImportedModelFileNamesValidateStrictly() {
        assertEquals(
            "gemma-4-E4B-it.litertlm",
            ModelDownloadManager.sanitizeImportedModelFileName("gemma-4-E4B-it.litertlm")
        )
        assertEquals(
            "My_Custom_Model.litertlm",
            ModelDownloadManager.sanitizeImportedModelFileName("content/Downloads/My Custom Model.litertlm")
        )
        assertNull(ModelDownloadManager.sanitizeImportedModelFileName(null))
        assertNull(ModelDownloadManager.sanitizeImportedModelFileName(""))
        assertNull(ModelDownloadManager.sanitizeImportedModelFileName("../escape.litertlm"))
        assertNull(ModelDownloadManager.sanitizeImportedModelFileName("model.bin"))
        assertNull(ModelDownloadManager.sanitizeImportedModelFileName("model.gguf"))
        assertNull(ModelDownloadManager.sanitizeImportedModelFileName(".litertlm"))

        assertEquals(
            LocalModelSlotKind.CHAT,
            ModelDownloadManager.classifyImportedModelFileName("gemma-4-E4B-it.litertlm")
        )
        assertEquals(
            LocalModelSlotKind.FAST_CHAT,
            ModelDownloadManager.classifyImportedModelFileName("gemma-4-E2B-it.litertlm")
        )
        assertEquals(
            LocalModelSlotKind.EMBEDDING,
            ModelDownloadManager.classifyImportedModelFileName("embeddinggemma-2-text-270m.litertlm")
        )
        assertEquals(
            LocalModelSlotKind.VOICE_TTS,
            ModelDownloadManager.classifyImportedModelFileName("kokoro_int8_gpu_fp16.litertlm")
        )
        assertNull(ModelDownloadManager.classifyImportedModelFileName("notes.md"))
        assertNull(ModelDownloadManager.classifyImportedModelFileName("bad.gguf"))
    }
}

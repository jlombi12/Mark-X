package com.example.mark2.llm

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

enum class ChipVendor {
    QUALCOMM,
    MEDIATEK,
    GOOGLE_TENSOR,
    SAMSUNG_EXYNOS,
    OTHER
}

enum class EmbeddingTier(
    val id: String,
    val label: String,
    val hfRepo: String,
    val universalFallbackFile: String,
    val fallbackSizeBytes: Long
) {
    TEXT_270M(
        id = "270m",
        label = "270M Text (Fast / Phone)",
        hfRepo = "litert-community/embeddinggemma-2-text-270m-litert-lm",
        universalFallbackFile = "embeddinggemma-2-text-270m.litertlm",
        fallbackSizeBytes = 173_000_000L
    ),
    MULTIMODAL_740M(
        id = "740m",
        label = "740M Full (Tablet)",
        hfRepo = "litert-community/embeddinggemma-2-740m-litert-lm",
        universalFallbackFile = "embeddinggemma-2-740m.litertlm",
        fallbackSizeBytes = 600_000_000L
    )
}

data class DeviceHardwareSnapshot(
    val socModel: String,
    val socManufacturer: String,
    val hardware: String,
    val board: String,
    val deviceModel: String,
    val totalRamBytes: Long,
    val isTablet: Boolean,
    val bundledNpuRuntimes: Set<ChipVendor>
)

data class DetectedDeviceChip(
    val vendor: ChipVendor,
    val canonicalChipCode: String,
    val displayName: String,
    val socFileTokens: List<String>,
    val recommendedEmbedTier: EmbeddingTier,
    val isTablet: Boolean,
    val totalRamGb: Int,
    val bundledNpuRuntimes: Set<ChipVendor>
) {
    val hasMatchingNpuRuntime: Boolean
        get() = vendor != ChipVendor.OTHER && vendor in bundledNpuRuntimes
}

data class HfRepoFile(
    val path: String,
    val sizeBytes: Long,
    val sha256: String? = null
)

data class EmbeddingVariantSelection(
    val tier: EmbeddingTier,
    val repoId: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String?,
    val usesNpu: Boolean,
    val isChipSpecific: Boolean,
    val selectionReason: String,
    val availableFiles: List<HfRepoFile>
)

/**
 * Pure SoC / NPU runtime detector that maps Android hardware properties and bundled LiteRT
 * NPU dispatch libraries to the best compatible EmbeddingGemma 2 `.litertlm` build.
 */
object DeviceChipDetector {

    private val QUALCOMM_CODE_REGEX = Regex("""(?:^|[^A-Z0-9])(SM\d{4}|QCS\d{4}|SDM\d{3,4})(?:[^A-Z0-9]|$)""")
    private val MEDIATEK_CODE_REGEX = Regex("""(?:^|[^A-Z0-9])(MT\d{4}[A-Z]?)(?:[^A-Z0-9]|$)""")
    private val TENSOR_GEN_REGEX = Regex("""TENSOR\s*G(\d+)""", RegexOption.IGNORE_CASE)
    private val EXYNOS_CODE_REGEX = Regex("""(?:^|[^A-Z0-9])(EXYNOS\s*\d{4}|S5E\d{4})(?:[^A-Z0-9]|$)""")

    private val QUALCOMM_FRIENDLY_NAMES = mapOf(
        "SM8850" to "Qualcomm Snapdragon 8 Elite Gen 5 (SM8850)",
        "SM8750" to "Qualcomm Snapdragon 8 Elite (SM8750)",
        "SM8650" to "Qualcomm Snapdragon 8 Gen 3 (SM8650)",
        "SM8550" to "Qualcomm Snapdragon 8 Gen 2 (SM8550)",
        "SM8475" to "Qualcomm Snapdragon 8+ Gen 1 (SM8475)",
        "SM8450" to "Qualcomm Snapdragon 8 Gen 1 (SM8450)",
        "SM8735" to "Qualcomm Snapdragon 8s Gen 4 (SM8735)",
        "SM8635" to "Qualcomm Snapdragon 8s Gen 3 (SM8635)"
    )

    private val MEDIATEK_FRIENDLY_NAMES = mapOf(
        "MT6993" to "MediaTek Dimensity 9500 (MT6993)",
        "MT6991" to "MediaTek Dimensity 9400 (MT6991)",
        "MT6989" to "MediaTek Dimensity 9300 (MT6989)",
        "MT6985" to "MediaTek Dimensity 9200 (MT6985)"
    )

    private val CHIP_SPECIFIC_MARKERS = listOf(
        "qualcomm", "mediatek", "tensor", "sm8", "mt6", "npu", "intel"
    )

    fun detect(context: Context): DetectedDeviceChip {
        val appCtx = context.applicationContext
        val am = runCatching {
            appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()
        val memInfo = ActivityManager.MemoryInfo()
        val totalRamBytes = if (am != null) {
            runCatching {
                am.getMemoryInfo(memInfo)
                memInfo.totalMem.coerceAtLeast(0L)
            }.getOrDefault(0L)
        } else 0L

        val isTablet = runCatching {
            appCtx.resources.configuration.smallestScreenWidthDp >= 600
        }.getOrDefault(false) ||
            Build.MODEL.contains("SM-X", ignoreCase = true) ||
            Build.MODEL.contains("Tab", ignoreCase = true)

        val bundledRuntimes = detectBundledNpuRuntimes(appCtx.applicationInfo.nativeLibraryDir)

        val snapshot = DeviceHardwareSnapshot(
            socModel = Build.SOC_MODEL.orEmpty(),
            socManufacturer = Build.SOC_MANUFACTURER.orEmpty(),
            hardware = Build.HARDWARE.orEmpty(),
            board = Build.BOARD.orEmpty(),
            deviceModel = Build.MODEL.orEmpty(),
            totalRamBytes = totalRamBytes,
            isTablet = isTablet,
            bundledNpuRuntimes = bundledRuntimes
        )
        return classify(snapshot)
    }

    internal fun detectBundledNpuRuntimes(nativeLibDir: String?): Set<ChipVendor> {
        if (nativeLibDir.isNullOrBlank()) return emptySet()
        val dir = File(nativeLibDir)
        if (!dir.exists() || !dir.isDirectory) return emptySet()
        val libs = dir.listFiles().orEmpty().map { it.name }
        val result = linkedSetOf<ChipVendor>()
        if (libs.any { it.contains("libLiteRtDispatch_Qualcomm", ignoreCase = true) || it.contains("libQnnHtp", ignoreCase = true) }) {
            result.add(ChipVendor.QUALCOMM)
        }
        if (libs.any { it.contains("libLiteRtDispatch_MediaTek", ignoreCase = true) }) {
            result.add(ChipVendor.MEDIATEK)
        }
        if (libs.any { it.contains("libLiteRtDispatch_GoogleTensor", ignoreCase = true) }) {
            result.add(ChipVendor.GOOGLE_TENSOR)
        }
        return result
    }

    fun classify(snapshot: DeviceHardwareSnapshot): DetectedDeviceChip {
        val rawSoc = snapshot.socModel.trim()
        val rawMfg = snapshot.socManufacturer.trim()
        val rawHw = snapshot.hardware.trim()
        val rawBoard = snapshot.board.trim()
        val combinedUpper = listOf(rawSoc, rawMfg, rawHw, rawBoard)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .uppercase(Locale.US)

        val ramGb = if (snapshot.totalRamBytes > 0L) {
            (snapshot.totalRamBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)).roundToInt().coerceAtLeast(1)
        } else 0

        val recommendedTier = if (snapshot.isTablet) {
            EmbeddingTier.MULTIMODAL_740M
        } else {
            EmbeddingTier.TEXT_270M
        }

        // 1. Qualcomm Snapdragon
        val qcomMatch = QUALCOMM_CODE_REGEX.find(combinedUpper)?.groupValues?.getOrNull(1)
        if (qcomMatch != null || combinedUpper.contains("QTI") || combinedUpper.contains("QUALCOMM")) {
            val code = qcomMatch ?: rawSoc.ifBlank { rawHw }.ifBlank { "Qualcomm" }
            val display = QUALCOMM_FRIENDLY_NAMES[code] ?: "Qualcomm Snapdragon ($code)"
            val tokens = if (qcomMatch != null) {
                listOf("Qualcomm_$code", "qualcomm.$code", code)
            } else {
                listOf("Qualcomm_$code", code).distinct()
            }
            return DetectedDeviceChip(
                vendor = ChipVendor.QUALCOMM,
                canonicalChipCode = code,
                displayName = display,
                socFileTokens = tokens,
                recommendedEmbedTier = recommendedTier,
                isTablet = snapshot.isTablet,
                totalRamGb = ramGb,
                bundledNpuRuntimes = snapshot.bundledNpuRuntimes
            )
        }

        // 2. Google Tensor
        val tensorGen = TENSOR_GEN_REGEX.find(combinedUpper)?.groupValues?.getOrNull(1) ?: when {
            combinedUpper.contains("MALIBU") -> "6"
            combinedUpper.contains("LAGUNA") || combinedUpper.contains("GS501") -> "5"
            combinedUpper.contains("ZUMAPRO") || combinedUpper.contains("GS401") -> "4"
            combinedUpper.contains("ZUMA") || combinedUpper.contains("GS301") -> "3"
            combinedUpper.contains("GS201") -> "2"
            else -> null
        }
        if (tensorGen != null || combinedUpper.contains("TENSOR") || combinedUpper.contains("GOOGLE")) {
            val code = if (tensorGen != null) "Tensor_G$tensorGen" else "Tensor"
            val display = if (tensorGen != null) "Google Tensor G$tensorGen" else "Google Tensor"
            val tokens = if (tensorGen != null) {
                listOf("Google_Tensor_G$tensorGen", "Tensor_G$tensorGen")
            } else {
                listOf("Google_Tensor", "Tensor")
            }
            return DetectedDeviceChip(
                vendor = ChipVendor.GOOGLE_TENSOR,
                canonicalChipCode = code,
                displayName = display,
                socFileTokens = tokens,
                recommendedEmbedTier = recommendedTier,
                isTablet = snapshot.isTablet,
                totalRamGb = ramGb,
                bundledNpuRuntimes = snapshot.bundledNpuRuntimes
            )
        }

        // 3. MediaTek Dimensity
        val mtMatch = MEDIATEK_CODE_REGEX.find(combinedUpper)?.groupValues?.getOrNull(1)
        if (mtMatch != null || combinedUpper.contains("MEDIATEK")) {
            val code = mtMatch ?: rawSoc.ifBlank { rawHw }.ifBlank { "MediaTek" }
            val display = MEDIATEK_FRIENDLY_NAMES[code] ?: "MediaTek ($code)"
            val tokens = if (mtMatch != null) {
                listOf("MediaTek_$code", "mediatek.$code", code)
            } else {
                listOf("MediaTek_$code", code).distinct()
            }
            return DetectedDeviceChip(
                vendor = ChipVendor.MEDIATEK,
                canonicalChipCode = code,
                displayName = display,
                socFileTokens = tokens,
                recommendedEmbedTier = recommendedTier,
                isTablet = snapshot.isTablet,
                totalRamGb = ramGb,
                bundledNpuRuntimes = snapshot.bundledNpuRuntimes
            )
        }

        // 4. Samsung Exynos
        val exynosMatch = EXYNOS_CODE_REGEX.find(combinedUpper)?.groupValues?.getOrNull(1)
        if (exynosMatch != null || combinedUpper.contains("EXYNOS")) {
            val cleanCode = (exynosMatch ?: rawSoc).replace(Regex("""\s+"""), "")
            val display = if (cleanCode.startsWith("EXYNOS", true)) {
                "Samsung ${cleanCode.replaceFirstChar { it.titlecase(Locale.US) }}"
            } else {
                "Samsung Exynos ($cleanCode)"
            }
            return DetectedDeviceChip(
                vendor = ChipVendor.SAMSUNG_EXYNOS,
                canonicalChipCode = cleanCode.ifBlank { "Exynos" },
                displayName = display,
                socFileTokens = emptyList(),
                recommendedEmbedTier = recommendedTier,
                isTablet = snapshot.isTablet,
                totalRamGb = ramGb,
                bundledNpuRuntimes = snapshot.bundledNpuRuntimes
            )
        }

        // 5. Other / Generic / Emulator
        val fallbackLabel = listOf(rawSoc, rawHw, snapshot.deviceModel.trim())
            .firstOrNull { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
            ?: "Generic Android Device"
        return DetectedDeviceChip(
            vendor = ChipVendor.OTHER,
            canonicalChipCode = rawSoc.ifBlank { "GENERIC" },
            displayName = fallbackLabel,
            socFileTokens = emptyList(),
            recommendedEmbedTier = recommendedTier,
            isTablet = snapshot.isTablet,
            totalRamGb = ramGb,
            bundledNpuRuntimes = snapshot.bundledNpuRuntimes
        )
    }

    fun selectEmbeddingVariant(
        chip: DetectedDeviceChip,
        tier: EmbeddingTier = chip.recommendedEmbedTier,
        repoFiles: List<HfRepoFile> = emptyList()
    ): EmbeddingVariantSelection {
        val validFiles = repoFiles.filter { file ->
            val path = file.path
            path.endsWith(".litertlm", ignoreCase = true) &&
                !path.contains("-web", ignoreCase = true) &&
                !path.contains("/") &&
                !path.contains("\\")
        }

        val universalMatch = validFiles.firstOrNull {
            it.path.equals(tier.universalFallbackFile, ignoreCase = true)
        } ?: validFiles.firstOrNull { file ->
            val lower = file.path.lowercase(Locale.US)
            CHIP_SPECIFIC_MARKERS.none { marker -> lower.contains(marker) }
        }

        val chipMatch = if (chip.socFileTokens.isNotEmpty()) {
            chip.socFileTokens.firstNotNullOfOrNull { token ->
                val tokenRegex = Regex(
                    """(?:^|[._-])${Regex.escape(token)}(?:$|[._-])""",
                    RegexOption.IGNORE_CASE
                )
                validFiles.firstOrNull { file -> tokenRegex.containsMatchIn(file.path) }
            }
        } else null

        if (chipMatch != null && chip.hasMatchingNpuRuntime) {
            return EmbeddingVariantSelection(
                tier = tier,
                repoId = tier.hfRepo,
                fileName = chipMatch.path,
                sizeBytes = chipMatch.sizeBytes.takeIf { it > 0L } ?: tier.fallbackSizeBytes,
                sha256 = chipMatch.sha256,
                usesNpu = true,
                isChipSpecific = true,
                selectionReason = "Auto-selected NPU build for ${chip.displayName}",
                availableFiles = validFiles
            )
        }

        if (chipMatch != null && !chip.hasMatchingNpuRuntime) {
            val chosen = universalMatch
            return EmbeddingVariantSelection(
                tier = tier,
                repoId = tier.hfRepo,
                fileName = chosen?.path ?: tier.universalFallbackFile,
                sizeBytes = chosen?.sizeBytes?.takeIf { it > 0L } ?: tier.fallbackSizeBytes,
                sha256 = chosen?.sha256,
                usesNpu = false,
                isChipSpecific = false,
                selectionReason = "Universal CPU/GPU build for ${chip.displayName} (${chip.vendor.name.lowercase(Locale.US)} NPU runtime not bundled)",
                availableFiles = validFiles
            )
        }

        if (universalMatch != null) {
            return EmbeddingVariantSelection(
                tier = tier,
                repoId = tier.hfRepo,
                fileName = universalMatch.path,
                sizeBytes = universalMatch.sizeBytes.takeIf { it > 0L } ?: tier.fallbackSizeBytes,
                sha256 = universalMatch.sha256,
                usesNpu = false,
                isChipSpecific = false,
                selectionReason = "Universal CPU/GPU build for ${chip.displayName}",
                availableFiles = validFiles
            )
        }

        // Offline / pre-fetch deterministic hint
        if (chip.vendor == ChipVendor.QUALCOMM &&
            chip.hasMatchingNpuRuntime &&
            tier == EmbeddingTier.MULTIMODAL_740M &&
            chip.canonicalChipCode == "SM8850"
        ) {
            return EmbeddingVariantSelection(
                tier = tier,
                repoId = tier.hfRepo,
                fileName = "embeddinggemma-2-740m_Qualcomm_SM8850.litertlm",
                sizeBytes = tier.fallbackSizeBytes,
                sha256 = null,
                usesNpu = true,
                isChipSpecific = true,
                selectionReason = "Auto-selected NPU build for ${chip.displayName} (tap refresh online to verify repo files)",
                availableFiles = validFiles
            )
        }

        return EmbeddingVariantSelection(
            tier = tier,
            repoId = tier.hfRepo,
            fileName = tier.universalFallbackFile,
            sizeBytes = tier.fallbackSizeBytes,
            sha256 = null,
            usesNpu = false,
            isChipSpecific = false,
            selectionReason = "Universal CPU/GPU build for ${chip.displayName}",
            availableFiles = validFiles
        )
    }
}

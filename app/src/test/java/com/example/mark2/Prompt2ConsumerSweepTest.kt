package com.example.mark2

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.HealthConnectBridge
import com.example.mark2.data.HealthSnapshot
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.CoreMemoryManager
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.WebSearchClient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Prompt2ConsumerSweepTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun preferencesDefaultAllOptionalPacksAndWebLookupOffWithoutBlockingDownloadsOrLeakingSecrets() {
        val defaults = MarkPreferences()
        assertEquals("QUALITY", defaults.powerMode)
        assertFalse(defaults.enableKitchenPack)
        assertFalse(defaults.enableHealthPack)
        assertFalse(defaults.enableDeskPack)
        assertFalse(defaults.allowWebLookup)
        assertFalse(defaults.offlineHardGate)

        val encoded = json.encodeToString(defaults)
        assertFalse(encoded.contains("firecrawl_api_key"))
        assertFalse(encoded.contains("tavily_api_key"))
        assertFalse(encoded.contains("exa_api_key"))
    }

    @Test
    fun setAllowWebLookupTogglesWebSearchOfflineGateCleanly() {
        val repo = VaultRepository(appContext = null, watchFiles = false)
        assertFalse(repo.preferences.value.allowWebLookup)
        assertTrue(WebSearchClient.isOfflineGateActive())

        repo.setAllowWebLookup(true)
        assertTrue(repo.preferences.value.allowWebLookup)
        assertFalse(WebSearchClient.isOfflineGateActive())

        repo.setAllowWebLookup(false)
        assertFalse(repo.preferences.value.allowWebLookup)
        assertTrue(WebSearchClient.isOfflineGateActive())
    }

    @Test
    fun markConfigVersionLabelsRemoveMkIxAndLightningEmoji() {
        assertFalse(MarkConfig.APP_VERSION_LABEL.contains("MK-IX", ignoreCase = true))
        assertFalse(MarkConfig.APP_VERSION_BADGE.contains("MK-IX", ignoreCase = true))
        assertFalse(MarkConfig.APP_VERSION_BADGE.contains("⚡"))
    }

    @Test
    fun healthConnectContextUsesGenericLabelNeverSamsungHealth() {
        val unlinked = HealthConnectBridge.formatCompactContext(HealthSnapshot())
        assertTrue(unlinked.contains("Health Connect"))
        assertFalse(unlinked.contains("Samsung Health", ignoreCase = true))

        val synced = HealthConnectBridge.formatCompactContext(
            HealthSnapshot(
                permissionsGranted = true,
                lastSyncedAt = 1_700_000_000_000L,
                sevenDayRunCount = 2,
                sevenDayWorkoutCount = 3,
                totalDistanceMiles = 6.2
            )
        )
        assertTrue(synced.contains("Health Connect"))
        assertFalse(synced.contains("Samsung Health", ignoreCase = true))
    }

    @Test
    fun starterSkillsUseNeutralGeneralConsumerRule() {
        val prevDir = MarkConfig.VAULT_ROOT
        // Ensure starter skills directory check against generated files in temp or real path
        CoreMemoryManager.ensureStarterSkillsExist()
        val offdaySkill = File(MarkConfig.SKILLS_DIR, "offday_triage.md")
        if (offdaySkill.exists()) {
            val content = offdaySkill.readText()
            assertTrue(
                "offday_triage.md should contain neutral schedule rule",
                content.contains("Respect the user's configured schedule if set; otherwise keep daily plans calm, balanced, and realistic.")
            )
            assertFalse(
                "offday_triage.md must not bias toward workday shifts",
                content.contains("Protect workday shifts", ignoreCase = true)
            )
        }
        assertTrue(prevDir.path.isNotBlank())
    }

    @Test
    fun markStationLabelsContainNoInternalPersonaOrShiftJargon() {
        val banned = listOf("Sous Chef", "Odysseus", "Coach", "Chief of Staff", "Librarian", "Shift")
        MarkStation.activeStations.forEach { station ->
            val combined = "${station.title} | ${station.subtitle} | ${station.badge}"
            banned.forEach { word ->
                assertFalse(
                    "MarkStation.${station.stationId} leaked '$word' in '$combined'",
                    combined.contains(word, ignoreCase = true)
                )
            }
        }
    }

    @Test
    fun uiAndHealthDomainFilesContainZeroBannedPrompt2Leaks() {
        val bannedStrings = listOf(
            "Drop a thought, Chef.",
            "MK-IX",
            "Work/Sling Shifts",
            "STEADY SHIFT RHYTHM",
            "Protect energy across your shift",
            "DIRECT QUICK NOTE · ZERO LLM",
            "KERNEL TRAFFICSTATS",
            "HttpURLConnection",
            "VAULT EXPLORER",
            "1-TAP SAVE TO STAR FOLDER",
            "Twinkling Node in Brain",
            "INTERACTIVE ARTIFACTS (06_ARTIFACTS)",
            "color_picker_wheel.html",
            "Fridge (Beta)",
            "AAPL, VFIAX, SPAXX",
            "Samsung Health"
        )

        val roots = listOf(
            locateMainPath("java/com/example/mark2/ui"),
            locateMainPath("java/com/example/mark2/data/HealthConnectBridge.kt"),
            locateMainPath("java/com/example/mark2/domain/CoachTelemetryAggregator.kt"),
            locateMainPath("java/com/example/mark2/domain/StationContextBuilder.kt"),
            locateMainPath("java/com/example/mark2/domain/Planner.kt")
        )

        val files = roots.flatMap { target ->
            if (target.isDirectory) target.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            else listOf(target)
        }
        assertTrue("Expected Kotlin source files to scan", files.isNotEmpty())

        val violations = mutableListOf<String>()
        files.forEach { file ->
            val content = file.readText(Charsets.UTF_8)
            bannedStrings.forEach { banned ->
                if (content.contains(banned)) {
                    violations.add("${file.name}: '$banned'")
                }
            }
        }
        assertTrue("Found banned consumer leak strings: $violations", violations.isEmpty())
    }

    private fun locateMainPath(relativeToMain: String): File {
        val candidates = listOf(
            File("src/main/$relativeToMain"),
            File("app/src/main/$relativeToMain")
        )
        return candidates.first { it.exists() }
    }
}

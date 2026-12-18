package com.example.mark2

import com.example.mark2.core.MarkSecretStore
import com.example.mark2.data.DeskPillar
import com.example.mark2.data.OnboardingIntakeSubmission
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.SchedulePhaseResolver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Pass5OnboardingAndIntakeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun freshEmptyVaultTriggersOnboardingAndPopulatedUpgradeSilentlyMarksCompleted() = runBlocking {
        val stateDir = File(tempFolder.root, "10_System/state").apply { mkdirs() }
        val freshUiStateFile = File(stateDir, "workspace_ui_state_fresh.json")
        val allOffSchedule = mapOf(
            "Mon" to "Off", "Tue" to "Off", "Wed" to "Off",
            "Thu" to "Off", "Fri" to "Off", "Sat" to "Off", "Sun" to "Off"
        )

        // 1. Fresh empty vault with onboardingCompleted == false triggers onboarding
        val freshDecision = VaultRepository.resolveOnboardingAutoTrigger(
            uiStateFile = freshUiStateFile,
            tasks = emptyList(),
            workSchedule = allOffSchedule,
            scheduleOverrides = emptyMap(),
            deskPillars = emptyList()
        )
        assertTrue("Fresh empty vault must auto-show onboarding", freshDecision.shouldShowOnboarding)
        assertFalse("Fresh vault must not silently mark completed", freshDecision.silentlyMarkedCompleted)
        assertFalse(freshDecision.onboardingCompletedPersisted)

        // 2. Completing or skipping persists onboardingCompleted = true and prevents re-trigger
        val completedState = VaultRepository.markOnboardingCompletedInFile(freshUiStateFile)
        assertTrue(completedState.onboardingCompleted)

        val reloadedState = VaultRepository.loadWorkspaceUiStateFromFile(freshUiStateFile)
        assertTrue("onboardingCompleted must persist to workspace_ui_state.json", reloadedState.onboardingCompleted)

        val secondCheck = VaultRepository.resolveOnboardingAutoTrigger(
            uiStateFile = freshUiStateFile,
            tasks = emptyList(),
            workSchedule = allOffSchedule,
            scheduleOverrides = emptyMap(),
            deskPillars = emptyList()
        )
        assertFalse("Completed vault must not auto-show onboarding again", secondCheck.shouldShowOnboarding)
        assertTrue(secondCheck.onboardingCompletedPersisted)

        // 3. Populated existing vault (tasks, work shifts, or desk pillars) upgrading without flag
        //    must NOT auto-trigger onboarding and must silently mark onboardingCompleted = true
        val populatedTaskStateFile = File(stateDir, "workspace_ui_state_tasks.json")
        populatedTaskStateFile.writeText(
            """
            {
              "schema_version": 1,
              "updated_at": 1700000000000,
              "data": {
                "page_list_view": { "HEALTH": true }
              }
            }
            """.trimIndent()
        )
        val taskUpgradeDecision = VaultRepository.resolveOnboardingAutoTrigger(
            uiStateFile = populatedTaskStateFile,
            tasks = listOf(TaskItem(title = "Existing task")),
            workSchedule = allOffSchedule,
            deskPillars = emptyList()
        )
        assertFalse("Populated vault with tasks must not trigger onboarding", taskUpgradeDecision.shouldShowOnboarding)
        assertTrue("Populated vault must silently mark onboardingCompleted = true", taskUpgradeDecision.silentlyMarkedCompleted)
        val persistedAfterUpgrade = VaultRepository.loadWorkspaceUiStateFromFile(populatedTaskStateFile)
        assertTrue(persistedAfterUpgrade.onboardingCompleted)
        assertTrue("Existing workspace preferences must be preserved", persistedAfterUpgrade.isPageListView("HEALTH"))

        // Also verify populated work schedule and populated desk pillars block auto-trigger
        val scheduleUpgradeFile = File(stateDir, "workspace_ui_state_schedule.json")
        val scheduleUpgrade = VaultRepository.resolveOnboardingAutoTrigger(
            uiStateFile = scheduleUpgradeFile,
            tasks = emptyList(),
            workSchedule = allOffSchedule + ("Mon" to "9:00 AM - 5:00 PM"),
            deskPillars = emptyList()
        )
        assertFalse("Populated vault with work shifts must not trigger onboarding", scheduleUpgrade.shouldShowOnboarding)
        assertTrue(scheduleUpgrade.silentlyMarkedCompleted)

        val pillarUpgradeFile = File(stateDir, "workspace_ui_state_pillars.json")
        val pillarUpgrade = VaultRepository.resolveOnboardingAutoTrigger(
            uiStateFile = pillarUpgradeFile,
            tasks = emptyList(),
            workSchedule = allOffSchedule,
            deskPillars = listOf(DeskPillar(id = "p1", title = "Career", subtitle = "Focus", accentKey = "violet"))
        )
        assertFalse("Populated vault with desk pillars must not trigger onboarding", pillarUpgrade.shouldShowOnboarding)
        assertTrue(pillarUpgrade.silentlyMarkedCompleted)
    }

    @Test
    fun onboardingIntakeWritesWorkScheduleAndMarkSecretStoreWithZeroSecretsInPreferencesJson() = runBlocking {
        val vaultRoot = tempFolder.newFolder("Second Brain")
        val stateDir = File(vaultRoot, "10_System/state").apply { mkdirs() }
        val scheduleFile = File(vaultRoot, "Work_Schedule.md")
        val preferencesFile = File(vaultRoot, "mark_preferences.json")
        val uiStateFile = File(stateDir, "workspace_ui_state.json")

        // Seed an existing override to verify weekly schedule intake preserves overrides cleanly
        scheduleFile.writeText(
            """
            # Work Schedule

            - Monday: Off

            ## Overrides
            - 2026-12-25: Off
            """.trimIndent() + "\n"
        )

        val firecrawlSecret = "fc-onboarding-test-secret-001"
        val tavilySecret = "tvly-onboarding-test-secret-002"
        val exaSecret = "exa-onboarding-test-secret-003"

        val submission = OnboardingIntakeSubmission(
            weeklySchedule = mapOf(
                "Mon" to "9:00 AM - 5:00 PM",
                "Tue" to "9:00 AM - 5:00 PM",
                "Wed" to "9:00 AM - 5:00 PM",
                "Thu" to "9:00 AM - 5:00 PM",
                "Fri" to "Off",
                "Sat" to "Off",
                "Sun" to "Off"
            ),
            firecrawlApiKey = firecrawlSecret,
            tavilyApiKey = tavilySecret,
            exaApiKey = exaSecret,
            preferredGroceryStore = "Trader Joe's"
        )

        try {
            VaultRepository.applyOnboardingIntakeToFiles(
                submission = submission,
                scheduleFile = scheduleFile,
                preferencesFile = preferencesFile,
                uiStateFile = uiStateFile,
                persistSecrets = { fc, tv, ex ->
                    MarkSecretStore.updateInMemoryFallback(fc, tv, ex)
                }
            )

            // 1. Verify Work_Schedule.md content, round-trip parsing, shift window validity, and preserved overrides
            assertTrue("Work_Schedule.md must exist", scheduleFile.exists())
            val scheduleText = scheduleFile.readText(Charsets.UTF_8)
            val parsedSchedule = VaultRepository.parseWeeklyWorkScheduleMarkdown(scheduleText)
            assertEquals("9:00 AM - 5:00 PM", parsedSchedule["Mon"])
            assertEquals("9:00 AM - 5:00 PM", parsedSchedule["Thu"])
            assertEquals("Off", parsedSchedule["Fri"])
            assertEquals("Off", parsedSchedule["Sun"])
            assertNotNull(
                "Written shift format must parse cleanly with SchedulePhaseResolver",
                SchedulePhaseResolver.parseShiftWindow(parsedSchedule["Mon"])
            )
            assertTrue("Existing ## Overrides must be preserved", scheduleText.contains("- 2026-12-25: Off"))

            // 2. Verify secrets routed to MarkSecretStore
            val storedKeys = MarkSecretStore.searchKeys.value
            assertEquals(firecrawlSecret, storedKeys.firecrawl)
            assertEquals(tavilySecret, storedKeys.tavily)
            assertEquals(exaSecret, storedKeys.exa)

            // 3. Verify ZERO secrets written to mark_preferences.json (while grocery store preference IS saved)
            assertTrue("mark_preferences.json must exist", preferencesFile.exists())
            val prefsRaw = preferencesFile.readText(Charsets.UTF_8)
            assertTrue("Preferred grocery store should be persisted", prefsRaw.contains("Trader Joe's"))
            assertFalse("Firecrawl secret must NEVER appear in mark_preferences.json", prefsRaw.contains(firecrawlSecret))
            assertFalse("Tavily secret must NEVER appear in mark_preferences.json", prefsRaw.contains(tavilySecret))
            assertFalse("Exa secret must NEVER appear in mark_preferences.json", prefsRaw.contains(exaSecret))
            assertFalse(prefsRaw.contains("firecrawl_api_key"))
            assertFalse(prefsRaw.contains("tavily_api_key"))
            assertFalse(prefsRaw.contains("exa_api_key"))

            // 4. Verify onboarding completion flag persisted
            val uiState = VaultRepository.loadWorkspaceUiStateFromFile(uiStateFile)
            assertTrue(uiState.onboardingCompleted)
        } finally {
            // Reset shared in-memory secret state for test isolation
            MarkSecretStore.updateInMemoryFallback("", "", "")
        }
    }
}

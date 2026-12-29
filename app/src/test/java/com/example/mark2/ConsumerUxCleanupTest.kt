package com.example.mark2

import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.VaultRepository
import com.example.mark2.ui.dashboard.MarkWorkspacePage
import com.example.mark2.ui.dashboard.WalkthroughScripts
import com.example.mark2.ui.dashboard.computeTodayOverviewVisibility
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsumerUxCleanupTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun markPreferencesDefaultsToQualityAndAllPacksOffWithZeroSecrets() {
        val defaults = MarkPreferences()
        assertEquals("QUALITY", defaults.powerMode)
        assertFalse(defaults.enableKitchenPack)
        assertFalse(defaults.enableHealthPack)
        assertFalse(defaults.enableDeskPack)
        assertFalse(defaults.allowWebLookup)
        assertFalse(defaults.offlineHardGate)
        assertTrue(defaults.showTodayBriefings)

        val repoDefaults = VaultRepository.buildDefaultPreferences("embeddinggemma-2-text-270m.litertlm")
        assertEquals("QUALITY", repoDefaults.powerMode)
        assertFalse(repoDefaults.enableKitchenPack)
        assertFalse(repoDefaults.enableHealthPack)
        assertFalse(repoDefaults.enableDeskPack)
        assertFalse(repoDefaults.allowWebLookup)

        val customized = defaults.copy(
            enableKitchenPack = false,
            enableHealthPack = true,
            enableDeskPack = false,
            allowWebLookup = true,
            showTodayBriefings = false
        )
        val encoded = json.encodeToString(customized)
        assertFalse(encoded.contains("firecrawl_api_key"))
        assertFalse(encoded.contains("tavily_api_key"))
        assertFalse(encoded.contains("exa_api_key"))

        val decoded = json.decodeFromString<MarkPreferences>(encoded)
        assertEquals(customized, decoded)

        // Legacy JSON missing new consumer fields decodes with clean OFF defaults
        val legacyDecoded = json.decodeFromString<MarkPreferences>("""{"power_mode":"QUALITY"}""")
        assertFalse(legacyDecoded.enableKitchenPack)
        assertFalse(legacyDecoded.enableHealthPack)
        assertFalse(legacyDecoded.enableDeskPack)
        assertFalse(legacyDecoded.allowWebLookup)
        assertTrue(legacyDecoded.showTodayBriefings)
    }

    @Test
    fun enabledPagerPagesAlwaysIncludesTodayAcrossAllPackCombinations() {
        val booleans = listOf(false, true)
        for (kitchen in booleans) {
            for (health in booleans) {
                for (desk in booleans) {
                    val pages = MarkWorkspacePage.enabledPagerPages(
                        kitchenEnabled = kitchen,
                        healthEnabled = health,
                        deskEnabled = desk
                    )
                    assertTrue("TODAY must always remain enabled", MarkWorkspacePage.TODAY in pages)
                    assertEquals(kitchen, MarkWorkspacePage.KITCHEN in pages)
                    assertEquals(health, MarkWorkspacePage.HEALTH in pages)
                    assertEquals(desk, MarkWorkspacePage.THE_DESK in pages)
                }
            }
        }
        assertEquals(
            listOf(MarkWorkspacePage.TODAY),
            MarkWorkspacePage.enabledPagerPages(false, false, false)
        )
        assertEquals(
            listOf(
                MarkWorkspacePage.KITCHEN,
                MarkWorkspacePage.TODAY,
                MarkWorkspacePage.HEALTH,
                MarkWorkspacePage.THE_DESK
            ),
            MarkWorkspacePage.enabledPagerPages(true, true, true)
        )
    }

    @Test
    fun todayOverviewVisibilityEliminatesEmptyCardsAndGatingRulesHold() {
        // Brand-new empty user on an off day -> calm empty state, zero dead cards
        val brandNew = computeTodayOverviewVisibility(
            briefingsEnabledInSettings = true,
            twoWayCalendarLinked = false,
            activeBriefingOrCountdownCount = 0,
            habitCount = 0,
            actionItemCount = 0,
            todayEventCount = 0,
            isTodayOffDay = true,
            openMealCount = 0,
            upcomingRadarCount = 0,
            showGroceriesTile = false,
            tomorrowEventCount = 0,
            tomorrowTaskCount = 0,
            tomorrowChoreCount = 0,
            isTomorrowOffDay = true
        )
        assertFalse(brandNew.showBriefingsSection)
        assertFalse(brandNew.showHabitsSection)
        assertFalse(brandNew.showActionsSection)
        assertFalse(brandNew.showScheduleTile)
        assertFalse(brandNew.showMealsTile)
        assertFalse(brandNew.showRadarTile)
        assertFalse(brandNew.showGroceriesTile)
        assertFalse(brandNew.showTomorrowCard)
        assertTrue(brandNew.showCalmEmptyState)

        // Briefings hidden when calendar is unlinked even if briefings exist
        val unlinked = brandNew.copy()
        assertFalse(
            computeTodayOverviewVisibility(
                briefingsEnabledInSettings = true,
                twoWayCalendarLinked = false,
                activeBriefingOrCountdownCount = 2,
                habitCount = 0,
                actionItemCount = 0,
                todayEventCount = 0,
                isTodayOffDay = true,
                openMealCount = 0,
                upcomingRadarCount = 0,
                showGroceriesTile = false,
                tomorrowEventCount = 0,
                tomorrowTaskCount = 0,
                tomorrowChoreCount = 0,
                isTomorrowOffDay = true
            ).showBriefingsSection
        )
        assertFalse(unlinked.showBriefingsSection)

        // Briefings hidden when disabled in Settings even if calendar linked and items exist
        assertFalse(
            computeTodayOverviewVisibility(
                briefingsEnabledInSettings = false,
                twoWayCalendarLinked = true,
                activeBriefingOrCountdownCount = 3,
                habitCount = 0,
                actionItemCount = 0,
                todayEventCount = 0,
                isTodayOffDay = true,
                openMealCount = 0,
                upcomingRadarCount = 0,
                showGroceriesTile = false,
                tomorrowEventCount = 0,
                tomorrowTaskCount = 0,
                tomorrowChoreCount = 0,
                isTomorrowOffDay = true
            ).showBriefingsSection
        )

        // Briefings shown only when enabled + calendar linked + non-empty
        val activeAll = computeTodayOverviewVisibility(
            briefingsEnabledInSettings = true,
            twoWayCalendarLinked = true,
            activeBriefingOrCountdownCount = 1,
            habitCount = 1,
            actionItemCount = 1,
            todayEventCount = 1,
            isTodayOffDay = true,
            openMealCount = 1,
            upcomingRadarCount = 1,
            showGroceriesTile = true,
            tomorrowEventCount = 1,
            tomorrowTaskCount = 0,
            tomorrowChoreCount = 0,
            isTomorrowOffDay = true
        )
        assertTrue(activeAll.showBriefingsSection)
        assertTrue(activeAll.showHabitsSection)
        assertTrue(activeAll.showActionsSection)
        assertTrue(activeAll.showScheduleTile)
        assertTrue(activeAll.showMealsTile)
        assertFalse("Horizon Radar moved from Today into Week Ahead", activeAll.showRadarTile)
        assertTrue(activeAll.showGroceriesTile)
        assertTrue(activeAll.showTomorrowCard)
        assertFalse(activeAll.showCalmEmptyState)

        // Radar milestones alone should not prevent Today's calm empty state
        val radarOnly = computeTodayOverviewVisibility(
            briefingsEnabledInSettings = true,
            twoWayCalendarLinked = false,
            activeBriefingOrCountdownCount = 0,
            habitCount = 0,
            actionItemCount = 0,
            todayEventCount = 0,
            isTodayOffDay = true,
            openMealCount = 0,
            upcomingRadarCount = 2,
            showGroceriesTile = false,
            tomorrowEventCount = 0,
            tomorrowTaskCount = 0,
            tomorrowChoreCount = 0,
            isTomorrowOffDay = true
        )
        assertFalse(radarOnly.showRadarTile)
        assertTrue(radarOnly.showCalmEmptyState)
    }

    @Test
    fun walkthroughScriptsUsePlainEnglishWithZeroAiJargon() {
        val bannedWords = Regex(
            """\b(llm|prompt|inference|weights|agent|rag|token|tokens|embedding|embeddings)\b""",
            RegexOption.IGNORE_CASE
        )
        val pages = listOf("TODAY", "KITCHEN", "HEALTH", "THE_DESK")
        pages.forEach { page ->
            val steps = WalkthroughScripts.stepsForPage(page)
            assertTrue("Expected walkthrough steps for $page", steps.isNotEmpty())
            steps.forEach { step ->
                assertFalse(
                    "Found banned AI jargon in $page title '${step.title}'",
                    bannedWords.containsMatchIn(step.title)
                )
                assertFalse(
                    "Found banned AI jargon in $page body '${step.body}'",
                    bannedWords.containsMatchIn(step.body)
                )
            }
        }
        val todaySteps = WalkthroughScripts.stepsForPage("TODAY")
        val bannedPersonas = listOf("Chief of Staff", "Sous Chef", "Odysseus", "Coach", "Librarian")
        bannedPersonas.forEach { persona ->
            assertFalse(
                "Walkthrough copy must not leak persona '$persona'",
                todaySteps.first().body.contains(persona, ignoreCase = true)
            )
        }
        assertTrue(todaySteps.last().body.contains("receipt", ignoreCase = true))
    }
}

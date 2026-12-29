package com.example.mark2

import androidx.compose.ui.graphics.Color
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.MarkStation
import com.example.mark2.ui.components.GlobalAddAction
import com.example.mark2.ui.dashboard.CLEAN_OFFLINE_TODAY_NOTE
import com.example.mark2.ui.dashboard.computeBottomNavScrubPosition
import com.example.mark2.ui.dashboard.computeBottomNavSnapIndex
import com.example.mark2.ui.dashboard.computeTodayPaneParallaxState
import com.example.mark2.ui.dashboard.decomposePagerPosition
import com.example.mark2.ui.dashboard.sanitizeTodayBriefingSubtitle
import com.example.mark2.ui.dashboard.sanitizeTomorrowBriefingSubtitle
import com.example.mark2.ui.theme.DarkMarkColors
import com.example.mark2.ui.theme.LightMarkColors
import com.example.mark2.ui.theme.MarkGlyphStyle
import com.example.mark2.ui.theme.MarkHazeLayers
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.MarkMotionTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Pass5LiquidGlassThemeTest {

    @Test
    fun darkMarkColorsUseObsidianBurntOrangeAndWarmCreamTokens() {
        assertTrue(DarkMarkColors.isDark)
        assertEquals(Color(0xFF111318), DarkMarkColors.skyTop)
        assertEquals(Color(0xFF090A0D), DarkMarkColors.skyBottom)
        assertEquals(Color(0xFF0C0D0F), DarkMarkColors.drawerBg)
        assertEquals(Color(0xFF232323), DarkMarkColors.glassCardElevated)
        assertEquals(Color(0xFFDF4716), DarkMarkColors.accentPrimary)
        assertEquals(Color(0xFFF65E1D), DarkMarkColors.accentPrimaryBright)
        assertEquals(Color(0xFFE9E2CF), DarkMarkColors.inkPrimary)
        assertEquals(Color(0xFF10094D), DarkMarkColors.opticalNavy)
        assertEquals(Color(0xFF00FFFF), DarkMarkColors.opticalCyan)

        // Ensure legacy violet primary/accent tokens are completely replaced
        assertFalse(DarkMarkColors.accentPrimary == Color(0xFFC084FC))
        assertFalse(DarkMarkColors.accentViolet == Color(0xFFC084FC))
        assertFalse(DarkMarkColors.skyTop == Color(0xFF231344))
    }

    @Test
    fun lightMarkColorsUseWarmAlabasterAndMatteCharcoalTokens() {
        assertFalse(LightMarkColors.isDark)
        assertEquals(Color(0xFFF7F4EF), LightMarkColors.skyTop)
        assertEquals(Color(0xFFEFEAE2), LightMarkColors.skyBottom)
        assertEquals(Color(0xFF141518), LightMarkColors.inkPrimary)
        assertEquals(Color(0xFFDF4716), LightMarkColors.accentPrimary)
        assertEquals(Color(0xFFF65E1D), LightMarkColors.accentPrimaryBright)
        assertEquals(Color(0xFF10094D), LightMarkColors.opticalNavy)
        assertEquals(Color(0xFF00FFFF), LightMarkColors.opticalCyan)

        // Ensure legacy peach-sandstone tokens are replaced
        assertFalse(LightMarkColors.skyTop == Color(0xFFF4ECE6))
        assertFalse(LightMarkColors.skyBottom == Color(0xFFE1CEC2))
        assertFalse(LightMarkColors.accentPrimary == Color(0xFFE05A47))
    }

    @Test
    fun motionHelpersRespectReducedMotionAndPreserveDropletPhysics() {
        assertEquals(0.968f, MarkMotionTokens.resolveTactileTargetScale(isPressed = true, reducedMotion = false), 0.0001f)
        assertEquals(1f, MarkMotionTokens.resolveTactileTargetScale(isPressed = false, reducedMotion = false), 0.0001f)
        assertEquals(1f, MarkMotionTokens.resolveTactileTargetScale(isPressed = true, reducedMotion = true), 0.0001f)
        assertEquals(1f, MarkMotionTokens.resolveTactileTargetScale(isPressed = false, reducedMotion = true), 0.0001f)

        assertEquals(240, MarkMotionTokens.resolveTransitionDurationMs(240, reducedMotion = false))
        assertEquals(0, MarkMotionTokens.resolveTransitionDurationMs(240, reducedMotion = true))
        assertEquals(520, MarkMotionTokens.LIQUID_DROPLET_SLIDE_MS)
        assertEquals(0f, MarkHazeLayers.SKY_BACKDROP_Z, 0.0001f)
        assertEquals(1f, MarkHazeLayers.SCROLL_CONTENT_Z, 0.0001f)
    }

    @Test
    fun globalAddOrbExposesOnlyActiveConsumerActions() {
        assertEquals(
            listOf(
                GlobalAddAction.BRAIN_DUMP,
                GlobalAddAction.TASK,
                GlobalAddAction.NOTE,
                GlobalAddAction.TAKE_PHOTO,
                GlobalAddAction.CHOOSE_PHOTO
            ),
            GlobalAddAction.activeActions
        )
        val labels = GlobalAddAction.activeActions.map { it.label }
        assertEquals(listOf("Brain Dump", "Task", "Note", "Take Photo", "Choose Photo"), labels)
        val combined = GlobalAddAction.activeActions.joinToString(" ") { "${it.label} ${it.subtitle}" }.lowercase()
        assertFalse(combined.contains("fridge"))
        assertFalse(combined.contains("kitchen"))
        assertFalse(combined.contains("market"))
    }

    @Test
    fun activeUiFilesContainZeroLegacyPurpleHexesAndWireUniversalHazeSources() {
        val legacyPurpleHexes = listOf(
            "0xFF231344",
            "0xFF140D28",
            "0xFF1A1130",
            "0xFF241842",
            "0xFFC084FC",
            "0xFF0A0618"
        )
        val colorAuditFiles = listOf(
            locateMainFile("ui/theme/MarkThemeTokens.kt"),
            locateMainFile("ui/theme/MarkSkyCanvas.kt"),
            locateMainFile("ui/dashboard/AutomationsAndPlacesModal.kt"),
            locateMainFile("ui/dashboard/VoiceStudioModal.kt"),
            locateMainFile("ui/dashboard/TodayOverviewPane.kt"),
            locateMainFile("ui/vault/VaultGlyphs.kt"),
            locateMainFile("ui/dashboard/DeskWorkspaceVisuals.kt")
        )
        colorAuditFiles.forEach { file ->
            val content = file.readText(Charsets.UTF_8)
            legacyPurpleHexes.forEach { hex ->
                assertFalse(
                    "${file.name} still contains legacy purple hex '$hex'",
                    content.contains(hex, ignoreCase = true)
                )
            }
        }

        val hazeSourceFiles = listOf(
            locateMainFile("ui/dashboard/DashboardScreen.kt"),
            locateMainFile("ui/dashboard/TodayOverviewPane.kt"),
            locateMainFile("ui/dashboard/StationChatDrawer.kt"),
            locateMainFile("ui/dashboard/BrainVaultUI.kt")
        )
        hazeSourceFiles.forEach { file ->
            val content = file.readText(Charsets.UTF_8)
            assertTrue(
                "${file.name} must wire .hazeSource( for universal Haze 2.1 refraction",
                content.contains(".hazeSource(")
            )
        }
    }

    @Test
    fun offlineBriefingSanitizersReplaceRawModelPathsCleanly() {
        val rawOffline = "Model offline: Drop your .litertlm model into /storage/emulated/0/Android/data/com.example.mark2/files/Models"
        assertEquals(
            CLEAN_OFFLINE_TODAY_NOTE,
            sanitizeTodayBriefingSubtitle(raw = rawOffline, isCalmEmptyState = false)
        )
        assertEquals(
            CLEAN_OFFLINE_TODAY_NOTE,
            sanitizeTodayBriefingSubtitle(raw = rawOffline, isCalmEmptyState = true)
        )
        assertEquals(
            "Two tasks and one errand today.",
            sanitizeTodayBriefingSubtitle(raw = "Two tasks and one errand today.", isCalmEmptyState = false)
        )
        assertNull(sanitizeTomorrowBriefingSubtitle(rawOffline))
        assertEquals(
            "Light workday tomorrow.",
            sanitizeTomorrowBriefingSubtitle("Light workday tomorrow.")
        )
    }

    @Test
    fun startFreshMarkChatArchivesPriorConversationIntoHistory() {
        val repo = VaultRepository(appContext = null, watchFiles = false)
        repo.selectStation(MarkStation.MAIN)
        repo.appendSessionExchange(
            userText = "Plan my weekend errands",
            markText = "Here is a calm plan for Saturday.",
            targetSessionId = MarkStation.MAIN.sessionFileName
        )

        repo.startFreshMarkChat()

        val sessions = repo.chatSessions.value
        val activeMain = sessions.firstOrNull { it.id == MarkStation.MAIN.sessionFileName }
        assertTrue("Active Mark session should be reset empty", activeMain == null || activeMain.turns.isEmpty())
        val archived = sessions.firstOrNull { it.kind == "mark_history" }
        assertTrue("Expected prior Mark conversation to be archived in History", archived != null)
        assertEquals(2, archived!!.turns.size)
        assertEquals("Plan my weekend errands", archived.turns.first().text)
        assertEquals(MarkStation.MAIN.sessionFileName, repo.activeSessionId.value)
    }

    @Test
    fun multiStateMarkGlyphVectorsAndBasisAssetsArePresent() {
        assertEquals(
            listOf(MarkGlyphStyle.OUTLINE, MarkGlyphStyle.SILHOUETTE, MarkGlyphStyle.ILLUMINATED),
            MarkGlyphStyle.entries
        )
        assertEquals(100f, MarkIcons.MarkOutline.viewportWidth, 0.001f)
        assertEquals(100f, MarkIcons.MarkOutline.viewportHeight, 0.001f)
        assertEquals(100f, MarkIcons.MarkSilhouette.viewportWidth, 0.001f)
        assertEquals(100f, MarkIcons.MarkSilhouette.viewportHeight, 0.001f)

        val drawableDir = listOf(File("src/main/res/drawable"), File("app/src/main/res/drawable")).first { it.exists() }
        assertTrue("mark_main_icon.jpg must remain", File(drawableDir, "mark_main_icon.jpg").exists())
        assertTrue("mark_glyph_icon.jpeg design basis must remain", File(drawableDir, "mark_glyph_icon.jpeg").exists())
    }

    @Test
    fun pass5PolishLayoutContractsHold() {
        val todayText = locateMainFile("ui/dashboard/TodayOverviewPane.kt").readText(Charsets.UTF_8)
        assertFalse("TodayOverviewPane must remove inline TodayBrainDumpBar(", todayText.contains("TodayBrainDumpBar("))
        assertFalse("TodayOverviewPane must remove HORIZON RADAR card", todayText.contains("HORIZON RADAR"))

        val dashboardText = locateMainFile("ui/dashboard/DashboardScreen.kt").readText(Charsets.UTF_8)
        assertTrue("DashboardScreen must render HORIZON RADAR in Week Ahead", dashboardText.contains("HORIZON RADAR"))
        assertFalse("DashboardScreen must remove legacy AGENT STATIONS section", dashboardText.contains("AGENT STATIONS"))
        assertTrue("GlassChatBubble must illuminate Mark avatar while streaming", dashboardText.contains("isIlluminated = msg.isStreaming"))

        val drawerText = locateMainFile("ui/dashboard/StationChatDrawer.kt").readText(Charsets.UTF_8)
        assertTrue("AskMark composer must respect navigationBarsPadding()", drawerText.contains("navigationBarsPadding()"))
        assertTrue("AskMark new chat must preserve history via startFreshMarkChat()", drawerText.contains("startFreshMarkChat()"))
    }

    @Test
    fun todayPaneParallaxStateCollapsesInsetsAndRespectsReducedMotion() {
        val rest = computeTodayPaneParallaxState(expansionProgress = 0f, reducedMotion = false)
        assertEquals(14f, rest.horizontalInsetDp, 0.001f)
        assertEquals(1f, rest.topClearanceFraction, 0.001f)
        assertEquals(1f, rest.bottomClearanceFraction, 0.001f)
        assertEquals(26f, rest.cornerRadiusDp, 0.001f)
        assertEquals(0.962f, rest.scale, 0.001f)
        assertEquals(1f, rest.paneSurfaceAlphaFactor, 0.001f)
        assertEquals(1f, rest.borderAlpha, 0.001f)
        assertEquals(0f, rest.skyParallaxBoost, 0.001f)

        val mid = computeTodayPaneParallaxState(expansionProgress = 0.5f, reducedMotion = false)
        assertEquals(7f, mid.horizontalInsetDp, 0.001f)
        assertEquals(0.5f, mid.topClearanceFraction, 0.001f)
        assertEquals(0.5f, mid.bottomClearanceFraction, 0.001f)
        assertEquals(13f, mid.cornerRadiusDp, 0.001f)
        assertEquals(0.981f, mid.scale, 0.001f)
        assertTrue(mid.borderAlpha in 0.3f..0.4f)
        assertEquals(0.21f, mid.skyParallaxBoost, 0.001f)

        val full = computeTodayPaneParallaxState(expansionProgress = 1f, reducedMotion = false)
        assertEquals(0f, full.horizontalInsetDp, 0.001f)
        assertEquals(0f, full.topClearanceFraction, 0.001f)
        assertEquals(0f, full.bottomClearanceFraction, 0.001f)
        assertEquals(0f, full.cornerRadiusDp, 0.001f)
        assertEquals(1f, full.scale, 0.001f)
        assertEquals(0f, full.paneSurfaceAlphaFactor, 0.001f)
        assertEquals(0f, full.borderAlpha, 0.001f)
        assertEquals(0.42f, full.skyParallaxBoost, 0.001f)
        assertEquals(-4f, full.topChromeOffsetDp, 0.001f)

        val reducedRest = computeTodayPaneParallaxState(expansionProgress = 0f, reducedMotion = true)
        assertEquals(1f, reducedRest.scale, 0.001f)
        assertEquals(0f, reducedRest.skyParallaxBoost, 0.001f)
        assertEquals(0f, reducedRest.topChromeOffsetDp, 0.001f)

        val reducedFull = computeTodayPaneParallaxState(expansionProgress = 1f, reducedMotion = true)
        assertEquals(1f, reducedFull.scale, 0.001f)
        assertEquals(0f, reducedFull.skyParallaxBoost, 0.001f)
        assertEquals(0f, reducedFull.topChromeOffsetDp, 0.001f)
    }

    @Test
    fun bottomNavScrubbingSnapAndPagerDecompositionStayInBounds() {
        assertEquals(0f, computeBottomNavScrubPosition(xPx = 0f, slotWidthPx = 100f, tabCount = 3), 0.001f)
        assertEquals(0f, computeBottomNavScrubPosition(xPx = 50f, slotWidthPx = 100f, tabCount = 3), 0.001f)
        assertEquals(1f, computeBottomNavScrubPosition(xPx = 150f, slotWidthPx = 100f, tabCount = 3), 0.001f)
        assertEquals(2f, computeBottomNavScrubPosition(xPx = 250f, slotWidthPx = 100f, tabCount = 3), 0.001f)
        assertEquals(2f, computeBottomNavScrubPosition(xPx = 500f, slotWidthPx = 100f, tabCount = 3), 0.001f)
        assertEquals(0f, computeBottomNavScrubPosition(xPx = 100f, slotWidthPx = 0f, tabCount = 3), 0.001f)

        assertEquals(0, computeBottomNavSnapIndex(position = 0.42f, lastDragDeltaPx = 0f, tabCount = 3))
        assertEquals(1, computeBottomNavSnapIndex(position = 0.55f, lastDragDeltaPx = 0f, tabCount = 3))
        assertEquals(1, computeBottomNavSnapIndex(position = 0.35f, lastDragDeltaPx = 20f, tabCount = 3))
        assertEquals(1, computeBottomNavSnapIndex(position = 1.65f, lastDragDeltaPx = -20f, tabCount = 3))
        assertEquals(2, computeBottomNavSnapIndex(position = 2.4f, lastDragDeltaPx = 40f, tabCount = 3))
        assertEquals(0, computeBottomNavSnapIndex(position = -0.3f, lastDragDeltaPx = -40f, tabCount = 3))

        var pos = -0.5f
        while (pos <= 2.501f) {
            val (page, frac) = decomposePagerPosition(position = pos, pageCount = 3)
            assertTrue("page $page out of bounds for pos=$pos", page in 0..2)
            assertTrue("fraction $frac out of [-0.5, 0.5] for pos=$pos", frac in -0.5f..0.5f)
            val reconstructed = page + frac
            val expected = pos.coerceIn(0f, 2f)
            assertEquals("reconstructed mismatch at pos=$pos", expected, reconstructed, 0.0001f)
            pos += 0.05f
        }
    }

    @Test
    fun horizontalPagerBottomBarDragAndLocalModelPickerAreWired() {
        val dashboardText = locateMainFile("ui/dashboard/DashboardScreen.kt").readText(Charsets.UTF_8)
        assertTrue("DashboardScreen must use HorizontalPager for 3-tab shell", dashboardText.contains("HorizontalPager("))
        assertFalse("DashboardScreen must not keep Crossfade for 3-tab shell", dashboardText.contains("label = \"mark_3tab_content\""))
        assertTrue("LiquidGlassBottomNavBar must wire horizontal drag scrubbing", dashboardText.contains("detectHorizontalDragGestures"))

        val marksBrainText = locateMainFile("ui/dashboard/MarksBrainScreen.kt").readText(Charsets.UTF_8)
        assertTrue("MarksBrainScreen must expose local model picker button", marksBrainText.contains("Pick model"))
        assertTrue("MarksBrainScreen must launch OpenDocument for model file", marksBrainText.contains("modelFilePickerLauncher.launch(arrayOf(\"*/*\"))"))
        val settingsText = locateMainFile("ui/dashboard/SettingsModal.kt").readText(Charsets.UTF_8)
        assertTrue("SettingsModal must embed ModelDownloadSection in diagnostics", settingsText.contains("ModelDownloadSection("))
    }

    private fun locateMainFile(relativeToMainPackage: String): File {
        val rel = "main/java/com/example/mark2/$relativeToMainPackage"
        return listOf(File("src/$rel"), File("app/src/$rel")).first { it.exists() }
    }
}

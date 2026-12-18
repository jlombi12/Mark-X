package com.example.mark2

import com.example.mark2.data.DeskPillarsData
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultSatelliteStateStore
import com.example.mark2.data.WorkspaceUiStateData
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Pass2PolishAndEmptyStatesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun freshDeskPillarsDefaultsToEmptyWithNoHardcodedStarterPillars() = runBlocking {
        val stateDir = File(tempFolder.root, "10_System/state").apply { mkdirs() }
        val pillarsFile = File(stateDir, "desk_pillars.json")
        assertFalse("Fresh vault should not have desk_pillars.json yet", pillarsFile.exists())

        val freshData = VaultRepository.loadDeskPillarsDataFromFile(pillarsFile)
        assertTrue(
            "Expected empty pillars on fresh vault, got ${freshData.pillars.map { it.title }}",
            freshData.pillars.isEmpty()
        )
        assertEquals(DeskPillarsData(), freshData)

        // Corrupt file reset also recovers to empty list (never auto-seeding starter pillars)
        pillarsFile.writeText("{ corrupt json !!!")
        val recovered = VaultSatelliteStateStore.readState(
            file = pillarsFile,
            serializer = DeskPillarsData.serializer(),
            defaultProvider = { DeskPillarsData() }
        ).data
        assertTrue(recovered.pillars.isEmpty())
    }

    @Test
    fun freshWorkspaceUiStateDefaultsKitchenToListFirstAndFridgeOff() = runBlocking {
        val stateDir = File(tempFolder.root, "10_System/state").apply { mkdirs() }
        val uiStateFile = File(stateDir, "workspace_ui_state.json")

        val fresh = VaultRepository.loadWorkspaceUiStateFromFile(uiStateFile)
        assertFalse("Experimental Fridge should default to OFF", fresh.experimentalFridgeEnabled)
        assertTrue("Kitchen should default to List view", fresh.isKitchenListView())
        assertTrue(fresh.isPageListView("KITCHEN"))
        assertFalse("Other workspaces preserve default bento mode", fresh.isPageListView("HEALTH"))

        // Legacy workspace_ui_state.json without experimental_fridge_enabled migrates cleanly to Fridge OFF
        uiStateFile.writeText(
            """
            {
              "schema_version": 1,
              "updated_at": 1700000000000,
              "data": {
                "page_list_view": {
                  "HEALTH": true
                }
              }
            }
            """.trimIndent()
        )
        val migrated = VaultRepository.loadWorkspaceUiStateFromFile(uiStateFile)
        assertFalse(migrated.experimentalFridgeEnabled)
        assertTrue(migrated.isKitchenListView())
        assertTrue(migrated.isPageListView("HEALTH"))

        // Opting in flips Kitchen out of list mode cleanly
        val optedIn = migrated.copy(experimentalFridgeEnabled = true)
        assertTrue(optedIn.experimentalFridgeEnabled)
        assertFalse(optedIn.isKitchenListView())
        assertFalse(optedIn.isPageListView("KITCHEN"))
    }

    @Test
    fun resolveOrCreateLivingDocCreatesMissingCanonicalDocsAndRejectsTraversal() {
        val vaultRoot = tempFolder.newFolder("Second Brain")

        val expectedDocs = mapOf(
            "Grocery_List.md" to "# Grocery List\n",
            "Meal_Plan.md" to "# Meal Plan\n",
            "Household_Inventory.md" to "# Household Inventory\n",
            "Work_Schedule.md" to "# Work Schedule\n",
            "03_Life_Admin/Athletics_Log.md" to "# Athletics Log\n"
        )

        expectedDocs.forEach { (relPath, expectedHeader) ->
            val created = VaultRepository.resolveOrCreateLivingDocInRoot(vaultRoot, relPath)
            assertNotNull("Expected $relPath to be created", created)
            assertTrue("Created file must exist: $relPath", created!!.exists())
            assertTrue(
                "Created file must reside strictly inside vaultRoot",
                created.canonicalFile.toPath().startsWith(vaultRoot.canonicalFile.toPath())
            )
            assertEquals(expectedHeader, created.readText(Charsets.UTF_8))
        }

        // Preserves existing content rather than overwriting
        val existingGrocery = File(vaultRoot, "Grocery_List.md")
        existingGrocery.writeText("# Grocery List\n- [ ] Olive oil\n")
        val reopened = VaultRepository.resolveOrCreateLivingDocInRoot(vaultRoot, "Grocery_List.md")
        assertNotNull(reopened)
        assertEquals("# Grocery List\n- [ ] Olive oil\n", reopened!!.readText(Charsets.UTF_8))

        // Rejects path traversal and absolute/invalid paths
        val maliciousPaths = listOf(
            "../Grocery_List.md",
            "..\\Grocery_List.md",
            "03_Life_Admin/../../escape.md",
            "/etc/passwd",
            "\\Windows\\System32\\cmd.exe",
            "Grocery_List.md\u0000.txt",
            "   "
        )
        maliciousPaths.forEach { badPath ->
            assertNull(
                "Expected traversal/invalid path '$badPath' to be rejected",
                VaultRepository.resolveOrCreateLivingDocInRoot(vaultRoot, badPath)
            )
        }

        // Does not auto-create arbitrary unknown files
        assertNull(VaultRepository.resolveOrCreateLivingDocInRoot(vaultRoot, "Random_Unknown.md"))
    }
}

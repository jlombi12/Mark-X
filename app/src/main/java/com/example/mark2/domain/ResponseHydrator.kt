package com.example.mark2.domain

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.InjectedCard
import com.example.mark2.data.VaultRepository
import com.example.mark2.worker.SousChefEngine
import java.time.LocalDate
import java.util.Locale

/**
 * 1. ResponseHydrator: swaps verified {{SLOT}} tokens into Mark's prose before UI render & Kokoro TTS,
 *    and strips accidental repeated shift/time stutters.
 * 2. Tier0FastPath: executes unambiguous single commands in <10ms with 0 GPU tokens.
 */
object ResponseHydrator {

    fun hydrate(rawText: String, slots: Map<String, String>): String {
        if (rawText.isBlank()) return rawText
        var out = rawText
        slots.forEach { (key, value) ->
            if (value.isNotBlank()) {
                out = out.replace("{{$key}}", value, ignoreCase = true)
            }
        }
        // Guard against accidental doubled time ranges like "10am-5pm 10am-5pm"
        out = out.replace(
            Regex("""(\b\d{1,2}(?::\d{2})?\s*(?:am|pm)\s*[-–]\s*\d{1,2}(?::\d{2})?\s*(?:am|pm))\s+\1\b""", RegexOption.IGNORE_CASE),
            "$1"
        )
        // Guard against doubled hour digits like "1010am" -> "10am"
        out = out.replace(
            Regex("""\b(\d{1,2})\1(am|pm)\b""", RegexOption.IGNORE_CASE),
            "$1$2"
        )
        return out.trim()
    }
}

object Tier0FastPath {

    data class FastPathResult(
        val replyText: String,
        val traceLabel: String,
        val mutatedFiles: List<String> = emptyList(),
        val injectedCards: List<InjectedCard> = emptyList()
    )

    /**
     * Attempts to handle 100% unambiguous single commands deterministically (<10ms, 0 LLM tokens).
     * Returns null for anything conversational, multi-step, or ambiguous so Gemma 4 handles it naturally.
     */
    fun tryExecute(
        userPrompt: String,
        station: MarkStation,
        repository: VaultRepository,
        pointerIndex: SituationCompiler.PointerIndex
    ): FastPathResult? {
        val trimmed = userPrompt.trim()
        if (trimmed.isBlank() || trimmed.length > 110) return null
        val lower = trimmed.lowercase(Locale.US)

        // Bail out to Gemma 4 if the user chained multiple requests or asked a question
        if (listOf(" also ", " then ", " because ", " if ", " why ", " recommend ", " suggest ").any { lower.contains(it) }) {
            return null
        }

        // 1. Fast Path: "add <item> to groceries" / "add <item> to grocery list"
        val addGroceryRegex = Regex(
            """^(?:please\s+)?add\s+(.+?)\s+to\s+(?:my\s+|the\s+)?grocer(?:y|ies)(?:\s+list)?[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        addGroceryRegex.find(trimmed)?.let { m ->
            val rawItems = m.groupValues[1].trim()
            if (rawItems.isNotBlank() && !rawItems.contains("from ", true)) {
                val items = rawItems.split(Regex("""\s*,\s*|\s+and\s+"""))
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                if (items.isNotEmpty() && items.size <= 4) {
                    val snapId = VaultUndoManager.capture(listOf(MarkConfig.GROCERY_FILE))
                    items.forEach { repository.addGroceryItemDirectly(it, "") }
                    ActivityLogStore.recordActivity(
                        station = station.stationId,
                        action = "tier0_add_grocery",
                        summary = "Added ${items.joinToString(", ")} to Grocery List",
                        affectedFiles = listOf("Grocery_List.md"),
                        undoSnapshotId = snapId
                    )
                    val card = InjectedCard.ActionReceipt(
                        summary = "Added ${items.size} item(s) to Grocery List",
                        diffLines = items.map { "+ $it" },
                        undoSnapshotId = snapId
                    )
                    return FastPathResult(
                        replyText = "Added **${items.joinToString(", ")}** to your grocery list.",
                        traceLabel = "⚡ Tier-0 FastPath (0 tokens) • add_grocery",
                        mutatedFiles = listOf("Grocery_List.md"),
                        injectedCards = listOf(card)
                    )
                }
            }
        }

        // 2. Fast Path: "check off <item>" / "bought <item>"
        val checkOffRegex = Regex(
            """^(?:check\s+off|mark\s+bought|i\s+bought)\s+(.+?)[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        checkOffRegex.find(trimmed)?.let { m ->
            val query = m.groupValues[1].trim()
            val hit = repository.groceries.value.firstOrNull {
                !it.checked && it.text.contains(query, ignoreCase = true)
            }
            if (hit != null) {
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.GROCERY_FILE, MarkConfig.INVENTORY_FILE))
                repository.toggleGroceryItemWithInventorySync(hit)
                ActivityLogStore.recordActivity(
                    station = station.stationId,
                    action = "tier0_check_off_grocery",
                    summary = "Checked off ${hit.text} and moved to Inventory",
                    affectedFiles = listOf("Grocery_List.md", "Household_Inventory.md"),
                    undoSnapshotId = snapId
                )
                val card = InjectedCard.ActionReceipt(
                    summary = "Checked off & moved to Inventory",
                    diffLines = listOf("✓ ${hit.text} → Household_Inventory.md"),
                    undoSnapshotId = snapId
                )
                return FastPathResult(
                    replyText = "Checked off **${hit.text}** and moved it into your inventory.",
                    traceLabel = "⚡ Tier-0 FastPath (0 tokens) • check_off_grocery",
                    mutatedFiles = listOf("Grocery_List.md", "Household_Inventory.md"),
                    injectedCards = listOf(card)
                )
            }
        }

        // 3. Fast Path: "what's my shift today/tomorrow?" / "do i work today/tomorrow?"
        val shiftRegex = Regex(
            """^(?:what(?:'s|\s+is)\s+my\s+shift|do\s+i\s+work|when\s+do\s+i\s+work)\s+(today|tomorrow)[?!.]?$""",
            RegexOption.IGNORE_CASE
        )
        shiftRegex.find(trimmed)?.let { m ->
            val which = m.groupValues[1].lowercase(Locale.US)
            val date = if (which == "tomorrow") LocalDate.now().plusDays(1) else LocalDate.now()
            val briefCard = SituationCompiler.buildDailyBriefCard(repository, date)
            val label = if (which == "tomorrow") "Tomorrow (${briefCard.dateLabel})" else "Today (${briefCard.dateLabel})"
            val ovNote = if (briefCard.isOverride) " *(override)*" else ""
            return FastPathResult(
                replyText = "$label: **${briefCard.shiftText}**$ovNote.",
                traceLabel = "⚡ Tier-0 FastPath (0 tokens) • daily_brief",
                injectedCards = listOf(briefCard)
            )
        }

        // 4. Fast Path: "step 3 of miso sweet potatoes" / "what's step 2 on R1"
        val stepRegex = Regex(
            """^(?:what(?:'s|\s+is)\s+|show\s+(?:me\s+)?)?step\s+(\d+)\s+(?:of|on|for)\s+(?:the\s+)?(.+?)[?!.]?$""",
            RegexOption.IGNORE_CASE
        )
        stepRegex.find(trimmed)?.let { m ->
            val stepNum = m.groupValues[1].toIntOrNull() ?: return null
            val rawQuery = pointerIndex.resolveRecipeQuery(m.groupValues[2].trim())
            val engine = SousChefEngine(MarkConfig.VAULT_ROOT)
            val payload = engine.extractRecipeStepVerbatim(rawQuery, stepNum) ?: return null
            val card = InjectedCard.RecipeStep(
                recipeTitle = payload.recipeTitle,
                stepNumber = payload.stepNumber,
                totalSteps = payload.totalSteps,
                verbatimText = payload.verbatimText,
                detectedTimerMinutes = payload.detectedTimerMinutes
            )
            return FastPathResult(
                replyText = "Here is **Step ${payload.stepNumber} of ${payload.totalSteps}** for **${payload.recipeTitle}** verbatim from your recipe card:",
                traceLabel = "⚡ Tier-0 FastPath (0 tokens) • show_recipe_step",
                injectedCards = listOf(card)
            )
        }

        return null
    }
}
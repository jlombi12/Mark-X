package com.example.mark2.worker

import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import java.io.File
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

enum class MealSlot { DINNER, BREAKFAST }

data class RecipeIngredient(
    val id: String,          // e.g. "yellow_onion"
    val display: String,     // e.g. "2 medium yellow onions"
    val qty: Double,
    val unit: String,
    val isStaple: Boolean = false,
    val isOptional: Boolean = false
)

data class RecipeCard(
    val id: String,
    val title: String,
    val defaultSlot: MealSlot,
    val ingredients: List<RecipeIngredient>,
    val instructions: String,
    val matchScorePct: Int = 0,
    val missingCount: Int = 0,
    val imagePath: String = "",
    val sourceUrl: String = "",
    val servings: String = "",
    val filePath: String = "",
    val parsedStepList: List<String> = emptyList(),
    val inStockIngredients: List<String> = emptyList(),
    val missingIngredients: List<String> = emptyList(),
    val needsParsing: Boolean = false
)

data class StageRecipeReceipt(
    val success: Boolean,
    val mealTitle: String,
    val slot: MealSlot,
    val inStockItems: List<String> = emptyList(),
    val alreadyOnGroceryList: List<String> = emptyList(),
    val addedToGroceries: List<String> = emptyList(),
    val skippedStaples: List<String> = emptyList(),
    val message: String
)

data class VerbatimStepPayload(
    val recipeTitle: String,
    val stepNumber: Int,
    val totalSteps: Int,
    val verbatimText: String,
    val detectedTimerMinutes: Int?
)

data class GroceryItem(
    val id: String,
    val display: String,
    val qty: Double,
    val unit: String,
    val store: String,                  // "Unassigned", "Confirm?", "Confirm? (Store)", or established store
    val needsVarietalConfirm: Boolean,
    val linkedMeals: MutableSet<String> // Recipe IDs or "Manual"
)

data class PlannedMeal(
    val recipeId: String,
    val title: String,
    val slot: MealSlot,
    val isCooked: Boolean = false,
    val cookedDate: String? = null
)

/**
 * Deterministic unit converter for reconciling recipe quantities against on-hand inventory.
 */
object CulinaryUnitConverter {
    private val weightToGrams = mapOf(
        "g" to 1.0, "gram" to 1.0, "grams" to 1.0,
        "kg" to 1000.0, "kilogram" to 1000.0, "kilograms" to 1000.0,
        "oz" to 28.3495, "ounce" to 28.3495, "ounces" to 28.3495,
        "lb" to 453.592, "lbs" to 453.592, "pound" to 453.592, "pounds" to 453.592
    )

    private val volumeToMl = mapOf(
        "ml" to 1.0, "milliliter" to 1.0, "milliliters" to 1.0,
        "l" to 1000.0, "liter" to 1000.0, "liters" to 1000.0,
        "tsp" to 4.92892, "teaspoon" to 4.92892, "teaspoons" to 4.92892,
        "tbsp" to 14.7868, "tablespoon" to 14.7868, "tablespoons" to 14.7868,
        "fl_oz" to 29.5735, "fl oz" to 29.5735,
        "cup" to 236.588, "cups" to 236.588,
        "pt" to 473.176, "pint" to 473.176, "pints" to 473.176,
        "qt" to 946.353, "quart" to 946.353, "quarts" to 946.353
    )

    fun normalizeUnitKey(raw: String): String = raw.trim().lowercase(Locale.US).replace(".", "")

    fun convertIfCompatible(qty: Double, fromUnit: String, targetUnit: String): Double {
        val uFrom = normalizeUnitKey(fromUnit)
        val uTarget = normalizeUnitKey(targetUnit)
        if (uFrom == uTarget || uFrom.isEmpty() || uTarget.isEmpty()) return qty

        val fromG = weightToGrams[uFrom]
        val targetG = weightToGrams[uTarget]
        if (fromG != null && targetG != null) {
            return (qty * fromG) / targetG
        }

        val fromMl = volumeToMl[uFrom]
        val targetMl = volumeToMl[uTarget]
        if (fromMl != null && targetMl != null) {
            return (qty * fromMl) / targetMl
        }

        return qty
    }

    fun roundClean(value: Double): Double = kotlin.math.round(value * 100.0) / 100.0
}

class SousChefEngine(private val vaultRoot: File) {

    private val ioLock = Any()

    private val lifeAdminDir = File(vaultRoot, "03_Life_Admin").apply { mkdirs() }
    private val libraryDir = File(vaultRoot, "04_Library").apply { mkdirs() }
    val recipesDir = File(libraryDir, "Recipes").apply { mkdirs() }
    val sourceFilesArchiveDir = File(recipesDir, "_source_files").apply { mkdirs() }
    private val legacyRecipesDir = File(vaultRoot, "Recipes")

    val householdInventoryFile = File(vaultRoot, com.example.mark2.core.MarkConfig.INVENTORY_FILE.name)
    val inventoryFile = householdInventoryFile
    val groceryFile = File(vaultRoot, com.example.mark2.core.MarkConfig.GROCERY_FILE.name)
    val mealPlanFile = File(vaultRoot, com.example.mark2.core.MarkConfig.MEALS_FILE.name)
    private val legacyInventoryFile = File(lifeAdminDir, "inventory.md")
    private val legacyMealPlanFile = File(lifeAdminDir, "meal_plan.md")

    private val defaultVarietalKeywords = setOf(
        "cipollini", "shallot", "san marzano", "dop", "pdo", "guanciale", "pancetta",
        "heirloom", "meyer", "calabrian", "gochujang", "miso", "brioche",
        "wagyu", "aged", "cultured", "raw", "artisanal", "imported", "organic"
    )

    private val pantryStapleKeywords = setOf(
        "kosher salt", "table salt", "sea salt", "flaky salt", "salt",
        "black pepper", "freshly ground black pepper", "ground black pepper", "peppercorns",
        "water", "boiling water", "cold water", "warm water", "ice",
        "olive oil", "extra-virgin olive oil", "extra virgin olive oil",
        "vegetable oil", "canola oil", "neutral oil", "cooking spray"
    )

    private val ingredientNoiseWords = setOf(
        "fresh", "freshly", "finely", "roughly", "thinly", "thickly", "coarsely",
        "grated", "chopped", "minced", "diced", "sliced", "peeled", "halved", "quartered",
        "crushed", "toasted", "roasted", "melted", "softened", "chilled", "warm", "cold",
        "medium", "large", "small", "whole", "unsalted", "salted", "raw", "cooked",
        "divided", "optional", "plus", "more", "about", "extra", "virgin", "packed",
        "heaping", "level", "room", "temperature", "for", "serving", "garnish", "see", "notes",
        "diamond", "crystal", "organic", "boneless", "skinless", "cut", "into", "pieces", "inch",
        "cup", "cups", "tbsp", "tablespoon", "tablespoons", "tsp", "teaspoon", "teaspoons",
        "oz", "ounce", "ounces", "lb", "lbs", "pound", "pounds", "g", "gram", "grams",
        "ml", "l", "pinch", "dash", "clove", "cloves", "bunch", "can", "cans", "jar", "of", "or", "and", "the", "a", "an", "to"
    )

    init {
        migrateLegacyRecipesIfNeeded()
    }

    private fun migrateLegacyRecipesIfNeeded() {
        synchronized(ioLock) {
            if (legacyRecipesDir.exists() && legacyRecipesDir.isDirectory) {
                legacyRecipesDir.listFiles { f ->
                    f.isFile && !VaultFileStore.isIgnoredSyncFile(f) && f.extension.equals("md", true)
                }?.forEach { file ->
                    val dest = File(recipesDir, file.name)
                    if (!dest.exists()) {
                        runCatching { file.copyTo(dest, overwrite = false); file.delete() }
                    }
                }
            }
        }
    }

    // --- 1. DETERMINISTIC INVENTORY RANKING (LIVE Household_Inventory.md + LEGACY inventory.md) ---

    fun getRecipesRankedByInventory(): List<RecipeCard> = synchronized(ioLock) {
        val householdLines = readHouseholdInventoryNames()
        return getRecipesRankedAgainstHouseholdInventory(householdLines)
    }

    fun getRecipesRankedAgainstHouseholdInventory(householdItems: List<String>): List<RecipeCard> = synchronized(ioLock) {
        val legacyOnHandMap = parseInventoryOnHand()
        val combinedStockNames = (householdItems + legacyOnHandMap.values.map { it.display })
            .map { cleanIngredientCoreName(it) }
            .filter { it.isNotBlank() }
        val stockTokenSets = combinedStockNames.map { tokenizeCore(it) }.filter { it.isNotEmpty() }

        return loadAllRecipes().map { recipe ->
            if (recipe.ingredients.isEmpty()) {
                return@map recipe.copy(
                    matchScorePct = 0,
                    missingCount = 0,
                    inStockIngredients = emptyList(),
                    missingIngredients = emptyList(),
                    needsParsing = true
                )
            }

            val trackable = recipe.ingredients.filter { !it.isStaple && !it.isOptional }
            val effectiveList = trackable.ifEmpty { recipe.ingredients.filter { !it.isOptional } }
            val inStock = mutableListOf<String>()
            val missing = mutableListOf<String>()

            for (ing in effectiveList) {
                val matchedLegacy = legacyOnHandMap[ing.id]?.let { stock ->
                    val stockInRecipeUnit = CulinaryUnitConverter.convertIfCompatible(stock.qty, stock.unit, ing.unit)
                    stockInRecipeUnit >= (ing.qty * 0.5).coerceAtLeast(0.05)
                } == true

                val matchedHousehold = matchedLegacy || ingredientMatchesStock(ing, combinedStockNames, stockTokenSets)
                if (matchedHousehold) {
                    inStock.add(cleanGroceryLabel(ing.display))
                } else {
                    missing.add(cleanGroceryLabel(ing.display))
                }
            }

            val pct = if (effectiveList.isEmpty()) 0 else ((inStock.size * 100f) / effectiveList.size).toInt()
            recipe.copy(
                matchScorePct = pct,
                missingCount = missing.size,
                inStockIngredients = inStock,
                missingIngredients = missing,
                needsParsing = false
            )
        }.sortedWith(
            compareBy<RecipeCard> { it.needsParsing }
                .thenByDescending { it.matchScorePct }
                .thenBy { it.missingCount }
                .thenBy { it.title }
        )
    }

    /**
     * Unified Smart-Code Meal Staging Pipeline (shared by UI "+ Plan" taps AND Gemma 4 tool calls):
     * 1. Rejects 0-ingredient unparsed stubs.
     * 2. Enforces the 5-dinner / 5-breakfast active cap.
     * 3. Diffs recipe ingredients against live Household_Inventory.md (ignoring pantry staples & optional garnishes).
     * 4. Dedupes against active Grocery_List.md items.
     * 5. Adds only truly missing ingredients via VaultRepository (respecting established stores, never assuming stores).
     */
    fun stageRecipeToMealPlanAndGroceries(
        recipe: RecipeCard,
        slot: MealSlot = recipe.defaultSlot,
        repository: VaultRepository
    ): StageRecipeReceipt = synchronized(ioLock) {
        if (recipe.needsParsing || recipe.ingredients.isEmpty()) {
            return StageRecipeReceipt(
                success = false,
                mealTitle = recipe.title,
                slot = slot,
                message = "'${recipe.title}' has 0 parsed ingredients. Delete and re-import it first."
            )
        }

        // 1. Enforce 5-dinner / 5-breakfast active cap
        val activeMealLines = repository.mealPlan.value
            .lines()
            .map { it.trim() }
            .filter { it.startsWith("- [ ]") }

        val activeDinners = activeMealLines.count { !it.contains("(Breakfast)", ignoreCase = true) }
        val activeBreakfasts = activeMealLines.count { it.contains("(Breakfast)", ignoreCase = true) }

        if (slot == MealSlot.DINNER && activeDinners >= 5) {
            return StageRecipeReceipt(
                success = false,
                mealTitle = recipe.title,
                slot = slot,
                message = "Dinner cap reached (5/5 active). Mark a planned dinner cooked first."
            )
        }
        if (slot == MealSlot.BREAKFAST && activeBreakfasts >= 5) {
            return StageRecipeReceipt(
                success = false,
                mealTitle = recipe.title,
                slot = slot,
                message = "Breakfast cap reached (5/5 active). Mark a planned breakfast cooked first."
            )
        }

        val slotLabel = if (slot == MealSlot.BREAKFAST) "Breakfast" else "Dinner"
        repository.addMealPlanEntry(recipe.title, slotLabel)

        // 2. Compare against live Household_Inventory.md and active Grocery_List.md
        val householdStock = repository.zonedInventory.value
            .filter { !it.checked }
            .map { cleanIngredientCoreName(it.name) }
            .filter { it.isNotBlank() }
        val stockTokenSets = householdStock.map { tokenizeCore(it) }.filter { it.isNotEmpty() }

        val activeGroceryCores = repository.groceries.value
            .filter { !it.checked }
            .map { cleanIngredientCoreName(it.text) }
            .filter { it.isNotBlank() }
        val groceryTokenSets = activeGroceryCores.map { tokenizeCore(it) }.filter { it.isNotEmpty() }

        val inStock = mutableListOf<String>()
        val alreadyOnList = mutableListOf<String>()
        val added = mutableListOf<String>()
        val skippedStaples = mutableListOf<String>()

        val addedLabelsThisRun = mutableSetOf<String>()

        for (ing in recipe.ingredients) {
            val label = cleanGroceryLabel(ing.display)
            if (ing.isStaple || ing.isOptional) {
                skippedStaples.add(label)
                continue
            }
            if (ingredientMatchesStock(ing, householdStock, stockTokenSets)) {
                inStock.add(label)
                continue
            }
            if (ingredientMatchesStock(ing, activeGroceryCores, groceryTokenSets)) {
                alreadyOnList.add(label)
                continue
            }
            if (!addedLabelsThisRun.add(label.lowercase(Locale.US))) {
                continue
            }
            // Empty store string enforces strict zero-assumption: uses established preference if known, else Unassigned
            repository.addGroceryItemDirectly(label, "")
            added.add(label)
        }

        val summary = buildString {
            append("Planned '${recipe.title}' ($slotLabel)")
            append(" • ${inStock.size} in stock")
            if (added.isNotEmpty()) append(", +${added.size} added to groceries")
            else append(", 0 groceries needed")
            if (alreadyOnList.isNotEmpty()) append(" (${alreadyOnList.size} already on list)")
        }

        return StageRecipeReceipt(
            success = true,
            mealTitle = recipe.title,
            slot = slot,
            inStockItems = inStock,
            alreadyOnGroceryList = alreadyOnList,
            addedToGroceries = added,
            skippedStaples = skippedStaples,
            message = summary
        )
    }

    /**
     * Deletes a recipe .md card (and any matching archived source file) from 04_Library/Recipes/.
     */
    fun deleteRecipe(recipe: RecipeCard): Boolean = synchronized(ioLock) {
        val targetFile = recipe.filePath
            .takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?.takeIf { it.exists() }
            ?: recipesDir.listFiles { f ->
                f.isFile && f.extension.equals("md", true) &&
                        normalizeCanonicalId(f.nameWithoutExtension) == recipe.id
            }?.firstOrNull()
            ?: return false

        val baseStem = targetFile.nameWithoutExtension
        val deletedMain = runCatching { targetFile.delete() }.getOrDefault(false)

        // Clean up matching archived PDF/photo if one shares the exact stem
        listOf(sourceFilesArchiveDir, File(recipesDir, "attachments")).forEach { dir ->
            if (dir.exists()) {
                dir.listFiles()?.filter { it.isFile && it.nameWithoutExtension.equals(baseStem, true) }
                    ?.forEach { runCatching { it.delete() } }
            }
        }
        return deletedMain
    }
    fun renameRecipe(recipe: RecipeCard, newTitle: String): Boolean = synchronized(ioLock) {
        val cleanTitle = newTitle.trim().replace("\"", "'")
        if (cleanTitle.isBlank()) return false
        val targetFile = recipe.filePath
            .takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?.takeIf { it.exists() }
            ?: recipesDir.listFiles { f ->
                f.isFile && f.extension.equals("md", true) &&
                        normalizeCanonicalId(f.nameWithoutExtension) == recipe.id
            }?.firstOrNull()
            ?: return false

        val lines = VaultFileStore.readTextSafe(targetFile).lines().toMutableList()
        var updatedFrontmatter = false
        var updatedH1 = false
        for (i in lines.indices) {
            val t = lines[i].trim()
            if (!updatedFrontmatter && t.startsWith("title:", ignoreCase = true)) {
                lines[i] = "title: \"$cleanTitle\""
                updatedFrontmatter = true
            } else if (!updatedH1 && t.startsWith("# ")) {
                lines[i] = "# $cleanTitle"
                updatedH1 = true
            }
        }
        if (!updatedFrontmatter && !updatedH1) {
            lines.add(0, "# $cleanTitle")
        }
        return VaultFileStore.atomicWriteText(targetFile, lines.joinToString("\n").trimEnd() + "\n")
    }

    /**
     * Deterministic verbatim step lookup (used for Controlled GenUI / InjectedCard with auto-timer detection).
     */
    fun extractRecipeStepVerbatim(recipeQuery: String, stepNumber: Int): VerbatimStepPayload? = synchronized(ioLock) {
        val q = recipeQuery.trim().lowercase(Locale.US)
        if (q.isBlank() || stepNumber < 1) return null
        val match = loadAllRecipes().firstOrNull { r ->
            r.title.lowercase(Locale.US).contains(q) || r.id.contains(q.replace(" ", "_"))
        } ?: return null

        val steps = match.parsedStepList
        if (stepNumber > steps.size) return null
        val stepText = steps[stepNumber - 1]
        val timerMin = detectTimerMinutes(stepText)
        return VerbatimStepPayload(
            recipeTitle = match.title,
            stepNumber = stepNumber,
            totalSteps = steps.size,
            verbatimText = stepText,
            detectedTimerMinutes = timerMin
        )
    }

    private fun detectTimerMinutes(stepText: String): Int? {
        // Matches "5 to 8 minutes", "15 mins", "2-3 minutes", "1 hour"
        val rangeMatch = Regex("""(\d+)\s*(?:to|-|–)\s*(\d+)\s*(?:minutes?|mins?)\b""", RegexOption.IGNORE_CASE).find(stepText)
        if (rangeMatch != null) return rangeMatch.groupValues[2].toIntOrNull()
        val singleMin = Regex("""(\d+)\s*(?:minutes?|mins?)\b""", RegexOption.IGNORE_CASE).find(stepText)
        if (singleMin != null) return singleMin.groupValues[1].toIntOrNull()
        val singleHr = Regex("""(\d+)\s*(?:hours?|hrs?)\b""", RegexOption.IGNORE_CASE).find(stepText)
        if (singleHr != null) return singleHr.groupValues[1].toIntOrNull()?.times(60)
        return null
    }

    // --- 2. UPDATE WEEKLY MEAL PLAN (MAX 5 DINNERS, MAX 5 BREAKFASTS) & SYNC GROCERIES ---
    fun updateActiveWeekMeals(
        weekStartDate: String,
        selectedDinners: List<PlannedMeal>,
        selectedBreakfasts: List<PlannedMeal>
    ) = synchronized(ioLock) {
        require(selectedDinners.size <= 5) { "Max 5 dinners allowed per week." }
        require(selectedBreakfasts.size <= 5) { "Max 5 breakfasts allowed per week." }

        val previousActiveMeals = getActiveWeekMeals(weekStartDate).map { it.recipeId }.toSet()
        val newActiveMeals = (selectedDinners + selectedBreakfasts)
        val newMealIds = newActiveMeals.map { it.recipeId }.toSet()

        val removedMealIds = previousActiveMeals - newMealIds
        val addedMealIds = newMealIds - previousActiveMeals

        writeActiveWeekToMealPlan(weekStartDate, selectedDinners, selectedBreakfasts)

        reconcileGroceryListForMealChanges(
            removedMealIds = removedMealIds,
            addedMealIds = addedMealIds.filter { id ->
                newActiveMeals.firstOrNull { it.recipeId == id }?.isCooked == false
            }.toSet()
        )
    }

    // --- 3. MARK A MEAL AS COOKED -> UPDATES MEAL PLAN & DECREMENTS INVENTORY ---
    fun markMealCooked(weekStartDate: String, recipeId: String, cooked: Boolean) = synchronized(ioLock) {
        val currentMeals = getActiveWeekMeals(weekStartDate).map { meal ->
            if (meal.recipeId == recipeId) {
                meal.copy(
                    isCooked = cooked,
                    cookedDate = if (cooked) LocalDate.now().toString() else null
                )
            } else meal
        }
        val dinners = currentMeals.filter { it.slot == MealSlot.DINNER }
        val breakfasts = currentMeals.filter { it.slot == MealSlot.BREAKFAST }
        writeActiveWeekToMealPlan(weekStartDate, dinners, breakfasts)

        if (cooked) {
            reconcileGroceryListForMealChanges(removedMealIds = setOf(recipeId), addedMealIds = emptySet())
            val recipe = loadAllRecipes().find { it.id == recipeId } ?: return
            val onHand = parseInventoryOnHand().toMutableMap()
            recipe.ingredients.forEach { ing ->
                val current = onHand[ing.id]
                if (current != null) {
                    val usedInStockUnit = CulinaryUnitConverter.convertIfCompatible(ing.qty, ing.unit, current.unit)
                    val remaining = CulinaryUnitConverter.roundClean(current.qty - usedInStockUnit)
                    if (remaining <= 0.05) onHand.remove(ing.id)
                    else onHand[ing.id] = current.copy(qty = remaining)
                }
            }
            saveInventory(onHand.values.toList(), parseStoreMap(), parseCustomVarietals())
        }
    }

    // --- 4. GROCERY LIST ACTIONS: CHECK-OFF (-> INVENTORY), DELETE (X), EDIT STORE ---
    fun checkOffGroceryItem(itemId: String) = synchronized(ioLock) {
        val items = parseGroceryList().toMutableList()
        val idx = items.indexOfFirst { it.id == itemId }
        if (idx == -1) return
        val boughtItem = items.removeAt(idx)

        saveGroceryList(items)

        val onHand = parseInventoryOnHand().toMutableMap()
        val storeMap = parseStoreMap().toMutableMap()
        val cleanStore = boughtItem.store
            .takeIf { it != "Unassigned" && !it.startsWith("Confirm?") }
            ?: "Unassigned"

        if (cleanStore != "Unassigned") {
            storeMap[boughtItem.id] = cleanStore
        }

        val existing = onHand[boughtItem.id]
        if (existing != null) {
            val addedInExistingUnit = CulinaryUnitConverter.convertIfCompatible(boughtItem.qty, boughtItem.unit, existing.unit)
            onHand[boughtItem.id] = existing.copy(
                qty = CulinaryUnitConverter.roundClean(existing.qty + addedInExistingUnit),
                store = if (cleanStore != "Unassigned") cleanStore else existing.store
            )
        } else {
            onHand[boughtItem.id] = GroceryItem(
                id = boughtItem.id,
                display = boughtItem.display,
                qty = CulinaryUnitConverter.roundClean(boughtItem.qty),
                unit = boughtItem.unit,
                store = cleanStore,
                needsVarietalConfirm = false,
                linkedMeals = mutableSetOf()
            )
        }
        saveInventory(onHand.values.toList(), storeMap, parseCustomVarietals())
    }

    fun deleteGroceryItem(itemId: String) = synchronized(ioLock) {
        val items = parseGroceryList().filterNot { it.id == itemId }
        saveGroceryList(items)
    }

    fun assignStoreToItem(itemId: String, newStore: String, rememberForFuture: Boolean = true) = synchronized(ioLock) {
        val cleanStore = newStore.trim().ifBlank { "Unassigned" }
        val items = parseGroceryList().map {
            if (it.id == itemId) it.copy(store = cleanStore, needsVarietalConfirm = false) else it
        }
        saveGroceryList(items)

        if (rememberForFuture && cleanStore != "Unassigned" && !cleanStore.startsWith("Confirm?")) {
            val storeMap = parseStoreMap().toMutableMap()
            storeMap[itemId] = cleanStore
            saveInventory(parseInventoryOnHand().values.toList(), storeMap, parseCustomVarietals())
        }
    }

    fun addManualGroceryItem(display: String, qty: Double = 1.0, unit: String = "whole") = synchronized(ioLock) {
        val canonicalId = normalizeCanonicalId(display)
        if (canonicalId.isBlank()) return
        val (store, needsConfirm) = resolveStoreStrict(canonicalId, display)
        val items = parseGroceryList().toMutableList()
        val existingIdx = items.indexOfFirst { it.id == canonicalId }
        if (existingIdx >= 0) {
            val old = items[existingIdx]
            old.linkedMeals.add("Manual")
            val addedQty = CulinaryUnitConverter.convertIfCompatible(qty, unit, old.unit)
            items[existingIdx] = old.copy(qty = CulinaryUnitConverter.roundClean(old.qty + addedQty))
        } else {
            items.add(
                GroceryItem(
                    id = canonicalId,
                    display = display.trim(),
                    qty = CulinaryUnitConverter.roundClean(qty),
                    unit = unit.trim().ifBlank { "whole" },
                    store = store,
                    needsVarietalConfirm = needsConfirm,
                    linkedMeals = mutableSetOf("Manual")
                )
            )
        }
        saveGroceryList(items)
    }

    fun getEstablishedStores(): List<String> = synchronized(ioLock) {
        val fromMap = parseStoreMap().values
        val fromOnHand = parseInventoryOnHand().values.map { it.store }
        val fromGroceries = parseGroceryList().map { it.store }
        return (fromMap + fromOnHand + fromGroceries)
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "Unassigned" && !it.startsWith("Confirm?") }
            .distinct()
            .sorted()
    }

    // --- 5. STRICT STORE RESOLUTION (ZERO ASSUMPTION + VARIETAL/BRAND GUARDRAIL) ---
    private fun resolveStoreStrict(canonicalId: String, displayLine: String): Pair<String, Boolean> {
        val storeMap = parseStoreMap()
        val activeVarietals = defaultVarietalKeywords + parseCustomVarietals()
        val exactMatch = storeMap[canonicalId]

        val hasUnusualVarietal = activeVarietals.any { kw ->
            displayLine.contains(kw, ignoreCase = true) && !canonicalId.contains(kw.replace(" ", "_"), ignoreCase = true)
        }

        val baseNounMatch = if (exactMatch == null && canonicalId.contains("_")) {
            val baseTail = canonicalId.substringAfterLast("_")
            storeMap[baseTail] ?: storeMap.entries.firstOrNull { (k, _) -> k.endsWith("_$baseTail") }?.value
        } else null

        return when {
            exactMatch != null && !hasUnusualVarietal -> exactMatch to false
            exactMatch != null && hasUnusualVarietal -> "Confirm? ($exactMatch)" to true
            baseNounMatch != null -> "Confirm? ($baseNounMatch)" to true
            hasUnusualVarietal -> "Confirm?" to true
            else -> "Unassigned" to false
        }
    }

    // --- 6. DYNAMIC GROCERY DIFF WHEN MEAL PLAN CHANGES ---
    private fun reconcileGroceryListForMealChanges(
        removedMealIds: Set<String>,
        addedMealIds: Set<String>
    ) {
        val currentList = parseGroceryList().toMutableList()
        val onHand = parseInventoryOnHand()
        val recipesById = loadAllRecipes().associateBy { it.id }

        if (removedMealIds.isNotEmpty()) {
            val iterator = currentList.iterator()
            while (iterator.hasNext()) {
                val item = iterator.next()
                val removedLinks = item.linkedMeals.intersect(removedMealIds)
                if (removedLinks.isNotEmpty()) {
                    var qtyToSubtract = 0.0
                    for (mealId in removedLinks) {
                        val r = recipesById[mealId] ?: continue
                        qtyToSubtract += r.ingredients
                            .filter { it.id == item.id }
                            .sumOf { ing -> CulinaryUnitConverter.convertIfCompatible(ing.qty, ing.unit, item.unit) }
                    }
                    item.linkedMeals.removeAll(removedMealIds)
                    val newQty = CulinaryUnitConverter.roundClean(item.qty - qtyToSubtract)
                    if (item.linkedMeals.isEmpty() || newQty <= 0.05) {
                        iterator.remove()
                    } else {
                        val idx = currentList.indexOfFirst { it.id == item.id }
                        if (idx >= 0) currentList[idx] = item.copy(qty = newQty)
                    }
                }
            }
        }

        for (mealId in addedMealIds) {
            val recipe = recipesById[mealId] ?: continue
            for (ing in recipe.ingredients) {
                if (ing.isStaple || ing.isOptional) continue
                val stockItem = onHand[ing.id]
                val inStockInRecipeUnit = if (stockItem != null) {
                    CulinaryUnitConverter.convertIfCompatible(stockItem.qty, stockItem.unit, ing.unit)
                } else 0.0

                val existingGroceryIdx = currentList.indexOfFirst { it.id == ing.id }

                if (existingGroceryIdx >= 0) {
                    val existing = currentList[existingGroceryIdx]
                    existing.linkedMeals.add(mealId)
                    val addedInExistingUnit = CulinaryUnitConverter.convertIfCompatible(ing.qty, ing.unit, existing.unit)
                    currentList[existingGroceryIdx] = existing.copy(
                        qty = CulinaryUnitConverter.roundClean(existing.qty + addedInExistingUnit)
                    )
                } else {
                    val netNeeded = CulinaryUnitConverter.roundClean((ing.qty - inStockInRecipeUnit).coerceAtLeast(0.0))
                    if (netNeeded > 0.0) {
                        val (store, needsConfirm) = resolveStoreStrict(ing.id, ing.display)
                        currentList.add(
                            GroceryItem(
                                id = ing.id,
                                display = ing.display,
                                qty = netNeeded,
                                unit = ing.unit,
                                store = store,
                                needsVarietalConfirm = needsConfirm,
                                linkedMeals = mutableSetOf(mealId)
                            )
                        )
                    }
                }
            }
        }

        saveGroceryList(currentList)
    }

    // --- 7. USER-AGNOSTIC WORKWEEK & PRE-WEEKEND MEAL REVIEW DETECTION ---
    fun shouldTriggerPreWeekendReview(
        workSchedule: Map<String, String> = emptyMap(),
        today: LocalDate = LocalDate.now()
    ): Boolean = synchronized(ioLock) {
        val offDays = resolveOffDays(workSchedule)
        val todayShort = today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
        val tomorrowShort = today.plusDays(1).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)

        val isTodayWorkday = offDays.none { it.equals(todayShort, ignoreCase = true) }
        val isTomorrowOffDay = offDays.any { it.equals(tomorrowShort, ignoreCase = true) }
        if (!isTodayWorkday || !isTomorrowOffDay) return false

        val nextWorkweekStart = resolveNextWorkweekStartDate(workSchedule, today)
        return getActiveWeekMeals(nextWorkweekStart).isEmpty()
    }

    fun resolveCurrentOrUpcomingWeekAnchor(
        workSchedule: Map<String, String> = emptyMap(),
        today: LocalDate = LocalDate.now()
    ): String = synchronized(ioLock) {
        val activeRegex = Regex("""^## Week of (\d{4}-\d{2}-\d{2}) \(Active\)""")
        val sourceFile = listOf(mealPlanFile, legacyMealPlanFile).firstOrNull { it.exists() }
        if (sourceFile != null) {
            VaultFileStore.readTextSafe(sourceFile).lines().forEach { line ->
                val match = activeRegex.find(line.trim())
                if (match != null) return match.groupValues[1]
            }
        }
        return resolveNextWorkweekStartDate(workSchedule, today)
    }

    private fun resolveOffDays(workSchedule: Map<String, String>): Set<String> {
        val fromSchedule = workSchedule.filterValues { value ->
            val v = value.trim()
            v.isEmpty() || v.equals("Off", ignoreCase = true) || v.equals("None", ignoreCase = true) || v.equals("Weekend", ignoreCase = true)
        }.keys
        return if (fromSchedule.isNotEmpty()) fromSchedule else setOf("Sat", "Sun")
    }

    private fun resolveNextWorkweekStartDate(workSchedule: Map<String, String>, fromDate: LocalDate): String {
        val offDays = resolveOffDays(workSchedule)
        for (offset in 0L..7L) {
            val candidate = fromDate.plusDays(offset)
            val prevDayShort = candidate.minusDays(1).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
            val candidateShort = candidate.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
            val prevWasOff = offDays.any { it.equals(prevDayShort, ignoreCase = true) }
            val candidateIsWork = offDays.none { it.equals(candidateShort, ignoreCase = true) }
            if (prevWasOff && candidateIsWork) {
                return candidate.toString()
            }
        }
        return fromDate.toString()
    }

    // --- 8. FOLDER AUTO-INGEST & MARKDOWN SANITIZER (04_Library/Recipes/) ---
    fun sanitizeAndSaveExtractedRecipe(
        rawTitle: String,
        rawLlmMarkdown: String,
        sourceFileToArchive: File? = null
    ): File = synchronized(ioLock) {
        val cleanLines = rawLlmMarkdown
            .lines()
            .filterNot { it.trim().startsWith("```") }

        val slug = normalizeCanonicalId(rawTitle).ifBlank { "recipe_${System.currentTimeMillis()}" }
        val targetFile = File(recipesDir, "$slug.md")

        val hasTitle = cleanLines.any { it.trim().startsWith("title:") }
        val hasSlot = cleanLines.any { it.trim().startsWith("slot:") }

        val sb = StringBuilder()
        if (!hasTitle) sb.appendLine("title: \"${rawTitle.replace("\"", "")}\"")
        if (!hasSlot) sb.appendLine("slot: dinner")
        sb.appendLine(cleanLines.joinToString("\n").trim())

        writeTextAtomically(targetFile, sb.toString())

        if (sourceFileToArchive != null && sourceFileToArchive.exists() && sourceFileToArchive.parentFile == recipesDir) {
            val archivedDest = File(sourceFilesArchiveDir, sourceFileToArchive.name)
            runCatching { sourceFileToArchive.copyTo(archivedDest, overwrite = true); sourceFileToArchive.delete() }
        }
        return targetFile
    }

    fun ingestPendingRecipesInFolder(
        extractorCallback: (sourceBinary: File, suggestedTitle: String) -> String?
    ): List<File> = synchronized(ioLock) {
        val createdOrUpdated = mutableListOf<File>()
        val files = recipesDir.listFiles() ?: return emptyList()

        for (file in files) {
            if (file.isDirectory || VaultFileStore.isIgnoredSyncFile(file)) continue
            val ext = file.extension.lowercase(Locale.US)

            if (ext in setOf("pdf", "jpg", "jpeg", "png", "webp")) {
                val rawStructured = extractorCallback(file, file.nameWithoutExtension)
                if (!rawStructured.isNullOrBlank()) {
                    val saved = sanitizeAndSaveExtractedRecipe(file.nameWithoutExtension, rawStructured, file)
                    createdOrUpdated.add(saved)
                }
            } else if (ext == "md") {
                val content = VaultFileStore.readTextSafe(file)
                if (!content.contains("## Ingredients", ignoreCase = true) &&
                    content.contains("Attachment:", ignoreCase = true)
                ) {
                    val relPath = Regex("""Attachment:\s*([^\n\r]+)""", RegexOption.IGNORE_CASE)
                        .find(content)?.groupValues?.get(1)?.trim()
                    if (!relPath.isNullOrBlank()) {
                        val attachedFile = File(vaultRoot, relPath).takeIf { it.exists() }
                            ?: File(recipesDir, File(relPath).name).takeIf { it.exists() }
                        if (attachedFile != null) {
                            val rawStructured = extractorCallback(attachedFile, file.nameWithoutExtension)
                            if (!rawStructured.isNullOrBlank()) {
                                val saved = sanitizeAndSaveExtractedRecipe(file.nameWithoutExtension, rawStructured, null)
                                createdOrUpdated.add(saved)
                            }
                        }
                    }
                }
            }
        }
        return createdOrUpdated
    }

    // --- MARKDOWN PARSERS & ATOMIC WRITERS ---

    private fun readHouseholdInventoryNames(): List<String> {
        if (!householdInventoryFile.exists()) return emptyList()
        return VaultFileStore.readTextSafe(householdInventoryFile)
            .lines()
            .mapNotNull { line ->
                val m = Regex("""^\s*-\s*\[\s*]\s*(.+)$""").find(line)
                m?.groupValues?.get(1)?.trim()
            }
    }

    fun parseGroceryList(): List<GroceryItem> = synchronized(ioLock) {
        if (!groceryFile.exists()) return emptyList()
        val regex = Regex("""^- \[([a-z0-9_]+)] (.*?) \| qty: ([0-9.]+) \| unit: (.*?) \| store: (.*?) \| varietal_confirm: (true|false) \| meals: (.*)$""")
        return VaultFileStore.readTextSafe(groceryFile).lines().mapNotNull { line ->
            val m = regex.find(line.trim()) ?: return@mapNotNull null
            GroceryItem(
                id = m.groupValues[1],
                display = m.groupValues[2].trim(),
                qty = m.groupValues[3].toDoubleOrNull() ?: 1.0,
                unit = m.groupValues[4].trim(),
                store = m.groupValues[5].trim(),
                needsVarietalConfirm = m.groupValues[6].toBoolean(),
                linkedMeals = m.groupValues[7].split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
            )
        }
    }

    fun saveGroceryList(items: List<GroceryItem>) = synchronized(ioLock) {
        val sb = StringBuilder("# Rolling Grocery List\n\n")
        items.forEach { item ->
            val mealsStr = item.linkedMeals.ifEmpty { setOf("Manual") }.joinToString(", ")
            sb.appendLine("- [${item.id}] ${item.display} | qty: ${CulinaryUnitConverter.roundClean(item.qty)} | unit: ${item.unit} | store: ${item.store} | varietal_confirm: ${item.needsVarietalConfirm} | meals: $mealsStr")
        }
        writeTextAtomically(groceryFile, sb.toString())
    }

    fun parseInventoryOnHand(): Map<String, GroceryItem> = synchronized(ioLock) {
        if (!legacyInventoryFile.exists()) return emptyMap()
        val regex = Regex("""^- \[([a-z0-9_]+)] (.*?) \| qty: ([0-9.]+) \| unit: (.*?) \| store: (.*)$""")
        val map = mutableMapOf<String, GroceryItem>()
        var inOnHand = false
        for (line in VaultFileStore.readTextSafe(legacyInventoryFile).lines()) {
            if (line.startsWith("## On Hand")) { inOnHand = true; continue }
            if (line.startsWith("## ")) { inOnHand = false; continue }
            if (inOnHand) {
                val m = regex.find(line.trim()) ?: continue
                val id = m.groupValues[1]
                map[id] = GroceryItem(
                    id = id,
                    display = m.groupValues[2].trim(),
                    qty = m.groupValues[3].toDoubleOrNull() ?: 1.0,
                    unit = m.groupValues[4].trim(),
                    store = m.groupValues[5].trim(),
                    needsVarietalConfirm = false,
                    linkedMeals = mutableSetOf()
                )
            }
        }
        return map
    }

    fun parseStoreMap(): Map<String, String> = synchronized(ioLock) {
        if (!legacyInventoryFile.exists()) return emptyMap()
        val map = mutableMapOf<String, String>()
        var inStoreMap = false
        for (line in VaultFileStore.readTextSafe(legacyInventoryFile).lines()) {
            if (line.startsWith("## Established Store Map")) { inStoreMap = true; continue }
            if (line.startsWith("## ")) { inStoreMap = false; continue }
            if (inStoreMap && line.trim().startsWith("- ")) {
                val parts = line.trim().removePrefix("- ").split(":", limit = 2)
                if (parts.size == 2) map[parts[0].trim()] = parts[1].trim()
            }
        }
        return map
    }

    fun parseCustomVarietals(): Set<String> = synchronized(ioLock) {
        if (!legacyInventoryFile.exists()) return emptySet()
        val set = mutableSetOf<String>()
        var inVarietals = false
        for (line in VaultFileStore.readTextSafe(legacyInventoryFile).lines()) {
            if (line.startsWith("## Varietal Guardrails")) { inVarietals = true; continue }
            if (line.startsWith("## ")) { inVarietals = false; continue }
            if (inVarietals && line.trim().startsWith("- ")) {
                val kw = line.trim().removePrefix("- ").trim().lowercase(Locale.US)
                if (kw.isNotBlank()) set.add(kw)
            }
        }
        return set
    }

    fun saveInventory(
        onHand: List<GroceryItem>,
        storeMap: Map<String, String>,
        customVarietals: Set<String>
    ) {
        // Sole SSOT write path: sync additions into Household_Inventory.md without creating 03_Life_Admin/inventory.md
        val existingText = if (householdInventoryFile.exists()) {
            VaultFileStore.readTextSafe(householdInventoryFile)
        } else {
            "# Household Inventory\n\n## Pantry\n"
        }
        val existingLower = existingText.lowercase(Locale.US)
        val additions = onHand
            .map { it.display.trim() }
            .filter { it.isNotBlank() && !existingLower.contains(it.lowercase(Locale.US)) }
        if (additions.isEmpty()) return
        val updated = buildString {
            append(existingText.trimEnd())
            appendLine()
            additions.forEach { appendLine("- [ ] $it") }
        }
        writeTextAtomically(householdInventoryFile, updated)
    }

    fun getActiveWeekMeals(weekStartDate: String): List<PlannedMeal> = synchronized(ioLock) {
        val header = "## Week of $weekStartDate"
        val sourceLines = listOf(mealPlanFile, legacyMealPlanFile)
            .firstOrNull { it.exists() && VaultFileStore.readTextSafe(it).contains(header) }
            ?.let { VaultFileStore.readTextSafe(it).lines() }
            ?: return emptyList()
        val startIdx = sourceLines.indexOfFirst { it.startsWith(header) }
        if (startIdx == -1) return emptyList()

        val result = mutableListOf<PlannedMeal>()
        val mealRegex = Regex("""^- \[(x| )] \[(dinner|breakfast)] (.*?) \| id: ([a-z0-9_]+)(?: \| cooked: (.*))?$""")
        for (i in (startIdx + 1) until sourceLines.size) {
            val line = sourceLines[i].trim()
            if (line.startsWith("## Week of ")) break
            val m = mealRegex.find(line) ?: continue
            result.add(
                PlannedMeal(
                    recipeId = m.groupValues[4].trim(),
                    title = m.groupValues[3].trim(),
                    slot = if (m.groupValues[2] == "breakfast") MealSlot.BREAKFAST else MealSlot.DINNER,
                    isCooked = m.groupValues[1] == "x",
                    cookedDate = m.groupValues[5].takeIf { it.isNotBlank() }?.trim()
                )
            )
        }
        return result
    }

    private fun writeActiveWeekToMealPlan(
        weekStartDate: String,
        dinners: List<PlannedMeal>,
        breakfasts: List<PlannedMeal>
    ) {
        val existingContent = if (mealPlanFile.exists()) VaultFileStore.readTextSafe(mealPlanFile) else "# Meal Plan History\n"
        val blockBuilder = StringBuilder()
        blockBuilder.appendLine("## Week of $weekStartDate (Active)")
        blockBuilder.appendLine("### Dinners (Max 5)")
        dinners.take(5).forEach { m ->
            val chk = if (m.isCooked) "x" else " "
            val cookedSuffix = if (m.isCooked && m.cookedDate != null) " | cooked: ${m.cookedDate}" else ""
            blockBuilder.appendLine("- [$chk] [dinner] ${m.title} | id: ${m.recipeId}$cookedSuffix")
        }
        blockBuilder.appendLine("\n### Breakfasts (Max 5)")
        breakfasts.take(5).forEach { m ->
            val chk = if (m.isCooked) "x" else " "
            val cookedSuffix = if (m.isCooked && m.cookedDate != null) " | cooked: ${m.cookedDate}" else ""
            blockBuilder.appendLine("- [$chk] [breakfast] ${m.title} | id: ${m.recipeId}$cookedSuffix")
        }
        blockBuilder.appendLine()

        val weekRegex = Regex("""## Week of $weekStartDate[\s\S]*?(?=(## Week of |\z))""")
        val updated = if (weekRegex.containsMatchIn(existingContent)) {
            existingContent.replace(weekRegex, blockBuilder.toString())
        } else {
            val archivedOld = existingContent.replace(" (Active)", " (Archived)")
            if (archivedOld.contains("# Meal Plan History")) {
                archivedOld.replaceFirst(
                    "# Meal Plan History",
                    "# Meal Plan History\n\n${blockBuilder.toString().trimEnd()}"
                )
            } else {
                "# Meal Plan History\n\n${blockBuilder.toString().trimEnd()}\n\n$archivedOld"
            }
        }
        writeTextAtomically(mealPlanFile, updated)
    }

    fun loadAllRecipes(): List<RecipeCard> = synchronized(ioLock) {
        return recipesDir.listFiles { f ->
            f.isFile && !VaultFileStore.isIgnoredSyncFile(f) && f.extension.equals("md", ignoreCase = true)
        }?.mapNotNull { file -> parseRecipeMarkdown(file) }
            ?: emptyList()
    }

    /**
     * Parses BOTH standard Markdown recipes (## Ingredients + ## Directions/Instructions)
     * AND legacy pipe-formatted recipes.
     */
    private fun parseRecipeMarkdown(file: File): RecipeCard {
        val lines = VaultFileStore.readTextSafe(file).lines()
        val id = normalizeCanonicalId(file.nameWithoutExtension)

        val frontmatterTitle = lines.firstOrNull { it.trim().startsWith("title:", ignoreCase = true) }
            ?.substringAfter(":")?.trim()?.removeSurrounding("\"")?.removeSurrounding("'")
        val h1Title = lines.firstOrNull { it.trim().startsWith("# ") }
            ?.trim()?.removePrefix("# ")?.trim()
        val title = frontmatterTitle?.takeIf { it.isNotBlank() }
            ?: h1Title?.takeIf { it.isNotBlank() }
            ?: file.nameWithoutExtension.replace("_", " ").replace("-", " ")

        val slotStr = lines.firstOrNull { it.trim().startsWith("slot:", ignoreCase = true) }
            ?.substringAfter(":")?.trim()?.lowercase(Locale.US)
            ?: "dinner"

        // 1. Try legacy pipe-formatted ingredient lines first
        val pipeRegex = Regex("""^- \[([a-z0-9_]+)] (.*?) \| qty: ([0-9.]+) \| unit: (.*?) \| staple: (true|false)$""")
        val parsedIngredients = mutableListOf<RecipeIngredient>()
        lines.forEach { line ->
            val m = pipeRegex.find(line.trim())
            if (m != null) {
                parsedIngredients.add(
                    RecipeIngredient(
                        id = normalizeCanonicalId(m.groupValues[1]),
                        display = m.groupValues[2].trim(),
                        qty = m.groupValues[3].toDoubleOrNull() ?: 1.0,
                        unit = m.groupValues[4].trim(),
                        isStaple = m.groupValues[5].toBoolean(),
                        isOptional = m.groupValues[2].contains("optional", ignoreCase = true)
                    )
                )
            }
        }

        // 2. Standard Markdown "## Ingredients" bullet parser (covers LocalPdfRecipeParser, URL imports, Obsidian notes)
        if (parsedIngredients.isEmpty()) {
            var inIngredients = false
            for (rawLine in lines) {
                val trimmed = rawLine.trim()
                if (Regex("""^#{1,3}\s+ingredients\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
                    inIngredients = true
                    continue
                }
                if (inIngredients && trimmed.startsWith("#")) {
                    break
                }
                if (inIngredients && (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• "))) {
                    val bulletBody = trimmed.substring(2)
                        .replace(Regex("""^\[[ xX]]\s*"""), "")
                        .trim()
                    if (bulletBody.isNotBlank()) {
                        // Guardrail: never treat leaked Step headers or long cooking prose as ingredients
                        val looksLikeLeakedStep = Regex("""^step\s+\d+\b""", RegexOption.IGNORE_CASE).containsMatchIn(bulletBody) ||
                                (bulletBody.length > 130 && bulletBody.contains(". "))
                        if (looksLikeLeakedStep) {
                            break
                        }
                        parsedIngredients.add(parseNaturalIngredientLine(bulletBody))
                    }
                }
            }
        }

        // 3. Parse Directions / Instructions / Method / Steps into both full text and ordered step list
        val stepLines = mutableListOf<String>()
        var inSteps = false
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (Regex("""^#{1,3}\s+(directions|instructions|method|preparation|steps)\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) {
                inSteps = true
                continue
            }
            if (inSteps && trimmed.startsWith("#")) {
                break
            }
            if (inSteps && trimmed.isNotBlank()) {
                stepLines.add(trimmed)
            }
        }

        val parsedSteps = mutableListOf<String>()
        val numberedPrefix = Regex("""^(?:\d+[.)]|[-*•])\s+(.+)$""")
        for (sLine in stepLines) {
            val m = numberedPrefix.find(sLine)
            if (m != null) {
                parsedSteps.add(m.groupValues[1].trim())
            } else if (parsedSteps.isEmpty()) {
                parsedSteps.add(sLine)
            } else {
                parsedSteps[parsedSteps.lastIndex] = "${parsedSteps.last()} $sLine"
            }
        }

        val imagePath = lines.firstOrNull { it.trim().startsWith("image:", ignoreCase = true) }
            ?.substringAfter(":")?.trim()?.removeSurrounding("\"").orEmpty()
        val sourceUrl = lines.firstOrNull { it.trim().startsWith("source:", ignoreCase = true) }
            ?.substringAfter(":")?.trim()?.removeSurrounding("\"").orEmpty()
        val servings = lines.firstOrNull { it.trim().startsWith("servings:", ignoreCase = true) }
            ?.substringAfter(":")?.trim()?.removeSurrounding("\"").orEmpty()

        return RecipeCard(
            id = id,
            title = title,
            defaultSlot = if (slotStr == "breakfast") MealSlot.BREAKFAST else MealSlot.DINNER,
            ingredients = parsedIngredients,
            instructions = stepLines.joinToString("\n").trim(),
            imagePath = imagePath,
            sourceUrl = sourceUrl,
            servings = servings,
            filePath = file.absolutePath,
            parsedStepList = parsedSteps,
            needsParsing = parsedIngredients.isEmpty()
        )
    }

    private fun parseNaturalIngredientLine(rawLine: String): RecipeIngredient {
        val qtyRegex = Regex("""^(\d+(?:\s+\d+/\d+|/\d+|\.\d+)?|[½⅓⅔¼¾⅛⅜⅝⅞])\s*([a-zA-Z.]+)?\s*(.*)$""")
        val m = qtyRegex.find(rawLine.trim())
        val qty = m?.groupValues?.get(1)?.let { parseFractionToDouble(it) } ?: 1.0
        val candidateUnit = m?.groupValues?.get(2)?.lowercase(Locale.US)?.replace(".", "").orEmpty()
        val knownUnits = setOf(
            "cup", "cups", "tbsp", "tablespoon", "tablespoons", "tsp", "teaspoon", "teaspoons",
            "oz", "ounce", "ounces", "lb", "lbs", "pound", "pounds", "g", "gram", "grams",
            "kg", "ml", "l", "clove", "cloves", "can", "cans", "bunch", "stalk", "stalks",
            "sprig", "sprigs", "slice", "slices", "piece", "pieces", "pinch", "dash"
        )
        val unit = if (candidateUnit in knownUnits) candidateUnit else "whole"
        val core = cleanIngredientCoreName(rawLine)
        val canonicalId = normalizeCanonicalId(core).ifBlank { normalizeCanonicalId(rawLine) }
        val coreTokens = tokenizeCore(core)
        val stapleAllowedWords = setOf(
            "kosher", "sea", "table", "flaky", "fine", "coarse", "salt",
            "black", "white", "cracked", "ground", "pepper", "peppercorn",
            "water", "boiling", "ice", "cube",
            "olive", "vegetable", "canola", "neutral", "cooking", "oil", "spray"
        )
        val stapleCoreNouns = setOf("salt", "pepper", "peppercorn", "water", "ice", "oil", "spray")
        val isStaple = core.isNotBlank() &&
                (core in pantryStapleKeywords ||
                        (coreTokens.isNotEmpty() &&
                                coreTokens.all { it in stapleAllowedWords } &&
                                coreTokens.any { it in stapleCoreNouns }))
        val isOptional = rawLine.contains("(optional)", ignoreCase = true) ||
                rawLine.contains(", optional", ignoreCase = true) ||
                rawLine.contains("if using", ignoreCase = true)

        return RecipeIngredient(
            id = canonicalId,
            display = rawLine.trim(),
            qty = qty,
            unit = unit,
            isStaple = isStaple,
            isOptional = isOptional
        )
    }

    private fun parseFractionToDouble(token: String): Double {
        val t = token.trim()
        val unicodeMap = mapOf(
            "½" to 0.5, "⅓" to 0.33, "⅔" to 0.67, "¼" to 0.25, "¾" to 0.75,
            "⅛" to 0.125, "⅜" to 0.375, "⅝" to 0.625, "⅞" to 0.875
        )
        unicodeMap[t]?.let { return it }
        if (t.contains(" ") && t.contains("/")) {
            val parts = t.split(" ", limit = 2)
            val whole = parts[0].toDoubleOrNull() ?: 0.0
            val frac = parseFractionToDouble(parts[1])
            return whole + frac
        }
        if (t.contains("/")) {
            val parts = t.split("/", limit = 2)
            val num = parts[0].toDoubleOrNull() ?: 1.0
            val den = parts[1].toDoubleOrNull()?.takeIf { it != 0.0 } ?: 1.0
            return num / den
        }
        return t.toDoubleOrNull() ?: 1.0
    }

    private fun splitGluedUnits(raw: String): String =
        raw.replace(
            Regex(
                """(\d)(tablespoons?|tbsp\.?|teaspoons?|tsp\.?|cups?|ounces?|oz\.?|pounds?|lbs?\.?|grams?|g|kilograms?|kg|milliliters?|ml|liters?|l)\b""",
                RegexOption.IGNORE_CASE
            ),
            "$1 $2"
        )

    private fun normalizeShoppingEntity(label: String): String {
        val l = label.trim().lowercase(Locale.US)
        return when {
            Regex("""\borange\s+zest\b|\bzest\s+of\b.*\borange\b|\bfresh(?:ly)?\s+(?:squeezed\s+)?orange\s+juice\b""").containsMatchIn(l) -> "Oranges"
            Regex("""\blemon\s+zest\b|\bzest\s+of\b.*\blemon\b|\bfresh(?:ly)?\s+(?:squeezed\s+)?lemon\s+juice\b|^lemon\s+juice$""").containsMatchIn(l) -> "Lemons"
            Regex("""\blime\s+zest\b|\bzest\s+of\b.*\blime\b|\bfresh(?:ly)?\s+(?:squeezed\s+)?lime\s+juice\b|^lime\s+juice$""").containsMatchIn(l) -> "Limes"
            Regex("""\bgrapefruit\s+zest\b|\bfresh(?:ly)?\s+(?:squeezed\s+)?grapefruit\s+juice\b""").containsMatchIn(l) -> "Grapefruit"
            Regex("""\bscallion\s+(?:whites?|greens?)\b|\bgreen\s+onion\s+(?:whites?|greens?)\b""").containsMatchIn(l) -> "Scallions"
            Regex("""\begg\s+(?:yolks?|whites?)\b""").containsMatchIn(l) -> "Eggs"
            Regex("""^(?:fresh\s+)?garlic\s+cloves?$|^cloves?\s+garlic$""").matches(l) -> "Garlic"
            else -> label
        }
    }

    private fun cleanGroceryLabel(display: String): String {
        var s = splitGluedUnits(display)
            .replace(Regex("""\([^)]*\)"""), " ")
            .replace(Regex("""\s*;.*$"""), "")
            .replace(
                Regex(
                    """\s*,\s*(?:peeled|cut|chopped|minced|diced|sliced|divided|grated|roughly|finely|thinly|coarsely|toasted|softened|melted|drained|rinsed|trimmed|cored|seeded|halved|quartered|plus\s+more|for\s+serving|for\s+garnish|optional|at\s+room\s+temperature).*$""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .trim()

        val connectorRegex = Regex("""^(?:\+|&|plus\b|and\b)\s*""", RegexOption.IGNORE_CASE)
        val qtyRegex = Regex(
            """^(?:about\s+|approx\.?\s+)?(?:\d+(?:\s+\d+/\d+|\s*[½⅓⅔¼¾⅛⅜⅝⅞]|/\d+|\.\d+)?|[½⅓⅔¼¾⅛⅜⅝⅞])(?:\s*(?:to|-|–)\s*(?:\d+(?:\s+\d+/\d+|/\d+|\.\d+)?|[½⅓⅔¼¾⅛⅜⅝⅞]))?\s*""",
            RegexOption.IGNORE_CASE
        )
        val unitRegex = Regex(
            """^(?:\d+-?(?:oz|ounce|lb|pound|g|gram)\s+)?(?:tablespoons?|tbsp\.?|teaspoons?|tsp\.?|cups?|ounces?|oz\.?|fluid\s+ounces?|fl\.?\s*oz\.?|pounds?|lbs?\.?|grams?|g\.?|kilograms?|kg\.?|milliliters?|ml\.?|liters?|l\.?|pints?|quarts?|cloves?|bunches?|bunch|stalks?|sprigs?|slices?|pieces?|cans?|jars?|packages?|pkgs?\.?|sticks?|heads?|pinch(?:es)?|dash(?:es)?|medium|large|small|whole)\b\s*(?:of\s+)?""",
            RegexOption.IGNORE_CASE
        )

        // Loop handles compound measurements like "2 tbsp + 1 tsp of salt" or "1 cup plus 2 tbsp"
        repeat(4) {
            val before = s
            s = s.replace(connectorRegex, "").trim()
            s = s.replace(qtyRegex, "").trim()
            s = s.replace(unitRegex, "").trim()
            s = s.replace(Regex("""^of\s+""", RegexOption.IGNORE_CASE), "").trim()
            if (s == before) return@repeat
        }

        // Strip adverbial prep prefixes ("finely grated fresh ginger" -> "fresh ginger")
        s = s.replace(
            Regex("""^(?:finely|roughly|thinly|coarsely|freshly)\s+[a-z]+\s+""", RegexOption.IGNORE_CASE),
            ""
        ).trim()

        s = s.replace(Regex("""\s{2,}"""), " ")
            .trimStart(',', '-', '•', '+', ' ')
            .trim()

        val mapped = normalizeShoppingEntity(if (s.length >= 2) s else display.trim())
        return mapped.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
    }

    private fun cleanIngredientCoreName(raw: String): String {
        val normalizedInput = normalizeShoppingEntity(splitGluedUnits(raw))
        val stripped = normalizedInput
            .lowercase(Locale.US)
            .replace(Regex("""\[[^]]*]"""), " ")
            .replace(Regex("""•.*$"""), " ")
            .replace(Regex("""\([^)]*\)"""), " ")
            .replace(Regex(""";.*$"""), " ")
            .replace(Regex("""\b\d+(?:/\d+|\.\d+)?\b"""), " ")
            .replace(Regex("""[½⅓⅔¼¾⅛⅜⅝⅞]"""), " ")
            .replace(Regex("""[^a-z\s-]"""), " ")
        val tokens = stripped.split(Regex("""\s+"""))
            .map { singularize(it.trim('-')) }
            .filter { it.length >= 2 && it !in ingredientNoiseWords }
        return tokens.joinToString(" ").trim()
    }

    private fun tokenizeCore(core: String): Set<String> =
        core.split(Regex("""\s+""")).filter { it.length >= 2 }.toSet()

    private fun singularize(word: String): String {
        return when {
            word.endsWith("ies") && word.length > 4 -> word.dropLast(3) + "y"
            word.endsWith("oes") && word.length > 4 -> word.dropLast(2)
            word.endsWith("ches") || word.endsWith("shes") || word.endsWith("xes") -> word.dropLast(2)
            word.endsWith("s") && !word.endsWith("ss") && word.length > 3 -> word.dropLast(1)
            else -> word
        }
    }

    private fun ingredientMatchesStock(
        ing: RecipeIngredient,
        stockCores: List<String>,
        stockTokenSets: List<Set<String>>
    ): Boolean {
        val ingCore = cleanIngredientCoreName(ing.display)
        if (ingCore.isBlank()) return false
        val ingTokens = tokenizeCore(ingCore)
        if (ingTokens.isEmpty()) return false

        for (i in stockCores.indices) {
            val sCore = stockCores[i]
            val sTokens = stockTokenSets.getOrNull(i) ?: continue
            if (sCore == ingCore) return true
            if (sCore.length >= 4 && (ingCore.contains(sCore) || sCore.contains(ingCore))) return true
            // Match when all meaningful words of the shorter ingredient name appear in the other (e.g., "butter" in "unsalted butter")
            val smaller = if (sTokens.size <= ingTokens.size) sTokens else ingTokens
            val larger = if (sTokens.size <= ingTokens.size) ingTokens else sTokens
            if (smaller.isNotEmpty() && larger.containsAll(smaller)) return true
        }
        return false
    }

    private fun normalizeCanonicalId(raw: String): String {
        return raw.lowercase(Locale.US).trim()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .removeSuffix("s")
            .ifBlank { raw.lowercase(Locale.US).trim().replace(Regex("[^a-z0-9]+"), "_") }
    }

    private fun writeTextAtomically(target: File, content: String) {
        VaultFileStore.atomicWriteText(target, content)
    }
}
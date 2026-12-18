package com.example.mark2.ui.dashboard

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.InventoryZoneItem
import com.example.mark2.data.MarkdownListItem
import com.example.mark2.data.StoreGroupedGroceryItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.ExpiringInventoryItem
import com.example.mark2.domain.KitchenInventoryAnalyzer
import com.example.mark2.domain.LocalPdfRecipeParser
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.ParsedMealPlanItem
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import com.example.mark2.worker.MealSlot
import com.example.mark2.worker.RecipeCard
import com.example.mark2.worker.SousChefEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private enum class KitchenOverlay {
    NONE,
    GROCERY,
    MEAL_PLAN,
    RECIPES
}

private data class GroupedGroceriesResult(
    val byStore: LinkedHashMap<String, List<MarkdownListItem>>,
    val unassigned: List<MarkdownListItem>
)

@Composable
fun SousChefPane(
    repository: VaultRepository,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onOpenVaultFile: (String) -> Unit,
    onOpenStationChat: (MarkStation) -> Unit = {}
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotionEnabled()

    var sousChefEngine by remember { mutableStateOf<SousChefEngine?>(null) }
    var allRecipes by remember { mutableStateOf<List<RecipeCard>>(emptyList()) }

    // Persisted Experimental Fridge View toggle (OFF by default -> clean Bento/List layout first)
    val experimentalFridgeEnabled by repository.experimentalFridgeEnabled.collectAsState()
    val isListView = !experimentalFridgeEnabled

    // Only evaluate random-encounter Fridge Post-Its when Experimental Fridge View is enabled
    LaunchedEffect(experimentalFridgeEnabled) {
        if (experimentalFridgeEnabled) {
            repository.evaluateFridgePostIts()
        }
    }

    // Live Kitchen Vault state
    val inventoryItems by repository.zonedInventory.collectAsState()
    val storeGroupedGroceries by repository.storeGroupedGroceries.collectAsState()
    val rawGroceries by repository.groceries.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val mealPlanText by repository.mealPlan.collectAsState()
    val fridgePostItsData by repository.fridgePostIts.collectAsState()
    val recentMutations by repository.recentMutations.collectAsState()

    // Shared interactive states for overlays, recipes & receipts
    var activeOverlay by remember { mutableStateOf(KitchenOverlay.NONE) }
    var stageReceiptBanner by remember { mutableStateOf<String?>(null) }
    var recipeRefreshTick by remember { mutableIntStateOf(0) }
    var selectedSlot by remember { mutableStateOf(MealSlot.DINNER) }
    var recipeSearchQuery by remember { mutableStateOf("") }
    var expandedRecipeId by remember { mutableStateOf<String?>(null) }
    var recentlyCookedMeal by remember { mutableStateOf<String?>(null) }

    var recipePendingDelete by remember { mutableStateOf<RecipeCard?>(null) }
    var recipePendingRename by remember { mutableStateOf<RecipeCard?>(null) }
    var renameDraftText by remember { mutableStateOf("") }
    var isImportingPdf by remember { mutableStateOf(false) }
    var showPasteDialog by remember { mutableStateOf(false) }
    var pastedRecipeText by remember { mutableStateOf("") }

    // Derived deterministic Kitchen models
    val expiringItems = remember(inventoryItems) {
        KitchenInventoryAnalyzer.findExpiringSoon(inventoryItems)
    }
    val parsedMeals = remember(mealPlanText) {
        KitchenInventoryAnalyzer.parseMealPlan(mealPlanText)
    }
    val groupedGroceries = remember(storeGroupedGroceries, rawGroceries) {
        groupGroceriesStrictlyByStore(storeGroupedGroceries, rawGroceries)
    }
    val dynamicStoreOptions = remember(preferences, groupedGroceries) {
        val fromPrefs = preferences.groceryPreferences.map { it.preferredStore }
        val fromActive = groupedGroceries.byStore.keys.toList()
        (fromPrefs + fromActive)
            .map { normalizeKitchenStoreName(it) }
            .filter { it.isNotBlank() && !it.equals("General", true) && !it.equals("Unassigned", true) }
            .distinct()
    }

    val householdNames = remember(inventoryItems) {
        inventoryItems.filter { !it.checked }.map { it.name }
    }
    LaunchedEffect(householdNames, recentMutations, recipeRefreshTick) {
        val (engine, ranked) = withContext(Dispatchers.IO) {
            val eng = sousChefEngine ?: SousChefEngine(MarkConfig.VAULT_ROOT)
            eng to eng.getRecipesRankedAgainstHouseholdInventory(householdNames)
        }
        sousChefEngine = engine
        allRecipes = ranked
    }

    // PDF / Photo Recipe Importer (preserves LocalPdfRecipeParser & auto-ingestion into 04_Library/Recipes/)
    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isImportingPdf = true
            scope.launch(Dispatchers.IO) {
                val res = LocalPdfRecipeParser.importFromUri(
                    context = context,
                    uri = uri,
                    recipesDir = MarkConfig.RECIPES_DIR
                )
                if (res.success && res.savedFile != null) {
                    repository.recordFileMutation("04_Library/Recipes/${res.savedFile.name}")
                }
                withContext(Dispatchers.Main) {
                    isImportingPdf = false
                    if (res.success) {
                        recipeRefreshTick++
                        stageReceiptBanner = "Imported '${res.title}' (${res.ingredientCount} ingredients, ${res.stepCount} steps)"
                        Toast.makeText(
                            context,
                            "Imported '${res.title}' (${res.ingredientCount} ingredients)",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        Toast.makeText(
                            context,
                            "Import failed: ${res.errorMessage ?: "Could not read recipe"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    val planRecipeAction: (RecipeCard) -> Unit = { recipe ->
        val slotForPlan = selectedSlot
        scope.launch(Dispatchers.IO) {
            val engine = sousChefEngine ?: SousChefEngine(MarkConfig.VAULT_ROOT).also {
                sousChefEngine = it
            }
            val receipt = engine.stageRecipeToMealPlanAndGroceries(
                recipe = recipe,
                slot = slotForPlan,
                repository = repository
            )
            withContext(Dispatchers.Main) {
                stageReceiptBanner = receipt.message
                Toast.makeText(context, receipt.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    // Rename recipe dialog
    recipePendingRename?.let { target ->
        AlertDialog(
            onDismissRequest = { recipePendingRename = null },
            containerColor = colors.modalBg,
            title = { Text("Rename Recipe", color = colors.inkPrimary, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameDraftText,
                    onValueChange = { renameDraftText = it },
                    singleLine = true,
                    placeholder = { Text("Enter recipe title…", color = colors.inkMuted, fontSize = 12.sp) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentCyan,
                        unfocusedBorderColor = colors.borderSubtle,
                        focusedTextColor = colors.inkPrimary,
                        unfocusedTextColor = colors.inkPrimary,
                        focusedContainerColor = colors.glassInput,
                        unfocusedContainerColor = colors.glassInput
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = renameDraftText.trim()
                        recipePendingRename = null
                        if (cleaned.isNotBlank()) {
                            scope.launch(Dispatchers.IO) {
                                val engine = sousChefEngine ?: SousChefEngine(MarkConfig.VAULT_ROOT).also {
                                    sousChefEngine = it
                                }
                                val ok = engine.renameRecipe(target, cleaned)
                                if (ok) {
                                    repository.renameMealPlanEntry(target.title, cleaned)
                                }
                                withContext(Dispatchers.Main) {
                                    if (ok) {
                                        recipeRefreshTick++
                                        stageReceiptBanner = "Renamed to '$cleaned'"
                                    } else {
                                        Toast.makeText(context, "Could not rename recipe.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    }
                ) { Text("Save Title") }
            },
            dismissButton = {
                TextButton(onClick = { recipePendingRename = null }) {
                    Text("Cancel", color = colors.inkMuted)
                }
            }
        )
    }

    // Delete recipe confirmation dialog (user-friendly copy, no raw vault paths)
    recipePendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { recipePendingDelete = null },
            containerColor = colors.modalBg,
            title = { Text("Delete Recipe?", color = colors.inkPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Remove '${target.title}' from your Recipe Library? This cannot be undone.",
                    color = colors.inkSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentCoral),
                    onClick = {
                        recipePendingDelete = null
                        scope.launch(Dispatchers.IO) {
                            val engine = sousChefEngine ?: SousChefEngine(MarkConfig.VAULT_ROOT).also {
                                sousChefEngine = it
                            }
                            val deleted = engine.deleteRecipe(target)
                            withContext(Dispatchers.Main) {
                                if (deleted) {
                                    recipeRefreshTick++
                                    stageReceiptBanner = "Removed '${target.title}'"
                                    Toast.makeText(context, "Removed '${target.title}'", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, "Could not remove recipe.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                ) { Text("Remove", color = colors.heroInk, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { recipePendingDelete = null }) {
                    Text("Cancel", color = colors.inkMuted)
                }
            }
        )
    }

    // Offline Paste Recipe dialog
    if (showPasteDialog) {
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            containerColor = colors.modalBg,
            title = { Text("Paste Recipe", color = colors.inkPrimary, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = pastedRecipeText,
                    onValueChange = { pastedRecipeText = it },
                    placeholder = {
                        Text("Paste title, ingredients, and directions…", color = colors.inkMuted, fontSize = 12.sp)
                    },
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentViolet,
                        unfocusedBorderColor = colors.borderSubtle,
                        focusedTextColor = colors.inkPrimary,
                        unfocusedTextColor = colors.inkPrimary,
                        focusedContainerColor = colors.glassInput,
                        unfocusedContainerColor = colors.glassInput
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val textToParse = pastedRecipeText
                        showPasteDialog = false
                        scope.launch(Dispatchers.IO) {
                            val res = LocalPdfRecipeParser.importFromPastedText(
                                rawText = textToParse,
                                recipesDir = MarkConfig.RECIPES_DIR
                            )
                            if (res.success && res.savedFile != null) {
                                repository.recordFileMutation("04_Library/Recipes/${res.savedFile.name}")
                            }
                            withContext(Dispatchers.Main) {
                                if (res.success) {
                                    pastedRecipeText = ""
                                    recipeRefreshTick++
                                    stageReceiptBanner = "Imported '${res.title}' (${res.ingredientCount} ingredients, ${res.stepCount} steps)"
                                } else {
                                    Toast.makeText(context, res.errorMessage ?: "Could not parse recipe", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                ) { Text("Import Recipe") }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) {
                    Text("Cancel", color = colors.inkMuted)
                }
            }
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 12.dp, bottom = 6.dp)
        ) {
            // --- KITCHEN HEADER + PERSISTED VISUAL / LIST TOGGLE + SOUS CHEF DRAWER ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "${MarkWorkspacePage.KITCHEN.label.uppercase(Locale.US)} • FRESH & READY",
                        color = colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = MarkWorkspacePage.KITCHEN.label,
                        color = colors.inkPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KitchenViewModeToggle(
                        isListView = isListView,
                        reducedMotion = reducedMotion,
                        onToggle = { nextList ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.setExperimentalFridgeEnabled(!nextList)
                        }
                    )

                    Surface(
                        color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { onOpenStationChat(MarkStation.SOUS_CHEF) }
                    ) {
                        Text(
                            text = "Sous Chef",
                            color = colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                    }

                    // Subtle Kitchen notes shortcut (clean user-facing label)
                    Surface(
                        color = colors.inactivePillBg,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable {
                                when (selectedTab) {
                                    1 -> onOpenVaultFile("Grocery_List.md")
                                    2 -> onOpenVaultFile("Meal_Plan.md")
                                    else -> onOpenVaultFile("Household_Inventory.md")
                                }
                            }
                    ) {
                        Text(
                            text = "Notes",
                            color = colors.inkPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (stageReceiptBanner != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            colors.accentEmerald.copy(alpha = if (colors.isDark) 0.15f else 0.10f),
                            RoundedCornerShape(10.dp)
                        )
                        .border(1.dp, colors.accentEmerald.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "✓ $stageReceiptBanner",
                        color = colors.accentEmerald,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Text(
                        text = "✕",
                        color = colors.inkMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable { stageReceiptBanner = null }
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // --- MAIN KITCHEN SURFACE: VISUAL FRENCH-DOOR FRIDGE vs FLAT LIST VIEW ---
            if (!isListView) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 96.dp)
                ) {
                    KitchenFridgeVisual(
                        repository = repository,
                        inventoryItems = inventoryItems,
                        expiringItems = expiringItems,
                        parsedMeals = parsedMeals,
                        groupedGroceries = groupedGroceries.byStore,
                        unassignedGroceries = groupedGroceries.unassigned,
                        fridgePostItsData = fridgePostItsData,
                        topRecipes = allRecipes,
                        totalRecipeCount = allRecipes.size,
                        reducedMotion = reducedMotion,
                        onOpenGroceryOverlay = {
                            onSelectTab(1)
                            activeOverlay = KitchenOverlay.GROCERY
                        },
                        onOpenMealPlanOverlay = {
                            onSelectTab(2)
                            activeOverlay = KitchenOverlay.MEAL_PLAN
                        },
                        onOpenRecipesOverlay = {
                            onSelectTab(2)
                            activeOverlay = KitchenOverlay.RECIPES
                        },
                        onQuickPlanRecipe = planRecipeAction,
                        onDoorStateChanged = { isOpen ->
                            if (isOpen) onSelectTab(0)
                        }
                    )
                }
            } else {
                // LIST VIEW MODE: Flat, zero-animation, fast-scanning layout
                KitchenListViewMode(
                    repository = repository,
                    groupedGroceries = groupedGroceries,
                    dynamicStoreOptions = dynamicStoreOptions,
                    parsedMeals = parsedMeals,
                    expiringItems = expiringItems,
                    inventoryItems = inventoryItems,
                    allRecipes = allRecipes,
                    selectedSlot = selectedSlot,
                    onSelectSlot = { selectedSlot = it },
                    recentlyCookedMeal = recentlyCookedMeal,
                    onRecentlyCookedChanged = { recentlyCookedMeal = it },
                    searchQuery = recipeSearchQuery,
                    onSearchQueryChange = { recipeSearchQuery = it },
                    expandedRecipeId = expandedRecipeId,
                    onToggleExpandRecipe = { id ->
                        expandedRecipeId = if (expandedRecipeId == id) null else id
                    },
                    isImportingPdf = isImportingPdf,
                    onLaunchPdfImport = { pdfPickerLauncher.launch(arrayOf("application/pdf", "image/*")) },
                    onOpenPasteDialog = { showPasteDialog = true },
                    onPlanRecipe = planRecipeAction,
                    onRenameRecipe = { recipe ->
                        renameDraftText = recipe.title
                        recipePendingRename = recipe
                    },
                    onDeleteRecipe = { recipe -> recipePendingDelete = recipe }
                )
            }
        }

        // --- FOCUSED POP-UP OVERLAYS (Meal Plan / Store-Grouped Grocery List / Recipe Library) ---
        val enterTransition = if (reducedMotion) {
            fadeIn(animationSpec = tween(0))
        } else {
            fadeIn(animationSpec = tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) +
                scaleIn(
                    initialScale = 0.94f,
                    animationSpec = tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)
                )
        }
        val exitTransition = if (reducedMotion) {
            fadeOut(animationSpec = tween(0))
        } else {
            fadeOut(animationSpec = tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) +
                scaleOut(
                    targetScale = 0.94f,
                    animationSpec = tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)
                )
        }

        AnimatedVisibility(
            visible = activeOverlay != KitchenOverlay.NONE && !isListView,
            enter = enterTransition,
            exit = exitTransition,
            modifier = Modifier.fillMaxSize()
        ) {
            val currentOverlay = activeOverlay
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { activeOverlay = KitchenOverlay.NONE }
                    .padding(horizontal = 4.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = colors.modalBg,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, colors.borderGlass),
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { /* absorb backdrop taps */ }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(14.dp)
                    ) {
                        val overlayTitle = when (currentOverlay) {
                            KitchenOverlay.GROCERY -> "Grocery List"
                            KitchenOverlay.MEAL_PLAN -> "Weekly Meal Plan"
                            KitchenOverlay.RECIPES -> "Recipe Library"
                            KitchenOverlay.NONE -> ""
                        }
                        val overlayEyebrow = when (currentOverlay) {
                            KitchenOverlay.GROCERY -> "GROUPED BY STORE"
                            KitchenOverlay.MEAL_PLAN -> "BREAKFASTS & DINNERS"
                            KitchenOverlay.RECIPES -> "RANKED BY INVENTORY"
                            KitchenOverlay.NONE -> ""
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = overlayEyebrow,
                                    color = colors.accentCyan,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.9.sp
                                )
                                Text(
                                    text = overlayTitle,
                                    color = colors.inkPrimary,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                                    shape = RoundedCornerShape(9.dp),
                                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.42f)),
                                    modifier = Modifier.clickable {
                                        activeOverlay = KitchenOverlay.NONE
                                        onOpenStationChat(MarkStation.SOUS_CHEF)
                                    }
                                ) {
                                    Text(
                                        text = "Ask Sous Chef",
                                        color = colors.accentCyan,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                    )
                                }

                                Surface(
                                    color = colors.activePillBg,
                                    shape = RoundedCornerShape(9.dp),
                                    modifier = Modifier.clickable { activeOverlay = KitchenOverlay.NONE }
                                ) {
                                    Text(
                                        text = "Done",
                                        color = colors.activePillInk,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        when (currentOverlay) {
                            KitchenOverlay.GROCERY -> {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(bottom = 28.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    item {
                                        QuickAddGroceryRow(
                                            storeOptions = dynamicStoreOptions,
                                            repository = repository
                                        )
                                    }
                                    item {
                                        StoreGroupedGrocerySection(
                                            grouped = groupedGroceries,
                                            dynamicStoreOptions = dynamicStoreOptions,
                                            repository = repository
                                        )
                                    }
                                }
                            }

                            KitchenOverlay.MEAL_PLAN -> {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(bottom = 28.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    item {
                                        WeeklyMealPlanCard(
                                            parsedMeals = parsedMeals,
                                            selectedSlot = selectedSlot,
                                            onSelectSlot = { selectedSlot = it },
                                            recentlyCookedMeal = recentlyCookedMeal,
                                            onRecentlyCookedChanged = { recentlyCookedMeal = it },
                                            inventoryItems = inventoryItems,
                                            repository = repository
                                        )
                                    }
                                    item {
                                        Surface(
                                            color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.45f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { activeOverlay = KitchenOverlay.RECIPES }
                                        ) {
                                            Text(
                                                text = "Browse Recipe Library (${allRecipes.size} saved) →",
                                                color = colors.accentViolet,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            KitchenOverlay.RECIPES -> {
                                val filtered = allRecipes.filter {
                                    recipeSearchQuery.isBlank() ||
                                        it.title.contains(recipeSearchQuery, ignoreCase = true) ||
                                        it.ingredients.any { ing -> ing.display.contains(recipeSearchQuery, ignoreCase = true) }
                                }
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(bottom = 28.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    item {
                                        RecipeLibraryControls(
                                            selectedSlot = selectedSlot,
                                            onSelectSlot = { selectedSlot = it },
                                            searchQuery = recipeSearchQuery,
                                            onSearchQueryChange = { recipeSearchQuery = it },
                                            isImportingPdf = isImportingPdf,
                                            onLaunchPdfImport = { pdfPickerLauncher.launch(arrayOf("application/pdf", "image/*")) },
                                            onOpenPasteDialog = { showPasteDialog = true }
                                        )
                                    }
                                    if (filtered.isEmpty()) {
                                        item {
                                            Text(
                                                text = if (allRecipes.isEmpty()) {
                                                    "No saved recipes yet. Import a PDF, photo, or paste recipe text above."
                                                } else {
                                                    "No recipes match \"$recipeSearchQuery\"."
                                                },
                                                color = colors.inkMuted,
                                                fontSize = 12.sp,
                                                modifier = Modifier.padding(vertical = 8.dp)
                                            )
                                        }
                                    } else {
                                        items(filtered, key = { "overlay_recipe_${it.filePath.ifBlank { it.id }}" }) { recipe ->
                                            RecipeCardRow(
                                                recipe = recipe,
                                                isExpanded = expandedRecipeId == recipe.id,
                                                onToggleExpand = {
                                                    expandedRecipeId = if (expandedRecipeId == recipe.id) null else recipe.id
                                                },
                                                onPlan = { planRecipeAction(recipe) },
                                                onRename = {
                                                    renameDraftText = recipe.title
                                                    recipePendingRename = recipe
                                                },
                                                onDelete = { recipePendingDelete = recipe }
                                            )
                                        }
                                    }
                                }
                            }

                            KitchenOverlay.NONE -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KitchenViewModeToggle(
    isListView: Boolean,
    reducedMotion: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val colors = LocalMarkColors.current
    val dur = if (reducedMotion) 0 else MarkMotionTokens.MENU_EXIT_MS

    val listBg by animateColorAsState(
        targetValue = if (isListView) colors.activePillBg else Color.Transparent,
        animationSpec = tween(dur),
        label = "kitchen_toggle_list_bg"
    )
    val fridgeBg by animateColorAsState(
        targetValue = if (!isListView) colors.activePillBg else Color.Transparent,
        animationSpec = tween(dur),
        label = "kitchen_toggle_fridge_bg"
    )

    Surface(
        color = colors.inactivePillBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, colors.borderSubtle)
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(listBg)
                    .clickable { if (!isListView) onToggle(true) }
                    .padding(horizontal = 7.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "List",
                    color = if (isListView) colors.activePillInk else colors.inkSecondary,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(fridgeBg)
                    .clickable { if (isListView) onToggle(false) }
                    .padding(horizontal = 7.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Fridge (Beta)",
                    color = if (!isListView) colors.activePillInk else colors.inkSecondary,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/**
 * Flat, zero-animation List View Mode surfacing:
 * 1. Store-Grouped Grocery List
 * 2. Weekly Meal Plan
 * 3. Expiring Soon (when non-empty)
 * 4. Inventory Lists (Refrigerator · Freezer · Pantry)
 * 5. Recipes
 */
@Composable
private fun KitchenListViewMode(
    repository: VaultRepository,
    groupedGroceries: GroupedGroceriesResult,
    dynamicStoreOptions: List<String>,
    parsedMeals: List<ParsedMealPlanItem>,
    expiringItems: List<ExpiringInventoryItem>,
    inventoryItems: List<InventoryZoneItem>,
    allRecipes: List<RecipeCard>,
    selectedSlot: MealSlot,
    onSelectSlot: (MealSlot) -> Unit,
    recentlyCookedMeal: String?,
    onRecentlyCookedChanged: (String?) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    expandedRecipeId: String?,
    onToggleExpandRecipe: (String) -> Unit,
    isImportingPdf: Boolean,
    onLaunchPdfImport: () -> Unit,
    onOpenPasteDialog: () -> Unit,
    onPlanRecipe: (RecipeCard) -> Unit,
    onRenameRecipe: (RecipeCard) -> Unit,
    onDeleteRecipe: (RecipeCard) -> Unit
) {
    val colors = LocalMarkColors.current
    val expiringById = remember(expiringItems) { expiringItems.associateBy { it.item.id } }

    val fridgeItems = remember(inventoryItems) {
        inventoryItems.filter {
            it.zone.contains("Fridge", ignoreCase = true) ||
                it.zone.contains("Refrigerator", ignoreCase = true)
        }
    }
    val freezerItems = remember(inventoryItems) {
        inventoryItems.filter { it.zone.contains("Freezer", ignoreCase = true) }
    }
    val pantryItems = remember(inventoryItems) {
        inventoryItems.filter { it.zone.contains("Pantry", ignoreCase = true) }
    }

    val filteredRecipes = remember(allRecipes, searchQuery) {
        allRecipes.filter {
            searchQuery.isBlank() ||
                it.title.contains(searchQuery, ignoreCase = true) ||
                it.ingredients.any { ing -> ing.display.contains(searchQuery, ignoreCase = true) }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. STORE-GROUPED GROCERY LIST
        item(key = "list_sec_groceries_header") {
            ListSectionHeading(title = "Grocery List", subtitle = "Grouped by store")
        }
        item(key = "list_sec_groceries_add") {
            QuickAddGroceryRow(storeOptions = dynamicStoreOptions, repository = repository)
        }
        if (groupedGroceries.byStore.isNotEmpty() || groupedGroceries.unassigned.isNotEmpty()) {
            item(key = "list_sec_groceries_body") {
                StoreGroupedGrocerySection(
                    grouped = groupedGroceries,
                    dynamicStoreOptions = dynamicStoreOptions,
                    repository = repository
                )
            }
        }

        // 2. WEEKLY MEAL PLAN
        item(key = "list_sec_meals_header") {
            ListSectionHeading(title = "Weekly Meal Plan", subtitle = "Breakfasts & Dinners")
        }
        item(key = "list_sec_meals_body") {
            WeeklyMealPlanCard(
                parsedMeals = parsedMeals,
                selectedSlot = selectedSlot,
                onSelectSlot = onSelectSlot,
                recentlyCookedMeal = recentlyCookedMeal,
                onRecentlyCookedChanged = onRecentlyCookedChanged,
                inventoryItems = inventoryItems,
                repository = repository
            )
        }

        // 3. EXPIRING SOON (ONLY WHEN NON-EMPTY)
        if (expiringItems.isNotEmpty()) {
            item(key = "list_sec_expiring_header") {
                ListSectionHeading(title = "Expiring Soon", subtitle = "${expiringItems.size} item${if (expiringItems.size == 1) "" else "s"}")
            }
            item(key = "list_sec_expiring_body") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .markBlur(blurRadiusDp = 16.dp, cornerRadius = 16.dp)
                        .border(1.dp, colors.accentAmber.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    expiringItems.forEach { exp ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = exp.cleanName,
                                    color = colors.inkPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${exp.item.zone} · ${exp.urgencyLabel}",
                                    color = colors.accentAmber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Surface(
                                color = colors.glassInput,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                modifier = Modifier.clickable { repository.moveInventoryItemToGrocery(exp.item) }
                            ) {
                                Text(
                                    text = "To List",
                                    color = colors.accentCyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. INVENTORY LISTS (REFRIGERATOR · FREEZER · PANTRY)
        item(key = "list_sec_inventory_header") {
            ListSectionHeading(title = "Inventory", subtitle = "Refrigerator · Freezer · Pantry")
        }
        item(key = "list_sec_inv_fridge") {
            InventoryZoneCard(
                title = "Refrigerator",
                accent = colors.accentCyan,
                items = fridgeItems,
                expiringById = expiringById,
                repository = repository
            )
        }
        item(key = "list_sec_inv_freezer") {
            InventoryZoneCard(
                title = "Freezer",
                accent = colors.accentViolet,
                items = freezerItems,
                expiringById = expiringById,
                repository = repository
            )
        }
        item(key = "list_sec_inv_pantry") {
            InventoryZoneCard(
                title = "Pantry",
                accent = colors.accentAmber,
                items = pantryItems,
                expiringById = expiringById,
                repository = repository
            )
        }

        // 5. RECIPES (Empty-Until-Earned compact row when 0 saved)
        item(key = "list_sec_recipes_header") {
            ListSectionHeading(title = "Recipes", subtitle = if (allRecipes.isEmpty()) "Optional" else "${allRecipes.size} saved")
        }
        if (allRecipes.isEmpty()) {
            item(key = "list_sec_recipes_empty_card") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "No recipes saved yet.",
                        color = colors.inkMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable(enabled = !isImportingPdf) { onLaunchPdfImport() }
                        ) {
                            Text(
                                text = if (isImportingPdf) "Importing…" else "+ PDF/Photo",
                                color = colors.accentViolet,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                        Surface(
                            color = colors.glassRow,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { onOpenPasteDialog() }
                        ) {
                            Text(
                                text = "+ Paste",
                                color = colors.inkPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        } else {
            item(key = "list_sec_recipes_controls") {
                RecipeLibraryControls(
                    selectedSlot = selectedSlot,
                    onSelectSlot = onSelectSlot,
                    searchQuery = searchQuery,
                    onSearchQueryChange = onSearchQueryChange,
                    isImportingPdf = isImportingPdf,
                    onLaunchPdfImport = onLaunchPdfImport,
                    onOpenPasteDialog = onOpenPasteDialog
                )
            }
            if (filteredRecipes.isEmpty()) {
                item(key = "list_sec_recipes_empty") {
                    Text(
                        text = "No recipes match \"$searchQuery\".",
                        color = colors.inkMuted,
                        fontSize = 12.sp
                    )
                }
            } else {
                items(filteredRecipes, key = { "list_recipe_${it.filePath.ifBlank { it.id }}" }) { recipe ->
                    RecipeCardRow(
                        recipe = recipe,
                        isExpanded = expandedRecipeId == recipe.id,
                        onToggleExpand = { onToggleExpandRecipe(recipe.id) },
                        onPlan = { onPlanRecipe(recipe) },
                        onRename = { onRenameRecipe(recipe) },
                        onDelete = { onDeleteRecipe(recipe) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ListSectionHeading(title: String, subtitle: String) {
    val colors = LocalMarkColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = title.uppercase(Locale.US),
            color = colors.accentCyan,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 1.sp
        )
        Text(
            text = subtitle,
            color = colors.inkMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

// --- STORE-GROUPED GROCERY HELPERS & UI ---

private fun normalizeKitchenStoreName(raw: String): String = raw.trim()

private fun groupGroceriesStrictlyByStore(
    storeGrouped: List<StoreGroupedGroceryItem>,
    rawGroceries: List<MarkdownListItem>
): GroupedGroceriesResult {
    val tagRegex = Regex("\\[(.*?)]")
    val byStore = linkedMapOf<String, MutableList<MarkdownListItem>>()
    val unassigned = mutableListOf<MarkdownListItem>()

    if (storeGrouped.isNotEmpty()) {
        for (item in storeGrouped) {
            val mdItem = MarkdownListItem(text = item.name, checked = item.checked)
            val fromHeader = normalizeKitchenStoreName(item.store)
            val fromTag = normalizeKitchenStoreName(tagRegex.find(item.name)?.groupValues?.get(1).orEmpty())
            val resolvedStore = when {
                fromHeader.isNotBlank() && !fromHeader.equals("General", true) && !fromHeader.equals("Unassigned", true) -> fromHeader
                fromTag.isNotBlank() && !fromTag.equals("General", true) && !fromTag.equals("Unassigned", true) -> fromTag
                else -> ""
            }
            if (resolvedStore.isNotBlank()) {
                byStore.getOrPut(resolvedStore) { mutableListOf() }.add(mdItem)
            } else {
                unassigned.add(mdItem)
            }
        }
    } else {
        for (item in rawGroceries) {
            val fromTag = normalizeKitchenStoreName(tagRegex.find(item.text)?.groupValues?.get(1).orEmpty())
            if (fromTag.isNotBlank() && !fromTag.equals("General", true) && !fromTag.equals("Unassigned", true)) {
                byStore.getOrPut(fromTag) { mutableListOf() }.add(item)
            } else {
                unassigned.add(item)
            }
        }
    }

    val immutableByStore = LinkedHashMap<String, List<MarkdownListItem>>()
    byStore.forEach { (k, v) -> immutableByStore[k] = v }
    return GroupedGroceriesResult(byStore = immutableByStore, unassigned = unassigned)
}

@Composable
private fun QuickAddGroceryRow(
    storeOptions: List<String>,
    repository: VaultRepository
) {
    val colors = LocalMarkColors.current
    val focusManager = LocalFocusManager.current
    var itemInput by remember { mutableStateOf("") }
    var selectedStore by remember { mutableStateOf("") }

    val submit = {
        val clean = itemInput.trim()
        if (clean.isNotBlank()) {
            repository.addGroceryItemDirectly(clean, selectedStore)
            itemInput = ""
            focusManager.clearFocus()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (itemInput.isEmpty()) {
                    Text(
                        text = if (selectedStore.isBlank()) "Add grocery item…" else "Add to $selectedStore…",
                        color = colors.inkMuted,
                        fontSize = 12.sp
                    )
                }
                BasicTextField(
                    value = itemInput,
                    onValueChange = { itemInput = it },
                    singleLine = true,
                    cursorBrush = SolidColor(colors.accentCyan),
                    textStyle = TextStyle(color = colors.inkPrimary, fontSize = 12.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Surface(
                color = colors.accentCyan,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.clickable { submit() }
            ) {
                Text(
                    text = "+ Add",
                    color = if (colors.isDark) Color(0xFF0A1020) else Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }

        if (storeOptions.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val autoSelected = selectedStore.isBlank()
                Surface(
                    color = if (autoSelected) colors.activePillBg else colors.glassInput,
                    shape = RoundedCornerShape(7.dp),
                    border = BorderStroke(1.dp, if (autoSelected) colors.activePillBg else colors.borderSubtle),
                    modifier = Modifier.clickable { selectedStore = "" }
                ) {
                    Text(
                        text = "Auto Store",
                        color = if (autoSelected) colors.activePillInk else colors.inkMuted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
                storeOptions.forEach { store ->
                    val chosen = selectedStore == store
                    Surface(
                        color = if (chosen) colors.accentCyan.copy(alpha = if (colors.isDark) 0.24f else 0.14f) else colors.glassInput,
                        shape = RoundedCornerShape(7.dp),
                        border = BorderStroke(1.dp, if (chosen) colors.accentCyan.copy(alpha = 0.6f) else colors.borderSubtle),
                        modifier = Modifier.clickable { selectedStore = if (chosen) "" else store }
                    ) {
                        Text(
                            text = store,
                            color = if (chosen) colors.accentCyan else colors.inkSecondary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StoreGroupedGrocerySection(
    grouped: GroupedGroceriesResult,
    dynamicStoreOptions: List<String>,
    repository: VaultRepository
) {
    val colors = LocalMarkColors.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (grouped.unassigned.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .markBlur(blurRadiusDp = 18.dp, cornerRadius = 14.dp)
                    .border(1.dp, colors.accentAmber.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Assign Store (${grouped.unassigned.size})",
                    color = colors.accentAmber,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
                grouped.unassigned.forEach { item ->
                    key("unassigned_${item.text}") {
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = item.checked,
                                    onCheckedChange = { repository.toggleGroceryItemWithInventorySync(item) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = colors.accentEmerald,
                                        uncheckedColor = colors.inkMuted
                                    ),
                                    modifier = Modifier.size(30.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = item.text,
                                    color = if (item.checked) colors.inkMuted else colors.inkPrimary,
                                    textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None,
                                    modifier = Modifier.weight(1f).padding(end = 6.dp),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Surface(
                                    color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.clickable { repository.removeGroceryItem(item) }
                                ) {
                                    Text(
                                        text = "✕",
                                        color = colors.accentCoral,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            if (dynamicStoreOptions.isNotEmpty() && !item.checked) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier
                                        .padding(start = 36.dp)
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    dynamicStoreOptions.forEach { store ->
                                        Surface(
                                            color = colors.glassInput,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                                            modifier = Modifier.clickable {
                                                repository.assignStoreToGroceryLine(
                                                    rawLineText = item.text,
                                                    chosenStore = store,
                                                    savePreference = true
                                                )
                                            }
                                        ) {
                                            Text(
                                                text = store,
                                                color = colors.accentCyan,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        grouped.byStore.forEach { (store, items) ->
            if (items.isNotEmpty()) {
                StoreGroceryCard(store = store, items = items, repository = repository)
            }
        }

        if (grouped.byStore.isEmpty() && grouped.unassigned.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .markBlur(blurRadiusDp = 18.dp, cornerRadius = 14.dp)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Text(
                    text = "Grocery list is clear. Add an item above or plan a recipe to sync ingredients.",
                    color = colors.inkMuted,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
fun StoreGroceryCard(store: String, items: List<MarkdownListItem>, repository: VaultRepository) {
    val colors = LocalMarkColors.current
    var isExpanded by remember { mutableStateOf(true) }
    val uncheckedCount = items.count { !it.checked }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .markBlur(blurRadiusDp = 18.dp, cornerRadius = 14.dp)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { isExpanded = !isExpanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(colors.accentCyan)
                )
                Text(
                    text = "$store ($uncheckedCount/${items.size})",
                    color = colors.inkPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }
            Text(text = if (isExpanded) "▲" else "▼", color = colors.inkMuted, fontSize = 11.sp)
        }

        if (isExpanded) {
            Spacer(modifier = Modifier.height(6.dp))
            items.forEach { item ->
                key("grocery_${store}_${item.text}") {
                    val displayLabel = item.text
                        .replace(Regex("\\s*\\[[^\\]]+]"), "")
                        .trim()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { repository.toggleGroceryItemWithInventorySync(item) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = item.checked,
                            onCheckedChange = { repository.toggleGroceryItemWithInventorySync(item) },
                            colors = CheckboxDefaults.colors(
                                checkedColor = colors.accentEmerald,
                                uncheckedColor = colors.inkMuted
                            ),
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = displayLabel.ifEmpty { item.text },
                            color = if (item.checked) colors.inkMuted else colors.inkPrimary,
                            textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f).padding(end = 6.dp)
                        )
                        Surface(
                            color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.14f else 0.10f),
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.clickable { repository.removeGroceryItem(item) }
                        ) {
                            Text(
                                text = "✕",
                                color = colors.accentCoral,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// --- WEEKLY MEAL PLAN CARD ---

@Composable
private fun WeeklyMealPlanCard(
    parsedMeals: List<ParsedMealPlanItem>,
    selectedSlot: MealSlot,
    onSelectSlot: (MealSlot) -> Unit,
    recentlyCookedMeal: String?,
    onRecentlyCookedChanged: (String?) -> Unit,
    inventoryItems: List<InventoryZoneItem>,
    repository: VaultRepository
) {
    val colors = LocalMarkColors.current
    val focusManager = LocalFocusManager.current
    var quickMealInput by remember { mutableStateOf("") }

    val submitQuickMeal = {
        val clean = quickMealInput.trim()
        if (clean.isNotBlank()) {
            val slotLabel = if (selectedSlot == MealSlot.BREAKFAST) "Breakfast" else "Dinner"
            repository.addMealPlanEntry(clean, slotLabel)
            quickMealInput = ""
            focusManager.clearFocus()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Planned Meals", color = colors.inkPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(MealSlot.DINNER to "Dinner", MealSlot.BREAKFAST to "Breakfast").forEach { (slot, label) ->
                    val active = selectedSlot == slot
                    Surface(
                        color = if (active) colors.activePillBg else colors.glassInput,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, if (active) colors.activePillBg else colors.borderSubtle),
                        modifier = Modifier.clickable { onSelectSlot(slot) }
                    ) {
                        Text(
                            text = label,
                            color = if (active) colors.activePillInk else colors.inkSecondary,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        // Quick Add Freestyle Meal
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.glassInput)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                .padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (quickMealInput.isEmpty()) {
                    Text(
                        text = "Add a ${if (selectedSlot == MealSlot.BREAKFAST) "breakfast" else "dinner"}…",
                        color = colors.inkMuted,
                        fontSize = 12.sp
                    )
                }
                BasicTextField(
                    value = quickMealInput,
                    onValueChange = { quickMealInput = it },
                    singleLine = true,
                    cursorBrush = SolidColor(colors.accentCyan),
                    textStyle = TextStyle(color = colors.inkPrimary, fontSize = 12.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitQuickMeal() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Surface(
                color = colors.accentCyan,
                shape = RoundedCornerShape(7.dp),
                modifier = Modifier.clickable { submitQuickMeal() }
            ) {
                Text(
                    text = "+ Add",
                    color = if (colors.isDark) Color(0xFF0A1020) else Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        if (parsedMeals.isEmpty()) {
            Text(
                text = "No meals lined up yet. Add one above or tap + Plan on any recipe to sync missing groceries automatically.",
                color = colors.inkMuted,
                fontSize = 12.sp
            )
        } else {
            parsedMeals.forEach { meal ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = meal.title,
                            color = if (meal.isCooked) colors.inkMuted else colors.inkPrimary,
                            textDecoration = if (meal.isCooked) TextDecoration.LineThrough else TextDecoration.None,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        val meta = buildString {
                            if (!meal.dayHint.isNullOrBlank()) append("${meal.dayHint} · ")
                            append(meal.slotLabel)
                        }
                        Text(
                            text = meta,
                            color = if (meal.slotLabel.equals("Breakfast", true)) colors.accentAmber else colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Surface(
                        color = if (meal.isCooked) colors.accentEmerald.copy(alpha = if (colors.isDark) 0.20f else 0.14f) else colors.glassRow,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (meal.isCooked) colors.accentEmerald else colors.borderSubtle),
                        modifier = Modifier.clickable {
                            val cookedNow = repository.toggleMealPlanItemCooked(meal.rawLine)
                            onRecentlyCookedChanged(if (cookedNow) meal.title else null)
                        }
                    ) {
                        Text(
                            text = if (meal.isCooked) "✓ Cooked" else "Mark Cooked",
                            color = colors.accentEmerald,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        if (recentlyCookedMeal != null && inventoryItems.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.glassInput, RoundedCornerShape(10.dp))
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Used up anything for $recentlyCookedMeal? Tap to deduct:",
                        color = colors.accentAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Done",
                        color = colors.accentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { onRecentlyCookedChanged(null) }
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    inventoryItems.forEach { inv ->
                        Surface(
                            color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.5f)),
                            modifier = Modifier.clickable { repository.removeInventoryItem(inv) }
                        ) {
                            Text(
                                text = "− ${inv.name}",
                                color = colors.inkPrimary,
                                fontSize = 10.sp,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// --- INVENTORY ZONE CARDS & ROWS ---

@Composable
fun InventoryZoneCard(
    title: String,
    accent: Color,
    items: List<InventoryZoneItem>,
    expiringById: Map<String, ExpiringInventoryItem> = emptyMap(),
    repository: VaultRepository
) {
    val colors = LocalMarkColors.current
    val focusManager = LocalFocusManager.current
    var isExpanded by remember(items.isNotEmpty()) { mutableStateOf(items.isNotEmpty()) }
    var quickAdd by remember { mutableStateOf("") }

    val submitZoneAdd = {
        val clean = quickAdd.trim()
        if (clean.isNotBlank()) {
            repository.addOrUpdateInventoryItem(clean, title)
            quickAdd = ""
            focusManager.clearFocus()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { isExpanded = !isExpanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Text(
                    text = if (items.isEmpty()) title else "$title (${items.size})",
                    color = colors.inkPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
            if (!isExpanded && items.isEmpty()) {
                Surface(
                    color = accent.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                    modifier = Modifier.clickable { isExpanded = true }
                ) {
                    Text(
                        text = "+ Add",
                        color = accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            } else {
                Text(text = if (isExpanded) "▲" else "▼", color = colors.inkMuted, fontSize = 11.sp)
            }
        }

        if (isExpanded) {
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(colors.glassInput)
                    .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(9.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (quickAdd.isEmpty()) {
                        Text("Add to $title…", color = colors.inkMuted, fontSize = 11.sp)
                    }
                    BasicTextField(
                        value = quickAdd,
                        onValueChange = { quickAdd = it },
                        singleLine = true,
                        cursorBrush = SolidColor(colors.accentCyan),
                        textStyle = TextStyle(color = colors.inkPrimary, fontSize = 12.sp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitZoneAdd() }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    text = "+ Add",
                    color = colors.accentCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.clickable { submitZoneAdd() }
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (items.isEmpty()) {
                Text(text = "No items in $title.", color = colors.inkMuted, fontSize = 12.sp)
            } else {
                items.forEach { item ->
                    key(item.id) {
                        InventoryItemRow(
                            item = item,
                            repository = repository,
                            urgencyBadge = expiringById[item.id]?.urgencyLabel
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun InventoryItemRow(
    item: InventoryZoneItem,
    repository: VaultRepository,
    urgencyBadge: String? = null
) {
    val colors = LocalMarkColors.current
    val focusManager = LocalFocusManager.current
    var editText by remember(item.id, item.name) { mutableStateOf(item.name) }
    var isDirty by remember(item.id, item.name) { mutableStateOf(false) }

    val saveAction = {
        val trimmed = editText.trim()
        if (isDirty && trimmed.isNotBlank() && trimmed != item.name.trim()) {
            repository.renameInventoryItem(item.name, trimmed, item.zone, item.id)
        }
        isDirty = false
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            BasicTextField(
                value = editText,
                onValueChange = {
                    editText = it
                    isDirty = true
                },
                singleLine = true,
                cursorBrush = SolidColor(colors.accentCyan),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { state ->
                        if (!state.isFocused) saveAction()
                    },
                textStyle = TextStyle(color = colors.inkPrimary, fontSize = 13.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        saveAction()
                        focusManager.clearFocus()
                    }
                )
            )
            if (!urgencyBadge.isNullOrBlank()) {
                Text(
                    text = "Use soon · $urgencyBadge",
                    color = colors.accentAmber,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        Surface(
            color = colors.glassInput,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, colors.borderSubtle),
            modifier = Modifier.clickable {
                focusManager.clearFocus()
                repository.cycleInventoryItemZone(item)
            }
        ) {
            val zoneLabel = when {
                item.zone.contains("Fridge", ignoreCase = true) || item.zone.contains("Refrigerator", ignoreCase = true) -> "Fridge ⟳"
                item.zone.contains("Freezer", ignoreCase = true) -> "Freezer ⟳"
                else -> "Pantry ⟳"
            }
            Text(
                text = zoneLabel,
                color = colors.accentCyan,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        Surface(
            color = colors.glassInput,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, colors.borderSubtle),
            modifier = Modifier.clickable {
                focusManager.clearFocus()
                repository.moveInventoryItemToGrocery(item)
            }
        ) {
            Text(
                text = "List",
                color = colors.inkSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        Surface(
            color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.20f else 0.12f),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.clickable {
                focusManager.clearFocus()
                repository.removeInventoryItem(item)
            }
        ) {
            Text(
                text = "✕",
                color = colors.accentCoral,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                fontSize = 11.sp
            )
        }
    }
}

// --- RECIPE LIBRARY CONTROLS & ROWS ---

@Composable
private fun RecipeLibraryControls(
    selectedSlot: MealSlot,
    onSelectSlot: (MealSlot) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    isImportingPdf: Boolean,
    onLaunchPdfImport: () -> Unit,
    onOpenPasteDialog: () -> Unit
) {
    val colors = LocalMarkColors.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.48f)),
                modifier = Modifier
                    .weight(1f)
                    .tactilePressScale()
                    .clickable(enabled = !isImportingPdf, onClick = onLaunchPdfImport)
            ) {
                Text(
                    text = if (isImportingPdf) "Importing…" else "Import PDF / Photo",
                    color = colors.accentCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp)
                )
            }
            Surface(
                color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.48f)),
                modifier = Modifier
                    .weight(1f)
                    .tactilePressScale()
                    .clickable(onClick = onOpenPasteDialog)
            ) {
                Text(
                    text = "Paste Recipe",
                    color = colors.accentViolet,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Plan recipes as:",
                color = colors.inkMuted,
                fontSize = 11.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(MealSlot.DINNER to "Dinner", MealSlot.BREAKFAST to "Breakfast").forEach { (slot, label) ->
                    val active = selectedSlot == slot
                    Surface(
                        color = if (active) colors.activePillBg else colors.glassInput,
                        shape = RoundedCornerShape(7.dp),
                        border = BorderStroke(1.dp, if (active) colors.activePillBg else colors.borderSubtle),
                        modifier = Modifier.clickable { onSelectSlot(slot) }
                    ) {
                        Text(
                            text = label,
                            color = if (active) colors.activePillInk else colors.inkSecondary,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            placeholder = { Text("Search recipes by title or ingredient…", color = colors.inkMuted, fontSize = 12.sp) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.accentViolet,
                unfocusedBorderColor = colors.borderSubtle,
                focusedTextColor = colors.inkPrimary,
                unfocusedTextColor = colors.inkPrimary,
                focusedContainerColor = colors.glassInput,
                unfocusedContainerColor = colors.glassInput
            )
        )
    }
}

@Composable
private fun RecipeCardRow(
    recipe: RecipeCard,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onPlan: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalMarkColors.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.glassCardElevated, RoundedCornerShape(12.dp))
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onToggleExpand)
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = recipe.title,
                    color = colors.inkPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                val statusText = when {
                    recipe.needsParsing -> "Needs ingredients list"
                    else -> "${recipe.matchScorePct}% in stock · ${recipe.ingredients.size} ingredients (${recipe.missingCount} to pick up)"
                }
                val statusColor = when {
                    recipe.needsParsing -> colors.accentCoral
                    recipe.matchScorePct >= 75 -> colors.accentEmerald
                    else -> colors.accentAmber
                }
                Text(text = statusText, color = statusColor, fontSize = 11.sp)
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!recipe.needsParsing) {
                    Surface(
                        color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.22f else 0.12f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.55f)),
                        modifier = Modifier.clickable(onClick = onPlan)
                    ) {
                        Text(
                            text = "+ Plan",
                            color = colors.accentViolet,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }

                Surface(
                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.clickable(onClick = onRename)
                ) {
                    Text(
                        text = "✎",
                        color = colors.accentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp)
                    )
                }

                Surface(
                    color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.20f else 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.50f)),
                    modifier = Modifier.clickable(onClick = onDelete)
                ) {
                    Text(
                        text = "✕",
                        color = colors.accentCoral,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp)
                    )
                }
            }
        }

        if (isExpanded) {
            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = colors.borderSubtle)
            Spacer(modifier = Modifier.height(8.dp))

            if (recipe.inStockIngredients.isNotEmpty()) {
                Text("In Stock:", color = colors.accentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = recipe.inStockIngredients.joinToString(" • "),
                    color = colors.inkSecondary,
                    fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            if (recipe.missingIngredients.isNotEmpty()) {
                Text("To Pick Up (added on + Plan):", color = colors.accentAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = recipe.missingIngredients.joinToString(" • "),
                    color = colors.inkSecondary,
                    fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            val staplesAndOptional = recipe.ingredients
                .filter { it.isStaple || it.isOptional }
                .map { it.display }
            if (staplesAndOptional.isNotEmpty()) {
                Text("Pantry Staples / Optional (skipped on + Plan):", color = colors.inkMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = staplesAndOptional.joinToString(" • "),
                    color = colors.inkMuted,
                    fontSize = 10.sp
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            if (recipe.parsedStepList.isNotEmpty()) {
                Text("Directions (${recipe.parsedStepList.size} steps):", color = colors.accentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                recipe.parsedStepList.forEachIndexed { idx, step ->
                    Text(
                        text = "${idx + 1}. $step",
                        color = colors.inkSecondary,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
            }
        }
    }
}

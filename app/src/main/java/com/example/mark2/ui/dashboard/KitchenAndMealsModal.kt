package com.example.mark2.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.mark2.worker.GroceryItem
import com.example.mark2.worker.MealSlot
import com.example.mark2.worker.PlannedMeal
import com.example.mark2.worker.RecipeCard
import com.example.mark2.worker.SousChefEngine

private val ModalBgDeep = Color(0xFF0E091C)
private val ModalSurface = Color(0xFF1A1130)
private val ModalCardBg = Color(0xFF21173B)
private val ModalBorder = Color(0xFF382861)
private val AccentLavender = Color(0xFFC084FC)
private val AccentCyan = Color(0xFF38BDF8)
private val AccentEmerald = Color(0xFF34D399)
private val AccentAmber = Color(0xFFFBBF24)
private val AccentCoral = Color(0xFFF87171)
private val TextWhite = Color(0xFFF8FAFC)
private val TextMuted = Color(0xFFB0A8C8)

@Composable
fun KitchenAndMealsModal(
    engine: SousChefEngine,
    activeWeekDate: String,
    onDismiss: () -> Unit,
    onOpenRawMarkdown: (String) -> Unit,
    onStateMutated: () -> Unit = {}
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    val groceryItems = remember(refreshTrigger) { engine.parseGroceryList() }
    val establishedStores = remember(refreshTrigger) { engine.getEstablishedStores() }
    val plannedMeals = remember(refreshTrigger, activeWeekDate) { engine.getActiveWeekMeals(activeWeekDate) }
    val rankedRecipes = remember(refreshTrigger) { engine.getRecipesRankedByInventory() }

    var itemPendingStoreConfirm by remember { mutableStateOf<GroceryItem?>(null) }

    fun notifyChange() {
        refreshTrigger++
        onStateMutated()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.90f),
            shape = RoundedCornerShape(24.dp),
            color = ModalBgDeep,
            border = BorderStroke(1.dp, ModalBorder),
            tonalElevation = 12.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Modal Header Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Kitchen & Meal Plan",
                            color = TextWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Week of $activeWeekDate • Rolling Grocery & Inventory",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                val targetPath = if (selectedTab == 0) {
                                    engine.groceryFile.absolutePath
                                } else {
                                    engine.mealPlanFile.absolutePath
                                }
                                onOpenRawMarkdown(targetPath)
                            }
                        ) {
                            Text("Raw .md", color = AccentLavender, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Modal",
                                tint = TextWhite
                            )
                        }
                    }
                }

                // 2-Tab Selector Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val unconfirmedCount = groceryItems.count { it.store == "Unassigned" || it.needsVarietalConfirm || it.store.startsWith("Confirm?") }
                    val tab0Label = buildString {
                        append("🛒 Grocery List (${groceryItems.size})")
                        if (unconfirmedCount > 0) append(" • ⚠️ $unconfirmedCount")
                    }
                    val activeDinners = plannedMeals.count { it.slot == MealSlot.DINNER }
                    val activeBfasts = plannedMeals.count { it.slot == MealSlot.BREAKFAST }
                    val tab1Label = "🍳 Meals & Recipes ($activeDinners/5 D • $activeBfasts/5 B)"

                    ModalTabPill(
                        text = tab0Label,
                        selected = selectedTab == 0,
                        modifier = Modifier.weight(1f),
                        onClick = { selectedTab = 0 }
                    )
                    ModalTabPill(
                        text = tab1Label,
                        selected = selectedTab == 1,
                        modifier = Modifier.weight(1f),
                        onClick = { selectedTab = 1 }
                    )
                }

                HorizontalDivider(color = ModalBorder, thickness = 1.dp, modifier = Modifier.padding(top = 6.dp))

                // Body Content
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (selectedTab == 0) {
                        RollingGroceryTab(
                            groceryItems = groceryItems,
                            establishedStores = establishedStores,
                            onQuickAdd = { name, qty, unit ->
                                engine.addManualGroceryItem(name, qty, unit)
                                notifyChange()
                            },
                            onCheckOffToInventory = { item ->
                                engine.checkOffGroceryItem(item.id)
                                notifyChange()
                            },
                            onDeleteWithoutInventory = { item ->
                                engine.deleteGroceryItem(item.id)
                                notifyChange()
                            },
                            onOpenStoreAssign = { item ->
                                itemPendingStoreConfirm = item
                            }
                        )
                    } else {
                        MealPlanAndRecipesTab(
                            plannedMeals = plannedMeals,
                            rankedRecipes = rankedRecipes,
                            onToggleMealCooked = { meal, cooked ->
                                engine.markMealCooked(activeWeekDate, meal.recipeId, cooked)
                                notifyChange()
                            },
                            onToggleRecipeInPlan = { recipe, slot ->
                                val currentDinners = plannedMeals.filter { it.slot == MealSlot.DINNER }.toMutableList()
                                val currentBfasts = plannedMeals.filter { it.slot == MealSlot.BREAKFAST }.toMutableList()
                                val targetList = if (slot == MealSlot.DINNER) currentDinners else currentBfasts

                                val existingIdx = targetList.indexOfFirst { it.recipeId == recipe.id }
                                if (existingIdx >= 0) {
                                    targetList.removeAt(existingIdx)
                                } else if (targetList.size < 5) {
                                    targetList.add(
                                        PlannedMeal(
                                            recipeId = recipe.id,
                                            title = recipe.title,
                                            slot = slot,
                                            isCooked = false
                                        )
                                    )
                                }
                                engine.updateActiveWeekMeals(activeWeekDate, currentDinners, currentBfasts)
                                notifyChange()
                            }
                        )
                    }
                }
            }
        }
    }

    // Store & Varietal Confirmation Dialog
    itemPendingStoreConfirm?.let { targetItem ->
        StoreConfirmationDialog(
            item = targetItem,
            establishedStores = establishedStores,
            onDismiss = { itemPendingStoreConfirm = null },
            onConfirmStore = { chosenStore, saveAsDefault ->
                engine.assignStoreToItem(targetItem.id, chosenStore, rememberForFuture = saveAsDefault)
                itemPendingStoreConfirm = null
                notifyChange()
            }
        )
    }
}

@Composable
private fun ModalTabPill(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) AccentLavender.copy(alpha = 0.22f) else ModalSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (selected) AccentLavender else ModalBorder),
        modifier = modifier.clickable { onClick() }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp)
        ) {
            Text(
                text = text,
                color = if (selected) TextWhite else TextMuted,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun RollingGroceryTab(
    groceryItems: List<GroceryItem>,
    establishedStores: List<String>,
    onQuickAdd: (String, Double, String) -> Unit,
    onCheckOffToInventory: (GroceryItem) -> Unit,
    onDeleteWithoutInventory: (GroceryItem) -> Unit,
    onOpenStoreAssign: (GroceryItem) -> Unit
) {
    var selectedFilter by remember { mutableStateOf("All") }
    var newItemName by remember { mutableStateOf("") }
    var newItemQty by remember { mutableStateOf("1") }
    var newItemUnit by remember { mutableStateOf("whole") }

    val filterOptions = remember(groceryItems, establishedStores) {
        buildList {
            add("All")
            if (groceryItems.any { it.store == "Unassigned" }) add("⚠️ Unassigned")
            if (groceryItems.any { it.needsVarietalConfirm || it.store.startsWith("Confirm?") }) add("⚠️ Confirm?")
            addAll(establishedStores)
        }.distinct()
    }

    val filteredItems = remember(groceryItems, selectedFilter) {
        when (selectedFilter) {
            "All" -> groceryItems
            "⚠️ Unassigned" -> groceryItems.filter { it.store == "Unassigned" }
            "⚠️ Confirm?" -> groceryItems.filter { it.needsVarietalConfirm || it.store.startsWith("Confirm?") }
            else -> groceryItems.filter { it.store.equals(selectedFilter, ignoreCase = true) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Dynamic Store Filter Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            filterOptions.forEach { filter ->
                val isSelected = selectedFilter == filter
                val isWarning = filter.startsWith("⚠️")
                Surface(
                    color = when {
                        isSelected && isWarning -> AccentAmber.copy(alpha = 0.25f)
                        isSelected -> AccentCyan.copy(alpha = 0.22f)
                        else -> ModalSurface
                    },
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        1.dp,
                        when {
                            isSelected && isWarning -> AccentAmber
                            isSelected -> AccentCyan
                            isWarning -> AccentAmber.copy(alpha = 0.5f)
                            else -> ModalBorder
                        }
                    ),
                    modifier = Modifier.clickable { selectedFilter = filter }
                ) {
                    Text(
                        text = filter,
                        color = if (isWarning) AccentAmber else TextWhite,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Quick-Add Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newItemName,
                onValueChange = { newItemName = it },
                placeholder = { Text("Add item (e.g. Yellow Onion)", color = TextMuted, fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentLavender,
                    unfocusedBorderColor = ModalBorder,
                    focusedTextColor = TextWhite,
                    unfocusedTextColor = TextWhite
                )
            )
            OutlinedTextField(
                value = newItemQty,
                onValueChange = { newItemQty = it },
                placeholder = { Text("Qty", color = TextMuted, fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.width(64.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentLavender,
                    unfocusedBorderColor = ModalBorder,
                    focusedTextColor = TextWhite,
                    unfocusedTextColor = TextWhite
                )
            )
            OutlinedTextField(
                value = newItemUnit,
                onValueChange = { newItemUnit = it },
                placeholder = { Text("Unit", color = TextMuted, fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.width(78.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentLavender,
                    unfocusedBorderColor = ModalBorder,
                    focusedTextColor = TextWhite,
                    unfocusedTextColor = TextWhite
                )
            )
            FilledIconButton(
                onClick = {
                    if (newItemName.isNotBlank()) {
                        onQuickAdd(newItemName.trim(), newItemQty.toDoubleOrNull() ?: 1.0, newItemUnit.trim().ifBlank { "whole" })
                        newItemName = ""
                    }
                },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = AccentLavender)
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Grocery", tint = ModalBgDeep)
            }
        }

        // Grocery Items List
        if (filteredItems.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No items in this view.", color = TextMuted, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredItems, key = { it.id }) { item ->
                    val needsAttention = item.store == "Unassigned" || item.needsVarietalConfirm || item.store.startsWith("Confirm?")
                    Surface(
                        color = ModalCardBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (needsAttention) AccentAmber.copy(alpha = 0.6f) else ModalBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            // ✓ Check-off button -> moves item to On-Hand Inventory
                            Surface(
                                color = AccentEmerald.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, AccentEmerald),
                                modifier = Modifier.clickable { onCheckOffToInventory(item) }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Bought -> Move to Inventory",
                                    tint = AccentEmerald,
                                    modifier = Modifier.padding(6.dp).size(16.dp)
                                )
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 10.dp)
                            ) {
                                Text(
                                    text = item.display,
                                    color = TextWhite,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${item.qty} ${item.unit} • Meals: ${item.linkedMeals.joinToString(", ")}",
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                // Store Assignment Pill
                                Surface(
                                    color = if (needsAttention) AccentAmber.copy(alpha = 0.2f) else AccentCyan.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, if (needsAttention) AccentAmber else AccentCyan),
                                    modifier = Modifier.clickable { onOpenStoreAssign(item) }
                                ) {
                                    Text(
                                        text = if (needsAttention) "⚠️ ${item.store}" else "📍 ${item.store}",
                                        color = if (needsAttention) AccentAmber else AccentCyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }

                                // X Delete button -> removes WITHOUT adding to inventory
                                IconButton(
                                    onClick = { onDeleteWithoutInventory(item) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove from list",
                                        tint = AccentCoral,
                                        modifier = Modifier.size(16.dp)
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

@Composable
private fun MealPlanAndRecipesTab(
    plannedMeals: List<PlannedMeal>,
    rankedRecipes: List<RecipeCard>,
    onToggleMealCooked: (PlannedMeal, Boolean) -> Unit,
    onToggleRecipeInPlan: (RecipeCard, MealSlot) -> Unit
) {
    val activeDinners = plannedMeals.filter { it.slot == MealSlot.DINNER }
    val activeBreakfasts = plannedMeals.filter { it.slot == MealSlot.BREAKFAST }
    val plannedDinnerIds = activeDinners.map { it.recipeId }.toSet()
    val plannedBfastIds = activeBreakfasts.map { it.recipeId }.toSet()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Section 1: Active Week Planned Meals
        item {
            Text(
                text = "ACTIVE WEEK ROTATION (MARK COOKED TO DEDUCT INVENTORY)",
                color = AccentCyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp
            )
        }

        if (plannedMeals.isEmpty()) {
            item {
                Surface(
                    color = ModalSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ModalBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No meals locked for this week yet. Select up to 5 Dinners and 5 Breakfasts below.",
                        color = TextMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            items(plannedMeals, key = { "${it.slot}_${it.recipeId}" }) { meal ->
                Surface(
                    color = ModalCardBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, if (meal.isCooked) AccentEmerald.copy(alpha = 0.5f) else ModalBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(
                                checked = meal.isCooked,
                                onCheckedChange = { onToggleMealCooked(meal, it) },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = AccentEmerald,
                                    uncheckedColor = TextWhite
                                )
                            )
                            Column {
                                Text(
                                    text = meal.title,
                                    color = if (meal.isCooked) TextMuted else TextWhite,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "${meal.slot.name} ${if (meal.isCooked) "• Cooked ${meal.cookedDate.orEmpty()}" else "• Planned"}",
                                    color = if (meal.isCooked) AccentEmerald else AccentLavender,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // Section 2: Inventory-Ranked Recipe Library
        item {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "RECIPE LIBRARY (RANKED BY ON-HAND INVENTORY MATCH)",
                color = AccentLavender,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp
            )
        }

        if (rankedRecipes.isEmpty()) {
            item {
                Text(
                    text = "No recipes found in 04_Library/Recipes/. Drop a recipe PDF, screenshot, or .md file there to auto-ingest.",
                    color = TextMuted,
                    fontSize = 13.sp
                )
            }
        } else {
            items(rankedRecipes, key = { it.id }) { recipe ->
                val inDinner = recipe.id in plannedDinnerIds
                val inBfast = recipe.id in plannedBfastIds
                Surface(
                    color = ModalCardBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, if (inDinner || inBfast) AccentLavender else ModalBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = recipe.title,
                                color = TextWhite,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${recipe.matchScorePct}% In Stock • ${recipe.missingCount} missing ingredients",
                                color = if (recipe.matchScorePct >= 75) AccentEmerald else AccentCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                color = if (inDinner) AccentLavender else ModalSurface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, AccentLavender),
                                modifier = Modifier.clickable { onToggleRecipeInPlan(recipe, MealSlot.DINNER) }
                            ) {
                                Text(
                                    text = if (inDinner) "✓ Dinner" else "+ Dinner",
                                    color = if (inDinner) ModalBgDeep else AccentLavender,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }

                            Surface(
                                color = if (inBfast) AccentCyan else ModalSurface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, AccentCyan),
                                modifier = Modifier.clickable { onToggleRecipeInPlan(recipe, MealSlot.BREAKFAST) }
                            ) {
                                Text(
                                    text = if (inBfast) "✓ Bfast" else "+ Bfast",
                                    color = if (inBfast) ModalBgDeep else AccentCyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StoreConfirmationDialog(
    item: GroceryItem,
    establishedStores: List<String>,
    onDismiss: () -> Unit,
    onConfirmStore: (String, Boolean) -> Unit
) {
    var customStoreText by remember { mutableStateOf("") }
    var rememberDefault by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ModalSurface,
        titleContentColor = TextWhite,
        textContentColor = TextMuted,
        title = {
            Text(
                text = "Assign Store for ${item.display}",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (item.needsVarietalConfirm) {
                    Text(
                        text = "⚠️ Specific varietal or brand detected. Please confirm which store carries this item:",
                        color = AccentAmber,
                        fontSize = 12.sp
                    )
                }

                if (establishedStores.isNotEmpty()) {
                    Text("Your Established Stores:", color = TextWhite, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        establishedStores.forEach { store ->
                            Surface(
                                color = AccentCyan.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, AccentCyan),
                                modifier = Modifier.clickable {
                                    onConfirmStore(store, rememberDefault)
                                }
                            ) {
                                Text(
                                    text = store,
                                    color = TextWhite,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = customStoreText,
                    onValueChange = { customStoreText = it },
                    placeholder = { Text("Or type a new store name...", color = TextMuted, fontSize = 12.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentLavender,
                        unfocusedBorderColor = ModalBorder,
                        focusedTextColor = TextWhite,
                        unfocusedTextColor = TextWhite
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = rememberDefault,
                        onCheckedChange = { rememberDefault = it },
                        colors = CheckboxDefaults.colors(checkedColor = AccentLavender)
                    )
                    Text(
                        text = "Save to Established Store Map for future trips",
                        color = TextWhite,
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (customStoreText.isNotBlank()) {
                        onConfirmStore(customStoreText.trim(), rememberDefault)
                    }
                }
            ) {
                Text("Save Custom Store", color = AccentLavender, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextMuted)
            }
        }
    )
}
package com.example.mark2.ui.dashboard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.data.FridgePostIt
import com.example.mark2.data.FridgePostItsData
import com.example.mark2.data.InventoryZoneItem
import com.example.mark2.data.MarkdownListItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.ExpiringInventoryItem
import com.example.mark2.domain.ParsedMealPlanItem
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.tactilePressScale
import com.example.mark2.worker.RecipeCard
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.TextStyle as JavaTextStyle
import java.util.Locale
import kotlin.math.abs

private data class WeeklyDaySlot(
    val dayShort: String,
    val dayNumber: String,
    val isToday: Boolean,
    val breakfastTitle: String?,
    val dinnerTitle: String?,
    val breakfastCooked: Boolean = false,
    val dinnerCooked: Boolean = false,
)

@Immutable
private data class FridgeAeroPalette(
    val chassisTop: Color,
    val chassisMid: Color,
    val chassisBottom: Color,
    val chassisBorderTop: Color,
    val chassisBorderBottom: Color,
    val chassisShadowAmbient: Color,
    val chassisShadowSpot: Color,
    val doorPanelTop: Color,
    val doorPanelMid: Color,
    val doorPanelBottom: Color,
    val doorOuterRim: Color,
    val cabinetInteriorBg: Color,
    val seamCore: Color,
    val seamBevelHighlight: Color,
    val handleEdgeDark: Color,
    val handleBodyLight: Color,
    val handleBodyMid: Color,
    val handleSpecular: Color,
    val handleShadow: Color,
    val handleBorder: Color,
    val scrimColor: Color,
)

private fun resolveFridgeAeroPalette(isDark: Boolean): FridgeAeroPalette =
    if (isDark) {
        FridgeAeroPalette(
            chassisTop = Color(0xFF28374E),
            chassisMid = Color(0xFF172234),
            chassisBottom = Color(0xFF0E1523),
            chassisBorderTop = Color(0xFFAEE2FF).copy(alpha = 0.40f),
            chassisBorderBottom = Color(0xFF38BDF8).copy(alpha = 0.14f),
            chassisShadowAmbient = Color(0xFF020612).copy(alpha = 0.70f),
            chassisShadowSpot = Color(0xFF000000).copy(alpha = 0.78f),
            doorPanelTop = Color(0xFF26364E),
            doorPanelMid = Color(0xFF1B273B),
            doorPanelBottom = Color(0xFF121C2C),
            doorOuterRim = Color(0xFF8AD4FF).copy(alpha = 0.24f),
            cabinetInteriorBg = Color(0xFF0F1624),
            seamCore = Color(0xFF040811).copy(alpha = 0.84f),
            seamBevelHighlight = Color(0xFFC8ECFF).copy(alpha = 0.28f),
            handleEdgeDark = Color(0xFF2A3B54),
            handleBodyLight = Color(0xFF9EC3DF),
            handleBodyMid = Color(0xFF567391),
            handleSpecular = Color(0xFFEAF8FF).copy(alpha = 0.78f),
            handleShadow = Color(0xFF000000).copy(alpha = 0.56f),
            handleBorder = Color(0xFFD8F3FF).copy(alpha = 0.36f),
            scrimColor = Color(0xFF030711),
        )
    } else {
        FridgeAeroPalette(
            chassisTop = Color(0xFFF3F9FD),
            chassisMid = Color(0xFFDBE8F2),
            chassisBottom = Color(0xFFC7D9E8),
            chassisBorderTop = Color.White.copy(alpha = 0.96f),
            chassisBorderBottom = Color(0xFF8CA8C2).copy(alpha = 0.55f),
            chassisShadowAmbient = Color(0xFF3A6A90).copy(alpha = 0.22f),
            chassisShadowSpot = Color(0xFF1C3B5E).copy(alpha = 0.20f),
            doorPanelTop = Color(0xFFF9FDFF),
            doorPanelMid = Color(0xFFEEF7FD),
            doorPanelBottom = Color(0xFFDCEEF9),
            doorOuterRim = Color(0xFF9AC0DC).copy(alpha = 0.44f),
            cabinetInteriorBg = Color(0xFFF5FAFD),
            seamCore = Color(0xFF26425B).copy(alpha = 0.32f),
            seamBevelHighlight = Color.White.copy(alpha = 0.90f),
            handleEdgeDark = Color(0xFF89A2B8),
            handleBodyLight = Color(0xFFF6FBFF),
            handleBodyMid = Color(0xFFCBDFEB),
            handleSpecular = Color.White.copy(alpha = 0.96f),
            handleShadow = Color(0xFF19354F).copy(alpha = 0.26f),
            handleBorder = Color.White.copy(alpha = 0.86f),
            scrimColor = Color(0xFF0B1A2A),
        )
    }

/**
 * Frutiger Aero / Liquid-Glass Refrigerator + Pull-Out Freezer Silhouette.
 *
 * - Closed exterior: Glossy pearlescent/frosted slate-glass French doors with a cached diagonal
 *   top-left specular sheen, 1dp inner white highlight rim, recessed center seam, satin-chrome
 *   vertical door handles, and existing Post-It / Weekly Meal / Pinned Sheet slots mounted as-is.
 * - Foreground-Uncover Animation (Zero-Recomposition 120Hz): `openProgress` (`0f` -> `1f`) is
 *   passed strictly as a `() -> Float` lambda and read exclusively inside `Modifier.graphicsLayer`
 *   blocks so Composition and Layout are never re-triggered during door motion.
 * - Interior: Push-in reveal (`0.94f` -> `1.0f` scale, `0.35f` -> `0f` closed-state scrim) exposing
 *   all 3 inventory lists (Refrigerator, Freezer, Pantry) with unobstructed touch/scroll targets.
 */
@Composable
internal fun KitchenFridgeVisual(
    repository: VaultRepository,
    inventoryItems: List<InventoryZoneItem>,
    expiringItems: List<ExpiringInventoryItem>,
    parsedMeals: List<ParsedMealPlanItem>,
    groupedGroceries: Map<String, List<MarkdownListItem>>,
    unassignedGroceries: List<MarkdownListItem>,
    fridgePostItsData: FridgePostItsData,
    topRecipes: List<RecipeCard>,
    totalRecipeCount: Int,
    reducedMotion: Boolean,
    onOpenGroceryOverlay: () -> Unit,
    onOpenMealPlanOverlay: () -> Unit,
    onOpenRecipesOverlay: () -> Unit,
    onQuickPlanRecipe: (RecipeCard) -> Unit,
    onDoorStateChanged: (Boolean) -> Unit
) {
    val colors = LocalMarkColors.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val doorAnim = remember { Animatable(0f) }
    var isDoorsOpen by remember { mutableStateOf(false) }
    var isDraggingDoors by remember { mutableStateOf(false) }
    var selectedInteriorZoneFilter by remember { mutableStateOf("All") }

    // Draw-phase-only progress reader passed down to children so door motion causes 0 recompositions.
    val openProgressProvider: () -> Float = remember(doorAnim) { { doorAnim.value } }

    // Discrete mount flag: flips ONLY once when doors finish clearing the viewport (0.995f) or begin closing,
    // ensuring swung-open doors never intercept taps or scrolls on the interior shelves.
    val showDoorOverlay by remember {
        derivedStateOf { isDraggingDoors || doorAnim.value < 0.995f }
    }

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

    val activePostIts = remember(fridgePostItsData) {
        val now = System.currentTimeMillis()
        fridgePostItsData.notes
            .filter { !it.dismissed && it.expiresAtEpochMs > now }
            .take(2)
    }

    val expiringById = remember(expiringItems) {
        expiringItems.associateBy { it.item.id }
    }

    val uncookedMeals = remember(parsedMeals) { parsedMeals.filter { !it.isCooked } }
    val showMealPlanNudge = uncookedMeals.size <= 1

    val animateDoorsTo: (Boolean, String?) -> Unit = { open, focusZone ->
        if (focusZone != null) {
            selectedInteriorZoneFilter = focusZone
        }
        if (isDoorsOpen != open) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        isDoorsOpen = open
        onDoorStateChanged(open)
        scope.launch {
            val target = if (open) 1f else 0f
            if (reducedMotion) {
                doorAnim.snapTo(target)
            } else {
                doorAnim.animateTo(
                    targetValue = target,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }
    }

    val palette = remember(colors.isDark) { resolveFridgeAeroPalette(colors.isDark) }
    val outerChassisShape = remember { RoundedCornerShape(24.dp) }
    val chamberShape = remember {
        RoundedCornerShape(topStart = 19.dp, topEnd = 19.dp, bottomStart = 10.dp, bottomEnd = 10.dp)
    }
    val chassisBrush = remember(palette) {
        Brush.verticalGradient(listOf(palette.chassisTop, palette.chassisMid, palette.chassisBottom))
    }
    val chassisBorderBrush = remember(palette) {
        Brush.linearGradient(listOf(palette.chassisBorderTop, palette.chassisBorderBottom))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // --- FRUTIGER AERO / LIQUID-GLASS FRENCH-DOOR APPLIANCE CHASSIS ---
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 2.dp)
                .shadow(
                    elevation = if (colors.isDark) 16.dp else 14.dp,
                    shape = outerChassisShape,
                    ambientColor = palette.chassisShadowAmbient,
                    spotColor = palette.chassisShadowSpot
                )
                .clip(outerChassisShape)
                .background(chassisBrush)
                .border(1.25.dp, chassisBorderBrush, outerChassisShape)
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // UPPER FRENCH-DOOR CHAMBER (Interior behind, Foreground swinging doors on top)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 468.dp)
                    .clip(chamberShape)
                    .background(palette.cabinetInteriorBg)
                    .border(
                        width = 1.dp,
                        color = if (isDoorsOpen) colors.accentCyan.copy(alpha = 0.42f) else palette.doorOuterRim,
                        shape = chamberShape
                    )
            ) {
                // 1. BACKGROUND INTERIOR PUSH-IN REVEAL (scales 0.94f -> 1.0f, scrim fades 0.35f -> 0f)
                FridgeInteriorPushInReveal(
                    openProgress = openProgressProvider,
                    reducedMotion = reducedMotion,
                    showClosedScrim = showDoorOverlay,
                    scrimColor = palette.scrimColor,
                    modifier = if (showDoorOverlay) {
                        Modifier.matchParentSize()
                    } else {
                        Modifier.fillMaxWidth()
                    }
                ) {
                    OpenFridgeCabinetInterior(
                        repository = repository,
                        fridgeItems = fridgeItems,
                        freezerItems = freezerItems,
                        pantryItems = pantryItems,
                        expiringById = expiringById,
                        selectedFilter = selectedInteriorZoneFilter,
                        onSelectFilter = { selectedInteriorZoneFilter = it },
                        onCloseDoors = { animateDoorsTo(false, null) }
                    )
                }

                // 2. FOREGROUND 3D FRENCH DOORS (Unmounted cleanly once fully open -> zero touch interception)
                if (showDoorOverlay) {
                    FrenchDoorsForegroundOverlay(
                        openProgress = openProgressProvider,
                        palette = palette,
                        isDark = colors.isDark,
                        reducedMotion = reducedMotion,
                        doorsInteractive = !isDoorsOpen,
                        expiringItems = expiringItems,
                        showMealPlanNudge = showMealPlanNudge,
                        uncookedMealCount = uncookedMeals.size,
                        activePostIts = activePostIts,
                        tidyNotice = fridgePostItsData.lastTidyNotice,
                        parsedMeals = parsedMeals,
                        groupedGroceries = groupedGroceries,
                        unassignedGroceries = unassignedGroceries,
                        totalInventoryCount = inventoryItems.size,
                        onDismissPostIt = { postItId ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.dismissFridgePostIt(postItId)
                        },
                        onClearTidyNotice = { repository.clearFridgeTidyNotice() },
                        onOpenFridge = { zone -> animateDoorsTo(true, zone) },
                        onOpenGroceryOverlay = onOpenGroceryOverlay,
                        onOpenMealPlanOverlay = onOpenMealPlanOverlay,
                        onDragStart = { isDraggingDoors = true },
                        onDragDelta = { delta ->
                            val next = (doorAnim.value + delta).coerceIn(0f, 0.96f)
                            scope.launch {
                                if (reducedMotion) {
                                    if (next > 0.18f) {
                                        isDraggingDoors = false
                                        animateDoorsTo(true, "All")
                                    }
                                } else {
                                    doorAnim.snapTo(next)
                                }
                            }
                        },
                        onDragFinish = {
                            isDraggingDoors = false
                            animateDoorsTo(doorAnim.value > 0.28f, "All")
                        }
                    )
                }
            }

            // LOWER PULL-OUT FREEZER SILHOUETTE (Matching Frutiger Aero glass & satin-chrome handle)
            PullOutFreezerSilhouette(
                freezerCount = freezerItems.size,
                isUnitOpen = isDoorsOpen,
                palette = palette,
                isDark = colors.isDark,
                onClick = {
                    if (isDoorsOpen) {
                        animateDoorsTo(false, null)
                    } else {
                        // Opening exposes all 3 lists immediately (All filter keeps Fridge, Freezer & Pantry visible)
                        animateDoorsTo(true, "All")
                    }
                }
            )
        }

        // --- COMPACT RECIPE LIBRARY & INVENTORY-RANKED MATCHES DOCK ---
        RecipeLibraryCompactDock(
            topRecipes = topRecipes,
            totalRecipeCount = totalRecipeCount,
            onQuickPlan = onQuickPlanRecipe,
            onOpenLibrary = onOpenRecipesOverlay
        )
    }
}

/**
 * Interior push-in reveal container positioned behind the foreground doors.
 * Reads [openProgress] strictly inside `Modifier.graphicsLayer` for zero-recomposition 120Hz animation.
 */
@Composable
private fun FridgeInteriorPushInReveal(
    openProgress: () -> Float,
    reducedMotion: Boolean,
    showClosedScrim: Boolean,
    scrimColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val p = openProgress().coerceIn(0f, 1f)
                    val scale = if (reducedMotion) 1f else 0.94f + (0.06f * p)
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin.Center
                }
        ) {
            content()
        }

        // Soft closed-state shadow scrim fading cleanly from 0.35f -> 0f as doors uncover the interior
        if (showClosedScrim) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        val p = openProgress().coerceIn(0f, 1f)
                        alpha = (0.35f * (1f - p)).coerceIn(0f, 0.35f)
                    }
                    .background(scrimColor)
            )
        }
    }
}

/**
 * Foreground Frutiger Aero French-door overlay.
 * Reads [openProgress] exclusively inside `Modifier.graphicsLayer` lambdas (zero recompositions during swing).
 */
@Composable
private fun FrenchDoorsForegroundOverlay(
    openProgress: () -> Float,
    palette: FridgeAeroPalette,
    isDark: Boolean,
    reducedMotion: Boolean,
    doorsInteractive: Boolean,
    expiringItems: List<ExpiringInventoryItem>,
    showMealPlanNudge: Boolean,
    uncookedMealCount: Int,
    activePostIts: List<FridgePostIt>,
    tidyNotice: String?,
    parsedMeals: List<ParsedMealPlanItem>,
    groupedGroceries: Map<String, List<MarkdownListItem>>,
    unassignedGroceries: List<MarkdownListItem>,
    totalInventoryCount: Int,
    onDismissPostIt: (String) -> Unit,
    onClearTidyNotice: () -> Unit,
    onOpenFridge: (String) -> Unit,
    onOpenGroceryOverlay: () -> Unit,
    onOpenMealPlanOverlay: () -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragFinish: () -> Unit
) {
    val colors = LocalMarkColors.current
    val doorBrush = remember(palette) {
        Brush.verticalGradient(listOf(palette.doorPanelTop, palette.doorPanelMid, palette.doorPanelBottom))
    }
    val leftDoorShape = remember { RoundedCornerShape(topStart = 18.dp, bottomStart = 9.dp) }
    val rightDoorShape = remember { RoundedCornerShape(topEnd = 18.dp, bottomEnd = 9.dp) }

    Box(modifier = Modifier.fillMaxWidth()) {
        // GLOSSY GLASS-ACRYLIC FRENCH DOOR PANELS + SATIN-CHROME VERTICAL HANDLES
        Row(
            modifier = Modifier.matchParentSize(),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // LEFT FRENCH DOOR PANEL (0f -> -108f outward swing, final 15% end-of-travel fade)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val p = openProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        cameraDistance = 12f * density
                        if (!reducedMotion) {
                            rotationY = -p * 108f
                        }
                        alpha = if (reducedMotion) {
                            (1f - p).coerceIn(0f, 1f)
                        } else {
                            (1f - ((p - 0.85f) / 0.15f).coerceIn(0f, 1f))
                        }
                    }
                    .clip(leftDoorShape)
                    .background(doorBrush)
                    .frutigerAeroGlassOverlay(isDark = isDark, isLeftPanel = true, topCornerRadius = 18.dp)
                    .then(
                        if (doorsInteractive) {
                            Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onOpenFridge("All") }
                                .pointerInput(reducedMotion) {
                                    val dragSpanPx = 220.dp.toPx().coerceAtLeast(1f)
                                    detectHorizontalDragGestures(
                                        onDragStart = { onDragStart() },
                                        onDragCancel = { onDragFinish() },
                                        onDragEnd = { onDragFinish() },
                                        onHorizontalDrag = { change, dragAmount ->
                                            if (abs(dragAmount) > 0.25f) {
                                                change.consume()
                                                // Pulling left door leftward opens outward; pushing rightward closes
                                                onDragDelta(-dragAmount / dragSpanPx)
                                            }
                                        }
                                    )
                                }
                        } else {
                            Modifier
                        }
                    )
            ) {
                SatinChromeVerticalHandle(
                    palette = palette,
                    isDark = isDark,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 2.dp, bottom = 56.dp)
                )
            }

            // RIGHT FRENCH DOOR PANEL (0f -> +108f symmetric outward swing, final 15% end-of-travel fade)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val p = openProgress().coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(1f, 0.5f)
                        cameraDistance = 12f * density
                        if (!reducedMotion) {
                            rotationY = p * 108f
                        }
                        alpha = if (reducedMotion) {
                            (1f - p).coerceIn(0f, 1f)
                        } else {
                            (1f - ((p - 0.85f) / 0.15f).coerceIn(0f, 1f))
                        }
                    }
                    .clip(rightDoorShape)
                    .background(doorBrush)
                    .frutigerAeroGlassOverlay(isDark = isDark, isLeftPanel = false, topCornerRadius = 18.dp)
                    .then(
                        if (doorsInteractive) {
                            Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { onOpenFridge("All") }
                                .pointerInput(reducedMotion) {
                                    val dragSpanPx = 220.dp.toPx().coerceAtLeast(1f)
                                    detectHorizontalDragGestures(
                                        onDragStart = { onDragStart() },
                                        onDragCancel = { onDragFinish() },
                                        onDragEnd = { onDragFinish() },
                                        onHorizontalDrag = { change, dragAmount ->
                                            if (abs(dragAmount) > 0.25f) {
                                                change.consume()
                                                // Pulling right door rightward opens outward; pushing leftward closes
                                                onDragDelta(dragAmount / dragSpanPx)
                                            }
                                        }
                                    )
                                }
                        } else {
                            Modifier
                        }
                    )
            ) {
                SatinChromeVerticalHandle(
                    palette = palette,
                    isDark = isDark,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 2.dp, bottom = 56.dp)
                )
            }
        }

        // CRISP RECESSED VERTICAL CENTER SEAM BETWEEN DOORS
        RecessedFridgeCenterSeam(
            palette = palette,
            openProgress = openProgress,
            modifier = Modifier
                .align(Alignment.Center)
                .matchParentSize()
        )

        // EXISTING DOOR EXTERIOR CONTENT (Post-Its, Weekly Strip & Pinned Sheets kept mounted as-is)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // ROW 1: Expiring-Soon Sticky Note / "All fresh" badge (Left Door) + Conditional Meal-Plan Nudge (Right Door)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            val p = openProgress().coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            cameraDistance = 12f * density
                            if (!reducedMotion) {
                                rotationY = -p * 108f
                            }
                            alpha = if (reducedMotion) {
                                (1f - p).coerceIn(0f, 1f)
                            } else {
                                (1f - ((p - 0.72f) / 0.16f).coerceIn(0f, 1f))
                            }
                        }
                ) {
                    ExpiringSoonDoorCard(
                        expiringItems = expiringItems,
                        reducedMotion = reducedMotion,
                        enabled = doorsInteractive,
                        onClick = { onOpenFridge("Refrigerator") }
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            val p = openProgress().coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(1f, 0.5f)
                            cameraDistance = 12f * density
                            if (!reducedMotion) {
                                rotationY = p * 108f
                            }
                            alpha = if (reducedMotion) {
                                (1f - p).coerceIn(0f, 1f)
                            } else {
                                (1f - ((p - 0.72f) / 0.16f).coerceIn(0f, 1f))
                            }
                        }
                ) {
                    if (showMealPlanNudge) {
                        MealPlanNudgeStickyCard(
                            remainingMeals = uncookedMealCount,
                            reducedMotion = reducedMotion,
                            enabled = doorsInteractive,
                            onClick = onOpenMealPlanOverlay
                        )
                    } else {
                        // Calm minimal door status when meal plan is stocked
                        Surface(
                            color = if (colors.isDark) Color.White.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier.align(Alignment.TopEnd)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(colors.accentCyan)
                                )
                                Text(
                                    text = "$uncookedMealCount meals lined up",
                                    color = colors.inkSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            // ROW 2: Random-Encounter Agent Post-Its (0–2 max, liquid-glass tactile notes)
            if (activePostIts.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    activePostIts.forEachIndexed { idx, postIt ->
                        val isLeft = idx == 0
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .graphicsLayer {
                                    val p = openProgress().coerceIn(0f, 1f)
                                    transformOrigin = if (isLeft) TransformOrigin(0f, 0.5f) else TransformOrigin(1f, 0.5f)
                                    cameraDistance = 12f * density
                                    if (!reducedMotion) {
                                        rotationY = if (isLeft) -p * 108f else p * 108f
                                    }
                                    alpha = if (reducedMotion) {
                                        (1f - p).coerceIn(0f, 1f)
                                    } else {
                                        (1f - ((p - 0.72f) / 0.16f).coerceIn(0f, 1f))
                                    }
                                }
                        ) {
                            AgentPostItCard(
                                postIt = postIt,
                                reducedMotion = reducedMotion,
                                enabled = doorsInteractive,
                                onDismiss = { onDismissPostIt(postIt.id) }
                            )
                        }
                    }
                    if (activePostIts.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            // Subtle one-time tidy notice when Sous Chef cleared an expired 48h note
            tidyNotice?.takeIf { it.isNotBlank() }?.let { tidyMsg ->
                Surface(
                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.10f else 0.08f),
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = (1f - openProgress() * 2.4f).coerceIn(0f, 1f) }
                        .clickable(enabled = doorsInteractive, onClick = onClearTidyNotice)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = tidyMsg,
                            color = colors.inkSecondary,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f).padding(end = 6.dp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "✕",
                            color = colors.inkMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // ROW 3: 5-to-7-Day Meal Plan Strip mounted across door front (kept as-is)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = (1f - openProgress() * 2.6f).coerceIn(0f, 1f)
                    }
            ) {
                WeeklyMealPlanStrip(
                    parsedMeals = parsedMeals,
                    enabled = doorsInteractive,
                    onClick = onOpenMealPlanOverlay
                )
            }

            // ROW 4: Pinned Meal Plan (Left Door) & Pinned Grocery List (Right Door)
            // Generous 24dp center gutter leaves the recessed seam & brushed satin-chrome handles in crisp view
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            val p = openProgress().coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            cameraDistance = 12f * density
                            if (!reducedMotion) {
                                rotationY = -p * 108f
                            }
                            alpha = if (reducedMotion) {
                                (1f - p).coerceIn(0f, 1f)
                            } else {
                                (1f - ((p - 0.72f) / 0.16f).coerceIn(0f, 1f))
                            }
                        }
                ) {
                    PinnedMealPlanSheetCard(
                        parsedMeals = parsedMeals,
                        enabled = doorsInteractive,
                        onClick = onOpenMealPlanOverlay
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            val p = openProgress().coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(1f, 0.5f)
                            cameraDistance = 12f * density
                            if (!reducedMotion) {
                                rotationY = p * 108f
                            }
                            alpha = if (reducedMotion) {
                                (1f - p).coerceIn(0f, 1f)
                            } else {
                                (1f - ((p - 0.72f) / 0.16f).coerceIn(0f, 1f))
                            }
                        }
                ) {
                    PinnedGrocerySheetCard(
                        groupedGroceries = groupedGroceries,
                        unassignedCount = unassignedGroceries.count { !it.checked },
                        enabled = doorsInteractive,
                        onClick = onOpenGroceryOverlay
                    )
                }
            }

            // ROW 5: 1-Tap & Horizontal-Swipe Open Fridge Handle Control
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = (1f - openProgress() * 2.5f).coerceIn(0f, 1f)
                    }
                    .then(
                        if (doorsInteractive) {
                            Modifier.pointerInput(reducedMotion) {
                                val dragSpanPx = 200.dp.toPx().coerceAtLeast(1f)
                                detectHorizontalDragGestures(
                                    onDragStart = { onDragStart() },
                                    onDragCancel = { onDragFinish() },
                                    onDragEnd = { onDragFinish() },
                                    onHorizontalDrag = { change, dragAmount ->
                                        if (abs(dragAmount) > 0.25f) {
                                            change.consume()
                                            onDragDelta(abs(dragAmount) / dragSpanPx)
                                        }
                                    }
                                )
                            }
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.18f else 0.13f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.48f)),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable(enabled = doorsInteractive) {
                            onOpenFridge("All")
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = "Open Fridge",
                            color = colors.accentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "• $totalInventoryCount items · tap or slide",
                            color = colors.inkSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // Dedicated interactive center-handle hitbox over the visible satin-chrome handles
        if (doorsInteractive) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 52.dp)
                    .width(42.dp)
                    .height(96.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onOpenFridge("All") }
                    .pointerInput(reducedMotion) {
                        val dragSpanPx = 200.dp.toPx().coerceAtLeast(1f)
                        detectHorizontalDragGestures(
                            onDragStart = { onDragStart() },
                            onDragCancel = { onDragFinish() },
                            onDragEnd = { onDragFinish() },
                            onHorizontalDrag = { change, dragAmount ->
                                if (abs(dragAmount) > 0.25f) {
                                    change.consume()
                                    onDragDelta(abs(dragAmount) / dragSpanPx)
                                }
                            }
                        )
                    }
            )
        }
    }
}

/**
 * Draws a cached Frutiger Aero diagonal top-left liquid-glass specular sheen and a delicate 1dp
 * top/inner white highlight rim over each acrylic-glass door panel (zero per-frame allocations).
 */
private fun Modifier.frutigerAeroGlassOverlay(
    isDark: Boolean,
    isLeftPanel: Boolean,
    topCornerRadius: Dp
): Modifier = drawWithCache {
    val w = size.width
    val h = size.height
    val cornerPx = topCornerRadius.toPx()
    val rimPx = 1.dp.toPx()

    // Diagonal top-left sweeping acrylic glass sheen polygon
    val primarySheenPath = Path().apply {
        moveTo(0f, 0f)
        lineTo(if (isLeftPanel) w * 0.94f else w * 0.66f, 0f)
        quadraticTo(
            if (isLeftPanel) w * 0.44f else w * 0.26f,
            if (isLeftPanel) h * 0.24f else h * 0.14f,
            0f,
            if (isLeftPanel) h * 0.46f else h * 0.28f
        )
        close()
    }
    val primarySheenBrush = Brush.linearGradient(
        colors = if (isDark) {
            listOf(
                Color(0xFFD6F2FF).copy(alpha = if (isLeftPanel) 0.20f else 0.12f),
                Color(0xFF7DD3FC).copy(alpha = if (isLeftPanel) 0.07f else 0.04f),
                Color.Transparent
            )
        } else {
            listOf(
                Color.White.copy(alpha = if (isLeftPanel) 0.72f else 0.48f),
                Color(0xFFE6F7FF).copy(alpha = if (isLeftPanel) 0.28f else 0.16f),
                Color.Transparent
            )
        },
        start = Offset.Zero,
        end = Offset(w * 0.78f, h * 0.48f)
    )

    // Secondary soft diagonal acrylic reflection band
    val secondaryRibbonPath = Path().apply {
        moveTo(0f, h * 0.56f)
        lineTo(w, h * 0.22f)
        lineTo(w, h * 0.34f)
        lineTo(0f, h * 0.68f)
        close()
    }
    val secondaryRibbonBrush = Brush.linearGradient(
        colors = listOf(
            Color.Transparent,
            Color.White.copy(alpha = if (isDark) 0.045f else 0.24f),
            Color.Transparent
        ),
        start = Offset(0f, h * 0.60f),
        end = Offset(w, h * 0.28f)
    )

    // Subtle bottom cool aqua-pearl bounce highlight
    val bottomBounceBrush = Brush.verticalGradient(
        colors = listOf(
            Color.Transparent,
            if (isDark) Color(0xFF38BDF8).copy(alpha = 0.07f) else Color.White.copy(alpha = 0.36f)
        ),
        startY = h * 0.84f,
        endY = h
    )

    // Delicate 1dp top & inner white highlight rim for tactile acrylic-glass depth
    val innerRimBrush = Brush.verticalGradient(
        colors = if (isDark) {
            listOf(
                Color(0xFFE4F7FF).copy(alpha = 0.34f),
                Color(0xFFB3E5FC).copy(alpha = 0.14f),
                Color.White.copy(alpha = 0.05f)
            )
        } else {
            listOf(
                Color.White.copy(alpha = 0.96f),
                Color.White.copy(alpha = 0.62f),
                Color.White.copy(alpha = 0.28f)
            )
        }
    )
    val topSpecularLineBrush = Brush.horizontalGradient(
        colors = if (isLeftPanel) {
            listOf(
                Color.White.copy(alpha = if (isDark) 0.45f else 0.98f),
                Color.White.copy(alpha = if (isDark) 0.18f else 0.72f),
                Color.White.copy(alpha = if (isDark) 0.08f else 0.35f)
            )
        } else {
            listOf(
                Color.White.copy(alpha = if (isDark) 0.26f else 0.82f),
                Color.White.copy(alpha = if (isDark) 0.16f else 0.64f),
                Color.White.copy(alpha = if (isDark) 0.06f else 0.28f)
            )
        }
    )

    onDrawBehind {
        drawPath(path = primarySheenPath, brush = primarySheenBrush)
        drawPath(path = secondaryRibbonPath, brush = secondaryRibbonBrush)
        drawRect(brush = bottomBounceBrush, topLeft = Offset(0f, h * 0.84f), size = Size(w, h * 0.16f))

        // 1dp inner white glass rim
        val inset = rimPx * 0.5f
        drawRoundRect(
            brush = innerRimBrush,
            topLeft = Offset(inset, inset),
            size = Size((w - rimPx).coerceAtLeast(0f), (h - rimPx).coerceAtLeast(0f)),
            cornerRadius = CornerRadius(cornerPx, cornerPx),
            style = Stroke(width = rimPx)
        )
        // Extra crisp top-edge 1dp liquid-glass highlight line
        drawLine(
            brush = topSpecularLineBrush,
            start = Offset(if (isLeftPanel) cornerPx * 0.7f else inset, inset),
            end = Offset(if (isLeftPanel) w - inset else w - cornerPx * 0.7f, inset),
            strokeWidth = rimPx
        )
    }
}

/**
 * Crisp recessed vertical center seam between the left and right French doors with hairline glass bevels.
 */
@Composable
private fun RecessedFridgeCenterSeam(
    palette: FridgeAeroPalette,
    openProgress: () -> Float,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .width(4.dp)
            .graphicsLayer {
                alpha = (1f - openProgress() * 3.5f).coerceIn(0f, 1f)
            }
            .drawWithCache {
                val w = size.width
                val h = size.height
                val bevelWidth = 1.dp.toPx()
                val grooveWidth = (w - bevelWidth * 2f).coerceAtLeast(1.dp.toPx())
                val grooveBrush = Brush.verticalGradient(
                    colors = listOf(
                        palette.seamCore.copy(alpha = palette.seamCore.alpha * 0.85f),
                        palette.seamCore,
                        palette.seamCore.copy(alpha = palette.seamCore.alpha * 1.15f)
                    )
                )
                val bevelBrush = Brush.verticalGradient(
                    colors = listOf(
                        palette.seamBevelHighlight,
                        palette.seamBevelHighlight.copy(alpha = palette.seamBevelHighlight.alpha * 0.55f),
                        palette.seamBevelHighlight.copy(alpha = palette.seamBevelHighlight.alpha * 0.85f)
                    )
                )
                onDrawBehind {
                    // Left door inner glass edge highlight
                    drawRect(
                        brush = bevelBrush,
                        topLeft = Offset.Zero,
                        size = Size(bevelWidth, h)
                    )
                    // Recessed dark center channel
                    drawRect(
                        brush = grooveBrush,
                        topLeft = Offset(bevelWidth, 0f),
                        size = Size(grooveWidth, h)
                    )
                    // Right door inner glass edge highlight
                    drawRect(
                        brush = bevelBrush,
                        topLeft = Offset(bevelWidth + grooveWidth, 0f),
                        size = Size(bevelWidth, h)
                    )
                }
            }
    )
}

/**
 * Sleek satin-chrome / frosted-glass vertical door handle with a crisp specular highlight strip
 * and soft cast drop shadow drawn via `Modifier.drawWithCache`.
 */
@Composable
private fun SatinChromeVerticalHandle(
    palette: FridgeAeroPalette,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .width(14.dp)
            .height(88.dp)
            .drawWithCache {
                val barW = 7.dp.toPx()
                val barH = size.height - 6.dp.toPx()
                val barLeft = (size.width - barW) * 0.5f
                val barTop = 3.dp.toPx()
                val barCorner = CornerRadius(barW * 0.5f, barW * 0.5f)
                val shadowOffsetX = 1.8.dp.toPx()
                val shadowOffsetY = 2.6.dp.toPx()

                val brushedChromeBrush = Brush.horizontalGradient(
                    colors = listOf(
                        palette.handleEdgeDark,
                        palette.handleBodyLight,
                        palette.handleBodyMid,
                        palette.handleBodyLight,
                        palette.handleEdgeDark
                    ),
                    startX = barLeft,
                    endX = barLeft + barW
                )
                val highlightStripBrush = Brush.verticalGradient(
                    colors = listOf(
                        palette.handleSpecular.copy(alpha = if (isDark) 0.45f else 0.72f),
                        palette.handleSpecular,
                        palette.handleSpecular.copy(alpha = if (isDark) 0.35f else 0.60f)
                    ),
                    startY = barTop + 4.dp.toPx(),
                    endY = barTop + barH - 4.dp.toPx()
                )
                val borderStroke = Stroke(width = 0.75.dp.toPx())

                onDrawBehind {
                    // Soft two-pass offset drop shadow so the handle floats cleanly above the glass door
                    drawRoundRect(
                        color = palette.handleShadow.copy(alpha = palette.handleShadow.alpha * 0.45f),
                        topLeft = Offset(barLeft + shadowOffsetX - 1.dp.toPx(), barTop + shadowOffsetY - 0.5.dp.toPx()),
                        size = Size(barW + 2.dp.toPx(), barH + 1.5.dp.toPx()),
                        cornerRadius = barCorner
                    )
                    drawRoundRect(
                        color = palette.handleShadow,
                        topLeft = Offset(barLeft + shadowOffsetX * 0.65f, barTop + shadowOffsetY * 0.65f),
                        size = Size(barW, barH),
                        cornerRadius = barCorner
                    )

                    // Satin-chrome / frosted-glass vertical handle body
                    drawRoundRect(
                        brush = brushedChromeBrush,
                        topLeft = Offset(barLeft, barTop),
                        size = Size(barW, barH),
                        cornerRadius = barCorner
                    )

                    // Crisp vertical specular reflection strip
                    val stripW = 1.6.dp.toPx()
                    drawRoundRect(
                        brush = highlightStripBrush,
                        topLeft = Offset(barLeft + barW * 0.24f, barTop + 4.dp.toPx()),
                        size = Size(stripW, (barH - 8.dp.toPx()).coerceAtLeast(0f)),
                        cornerRadius = CornerRadius(stripW * 0.5f, stripW * 0.5f)
                    )

                    // Frosted glass rim
                    drawRoundRect(
                        color = palette.handleBorder,
                        topLeft = Offset(barLeft, barTop),
                        size = Size(barW, barH),
                        cornerRadius = barCorner,
                        style = borderStroke
                    )
                }
            }
    )
}

/**
 * Matching horizontal satin-chrome / frosted-glass bar handle for the lower pull-out freezer drawer.
 */
@Composable
private fun SatinChromeHorizontalHandle(
    palette: FridgeAeroPalette,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .width(114.dp)
            .height(13.dp)
            .drawWithCache {
                val barW = size.width - 6.dp.toPx()
                val barH = 6.5.dp.toPx()
                val barLeft = 3.dp.toPx()
                val barTop = (size.height - barH) * 0.4f
                val barCorner = CornerRadius(barH * 0.5f, barH * 0.5f)
                val shadowOffsetY = 2.2.dp.toPx()

                val brushedChromeBrush = Brush.verticalGradient(
                    colors = listOf(
                        palette.handleBodyLight,
                        palette.handleBodyMid,
                        palette.handleEdgeDark
                    ),
                    startY = barTop,
                    endY = barTop + barH
                )
                val highlightStripBrush = Brush.horizontalGradient(
                    colors = listOf(
                        palette.handleSpecular.copy(alpha = if (isDark) 0.35f else 0.55f),
                        palette.handleSpecular,
                        palette.handleSpecular.copy(alpha = if (isDark) 0.35f else 0.55f)
                    ),
                    startX = barLeft + 8.dp.toPx(),
                    endX = barLeft + barW - 8.dp.toPx()
                )
                val borderStroke = Stroke(width = 0.75.dp.toPx())

                onDrawBehind {
                    drawRoundRect(
                        color = palette.handleShadow.copy(alpha = palette.handleShadow.alpha * 0.45f),
                        topLeft = Offset(barLeft - 0.5.dp.toPx(), barTop + shadowOffsetY),
                        size = Size(barW + 1.dp.toPx(), barH + 1.dp.toPx()),
                        cornerRadius = barCorner
                    )
                    drawRoundRect(
                        brush = brushedChromeBrush,
                        topLeft = Offset(barLeft, barTop),
                        size = Size(barW, barH),
                        cornerRadius = barCorner
                    )
                    val stripH = 1.5.dp.toPx()
                    drawRoundRect(
                        brush = highlightStripBrush,
                        topLeft = Offset(barLeft + 6.dp.toPx(), barTop + 1.2.dp.toPx()),
                        size = Size((barW - 12.dp.toPx()).coerceAtLeast(0f), stripH),
                        cornerRadius = CornerRadius(stripH * 0.5f, stripH * 0.5f)
                    )
                    drawRoundRect(
                        color = palette.handleBorder,
                        topLeft = Offset(barLeft, barTop),
                        size = Size(barW, barH),
                        cornerRadius = barCorner,
                        style = borderStroke
                    )
                }
            }
    )
}

@Immutable
private data class PostItGlassStyle(
    val isDark: Boolean,
    val tintTop: Color,
    val tintBottom: Color,
    val accentInk: Color,
    val bodyInk: Color,
    val metaInk: Color,
    val outerBorder: Color,
    val shadowColor: Color,
    val pinTop: Color,
    val pinBottom: Color,
    val specularPeakAlpha: Float,
    val specularMidAlpha: Float,
    val innerEdgeTopAlpha: Float,
    val innerEdgeMidAlpha: Float,
    val innerEdgeBottomAlpha: Float,
    val bottomBounceAlpha: Float,
)

private fun resolvePostItGlassStyle(accentKey: String, isDark: Boolean): PostItGlassStyle {
    val normalized = accentKey.trim().lowercase(Locale.US)
    return if (isDark) {
        when (normalized) {
            "lemon", "amber", "yellow" -> PostItGlassStyle(
                isDark = true,
                tintTop = Color(0xFF4F4119).copy(alpha = 0.78f),
                tintBottom = Color(0xFF362B0E).copy(alpha = 0.82f),
                accentInk = Color(0xFFFFD670),
                bodyInk = Color(0xFFFFF8E6),
                metaInk = Color(0xFFE5CFA0),
                outerBorder = Color(0xFFFFD670).copy(alpha = 0.36f),
                shadowColor = Color(0xFF020611).copy(alpha = 0.44f),
                pinTop = Color(0xFFFFEE99),
                pinBottom = Color(0xFFD97706),
                specularPeakAlpha = 0.24f,
                specularMidAlpha = 0.08f,
                innerEdgeTopAlpha = 0.46f,
                innerEdgeMidAlpha = 0.18f,
                innerEdgeBottomAlpha = 0.07f,
                bottomBounceAlpha = 0.08f,
            )
            "green", "mint" -> PostItGlassStyle(
                isDark = true,
                tintTop = Color(0xFF154239).copy(alpha = 0.78f),
                tintBottom = Color(0xFF0E2E28).copy(alpha = 0.82f),
                accentInk = Color(0xFF6EE7B7),
                bodyInk = Color(0xFFE8FFF7),
                metaInk = Color(0xFFA7DEC9),
                outerBorder = Color(0xFF6EE7B7).copy(alpha = 0.34f),
                shadowColor = Color(0xFF020611).copy(alpha = 0.44f),
                pinTop = Color(0xFFA7F3D0),
                pinBottom = Color(0xFF059669),
                specularPeakAlpha = 0.24f,
                specularMidAlpha = 0.08f,
                innerEdgeTopAlpha = 0.46f,
                innerEdgeMidAlpha = 0.18f,
                innerEdgeBottomAlpha = 0.07f,
                bottomBounceAlpha = 0.08f,
            )
            "terracotta", "coral" -> PostItGlassStyle(
                isDark = true,
                tintTop = Color(0xFF4D251F).copy(alpha = 0.78f),
                tintBottom = Color(0xFF361814).copy(alpha = 0.82f),
                accentInk = Color(0xFFFCA58F),
                bodyInk = Color(0xFFFFF0EC),
                metaInk = Color(0xFFE2B5AA),
                outerBorder = Color(0xFFFCA58F).copy(alpha = 0.36f),
                shadowColor = Color(0xFF020611).copy(alpha = 0.44f),
                pinTop = Color(0xFFFECACA),
                pinBottom = Color(0xFFDC4C34),
                specularPeakAlpha = 0.24f,
                specularMidAlpha = 0.08f,
                innerEdgeTopAlpha = 0.46f,
                innerEdgeMidAlpha = 0.18f,
                innerEdgeBottomAlpha = 0.07f,
                bottomBounceAlpha = 0.08f,
            )
            "purple", "lavender" -> PostItGlassStyle(
                isDark = true,
                tintTop = Color(0xFF2F2452).copy(alpha = 0.78f),
                tintBottom = Color(0xFF20173B).copy(alpha = 0.82f),
                accentInk = Color(0xFFC4B5FD),
                bodyInk = Color(0xFFF3EEFF),
                metaInk = Color(0xFFC5B9E5),
                outerBorder = Color(0xFFC4B5FD).copy(alpha = 0.34f),
                shadowColor = Color(0xFF020611).copy(alpha = 0.44f),
                pinTop = Color(0xFFDDD6FE),
                pinBottom = Color(0xFF7C3AED),
                specularPeakAlpha = 0.24f,
                specularMidAlpha = 0.08f,
                innerEdgeTopAlpha = 0.46f,
                innerEdgeMidAlpha = 0.18f,
                innerEdgeBottomAlpha = 0.07f,
                bottomBounceAlpha = 0.08f,
            )
            else -> PostItGlassStyle(
                // "blue" / aqua default
                isDark = true,
                tintTop = Color(0xFF153852).copy(alpha = 0.78f),
                tintBottom = Color(0xFF0E273B).copy(alpha = 0.82f),
                accentInk = Color(0xFF7DD3FC),
                bodyInk = Color(0xFFEBF8FF),
                metaInk = Color(0xFFA8D0E6),
                outerBorder = Color(0xFF7DD3FC).copy(alpha = 0.36f),
                shadowColor = Color(0xFF020611).copy(alpha = 0.44f),
                pinTop = Color(0xFFBAE6FD),
                pinBottom = Color(0xFF0284C7),
                specularPeakAlpha = 0.25f,
                specularMidAlpha = 0.09f,
                innerEdgeTopAlpha = 0.48f,
                innerEdgeMidAlpha = 0.20f,
                innerEdgeBottomAlpha = 0.08f,
                bottomBounceAlpha = 0.09f,
            )
        }
    } else {
        when (normalized) {
            "lemon", "amber", "yellow" -> PostItGlassStyle(
                isDark = false,
                tintTop = Color(0xFFFFF5BA).copy(alpha = 0.78f),
                tintBottom = Color(0xFFFFE694).copy(alpha = 0.72f),
                accentInk = Color(0xFF9A5600),
                bodyInk = Color(0xFF3E2B07),
                metaInk = Color(0xFF73551D),
                outerBorder = Color(0xFFE0B44A).copy(alpha = 0.54f),
                shadowColor = Color(0xFF42300E).copy(alpha = 0.17f),
                pinTop = Color(0xFFFFEA8A),
                pinBottom = Color(0xFFD97706),
                specularPeakAlpha = 0.72f,
                specularMidAlpha = 0.28f,
                innerEdgeTopAlpha = 0.96f,
                innerEdgeMidAlpha = 0.64f,
                innerEdgeBottomAlpha = 0.34f,
                bottomBounceAlpha = 0.34f,
            )
            "green", "mint" -> PostItGlassStyle(
                isDark = false,
                tintTop = Color(0xFFD6FAEE).copy(alpha = 0.78f),
                tintBottom = Color(0xFFB3EFDB).copy(alpha = 0.72f),
                accentInk = Color(0xFF086B52),
                bodyInk = Color(0xFF0D362B),
                metaInk = Color(0xFF2D6254),
                outerBorder = Color(0xFF4EB898).copy(alpha = 0.48f),
                shadowColor = Color(0xFF0C3B30).copy(alpha = 0.16f),
                pinTop = Color(0xFF99F6E4),
                pinBottom = Color(0xFF0D9488),
                specularPeakAlpha = 0.72f,
                specularMidAlpha = 0.28f,
                innerEdgeTopAlpha = 0.96f,
                innerEdgeMidAlpha = 0.64f,
                innerEdgeBottomAlpha = 0.34f,
                bottomBounceAlpha = 0.34f,
            )
            "terracotta", "coral" -> PostItGlassStyle(
                isDark = false,
                tintTop = Color(0xFFFFE4D8).copy(alpha = 0.78f),
                tintBottom = Color(0xFFFFCBB7).copy(alpha = 0.72f),
                accentInk = Color(0xFFB43C22),
                bodyInk = Color(0xFF481C12),
                metaInk = Color(0xFF7A4134),
                outerBorder = Color(0xFFDC7E65).copy(alpha = 0.50f),
                shadowColor = Color(0xFF4D1E13).copy(alpha = 0.16f),
                pinTop = Color(0xFFFECACA),
                pinBottom = Color(0xFFDC4C34),
                specularPeakAlpha = 0.72f,
                specularMidAlpha = 0.28f,
                innerEdgeTopAlpha = 0.96f,
                innerEdgeMidAlpha = 0.64f,
                innerEdgeBottomAlpha = 0.34f,
                bottomBounceAlpha = 0.34f,
            )
            "purple", "lavender" -> PostItGlassStyle(
                isDark = false,
                tintTop = Color(0xFFECE4FF).copy(alpha = 0.78f),
                tintBottom = Color(0xFFD7C8FF).copy(alpha = 0.72f),
                accentInk = Color(0xFF6B21A8),
                bodyInk = Color(0xFF2A194D),
                metaInk = Color(0xFF5A4284),
                outerBorder = Color(0xFF9F84E0).copy(alpha = 0.48f),
                shadowColor = Color(0xFF28174D).copy(alpha = 0.16f),
                pinTop = Color(0xFFDDD6FE),
                pinBottom = Color(0xFF7C3AED),
                specularPeakAlpha = 0.72f,
                specularMidAlpha = 0.28f,
                innerEdgeTopAlpha = 0.96f,
                innerEdgeMidAlpha = 0.64f,
                innerEdgeBottomAlpha = 0.34f,
                bottomBounceAlpha = 0.34f,
            )
            else -> PostItGlassStyle(
                // "blue" / aqua default
                isDark = false,
                tintTop = Color(0xFFD8F3FF).copy(alpha = 0.78f),
                tintBottom = Color(0xFFB8E6FC).copy(alpha = 0.72f),
                accentInk = Color(0xFF03649A),
                bodyInk = Color(0xFF0B2F47),
                metaInk = Color(0xFF2E5C78),
                outerBorder = Color(0xFF5CAFD9).copy(alpha = 0.50f),
                shadowColor = Color(0xFF103652).copy(alpha = 0.17f),
                pinTop = Color(0xFFBAE6FD),
                pinBottom = Color(0xFF0284C7),
                specularPeakAlpha = 0.74f,
                specularMidAlpha = 0.30f,
                innerEdgeTopAlpha = 0.98f,
                innerEdgeMidAlpha = 0.66f,
                innerEdgeBottomAlpha = 0.36f,
                bottomBounceAlpha = 0.36f,
            )
        }
    }
}

/**
 * Deterministically maps a note ID to a playful crooked tilt strictly within [-3.8f, +3.8f] degrees.
 * Zero randomness inside Composition — guarantees zero jitter across recompositions.
 */
private fun deterministicPostItTiltDegrees(id: String): Float {
    val mixed = (id.hashCode() * 0x9E3779B9.toInt()) ushr 16
    val normalized = (mixed and 0xFFFF) / 65535f
    val rawAngle = (normalized * 7.6f) - 3.8f
    return when {
        abs(rawAngle) < 0.9f -> if (rawAngle >= 0f) 1.25f else -1.25f
        else -> rawAngle.coerceIn(-3.8f, 3.8f)
    }
}

/**
 * Draws a cached translucent liquid-glass Post-It surface:
 * - Soft multi-layer offset drop shadow strictly outside the card bounds (so the pastel glass stays luminous)
 * - Frosted translucent pastel gradient fill
 * - Diagonal top-left liquid-glass specular sheen + subtle bottom bounce
 * - Crisp 1dp bright inner glass edge highlight + subtle tinted outer hairline rim
 */
private fun Modifier.liquidGlassPostItBackground(
    style: PostItGlassStyle,
    cornerRadius: Dp = 12.dp
): Modifier = drawWithCache {
    val w = size.width
    val h = size.height
    val r = cornerRadius.toPx()
    val corner = CornerRadius(r, r)
    val rimPx = 1.dp.toPx()
    val outerRimPx = 0.75.dp.toPx()

    val cardPath = Path().apply {
        addRoundRect(RoundRect(rect = Rect(0f, 0f, w, h), cornerRadius = corner))
    }

    val shadowOffsetNear = Offset(1.5.dp.toPx(), 2.8.dp.toPx())
    val shadowOffsetFar = Offset(2.5.dp.toPx(), 5.2.dp.toPx())
    val shadowSpreadFar = 1.4.dp.toPx()

    val glassFillBrush = Brush.linearGradient(
        colors = listOf(style.tintTop, style.tintBottom),
        start = Offset.Zero,
        end = Offset(w * 0.85f, h)
    )

    val specularPath = Path().apply {
        moveTo(0f, 0f)
        lineTo(w * 0.88f, 0f)
        quadraticTo(w * 0.40f, h * 0.28f, 0f, h * 0.56f)
        close()
    }
    val specularBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = style.specularPeakAlpha),
            Color.White.copy(alpha = style.specularMidAlpha),
            Color.Transparent
        ),
        start = Offset.Zero,
        end = Offset(w * 0.72f, h * 0.54f)
    )

    val bottomBounceBrush = Brush.verticalGradient(
        colors = listOf(
            Color.Transparent,
            Color.White.copy(alpha = style.bottomBounceAlpha)
        ),
        startY = h * 0.74f,
        endY = h
    )

    val innerEdgeBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = style.innerEdgeTopAlpha),
            Color.White.copy(alpha = style.innerEdgeMidAlpha),
            Color.White.copy(alpha = style.innerEdgeBottomAlpha)
        ),
        start = Offset.Zero,
        end = Offset(w, h)
    )

    onDrawBehind {
        // 1. Offset soft drop shadow drawn exclusively outside the translucent note body
        clipPath(path = cardPath, clipOp = ClipOp.Difference) {
            drawRoundRect(
                color = style.shadowColor.copy(alpha = style.shadowColor.alpha * 0.42f),
                topLeft = Offset(
                    shadowOffsetFar.x - shadowSpreadFar,
                    shadowOffsetFar.y - shadowSpreadFar * 0.5f
                ),
                size = Size(w + shadowSpreadFar * 2f, h + shadowSpreadFar * 1.5f),
                cornerRadius = CornerRadius(r + shadowSpreadFar, r + shadowSpreadFar)
            )
            drawRoundRect(
                color = style.shadowColor,
                topLeft = shadowOffsetNear,
                size = Size(w, h),
                cornerRadius = corner
            )
        }

        // 2. Clipped frosted pastel glass body + diagonal top-left specular sheen
        clipPath(path = cardPath) {
            drawRect(brush = glassFillBrush, size = Size(w, h))
            drawPath(path = specularPath, brush = specularBrush)
            drawRect(
                brush = bottomBounceBrush,
                topLeft = Offset(0f, h * 0.74f),
                size = Size(w, h * 0.26f)
            )
        }

        // 3. Subtle tinted outer rim
        drawRoundRect(
            color = style.outerBorder,
            topLeft = Offset(outerRimPx * 0.5f, outerRimPx * 0.5f),
            size = Size((w - outerRimPx).coerceAtLeast(0f), (h - outerRimPx).coerceAtLeast(0f)),
            cornerRadius = corner,
            style = Stroke(width = outerRimPx)
        )

        // 4. Crisp 1dp bright inner glass edge highlight
        val innerInset = rimPx * 1.15f
        drawRoundRect(
            brush = innerEdgeBrush,
            topLeft = Offset(innerInset, innerInset),
            size = Size(
                (w - innerInset * 2f).coerceAtLeast(0f),
                (h - innerInset * 2f).coerceAtLeast(0f)
            ),
            cornerRadius = CornerRadius(
                (r - innerInset).coerceAtLeast(0f),
                (r - innerInset).coerceAtLeast(0f)
            ),
            style = Stroke(width = rimPx)
        )
    }
}

/**
 * Small glossy Frutiger Aero pin dot (with soft drop shadow and top-left specular dot)
 * perched near the top center of each liquid-glass Post-It note for physical grounding.
 */
@Composable
private fun FrutigerAeroPostItPinAccent(
    pinTop: Color,
    pinBottom: Color,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 11.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val radius = this.size.minDimension / 2f
                val center = Offset(this.size.width / 2f, this.size.height / 2f)
                val shadowOffset = Offset(0.8.dp.toPx(), 1.6.dp.toPx())
                val shadowColor = Color.Black.copy(alpha = if (isDark) 0.52f else 0.28f)
                val domeBrush = Brush.radialGradient(
                    colors = listOf(pinTop, pinBottom),
                    center = Offset(center.x - radius * 0.28f, center.y - radius * 0.30f),
                    radius = radius * 1.45f
                )
                val rimColor = Color.White.copy(alpha = if (isDark) 0.55f else 0.85f)
                val rimStroke = Stroke(width = 0.7.dp.toPx())
                val specCenter = Offset(center.x - radius * 0.30f, center.y - radius * 0.32f)
                val causticCenter = Offset(center.x + radius * 0.26f, center.y + radius * 0.32f)

                onDrawBehind {
                    drawCircle(
                        color = shadowColor,
                        radius = radius * 0.96f,
                        center = center + shadowOffset
                    )
                    drawCircle(brush = domeBrush, radius = radius, center = center)
                    drawCircle(
                        color = rimColor,
                        radius = radius - 0.35.dp.toPx(),
                        center = center,
                        style = rimStroke
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.94f),
                        radius = radius * 0.30f,
                        center = specCenter
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.36f),
                        radius = radius * 0.16f,
                        center = causticCenter
                    )
                }
            }
    )
}

@Composable
private fun LiquidGlassPostItContainer(
    style: PostItGlassStyle,
    tiltDegrees: Float,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val cardShape = remember { RoundedCornerShape(12.dp) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                rotationZ = tiltDegrees
            }
            .tactilePressScale(pressedScale = 0.96f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 5.dp)
                .liquidGlassPostItBackground(style = style, cornerRadius = 12.dp)
                .clip(cardShape)
                .clickable(enabled = enabled, onClick = onClick)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, top = 11.dp, bottom = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                content = content
            )
        }

        FrutigerAeroPostItPinAccent(
            pinTop = style.pinTop,
            pinBottom = style.pinBottom,
            isDark = style.isDark,
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }
}

@Composable
private fun ExpiringSoonDoorCard(
    expiringItems: List<ExpiringInventoryItem>,
    reducedMotion: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalMarkColors.current

    if (expiringItems.isEmpty()) {
        // Calm minimal "All fresh" badge instead of an empty yellow box
        Surface(
            color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.13f else 0.10f),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.35f)),
            modifier = Modifier
                .tactilePressScale()
                .clickable(enabled = enabled, onClick = onClick)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(colors.accentEmerald)
                )
                Text(
                    text = "All fresh",
                    color = colors.accentEmerald,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        return
    }

    val style = remember(colors.isDark) { resolvePostItGlassStyle("lemon", colors.isDark) }
    val tiltKey = remember(expiringItems) {
        "use_soon:${expiringItems.firstOrNull()?.cleanName.orEmpty()}:${expiringItems.size}"
    }
    val tiltDegrees = remember(tiltKey, reducedMotion) {
        if (reducedMotion) 0f else deterministicPostItTiltDegrees(tiltKey)
    }

    LiquidGlassPostItContainer(
        style = style,
        tiltDegrees = tiltDegrees,
        enabled = enabled,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "USE SOON",
                color = style.accentInk,
                fontSize = 9.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp
            )
            Text(
                text = "${expiringItems.size}",
                color = style.accentInk,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
        expiringItems.take(3).forEach { exp ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = exp.cleanName,
                    color = style.bodyInk,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 4.dp)
                )
                Text(
                    text = exp.urgencyLabel,
                    color = style.accentInk,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun MealPlanNudgeStickyCard(
    remainingMeals: Int,
    reducedMotion: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalMarkColors.current
    val style = remember(colors.isDark) { resolvePostItGlassStyle("blue", colors.isDark) }
    val tiltDegrees = remember(remainingMeals, reducedMotion) {
        if (reducedMotion) 0f else deterministicPostItTiltDegrees("meal_plan_nudge:$remainingMeals")
    }

    LiquidGlassPostItContainer(
        style = style,
        tiltDegrees = tiltDegrees,
        enabled = enabled,
        onClick = onClick
    ) {
        Text(
            text = "MEAL PLAN",
            color = style.accentInk,
            fontSize = 9.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.8.sp
        )
        Text(
            text = if (remainingMeals == 0) {
                "Time to line up next week's meals"
            } else {
                "Down to your last planned meal"
            },
            color = style.bodyInk,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "Tap to plan →",
            color = style.accentInk,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun AgentPostItCard(
    postIt: FridgePostIt,
    reducedMotion: Boolean,
    enabled: Boolean,
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    val style = remember(postIt.accentKey, colors.isDark) {
        resolvePostItGlassStyle(postIt.accentKey, colors.isDark)
    }
    val tiltDegrees = remember(postIt.id, reducedMotion) {
        if (reducedMotion) 0f else deterministicPostItTiltDegrees(postIt.id)
    }

    LiquidGlassPostItContainer(
        style = style,
        tiltDegrees = tiltDegrees,
        enabled = enabled,
        onClick = onDismiss
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = postIt.agentLabel.uppercase(Locale.US),
                color = style.accentInk,
                fontSize = 9.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.6.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 6.dp)
            )
            Text(
                text = "✕",
                color = style.metaInk,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            text = postIt.message,
            color = style.bodyInk,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Immutable
private data class PaperCalendarPalette(
    val isDark: Boolean,
    val paperTop: Color,
    val paperBottom: Color,
    val headerBandBg: Color,
    val paperEdge: Color,
    val paperInnerTop: Color,
    val ruleLine: Color,
    val headerRule: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val headerAccentInk: Color,
    val todayHighlightBg: Color,
    val todayInk: Color,
    val todayBorder: Color,
    val breakfastDot: Color,
    val dinnerDot: Color,
    val shadowAmbient: Color,
    val shadowSpot: Color,
    val magnetTop: Color,
    val magnetMid: Color,
    val magnetBottom: Color,
)

private fun resolvePaperCalendarPalette(isDark: Boolean): PaperCalendarPalette =
    if (isDark) {
        PaperCalendarPalette(
            isDark = true,
            paperTop = Color(0xFF2D2822),
            paperBottom = Color(0xFF231F1A),
            headerBandBg = Color(0xFF352F27),
            paperEdge = Color(0xFF52493D),
            paperInnerTop = Color(0xFF473F35),
            ruleLine = Color(0xFF3E372F),
            headerRule = Color(0xFF615648),
            inkPrimary = Color(0xFFF4EDE1),
            inkSecondary = Color(0xFFCDC2B2),
            inkMuted = Color(0xFF938778),
            headerAccentInk = Color(0xFFE7BC78),
            todayHighlightBg = Color(0xFFD99B38).copy(alpha = 0.28f),
            todayInk = Color(0xFFFFD88A),
            todayBorder = Color(0xFFD99B38),
            breakfastDot = Color(0xFFF5B041),
            dinnerDot = Color(0xFF5EC9D8),
            shadowAmbient = Color(0xFF000000).copy(alpha = 0.62f),
            shadowSpot = Color(0xFF000000).copy(alpha = 0.76f),
            magnetTop = Color(0xFFBAE6FD),
            magnetMid = Color(0xFF0EA5E9),
            magnetBottom = Color(0xFF0C4A6E),
        )
    } else {
        PaperCalendarPalette(
            isDark = false,
            paperTop = Color(0xFFFDF8EC),
            paperBottom = Color(0xFFF3EBDA),
            headerBandBg = Color(0xFFF1E5CC),
            paperEdge = Color(0xFFCCBE9F),
            paperInnerTop = Color(0xFFFFFDF8),
            ruleLine = Color(0xFFDDD1BA),
            headerRule = Color(0xFFB3A183),
            inkPrimary = Color(0xFF241E18),
            inkSecondary = Color(0xFF53483D),
            inkMuted = Color(0xFF8B7E6F),
            headerAccentInk = Color(0xFF7A481B),
            todayHighlightBg = Color(0xFFFFE57F).copy(alpha = 0.68f),
            todayInk = Color(0xFF6A320C),
            todayBorder = Color(0xFFD19324),
            breakfastDot = Color(0xFFD97706),
            dinnerDot = Color(0xFF0E7490),
            shadowAmbient = Color(0xFF1D2F40).copy(alpha = 0.24f),
            shadowSpot = Color(0xFF0D1D2C).copy(alpha = 0.28f),
            magnetTop = Color(0xFFCCF5FF),
            magnetMid = Color(0xFF0EA5E9),
            magnetBottom = Color(0xFF0369A1),
        )
    }

/**
 * Draws an opaque matte physical paper stock background with a printed stationery header band,
 * double-ruled header underline, subtle horizontal notepad rules, and crisp hairline paper edge.
 */
private fun Modifier.tactilePaperSheetBackground(
    paper: PaperCalendarPalette,
    cornerRadius: Dp = 6.dp
): Modifier = drawWithCache {
    val w = size.width
    val h = size.height
    val r = cornerRadius.toPx()
    val corner = CornerRadius(r, r)
    val edgePx = 1.dp.toPx()
    val innerPx = 0.75.dp.toPx()
    val headerBandHeight = 29.dp.toPx().coerceAtMost(h * 0.45f)

    val paperPath = Path().apply {
        addRoundRect(RoundRect(rect = Rect(0f, 0f, w, h), cornerRadius = corner))
    }
    val paperBrush = Brush.verticalGradient(listOf(paper.paperTop, paper.paperBottom))

    onDrawBehind {
        clipPath(path = paperPath) {
            // Solid opaque matte paper body
            drawRect(brush = paperBrush, size = Size(w, h))

            // Printed stationery top band
            drawRect(
                color = paper.headerBandBg,
                topLeft = Offset.Zero,
                size = Size(w, headerBandHeight)
            )

            // Double-ruled stationery divider below header band
            drawLine(
                color = paper.headerRule,
                start = Offset(0f, headerBandHeight),
                end = Offset(w, headerBandHeight),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = paper.ruleLine,
                start = Offset(0f, headerBandHeight + 2.5.dp.toPx()),
                end = Offset(w, headerBandHeight + 2.5.dp.toPx()),
                strokeWidth = 0.6.dp.toPx()
            )

            // Subtle horizontal ruled notepad lines across the calendar body
            val firstRuleY = headerBandHeight + 28.dp.toPx()
            val ruleSpacing = 17.dp.toPx()
            var y = firstRuleY
            while (y < h - 6.dp.toPx()) {
                drawLine(
                    color = paper.ruleLine.copy(alpha = 0.52f),
                    start = Offset(8.dp.toPx(), y),
                    end = Offset((w - 8.dp.toPx()).coerceAtLeast(8.dp.toPx()), y),
                    strokeWidth = 0.6.dp.toPx()
                )
                y += ruleSpacing
            }
        }

        // Crisp hairline paper edge
        drawRoundRect(
            color = paper.paperEdge,
            topLeft = Offset(edgePx * 0.5f, edgePx * 0.5f),
            size = Size((w - edgePx).coerceAtLeast(0f), (h - edgePx).coerceAtLeast(0f)),
            cornerRadius = corner,
            style = Stroke(width = edgePx)
        )
        // Subtle matte top-edge paper bevel
        drawLine(
            color = paper.paperInnerTop,
            start = Offset(r, edgePx + innerPx * 0.5f),
            end = Offset((w - r).coerceAtLeast(r), edgePx + innerPx * 0.5f),
            strokeWidth = innerPx
        )
    }
}

/**
 * Small glossy circular Frutiger Aero fridge magnet with soft drop shadow, glass-dome gradient,
 * top-left specular highlight, and subtle bottom-right internal caustic reflection.
 */
@Composable
private fun FrutigerAeroFridgeMagnet(
    paper: PaperCalendarPalette,
    modifier: Modifier = Modifier,
    size: Dp = 13.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val radius = this.size.minDimension / 2f
                val center = Offset(this.size.width / 2f, this.size.height / 2f)
                val shadowOffset = Offset(1.dp.toPx(), 1.8.dp.toPx())
                val shadowColor = Color.Black.copy(alpha = if (paper.isDark) 0.56f else 0.30f)
                val domeBrush = Brush.radialGradient(
                    colors = listOf(paper.magnetTop, paper.magnetMid, paper.magnetBottom),
                    center = Offset(center.x - radius * 0.30f, center.y - radius * 0.32f),
                    radius = radius * 1.48f
                )
                val rimStroke = Stroke(width = 0.75.dp.toPx())
                val rimColor = Color.White.copy(alpha = if (paper.isDark) 0.50f else 0.88f)
                val specularCenter = Offset(center.x - radius * 0.32f, center.y - radius * 0.34f)
                val causticCenter = Offset(center.x + radius * 0.28f, center.y + radius * 0.32f)

                onDrawBehind {
                    drawCircle(
                        color = shadowColor,
                        radius = radius * 0.98f,
                        center = center + shadowOffset
                    )
                    drawCircle(brush = domeBrush, radius = radius, center = center)
                    drawCircle(
                        color = rimColor,
                        radius = radius - 0.38.dp.toPx(),
                        center = center,
                        style = rimStroke
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.94f),
                        radius = radius * 0.28f,
                        center = specularCenter
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.38f),
                        radius = radius * 0.16f,
                        center = causticCenter
                    )
                }
            }
    )
}

@Composable
private fun WeeklyMealPlanStrip(
    parsedMeals: List<ParsedMealPlanItem>,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalMarkColors.current
    val paper = remember(colors.isDark) { resolvePaperCalendarPalette(colors.isDark) }
    val paperShape = remember { RoundedCornerShape(6.dp) }
    val daySlots = remember(parsedMeals) { buildSevenDayMealSlots(parsedMeals) }
    val dinnerCount = remember(parsedMeals) { parsedMeals.count { !it.isCooked && it.slotLabel.equals("Dinner", true) } }
    val breakfastCount = remember(parsedMeals) { parsedMeals.count { !it.isCooked && it.slotLabel.equals("Breakfast", true) } }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale()
            .shadow(
                elevation = 7.dp,
                shape = paperShape,
                ambientColor = paper.shadowAmbient,
                spotColor = paper.shadowSpot
            )
            .tactilePaperSheetBackground(paper = paper, cornerRadius = 6.dp)
            .clip(paperShape)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Printed kitchen notepad header (indented so top-left & top-right magnets stay unobstructed)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 29.dp)
                    .padding(start = 24.dp, end = 24.dp, top = 6.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "WEEKLY MENU",
                    color = paper.headerAccentInk,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.1.sp,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = "$dinnerCount dinner${if (dinnerCount == 1) "" else "s"} · $breakfastCount breakfast${if (breakfastCount == 1) "" else "s"}",
                    color = paper.inkMuted,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(3.dp))

            // 7-Day Printed Ledger Columns
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Top
            ) {
                daySlots.forEachIndexed { index, slot ->
                    val hasAny = slot.dinnerTitle != null || slot.breakfastTitle != null

                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .padding(vertical = 2.dp)
                                .width(0.75.dp)
                                .height(58.dp)
                                .background(paper.ruleLine)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .width(74.dp)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Day Header with physical highlighter accent on Today
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (slot.isToday) {
                                        Modifier
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(paper.todayHighlightBg)
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = slot.dayShort.uppercase(Locale.US),
                                        color = if (slot.isToday) paper.todayInk else paper.inkPrimary,
                                        fontSize = 9.5.sp,
                                        fontWeight = if (slot.isToday) FontWeight.ExtraBold else FontWeight.Bold,
                                        letterSpacing = 0.4.sp
                                    )
                                    if (slot.isToday) {
                                        Box(
                                            modifier = Modifier
                                                .size(4.dp)
                                                .clip(CircleShape)
                                                .background(paper.todayBorder)
                                        )
                                    }
                                }
                                Text(
                                    text = slot.dayNumber,
                                    color = if (slot.isToday) paper.todayInk else paper.inkMuted,
                                    fontSize = 9.5.sp,
                                    fontWeight = if (slot.isToday) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }

                        // Ruled divider under day heading (accented highlighter underline for Today)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (slot.isToday) 1.5.dp else 0.75.dp)
                                .background(if (slot.isToday) paper.todayBorder else paper.ruleLine)
                        )

                        if (slot.breakfastTitle != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(4.5.dp)
                                        .clip(CircleShape)
                                        .background(if (slot.breakfastCooked) paper.inkMuted else paper.breakfastDot)
                                )
                                Text(
                                    text = slot.breakfastTitle,
                                    color = if (slot.breakfastCooked) paper.inkMuted else paper.inkSecondary,
                                    fontSize = 9.sp,
                                    textDecoration = if (slot.breakfastCooked) TextDecoration.LineThrough else TextDecoration.None,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (slot.dinnerTitle != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(4.5.dp)
                                        .clip(CircleShape)
                                        .background(if (slot.dinnerCooked) paper.inkMuted else paper.dinnerDot)
                                )
                                Text(
                                    text = slot.dinnerTitle,
                                    color = if (slot.dinnerCooked) paper.inkMuted else paper.inkPrimary,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textDecoration = if (slot.dinnerCooked) TextDecoration.LineThrough else TextDecoration.None,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (!hasAny) {
                            Text(
                                text = "Open",
                                color = paper.inkMuted.copy(alpha = 0.78f),
                                fontSize = 9.sp,
                                fontStyle = FontStyle.Italic
                            )
                        }
                    }
                }
            }
        }

        // Two small glossy circular Frutiger Aero magnets pinning top-left & top-right corners
        FrutigerAeroFridgeMagnet(
            paper = paper,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 7.dp, top = 7.dp)
        )
        FrutigerAeroFridgeMagnet(
            paper = paper,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 7.dp, top = 7.dp)
        )
    }
}

private fun buildSevenDayMealSlots(parsedMeals: List<ParsedMealPlanItem>): List<WeeklyDaySlot> {
    val today = LocalDate.now()
    val days = (0L..6L).map { today.plusDays(it) }
    val dinnersByDay = mutableMapOf<Int, ParsedMealPlanItem>()
    val breakfastsByDay = mutableMapOf<Int, ParsedMealPlanItem>()

    val unplacedDinners = mutableListOf<ParsedMealPlanItem>()
    val unplacedBreakfasts = mutableListOf<ParsedMealPlanItem>()

    val dayIndexByShort = days.mapIndexed { idx, d ->
        d.dayOfWeek.getDisplayName(JavaTextStyle.SHORT, Locale.US).lowercase(Locale.US) to idx
    }.toMap()

    // Prefer uncooked meals first so upcoming days show active plan
    val ordered = parsedMeals.sortedBy { it.isCooked }
    for (meal in ordered) {
        val isBreakfast = meal.slotLabel.equals("Breakfast", ignoreCase = true)
        val explicitIdx = meal.dayHint?.lowercase(Locale.US)?.let { dayIndexByShort[it] }
        if (explicitIdx != null) {
            if (isBreakfast) {
                breakfastsByDay.putIfAbsent(explicitIdx, meal)
            } else {
                dinnersByDay.putIfAbsent(explicitIdx, meal)
            }
        } else {
            if (isBreakfast) unplacedBreakfasts.add(meal) else unplacedDinners.add(meal)
        }
    }

    var nextDinnerIdx = 0
    for (meal in unplacedDinners) {
        while (nextDinnerIdx < days.size && dinnersByDay.containsKey(nextDinnerIdx)) nextDinnerIdx++
        if (nextDinnerIdx < days.size) {
            dinnersByDay[nextDinnerIdx] = meal
            nextDinnerIdx++
        }
    }

    var nextBreakfastIdx = 0
    for (meal in unplacedBreakfasts) {
        while (nextBreakfastIdx < days.size && breakfastsByDay.containsKey(nextBreakfastIdx)) nextBreakfastIdx++
        if (nextBreakfastIdx < days.size) {
            breakfastsByDay[nextBreakfastIdx] = meal
            nextBreakfastIdx++
        }
    }

    return days.mapIndexed { idx, date ->
        val dinner = dinnersByDay[idx]
        val breakfast = breakfastsByDay[idx]
        WeeklyDaySlot(
            dayShort = date.dayOfWeek.getDisplayName(JavaTextStyle.SHORT, Locale.US),
            dayNumber = date.dayOfMonth.toString(),
            isToday = idx == 0,
            breakfastTitle = breakfast?.title,
            dinnerTitle = dinner?.title,
            breakfastCooked = breakfast?.isCooked == true,
            dinnerCooked = dinner?.isCooked == true
        )
    }
}

@Composable
private fun PinnedMealPlanSheetCard(
    parsedMeals: List<ParsedMealPlanItem>,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalMarkColors.current
    val sheetBg = if (colors.isDark) Color(0xFF211A36) else Color(0xFFFFFFFF)
    val openMeals = remember(parsedMeals) { parsedMeals.filter { !it.isCooked } }

    Surface(
        color = sheetBg,
        shape = RoundedCornerShape(13.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale()
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Minimal architectural magnet bar at top
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(26.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.accentViolet.copy(alpha = 0.72f))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Meal Plan",
                    color = colors.inkPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "↗",
                    color = colors.accentViolet,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            if (openMeals.isEmpty()) {
                Text(
                    text = "No meals queued yet. Tap to plan.",
                    color = colors.inkMuted,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    maxLines = 2
                )
            } else {
                openMeals.take(3).forEach { meal ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (meal.slotLabel.equals("Breakfast", true)) colors.accentAmber else colors.accentCyan
                                )
                        )
                        Text(
                            text = meal.title,
                            color = colors.inkSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (openMeals.size > 3) {
                    Text(
                        text = "+${openMeals.size - 3} more",
                        color = colors.inkMuted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun PinnedGrocerySheetCard(
    groupedGroceries: Map<String, List<MarkdownListItem>>,
    unassignedCount: Int,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalMarkColors.current
    val sheetBg = if (colors.isDark) Color(0xFF211A36) else Color(0xFFFFFFFF)
    val storeCounts = remember(groupedGroceries) {
        groupedGroceries.mapNotNull { (store, list) ->
            val open = list.count { !it.checked }
            if (open > 0) store to open else null
        }
    }
    val totalOpen = storeCounts.sumOf { it.second } + unassignedCount

    Surface(
        color = sheetBg,
        shape = RoundedCornerShape(13.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale()
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Minimal architectural magnet bar at top
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(26.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.accentCyan.copy(alpha = 0.78f))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Grocery List",
                    color = colors.inkPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = if (totalOpen > 0) "$totalOpen ↗" else "↗",
                    color = colors.accentCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            if (totalOpen == 0) {
                Text(
                    text = "List is clear. Tap to add items.",
                    color = colors.inkMuted,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    maxLines = 2
                )
            } else {
                storeCounts.take(3).forEach { (store, count) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = store,
                            color = colors.inkSecondary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 4.dp)
                        )
                        Text(
                            text = "$count",
                            color = colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (unassignedCount > 0) {
                    Text(
                        text = "$unassignedCount awaiting store",
                        color = colors.accentAmber,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun PullOutFreezerSilhouette(
    freezerCount: Int,
    isUnitOpen: Boolean,
    palette: FridgeAeroPalette,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalMarkColors.current
    val shape = remember {
        RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp, bottomStart = 19.dp, bottomEnd = 19.dp)
    }
    val drawerBrush = remember(palette, isUnitOpen) {
        Brush.verticalGradient(
            if (isUnitOpen) {
                listOf(
                    palette.doorPanelMid.copy(alpha = 0.78f),
                    palette.doorPanelBottom.copy(alpha = 0.90f)
                )
            } else {
                listOf(palette.doorPanelTop, palette.doorPanelMid, palette.doorPanelBottom)
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(shape)
            .background(drawerBrush)
            .frutigerAeroGlassOverlay(isDark = isDark, isLeftPanel = true, topCornerRadius = 10.dp)
            .border(
                width = 1.dp,
                color = if (isUnitOpen) colors.accentCyan.copy(alpha = 0.36f) else palette.doorOuterRim,
                shape = shape
            )
            .tactilePressScale(pressedScale = 0.99f)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 7.dp)
    ) {
        // Horizontal satin-chrome / frosted-glass freezer pull bar
        SatinChromeHorizontalHandle(
            palette = palette,
            isDark = isDark,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isUnitOpen) "FREEZER SYNCED ABOVE" else "FREEZER",
                color = colors.inkMuted,
                fontSize = 9.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp
            )
            Text(
                text = if (isUnitOpen) "Tap to close doors" else "$freezerCount item${if (freezerCount == 1) "" else "s"}",
                color = if (isUnitOpen) colors.accentCyan else colors.inkSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * Unified open cabinet interior immediately exposing ALL THREE inventory lists:
 * Refrigerator, Freezer, and Pantry.
 */
@Composable
private fun OpenFridgeCabinetInterior(
    repository: VaultRepository,
    fridgeItems: List<InventoryZoneItem>,
    freezerItems: List<InventoryZoneItem>,
    pantryItems: List<InventoryZoneItem>,
    expiringById: Map<String, ExpiringInventoryItem>,
    selectedFilter: String,
    onSelectFilter: (String) -> Unit,
    onCloseDoors: () -> Unit
) {
    val colors = LocalMarkColors.current
    val focusManager = LocalFocusManager.current
    var quickAddText by remember { mutableStateOf("") }
    var quickAddZone by remember { mutableStateOf("Refrigerator") }

    val submitQuickAdd = {
        val clean = quickAddText.trim()
        if (clean.isNotBlank()) {
            repository.addOrUpdateInventoryItem(clean, quickAddZone)
            quickAddText = ""
            focusManager.clearFocus()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        colors.accentCyan.copy(alpha = if (colors.isDark) 0.11f else 0.07f),
                        Color.Transparent
                    )
                )
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Interior Top Bar (tapping header or Close Doors button swings doors back shut)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onCloseDoors)
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "INSIDE KITCHEN",
                    color = colors.accentCyan,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.9.sp
                )
                Text(
                    text = "Fridge · Freezer · Pantry",
                    color = colors.inkPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Surface(
                color = colors.activePillBg,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .tactilePressScale()
                    .clickable(onClick = onCloseDoors)
            ) {
                Text(
                    text = "Close Doors",
                    color = colors.activePillInk,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        // Zone Filter Chips ("All" default shows all 3 lists immediately!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val filters = listOf(
                "All" to "All (${fridgeItems.size + freezerItems.size + pantryItems.size})",
                "Refrigerator" to "Fridge (${fridgeItems.size})",
                "Freezer" to "Freezer (${freezerItems.size})",
                "Pantry" to "Pantry (${pantryItems.size})"
            )
            filters.forEach { (key, label) ->
                val active = selectedFilter == key
                Surface(
                    color = if (active) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassInput,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        1.dp,
                        if (active) colors.accentCyan.copy(alpha = 0.6f) else colors.borderSubtle
                    ),
                    modifier = Modifier.clickable {
                        onSelectFilter(key)
                        if (key != "All") quickAddZone = key
                    }
                ) {
                    Text(
                        text = label,
                        color = if (active) colors.accentCyan else colors.inkSecondary,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Inline Quick-Add Inventory Row
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(11.dp))
                .background(colors.glassInput)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(11.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (quickAddText.isEmpty()) {
                        Text(
                            text = "Add to $quickAddZone…",
                            color = colors.inkMuted,
                            fontSize = 12.sp
                        )
                    }
                    BasicTextField(
                        value = quickAddText,
                        onValueChange = { quickAddText = it },
                        singleLine = true,
                        cursorBrush = SolidColor(colors.accentCyan),
                        textStyle = TextStyle(color = colors.inkPrimary, fontSize = 12.sp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitQuickAdd() }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Surface(
                    color = colors.accentCyan,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.clickable { submitQuickAdd() }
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
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Refrigerator" to "Fridge", "Freezer" to "Freezer", "Pantry" to "Pantry").forEach { (zoneValue, shortLabel) ->
                    val chosen = quickAddZone == zoneValue
                    Surface(
                        color = if (chosen) colors.activePillBg else Color.Transparent,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, if (chosen) colors.activePillBg else colors.borderSubtle),
                        modifier = Modifier.clickable { quickAddZone = zoneValue }
                    ) {
                        Text(
                            text = shortLabel,
                            color = if (chosen) colors.activePillInk else colors.inkMuted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        // ALL THREE UNIFIED INVENTORY SHELVES
        if (selectedFilter == "All" || selectedFilter == "Refrigerator") {
            CabinetShelfSection(
                title = "Refrigerator",
                accent = colors.accentCyan,
                items = fridgeItems,
                expiringById = expiringById,
                repository = repository
            )
        }
        if (selectedFilter == "All" || selectedFilter == "Freezer") {
            if (selectedFilter == "All") {
                HorizontalDivider(color = colors.borderSubtle)
            }
            CabinetShelfSection(
                title = "Freezer",
                accent = colors.accentViolet,
                items = freezerItems,
                expiringById = expiringById,
                repository = repository
            )
        }
        if (selectedFilter == "All" || selectedFilter == "Pantry") {
            if (selectedFilter == "All") {
                HorizontalDivider(color = colors.borderSubtle)
            }
            CabinetShelfSection(
                title = "Pantry",
                accent = colors.accentAmber,
                items = pantryItems,
                expiringById = expiringById,
                repository = repository
            )
        }
    }
}

@Composable
private fun CabinetShelfSection(
    title: String,
    accent: Color,
    items: List<InventoryZoneItem>,
    expiringById: Map<String, ExpiringInventoryItem>,
    repository: VaultRepository
) {
    val colors = LocalMarkColors.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Text(
                    text = title.uppercase(Locale.US),
                    color = accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp
                )
            }
            Text(
                text = "${items.size}",
                color = colors.inkMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (items.isEmpty()) {
            Text(
                text = "Nothing listed in $title.",
                color = colors.inkMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(vertical = 3.dp)
            )
        } else {
            items.forEach { item ->
                key("cabinet_${item.id}") {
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

@Composable
private fun RecipeLibraryCompactDock(
    topRecipes: List<RecipeCard>,
    totalRecipeCount: Int,
    onQuickPlan: (RecipeCard) -> Unit,
    onOpenLibrary: () -> Unit
) {
    val colors = LocalMarkColors.current
    val readyRecipes = remember(topRecipes) { topRecipes.filter { !it.needsParsing }.take(2) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.glassCard)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "RECIPE LIBRARY",
                    color = colors.accentCyan,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.9.sp
                )
                Text(
                    text = if (totalRecipeCount == 0) {
                        "Import or paste your first recipe"
                    } else {
                        "$totalRecipeCount saved · ranked by what's in stock"
                    },
                    color = colors.inkPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Surface(
                color = colors.activePillBg,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .tactilePressScale()
                    .clickable(onClick = onOpenLibrary)
            ) {
                Text(
                    text = "Browse All",
                    color = colors.activePillInk,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        if (readyRecipes.isNotEmpty()) {
            readyRecipes.forEach { recipe ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.glassRow)
                        .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenLibrary)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = recipe.title,
                            color = colors.inkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${recipe.matchScorePct}% in stock · ${recipe.missingCount} to pick up",
                            color = if (recipe.matchScorePct >= 75) colors.accentEmerald else colors.inkSecondary,
                            fontSize = 10.sp
                        )
                    }
                    Surface(
                        color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.22f else 0.12f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { onQuickPlan(recipe) }
                    ) {
                        Text(
                            text = "+ Plan",
                            color = colors.accentViolet,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

package com.example.mark2.ui.dashboard

import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.data.AssetType
import com.example.mark2.data.DailyPricePoint
import com.example.mark2.data.DeskPillar
import com.example.mark2.data.DeskSectorReport
import com.example.mark2.data.PillarResearchPin
import com.example.mark2.data.PortfolioHolding
import com.example.mark2.data.PortfolioSnapshot
import com.example.mark2.domain.DeskMarketCollector
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkColors
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.tactilePressScale
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.random.Random

// =========================================================================
// 1. ARCHITECTURAL MARBLE PILLARS (DETERMINISTIC STONE VEINING)
// =========================================================================

@Composable
fun DeskMarblePillarsSection(
    pillars: List<DeskPillar>,
    selectedPillarId: String?,
    onSelectPillar: (String?) -> Unit,
    onToggleGoalStep: (pillarId: String, stepId: String) -> Unit,
    onAddGoalStep: (pillarId: String, text: String) -> Unit,
    onAddResearchPin: (pillarId: String, pin: PillarResearchPin) -> Unit,
    onOpenResearchTarget: (String) -> Unit,
    modifier: Modifier = Modifier,
    onCreatePillar: (title: String, subtitle: String, accentKey: String) -> Unit = { _, _, _ -> }
) {
    val colors = LocalMarkColors.current
    val displayPillars = remember(pillars) { pillars.take(3) }
    val selectedPillar = remember(pillars, selectedPillarId) {
        pillars.firstOrNull { it.id == selectedPillarId }
    }
    var addPinForPillar by remember { mutableStateOf<DeskPillar?>(null) }
    var showCreatePillarDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (displayPillars.isEmpty()) {
            // Empty-Until-Earned: compact glass card with 1-line explanation + primary + New Pillar CTA
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "🏛 THREE PILLARS",
                        color = colors.accentViolet,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = "Anchor up to 3 strategic pillars with goals & research.",
                        color = colors.inkMuted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    color = colors.activePillBg,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { showCreatePillarDialog = true }
                ) {
                    Text(
                        text = "+ New Pillar",
                        color = colors.activePillInk,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "🏛 THREE PILLARS (${displayPillars.size}/3)",
                    color = colors.accentViolet,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (displayPillars.size < 3) {
                        Surface(
                            color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.50f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { showCreatePillarDialog = true }
                        ) {
                            Text(
                                text = "+ New Pillar",
                                color = colors.accentViolet,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    } else {
                        Text(
                            text = if (selectedPillar != null) "Tap pillar to fold" else "Tap a pillar to inspect",
                            color = colors.inkMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                displayPillars.forEachIndexed { index, pillar ->
                    val isSelected = pillar.id == selectedPillarId
                    val accent = resolvePillarAccent(pillar.accentKey, colors)
                    val roman = when (index) {
                        0 -> "I"
                        1 -> "II"
                        else -> "III"
                    }
                    MarblePillarCard(
                        pillar = pillar,
                        romanNumeral = roman,
                        accentColor = accent,
                        isSelected = isSelected,
                        onClick = {
                            onSelectPillar(if (isSelected) null else pillar.id)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = selectedPillar != null,
            enter = expandVertically(
                animationSpec = tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)
            ) + fadeIn(animationSpec = tween(MarkMotionTokens.ENTER_MS)),
            exit = shrinkVertically(
                animationSpec = tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)
            ) + fadeOut(animationSpec = tween(MarkMotionTokens.EXIT_MS))
        ) {
            selectedPillar?.let { pillar ->
                MarblePillarDetailPanel(
                    pillar = pillar,
                    accentColor = resolvePillarAccent(pillar.accentKey, colors),
                    onClose = { onSelectPillar(null) },
                    onToggleGoalStep = { stepId -> onToggleGoalStep(pillar.id, stepId) },
                    onAddGoalStep = { text -> onAddGoalStep(pillar.id, text) },
                    onRequestAddPin = { addPinForPillar = pillar },
                    onOpenResearchTarget = onOpenResearchTarget
                )
            }
        }
    }

    addPinForPillar?.let { targetPillar ->
        AddResearchPinDialog(
            pillarTitle = targetPillar.title,
            onDismiss = { addPinForPillar = null },
            onConfirm = { title, snippet, target ->
                onAddResearchPin(
                    targetPillar.id,
                    PillarResearchPin(
                        id = "pin_${UUID.randomUUID().toString().take(8)}",
                        title = title,
                        snippet = snippet,
                        vaultPathOrUrl = target,
                        pinnedAtEpochMs = System.currentTimeMillis()
                    )
                )
                addPinForPillar = null
            }
        )
    }

    if (showCreatePillarDialog) {
        var newTitle by remember { mutableStateOf("") }
        var newSubtitle by remember { mutableStateOf("") }
        var newAccent by remember { mutableStateOf("violet") }
        AlertDialog(
            onDismissRequest = { showCreatePillarDialog = false },
            containerColor = colors.modalBg,
            titleContentColor = colors.inkPrimary,
            textContentColor = colors.inkSecondary,
            title = { Text("New Desk Pillar", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        label = { Text("Pillar Name") },
                        placeholder = { Text("e.g., Craft, Capital, Health") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newSubtitle,
                        onValueChange = { newSubtitle = it },
                        label = { Text("Focus (optional)") },
                        placeholder = { Text("Short focus tagline...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        listOf(
                            "violet" to ("Violet" to colors.accentViolet),
                            "emerald" to ("Emerald" to colors.accentEmerald),
                            "amber" to ("Amber" to colors.accentAmber)
                        ).forEach { (key, pair) ->
                            val (label, accent) = pair
                            val selected = newAccent == key
                            Surface(
                                color = if (selected) accent.copy(alpha = 0.22f) else colors.glassRow,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, if (selected) accent else colors.borderSubtle),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { newAccent = key }
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) accent else colors.inkSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newTitle.isNotBlank(),
                    onClick = {
                        onCreatePillar(newTitle.trim(), newSubtitle.trim(), newAccent)
                        showCreatePillarDialog = false
                    }
                ) { Text("Create Pillar") }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePillarDialog = false }) {
                    Text("Cancel", color = colors.inkMuted)
                }
            }
        )
    }
}

@Composable
private fun MarblePillarCard(
    pillar: DeskPillar,
    romanNumeral: String,
    accentColor: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val completedSteps = pillar.goalSteps.count { it.completed }
    val totalSteps = pillar.goalSteps.size
    val stonePrimaryInk = if (colors.isDark) Color(0xFFF3F1F8) else Color(0xFF211E1B)
    val stoneSecondaryInk = if (colors.isDark) Color(0xFFB5B0C7) else Color(0xFF5D564E)
    val pillarShape = RoundedCornerShape(16.dp)

    val borderStrokeColor = if (isSelected) {
        accentColor.copy(alpha = if (colors.isDark) 0.85f else 0.78f)
    } else if (colors.isDark) {
        Color(0xFFD8D6E8).copy(alpha = 0.22f)
    } else {
        Color(0xFF9C8D78).copy(alpha = 0.34f)
    }

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 148.dp)
            .tactilePressScale(pressedScale = 0.975f)
            .clip(pillarShape)
            .marbleStoneSurface(
                pillarIdHash = pillar.id.hashCode(),
                isDark = colors.isDark,
                accentColor = accentColor,
                isSelected = isSelected
            )
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = borderStrokeColor,
                shape = pillarShape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Capital crown row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = accentColor.copy(alpha = if (colors.isDark) 0.22f else 0.14f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(0.75.dp, accentColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = romanNumeral,
                        color = accentColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                    )
                }

                if (pillar.researchPins.isNotEmpty()) {
                    Text(
                        text = "📌${pillar.researchPins.size}",
                        color = stoneSecondaryInk,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Pillar Shaft: Title & Subtitle
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = pillar.title,
                    color = stonePrimaryInk,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 14.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = pillar.subtitle,
                    color = stoneSecondaryInk,
                    fontSize = 9.5.sp,
                    lineHeight = 12.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Carved plinth progress pill
            Surface(
                color = if (isSelected) {
                    accentColor.copy(alpha = if (colors.isDark) 0.28f else 0.18f)
                } else if (colors.isDark) {
                    Color.White.copy(alpha = 0.08f)
                } else {
                    Color(0xFF2B2620).copy(alpha = 0.07f)
                },
                shape = RoundedCornerShape(50),
                border = BorderStroke(
                    width = 0.8.dp,
                    color = if (isSelected) accentColor.copy(alpha = 0.58f) else borderStrokeColor
                )
            ) {
                Text(
                    text = "$completedSteps/$totalSteps steps",
                    color = if (isSelected) accentColor else stonePrimaryInk,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }
    }
}

/**
 * Deterministic marble stone surface renderer using [Modifier.drawWithCache].
 *
 * Veins and mineral filaments are seeded exclusively from [pillarIdHash] inside
 * `drawWithCache` (never in Composition), guaranteeing zero jitter across stock refreshes
 * or sibling state updates.
 */
private fun Modifier.marbleStoneSurface(
    pillarIdHash: Int,
    isDark: Boolean,
    accentColor: Color,
    isSelected: Boolean
): Modifier = this.drawWithCache {
    val w = size.width
    val h = size.height
    val rng = Random(pillarIdHash)

    val stoneBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF262335),
                Color(0xFF181524),
                Color(0xFF100D19)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFFFCF9F3),
                Color(0xFFF3ECE1),
                Color(0xFFE7DDD0)
            )
        )
    }

    val primaryVeinColor = if (isDark) {
        Color(0xFFDADDF2).copy(alpha = 0.16f)
    } else {
        Color(0xFF7B8596).copy(alpha = 0.18f)
    }
    val goldVeinColor = if (isDark) {
        Color(0xFFE4C589).copy(alpha = 0.15f)
    } else {
        Color(0xFFC49B54).copy(alpha = 0.24f)
    }
    val veinAuraColor = if (isDark) {
        Color(0xFFA7B2D6).copy(alpha = 0.06f)
    } else {
        Color(0xFF918470).copy(alpha = 0.08f)
    }

    fun buildOrganicVeinPath(startTop: Boolean): Path {
        val path = Path()
        val startX = if (startTop) w * rng.nextFloat().coerceIn(0.08f, 0.85f) else 0f
        val startY = if (startTop) h * 0.10f else h * rng.nextFloat().coerceIn(0.18f, 0.72f)
        path.moveTo(startX, startY)

        var cx = startX
        var cy = startY
        val segments = 3
        for (i in 1..segments) {
            val t = i.toFloat() / segments
            val nx = if (startTop) {
                (startX + (rng.nextFloat() - 0.45f) * w * 0.75f).coerceIn(-w * 0.08f, w * 1.08f)
            } else {
                w * t + (rng.nextFloat() - 0.5f) * w * 0.12f
            }
            val ny = if (startTop) {
                h * (0.12f + t * 0.78f)
            } else {
                (cy + (rng.nextFloat() - 0.35f) * h * 0.35f).coerceIn(h * 0.12f, h * 0.88f)
            }
            val ctrl1X = cx + (nx - cx) * 0.33f + (rng.nextFloat() - 0.5f) * w * 0.22f
            val ctrl1Y = cy + (ny - cy) * 0.33f + (rng.nextFloat() - 0.5f) * h * 0.10f
            val ctrl2X = cx + (nx - cx) * 0.68f + (rng.nextFloat() - 0.5f) * w * 0.22f
            val ctrl2Y = cy + (ny - cy) * 0.68f + (rng.nextFloat() - 0.5f) * h * 0.10f
            path.cubicTo(ctrl1X, ctrl1Y, ctrl2X, ctrl2Y, nx, ny)
            cx = nx
            cy = ny
        }
        return path
    }

    val primaryVein1 = buildOrganicVeinPath(startTop = true)
    val primaryVein2 = buildOrganicVeinPath(startTop = false)
    val fineVeins = List(3) { idx -> buildOrganicVeinPath(startTop = idx % 2 == 0) }

    val capitalHeightPx = 9.dp.toPx().coerceAtMost(h * 0.14f)
    val plinthHeightPx = 8.dp.toPx().coerceAtMost(h * 0.12f)
    val fluteHighlight = if (isDark) Color.White.copy(alpha = 0.032f) else Color.White.copy(alpha = 0.36f)
    val fluteShadow = if (isDark) Color.Black.copy(alpha = 0.22f) else Color(0xFF9C8B74).copy(alpha = 0.11f)
    val bevelLight = if (isDark) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.82f)
    val bevelDark = if (isDark) Color.Black.copy(alpha = 0.42f) else Color(0xFF8C7B65).copy(alpha = 0.24f)

    onDrawBehind {
        // 1. Stone monolith base
        drawRect(brush = stoneBrush)

        // 2. Subtle classical vertical column fluting on the shaft
        val fluteCount = 4
        val shaftTop = capitalHeightPx
        val shaftHeight = (h - capitalHeightPx - plinthHeightPx).coerceAtLeast(0f)
        val fluteWidth = w / (fluteCount * 2f)
        for (i in 0 until fluteCount) {
            val x = (i * 2 + 0.5f) * fluteWidth
            drawRect(
                color = fluteShadow,
                topLeft = Offset(x, shaftTop),
                size = Size(fluteWidth * 0.55f, shaftHeight)
            )
            drawRect(
                color = fluteHighlight,
                topLeft = Offset(x + fluteWidth * 0.55f, shaftTop),
                size = Size(fluteWidth * 0.45f, shaftHeight)
            )
        }

        // 3. Deterministic mineral veins (halo + crisp inner mineral strand)
        drawPath(
            path = primaryVein1,
            color = veinAuraColor,
            style = Stroke(width = 4.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = primaryVein1,
            color = primaryVeinColor,
            style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = primaryVein2,
            color = veinAuraColor,
            style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = primaryVein2,
            color = goldVeinColor,
            style = Stroke(width = 1.05.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        fineVeins.forEachIndexed { idx, finePath ->
            drawPath(
                path = finePath,
                color = if (idx == 1) goldVeinColor.copy(alpha = goldVeinColor.alpha * 0.7f) else primaryVeinColor.copy(alpha = primaryVeinColor.alpha * 0.65f),
                style = Stroke(width = 0.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        // 4. Sculpted Top Capital Bevel
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(bevelLight, Color.Transparent),
                startY = 0f,
                endY = capitalHeightPx
            ),
            topLeft = Offset.Zero,
            size = Size(w, capitalHeightPx)
        )
        drawLine(
            color = bevelDark,
            start = Offset(0f, capitalHeightPx),
            end = Offset(w, capitalHeightPx),
            strokeWidth = 1.dp.toPx()
        )
        drawLine(
            color = bevelLight.copy(alpha = bevelLight.alpha * 0.65f),
            start = Offset(0f, capitalHeightPx + 1.dp.toPx()),
            end = Offset(w, capitalHeightPx + 1.dp.toPx()),
            strokeWidth = 0.75.dp.toPx()
        )

        // 5. Sculpted Bottom Plinth Bevel
        val plinthTop = (h - plinthHeightPx).coerceAtLeast(0f)
        drawLine(
            color = bevelDark,
            start = Offset(0f, plinthTop),
            end = Offset(w, plinthTop),
            strokeWidth = 1.dp.toPx()
        )
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(bevelLight.copy(alpha = bevelLight.alpha * 0.55f), bevelDark.copy(alpha = bevelDark.alpha * 0.45f)),
                startY = plinthTop,
                endY = h
            ),
            topLeft = Offset(0f, plinthTop),
            size = Size(w, plinthHeightPx)
        )

        // 6. Selected subtle accent crown sheen
        if (isSelected) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(accentColor.copy(alpha = if (isDark) 0.24f else 0.16f), Color.Transparent),
                    startY = 0f,
                    endY = h * 0.34f
                ),
                topLeft = Offset.Zero,
                size = Size(w, h * 0.34f)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarblePillarDetailPanel(
    pillar: DeskPillar,
    accentColor: Color,
    onClose: () -> Unit,
    onToggleGoalStep: (stepId: String) -> Unit,
    onAddGoalStep: (text: String) -> Unit,
    onRequestAddPin: () -> Unit,
    onOpenResearchTarget: (String) -> Unit
) {
    val colors = LocalMarkColors.current
    val focusManager = LocalFocusManager.current
    var newStepText by remember(pillar.id) { mutableStateOf("") }
    val completedCount = pillar.goalSteps.count { it.completed }

    fun submitNewStep() {
        val clean = newStepText.trim()
        if (clean.isBlank()) return
        onAddGoalStep(clean)
        newStepText = ""
        focusManager.clearFocus()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .markBlur(blurRadiusDp = 20.dp, cornerRadius = 16.dp)
            .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Detail Panel Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Text(
                        text = pillar.title,
                        color = colors.inkPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = pillar.subtitle,
                    color = colors.inkSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
            }

            Surface(
                color = colors.glassRow,
                shape = CircleShape,
                border = BorderStroke(1.dp, colors.borderSubtle),
                modifier = Modifier
                    .size(26.dp)
                    .tactilePressScale()
                    .clickable(onClick = onClose)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "✕",
                        color = colors.inkSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // --- GOAL STEPS CHECKLIST ---
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "GOAL STEPS ($completedCount/${pillar.goalSteps.size})",
                    color = accentColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.9.sp
                )
            }

            if (pillar.goalSteps.isEmpty()) {
                Text(
                    text = "No steps yet. Add the first concrete action below.",
                    color = colors.inkMuted,
                    fontSize = 11.5.sp
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    pillar.goalSteps.forEach { step ->
                        Surface(
                            color = colors.glassRow,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (step.completed) accentColor.copy(alpha = 0.36f) else colors.borderSubtle
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .tactilePressScale(pressedScale = 0.985f)
                                .clickable { onToggleGoalStep(step.id) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(
                                            if (step.completed) accentColor else Color.Transparent
                                        )
                                        .border(
                                            width = 1.4.dp,
                                            color = if (step.completed) accentColor else colors.borderStrong,
                                            shape = RoundedCornerShape(5.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (step.completed) {
                                        Text(
                                            text = "✓",
                                            color = if (colors.isDark) Color(0xFF140D28) else Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                }
                                Text(
                                    text = step.text,
                                    color = if (step.completed) colors.inkMuted else colors.inkPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = if (step.completed) FontWeight.Normal else FontWeight.Medium,
                                    textDecoration = if (step.completed) TextDecoration.LineThrough else TextDecoration.None,
                                    lineHeight = 16.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            // Inline + Add Step input
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newStepText,
                    onValueChange = { newStepText = it },
                    placeholder = {
                        Text(
                            text = "+ Add Step...",
                            color = colors.inkMuted,
                            fontSize = 12.sp
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitNewStep() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = colors.inkPrimary,
                        unfocusedTextColor = colors.inkPrimary,
                        focusedContainerColor = colors.glassInput,
                        unfocusedContainerColor = colors.glassInput,
                        focusedBorderColor = accentColor,
                        unfocusedBorderColor = colors.borderSubtle
                    )
                )

                val canAdd = newStepText.isNotBlank()
                Surface(
                    color = if (canAdd) colors.activePillBg else colors.glassRow,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (canAdd) colors.activePillBg else colors.borderSubtle),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable(enabled = canAdd) { submitNewStep() }
                ) {
                    Text(
                        text = "+ Add",
                        color = if (canAdd) colors.activePillInk else colors.inkMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 14.dp)
                    )
                }
            }
        }

        // --- RESEARCH PINS ---
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "RESEARCH PINS (${pillar.researchPins.size})",
                    color = colors.accentCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.9.sp
                )
                Surface(
                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable(onClick = onRequestAddPin)
                ) {
                    Text(
                        text = "+ Add Pin",
                        color = colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            if (pillar.researchPins.isEmpty()) {
                Text(
                    text = "Pin Vault notes or external URLs to anchor research directly under this pillar.",
                    color = colors.inkMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    pillar.researchPins.forEach { pin ->
                        Surface(
                            color = colors.glassRow,
                            shape = RoundedCornerShape(11.dp),
                            border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.30f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .tactilePressScale(pressedScale = 0.985f)
                                .clickable(enabled = pin.vaultPathOrUrl.isNotBlank()) {
                                    onOpenResearchTarget(pin.vaultPathOrUrl)
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "📌 ${pin.title}",
                                        color = colors.inkPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 6.dp)
                                    )
                                    if (pin.vaultPathOrUrl.isNotBlank()) {
                                        Text(
                                            text = if (pin.vaultPathOrUrl.startsWith("http", ignoreCase = true)) "Web ↗" else "Vault ↗",
                                            color = colors.accentCyan,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                                if (pin.snippet.isNotBlank()) {
                                    Text(
                                        text = pin.snippet,
                                        color = colors.inkSecondary,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (pin.vaultPathOrUrl.isNotBlank()) {
                                    Text(
                                        text = pin.vaultPathOrUrl,
                                        color = colors.inkMuted,
                                        fontSize = 9.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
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
private fun AddResearchPinDialog(
    pillarTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (title: String, snippet: String, target: String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var snippet by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pin Research to $pillarTitle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = snippet,
                    onValueChange = { snippet = it },
                    label = { Text("Key takeaway / snippet (optional)") },
                    minLines = 2,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it },
                    label = { Text("Vault path or https:// URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() || target.isNotBlank(),
                onClick = { onConfirm(title.trim(), snippet.trim(), target.trim()) }
            ) {
                Text("Pin")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

// =========================================================================
// 2. PORTFOLIO BENTO, 7-DAY CANVAS GRAPHS & ASSET-TYPE BADGES
// =========================================================================

@Composable
fun DeskPortfolioBentoSection(
    snapshot: PortfolioSnapshot,
    isRefreshing: Boolean,
    expandedSymbol: String?,
    onToggleExpandSymbol: (String) -> Unit,
    onRefreshPortfolio: () -> Unit,
    onUpsertHolding: (symbol: String, name: String, assetType: AssetType, shares: Double) -> Unit,
    onRemoveHolding: (symbol: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val hasStaleHolding = remember(snapshot.holdings) { snapshot.holdings.any { it.isStale } }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingHolding by remember { mutableStateOf<PortfolioHolding?>(null) }
    var removingHolding by remember { mutableStateOf<PortfolioHolding?>(null) }

    val dayDeltaColor = when {
        snapshot.holdings.isEmpty() -> colors.inkMuted
        snapshot.dayChangeDollars > 0.0 -> colors.accentEmerald
        snapshot.dayChangeDollars < 0.0 -> colors.accentCoral
        else -> colors.inkSecondary
    }

    val portfolioChartColor = remember(snapshot.sevenDayTotalSeries, colors) {
        val series = snapshot.sevenDayTotalSeries
        if (series.size >= 2) {
            val delta = series.last().closePrice - series.first().closePrice
            when {
                delta > 0.0 -> colors.accentEmerald
                delta < 0.0 -> colors.accentCoral
                else -> colors.accentCyan
            }
        } else {
            colors.accentCyan
        }
    }

    if (snapshot.holdings.isEmpty()) {
        // Empty-Until-Earned: compact single-row glass card instead of $0.00 + tall empty chart frame
        Row(
            modifier = modifier
                .fillMaxWidth()
                .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "📈 PORTFOLIO",
                    color = colors.accentEmerald,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "Track equities, mutual funds, or cash reserves.",
                    color = colors.inkMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.20f else 0.14f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.55f)),
                modifier = Modifier
                    .height(28.dp)
                    .tactilePressScale()
                    .clickable { showAddDialog = true }
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 10.dp)
                ) {
                    Text(
                        text = "+ Add Holding",
                        color = colors.accentEmerald,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            colors.borderGlass.copy(alpha = if (colors.isDark) 0.42f else 0.85f),
                            colors.accentCyan.copy(alpha = 0.28f),
                            colors.borderSubtle
                        )
                    ),
                    shape = RoundedCornerShape(16.dp)
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // --- SUMMARY HEADER ROW ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = "📈 PORTFOLIO",
                        color = colors.accentEmerald,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    if (hasStaleHolding) {
                        Surface(
                            color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(0.8.dp, colors.accentAmber.copy(alpha = 0.50f))
                        ) {
                            Text(
                                text = "Cached / Stale",
                                color = colors.accentAmber,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Manual Refresh Button
                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .height(28.dp)
                            .tactilePressScale()
                            .clickable(enabled = !isRefreshing) { onRefreshPortfolio() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    color = colors.accentCyan,
                                    strokeWidth = 1.8.dp
                                )
                            } else {
                                Text(
                                    text = "↻",
                                    color = colors.accentCyan,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                            Text(
                                text = if (isRefreshing) "Sync" else "Refresh",
                                color = colors.inkPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    // + Add Holding Button
                    Surface(
                        color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.20f else 0.14f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .height(28.dp)
                            .tactilePressScale()
                            .clickable { showAddDialog = true }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 10.dp)
                        ) {
                            Text(
                                text = "+ Add",
                                color = colors.accentEmerald,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            // --- TOTAL VALUE & DAILY CHANGE ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = formatUsd(snapshot.totalValue),
                        color = colors.inkPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.5).sp
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = dayDeltaColor.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(0.8.dp, dayDeltaColor.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = "${formatSignedUsd(snapshot.dayChangeDollars)} (${formatSignedPercent(snapshot.dayChangePercent)})",
                                color = dayDeltaColor,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                            )
                        }
                        Text(
                            text = "Today",
                            color = colors.inkMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                if (snapshot.lastSyncedEpochMs > 0L) {
                    Text(
                        text = "Synced ${formatShortTime(snapshot.lastSyncedEpochMs)}",
                        color = colors.inkMuted,
                        fontSize = 9.5.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // --- 7-DAY TOTAL PORTFOLIO CANVAS CHART ---
            Surface(
                color = colors.glassRow.copy(alpha = if (colors.isDark) 0.65f else 0.72f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, colors.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "7-DAY PORTFOLIO CURVE",
                            color = colors.inkMuted,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                        if (snapshot.sevenDayTotalSeries.size >= 2) {
                            val firstVal = snapshot.sevenDayTotalSeries.first().closePrice
                            val lastVal = snapshot.sevenDayTotalSeries.last().closePrice
                            val delta7d = lastVal - firstVal
                            Text(
                                text = "7D ${formatSignedUsd(delta7d)}",
                                color = portfolioChartColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    DeskSevenDayAreaChart(
                        points = snapshot.sevenDayTotalSeries,
                        lineColor = portfolioChartColor,
                        chartHeight = 86.dp,
                        showMinMaxLabels = false,
                        emptyMessage = "Tap Refresh to fetch 7-day closing prices for your holdings."
                    )
                }
            }

            // --- EXPANDABLE HOLDINGS LIST ---
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(
                    text = "HOLDINGS (${snapshot.holdings.size}) · TAP FOR 7-DAY CHART",
                    color = colors.inkMuted,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp
                )

                snapshot.holdings.forEach { holding ->
                    val normalizedSymbol = DeskMarketCollector.normalizeSymbol(holding.symbol)
                    val isExpanded = expandedSymbol != null &&
                        DeskMarketCollector.normalizeSymbol(expandedSymbol) == normalizedSymbol

                    PortfolioHoldingRow(
                        holding = holding,
                        isExpanded = isExpanded,
                        onToggleExpand = { onToggleExpandSymbol(normalizedSymbol) },
                        onEdit = { editingHolding = holding },
                        onRemove = { removingHolding = holding }
                    )
                }
            }
        }
    }

    // --- ADD HOLDING DIALOG ---
    if (showAddDialog) {
        PortfolioHoldingEditorDialog(
            existingHolding = null,
            onDismiss = { showAddDialog = false },
            onSave = { symbol, name, assetType, shares ->
                onUpsertHolding(symbol, name, assetType, shares)
                showAddDialog = false
            }
        )
    }

    // --- EDIT HOLDING DIALOG ---
    editingHolding?.let { target ->
        PortfolioHoldingEditorDialog(
            existingHolding = target,
            onDismiss = { editingHolding = null },
            onSave = { symbol, name, assetType, shares ->
                onUpsertHolding(symbol, name, assetType, shares)
                editingHolding = null
            }
        )
    }

    // --- REMOVE CONFIRMATION DIALOG ---
    removingHolding?.let { target ->
        AlertDialog(
            onDismissRequest = { removingHolding = null },
            title = { Text("Remove ${target.symbol}?") },
            text = {
                Text("This removes ${target.name} (${formatShares(target.shares)} shares) from your Desk portfolio.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveHolding(target.symbol)
                        removingHolding = null
                    }
                ) {
                    Text("Remove", color = colors.accentCoral)
                }
            },
            dismissButton = {
                TextButton(onClick = { removingHolding = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun PortfolioHoldingRow(
    holding: PortfolioHolding,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit
) {
    val colors = LocalMarkColors.current
    val positionValue = holding.shares * holding.lastPrice
    val prevClose = if (holding.previousClose > 0.0) holding.previousClose else holding.lastPrice
    val dayChangeDollars = holding.shares * (holding.lastPrice - prevClose)
    val dayChangePct = if (prevClose > 0.0) ((holding.lastPrice - prevClose) / prevClose) * 100.0 else 0.0
    val isLiveEligible = DeskMarketCollector.isIntradayPollEligible(holding)

    val changeColor = when {
        holding.lastPrice <= 0.0 -> colors.inkMuted
        dayChangeDollars > 0.0 -> colors.accentEmerald
        dayChangeDollars < 0.0 -> colors.accentCoral
        else -> colors.inkSecondary
    }

    val (badgeLabel, badgeColor) = when (holding.assetType) {
        AssetType.EQUITY -> "Equity" to colors.accentCyan
        AssetType.MUTUAL_FUND_DAILY_NAV -> "Daily NAV" to colors.accentAmber
        AssetType.CASH_MMF -> "MMF" to colors.accentEmerald
    }

    val historyColor = remember(holding.sevenDayHistory, colors) {
        if (holding.sevenDayHistory.size >= 2) {
            val delta = holding.sevenDayHistory.last().closePrice - holding.sevenDayHistory.first().closePrice
            when {
                delta > 0.0 -> colors.accentEmerald
                delta < 0.0 -> colors.accentCoral
                else -> colors.accentCyan
            }
        } else {
            badgeColor
        }
    }

    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(13.dp),
        border = BorderStroke(
            width = if (isExpanded) 1.2.dp else 1.dp,
            color = if (isExpanded) badgeColor.copy(alpha = 0.55f) else colors.borderSubtle
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 11.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left: Symbol + Badge + Name + Shares
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = holding.symbol,
                            color = colors.inkPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        Surface(
                            color = badgeColor.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(0.75.dp, badgeColor.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = badgeLabel,
                                color = badgeColor,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 5.5.dp, vertical = 1.5.dp)
                            )
                        }
                        if (holding.isStale) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.accentAmber)
                            )
                        }
                    }

                    Text(
                        text = "${holding.name} · ${formatShares(holding.shares)} sh",
                        color = colors.inkSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Right: Position Value + Daily Change
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = formatUsd(positionValue),
                        color = colors.inkPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = if (holding.lastPrice <= 0.0) {
                            "Pending quote"
                        } else {
                            "${formatSignedUsd(dayChangeDollars)} (${formatSignedPercent(dayChangePct)})"
                        },
                        color = changeColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Expanded 7-Day Price Graph + Metadata + Actions
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(
                    animationSpec = tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)
                ) + fadeIn(animationSpec = tween(MarkMotionTokens.ENTER_MS)),
                exit = shrinkVertically(
                    animationSpec = tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)
                ) + fadeOut(animationSpec = tween(MarkMotionTokens.EXIT_MS))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 11.dp, end = 11.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(colors.borderSubtle)
                    )

                    // Poll status + unit price row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isLiveEligible) {
                            Surface(
                                color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(0.8.dp, colors.accentEmerald.copy(alpha = 0.50f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(colors.accentEmerald)
                                    )
                                    Text(
                                        text = "Live (45s)",
                                        color = colors.accentEmerald,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        } else {
                            Surface(
                                color = colors.glassInput,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(0.8.dp, colors.borderSubtle)
                            ) {
                                Text(
                                    text = "Updates daily at NAV close",
                                    color = colors.inkSecondary,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                                )
                            }
                        }

                        Text(
                            text = if (holding.lastPrice > 0.0) {
                                "Price ${formatUsd(holding.lastPrice)}"
                            } else {
                                "Price —"
                            },
                            color = colors.inkSecondary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Individual 7-Day Price Graph with Min/Max Labels
                    DeskSevenDayAreaChart(
                        points = holding.sevenDayHistory,
                        lineColor = historyColor,
                        chartHeight = 76.dp,
                        showMinMaxLabels = true,
                        emptyMessage = "No 7-day history cached yet for ${holding.symbol}."
                    )

                    // Last updated timestamp + subtle Edit / Remove actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (holding.lastUpdatedEpochMs > 0L) {
                                "Updated ${formatEpochTimestamp(holding.lastUpdatedEpochMs)}"
                            } else {
                                "Not synced yet"
                            },
                            color = colors.inkMuted,
                            fontSize = 9.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                color = colors.glassInput,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(0.8.dp, colors.borderSubtle),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable(onClick = onEdit)
                            ) {
                                Text(
                                    text = "Edit",
                                    color = colors.inkPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.14f else 0.09f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(0.8.dp, colors.accentCoral.copy(alpha = 0.40f)),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable(onClick = onRemove)
                            ) {
                                Text(
                                    text = "Remove",
                                    color = colors.accentCoral,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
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
private fun DeskSevenDayAreaChart(
    points: List<DailyPricePoint>,
    lineColor: Color,
    chartHeight: Dp,
    showMinMaxLabels: Boolean,
    emptyMessage: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current

    if (points.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(chartHeight)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.glassInput.copy(alpha = 0.55f))
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = emptyMessage,
                color = colors.inkMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
        return
    }

    val minVal = remember(points) { points.minOf { it.closePrice } }
    val maxVal = remember(points) { points.maxOf { it.closePrice } }
    val firstPoint = points.first()
    val lastPoint = points.last()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (showMinMaxLabels) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "7D Low ${formatUsd(minVal)}",
                    color = colors.inkMuted,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "7D High ${formatUsd(maxVal)}",
                    color = colors.inkMuted,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
        ) {
            val padTop = 8.dp.toPx()
            val padBottom = 8.dp.toPx()
            val padHorizontal = 6.dp.toPx()
            val plotW = (size.width - padHorizontal * 2f).coerceAtLeast(1f)
            val plotH = (size.height - padTop - padBottom).coerceAtLeast(1f)

            // Subtle dashed reference guides
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
            val guideColor = colors.borderSubtle.copy(alpha = if (colors.isDark) 0.55f else 0.70f)
            drawLine(
                color = guideColor,
                start = Offset(padHorizontal, padTop),
                end = Offset(size.width - padHorizontal, padTop),
                strokeWidth = 0.75.dp.toPx(),
                pathEffect = dashEffect
            )
            drawLine(
                color = guideColor,
                start = Offset(padHorizontal, padTop + plotH * 0.5f),
                end = Offset(size.width - padHorizontal, padTop + plotH * 0.5f),
                strokeWidth = 0.75.dp.toPx(),
                pathEffect = dashEffect
            )
            drawLine(
                color = guideColor,
                start = Offset(padHorizontal, size.height - padBottom),
                end = Offset(size.width - padHorizontal, size.height - padBottom),
                strokeWidth = 0.75.dp.toPx(),
                pathEffect = dashEffect
            )

            val span = maxVal - minVal
            val coords = if (points.size == 1) {
                val y = padTop + plotH * 0.5f
                listOf(
                    Offset(padHorizontal, y),
                    Offset(size.width - padHorizontal, y)
                )
            } else {
                points.mapIndexed { idx, pt ->
                    val xFraction = idx.toFloat() / (points.size - 1).toFloat()
                    val yFraction = if (span > 1e-6) {
                        ((pt.closePrice - minVal) / span).toFloat().coerceIn(0f, 1f)
                    } else {
                        0.5f
                    }
                    Offset(
                        x = padHorizontal + xFraction * plotW,
                        y = padTop + (1f - yFraction) * plotH
                    )
                }
            }

            val linePath = Path().apply {
                moveTo(coords.first().x, coords.first().y)
                for (i in 1 until coords.size) {
                    val prev = coords[i - 1]
                    val curr = coords[i]
                    val midX = (prev.x + curr.x) * 0.5f
                    cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                }
            }

            val fillPath = Path().apply {
                addPath(linePath)
                lineTo(coords.last().x, size.height - padBottom)
                lineTo(coords.first().x, size.height - padBottom)
                close()
            }

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        lineColor.copy(alpha = if (colors.isDark) 0.30f else 0.24f),
                        lineColor.copy(alpha = 0.02f)
                    ),
                    startY = padTop,
                    endY = size.height - padBottom
                )
            )

            drawPath(
                path = linePath,
                color = lineColor,
                style = Stroke(
                    width = 2.2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // Start anchor dot
            drawCircle(
                color = lineColor.copy(alpha = 0.70f),
                radius = 2.6.dp.toPx(),
                center = coords.first()
            )
            // End glowing terminal dot
            drawCircle(
                color = lineColor.copy(alpha = 0.26f),
                radius = 6.5.dp.toPx(),
                center = coords.last()
            )
            drawCircle(
                color = lineColor,
                radius = 3.2.dp.toPx(),
                center = coords.last()
            )
        }

        // Start & End date + value footer labels
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${formatShortIsoDate(firstPoint.dateIso)} · ${formatUsd(firstPoint.closePrice)}",
                color = colors.inkMuted,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "${formatShortIsoDate(lastPoint.dateIso)} · ${formatUsd(lastPoint.closePrice)}",
                color = colors.inkSecondary,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun PortfolioHoldingEditorDialog(
    existingHolding: PortfolioHolding?,
    onDismiss: () -> Unit,
    onSave: (symbol: String, name: String, assetType: AssetType, shares: Double) -> Unit
) {
    val colors = LocalMarkColors.current
    val isEditing = existingHolding != null
    var symbol by remember(existingHolding?.symbol) {
        mutableStateOf(existingHolding?.symbol.orEmpty())
    }
    var name by remember(existingHolding?.symbol) {
        mutableStateOf(existingHolding?.name.orEmpty())
    }
    var assetType by remember(existingHolding?.symbol) {
        mutableStateOf(existingHolding?.assetType ?: AssetType.EQUITY)
    }
    var manualTypeSelected by remember(existingHolding?.symbol) {
        mutableStateOf(isEditing)
    }
    var sharesText by remember(existingHolding?.symbol) {
        mutableStateOf(
            if (existingHolding != null) formatShares(existingHolding.shares) else ""
        )
    }

    val parsedShares = sharesText.trim().toDoubleOrNull()
    val cleanSymbol = DeskMarketCollector.normalizeSymbol(symbol)
    val canSave = cleanSymbol.isNotBlank() && parsedShares != null && parsedShares.isFinite() && parsedShares >= 0.0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEditing) "Edit $cleanSymbol" else "Add Portfolio Holding") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(
                    value = symbol,
                    onValueChange = { raw ->
                        val cleaned = raw.uppercase(Locale.US).filter { !it.isWhitespace() }.take(12)
                        symbol = cleaned
                        if (!manualTypeSelected && cleaned.isNotBlank()) {
                            assetType = DeskMarketCollector.classifyAssetType(cleaned)
                        }
                    },
                    enabled = !isEditing,
                    label = { Text("Ticker Symbol (e.g. AAPL, VFIAX, SPAXX)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        imeAction = ImeAction.Next
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "ASSET TYPE",
                        color = colors.inkMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val options = listOf(
                            AssetType.EQUITY to "Equity",
                            AssetType.MUTUAL_FUND_DAILY_NAV to "Daily NAV",
                            AssetType.CASH_MMF to "MMF"
                        )
                        options.forEach { (type, label) ->
                            val selected = assetType == type
                            Surface(
                                color = if (selected) colors.activePillBg else colors.glassRow,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) colors.activePillBg else colors.borderSubtle
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        assetType = type
                                        manualTypeSelected = true
                                    }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp)
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) colors.activePillInk else colors.inkPrimary,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = sharesText,
                    onValueChange = { input ->
                        if (input.isEmpty() || input.matches(Regex("^\\d*\\.?\\d*$"))) {
                            sharesText = input
                        }
                    },
                    label = { Text(if (assetType == AssetType.CASH_MMF) "Shares / Dollars" else "Share Count") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Decimal,
                        imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = canSave,
                onClick = {
                    val safeShares = parsedShares ?: return@TextButton
                    onSave(cleanSymbol, name.trim(), assetType, safeShares)
                }
            ) {
                Text(if (isEditing) "Update" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

// =========================================================================
// 4. READ-ONLY SECTOR REPORTER CARDS
// =========================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeskSectorReportsSection(
    reports: List<DeskSectorReport>,
    onRefreshSectorReports: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    if (reports.isEmpty()) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "📰 SECTOR BRIEFS",
                        color = colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    ReadOnlyPillBadge()
                }
                Text(
                    text = "Pull public headlines for your tracked holdings.",
                    color = colors.inkMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .tactilePressScale()
                    .clickable {
                        onRefreshSectorReports()
                        Toast.makeText(context, "Refreshing read-only sector briefs...", Toast.LENGTH_SHORT).show()
                    }
            ) {
                Text(
                    text = "↻ Refresh",
                    color = colors.accentCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 6.dp)
                ) {
                    Text(
                        text = "📰 SECTOR BRIEFS",
                        color = colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    ReadOnlyPillBadge()
                }

                Surface(
                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable {
                            onRefreshSectorReports()
                            Toast.makeText(context, "Refreshing read-only sector briefs...", Toast.LENGTH_SHORT).show()
                        }
                ) {
                    Text(
                        text = "↻ Refresh",
                        color = colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                reports.forEach { report ->
                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // Card Header: Sector Name + Read-Only Badge
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = report.sectorName,
                                    color = colors.inkPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                )
                                ReadOnlyPillBadge()
                            }

                            // Tracked Symbol Chips
                            if (report.trackedSymbols.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    report.trackedSymbols.forEach { sym ->
                                        Surface(
                                            color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.14f else 0.09f),
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(0.75.dp, colors.accentCyan.copy(alpha = 0.35f))
                                        ) {
                                            Text(
                                                text = sym,
                                                color = colors.accentCyan,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            // Concise Headline Bullets
                            if (report.headlineBullets.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    report.headlineBullets.forEach { bullet ->
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            Text(
                                                text = "•",
                                                color = colors.accentCyan,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                            Text(
                                                text = bullet,
                                                color = colors.inkPrimary,
                                                fontSize = 11.5.sp,
                                                lineHeight = 16.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }

                            // Tappable Source Links
                            if (report.sourceUrls.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    report.sourceUrls.forEach { rawUrl ->
                                        val hostLabel = remember(rawUrl) { extractReadableHost(rawUrl) }
                                        Surface(
                                            color = colors.glassInput,
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(0.8.dp, colors.borderSubtle),
                                            modifier = Modifier
                                                .tactilePressScale()
                                                .clickable {
                                                    runCatching { uriHandler.openUri(rawUrl) }
                                                        .onFailure {
                                                            Toast.makeText(
                                                                context,
                                                                "Unable to open link",
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                }
                                        ) {
                                            Text(
                                                text = "$hostLabel ↗",
                                                color = colors.accentCyan,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.5.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            // Updated Timestamp Footer
                            Text(
                                text = if (report.updatedAtEpochMs > 0L) {
                                    "Updated ${formatEpochTimestamp(report.updatedAtEpochMs)}"
                                } else {
                                    "Awaiting first refresh"
                                },
                                color = colors.inkMuted,
                                fontSize = 9.5.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadOnlyPillBadge() {
    val colors = LocalMarkColors.current
    Surface(
        color = colors.glassInput,
        shape = RoundedCornerShape(50),
        border = BorderStroke(0.8.dp, colors.borderStrong)
    ) {
        Text(
            text = "Read-Only",
            color = colors.inkSecondary,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

// =========================================================================
// DETERMINISTIC FORMATTING & COLOR HELPERS
// =========================================================================

private fun resolvePillarAccent(accentKey: String, colors: MarkColors): Color =
    when (accentKey.trim().lowercase(Locale.US)) {
        "violet", "purple" -> colors.accentViolet
        "emerald", "green" -> colors.accentEmerald
        "amber", "gold" -> colors.accentAmber
        "coral", "red" -> colors.accentCoral
        else -> colors.accentCyan
    }

private fun formatUsd(value: Double): String {
    val safe = if (value.isFinite()) value else 0.0
    val formatter = NumberFormat.getCurrencyInstance(Locale.US).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    return formatter.format(safe)
}

private fun formatSignedUsd(value: Double): String {
    val safe = if (value.isFinite()) value else 0.0
    val absFormatted = formatUsd(abs(safe))
    return when {
        safe > 0.004 -> "+$absFormatted"
        safe < -0.004 -> "-$absFormatted"
        else -> absFormatted
    }
}

private fun formatSignedPercent(value: Double): String {
    val safe = if (value.isFinite()) value else 0.0
    return when {
        safe > 0.004 -> String.format(Locale.US, "+%.2f%%", safe)
        safe < -0.004 -> String.format(Locale.US, "%.2f%%", safe)
        else -> "0.00%"
    }
}

private fun formatShares(shares: Double): String {
    val safe = if (shares.isFinite() && shares >= 0.0) shares else 0.0
    val roundedInt = safe.toLong()
    return if (abs(safe - roundedInt.toDouble()) < 1e-6) {
        roundedInt.toString()
    } else {
        String.format(Locale.US, "%.4f", safe).trimEnd('0').trimEnd('.')
    }
}

private val SHORT_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.US)

private fun formatShortIsoDate(dateIso: String): String =
    runCatching { LocalDate.parse(dateIso.trim()).format(SHORT_DATE_FMT) }
        .getOrElse { dateIso.trim() }

private fun formatEpochTimestamp(epochMs: Long): String =
    SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(epochMs))

private fun formatShortTime(epochMs: Long): String =
    SimpleDateFormat("h:mm a", Locale.US).format(Date(epochMs))

private fun extractReadableHost(rawUrl: String): String =
    runCatching {
        Uri.parse(rawUrl).host?.removePrefix("www.")?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: "Source"

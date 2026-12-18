package com.example.mark2.ui.dashboard

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.mark2.data.BriefSpec
import com.example.mark2.data.OdysseusPillar
import com.example.mark2.data.OdysseusProject
import com.example.mark2.data.PrepArtifact
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.DeskMarketCollector
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OdysseusPane(
    repository: VaultRepository,
    onOpenVaultFile: (File) -> Unit,
    onOpenStationChat: (MarkStation) -> Unit = {},
    onPlayArtifact: (PrepArtifact) -> Unit = {},
    onEditArtifact: (PrepArtifact) -> Unit = {},
    isActiveWorkspace: Boolean = true
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()

    val deskPillars by repository.deskPillars.collectAsState()
    val portfolioSnapshot by repository.portfolioSnapshot.collectAsState()
    val deskSectorReports by repository.deskSectorReports.collectAsState()
    val isPortfolioRefreshing by repository.isPortfolioRefreshing.collectAsState()

    val odysseusProfile by repository.odysseusProfile.collectAsState()
    val editorialQueue by repository.editorialQueue.collectAsState()
    val projectNotes by repository.projectNotes.collectAsState()
    val odysseusBriefs by repository.odysseusBriefs.collectAsState()
    val allArtifacts by repository.artifacts.collectAsState()
    val researchStatus by OdysseusEngine.activeResearchStatus.collectAsState()

    var selectedPillarId by remember { mutableStateOf<String?>(null) }
    var expandedSymbol by remember { mutableStateOf<String?>(null) }
    val latestPortfolioSnapshot by rememberUpdatedState(portfolioSnapshot)

    var coverageLedger by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }

    val interactiveArtifacts = remember(allArtifacts) {
        allArtifacts.filter { it.artifactType == "WEB_APP" || it.htmlContent.isNotBlank() }
    }
    val queuedTopics = remember(editorialQueue) {
        editorialQueue.filter { it.status.equals("QUEUED", ignoreCase = true) }
    }

    var focusedBriefTopic by remember { mutableStateOf("") }
    var queueInput by remember { mutableStateOf("") }
    var captureTitle by remember { mutableStateOf("") }
    var captureBody by remember { mutableStateOf("") }

    // Dialog & progressive disclosure states (Empty-Until-Earned)
    var showAddPillarDialog by remember { mutableStateOf(false) }
    var editingProject by remember { mutableStateOf<OdysseusProject?>(null) }
    var showNewProjectDialog by remember { mutableStateOf(false) }
    var showQueueComposer by remember { mutableStateOf(false) }
    var showSparkComposer by remember { mutableStateOf(false) }

    val dateFmt = remember { SimpleDateFormat("MMM d", Locale.US) }

    LaunchedEffect(Unit) {
        repository.refreshWorkspaceFiles()
        coverageLedger = withContext(Dispatchers.IO) { repository.loadCoverageLedger() }
    }

    LaunchedEffect(researchStatus) {
        if (researchStatus == null) {
            repository.reloadOdysseusBriefs()
            coverageLedger = withContext(Dispatchers.IO) { repository.loadCoverageLedger() }
        }
    }

    // Lifecycle-aware intraday polling strictly for an expanded EQUITY chart.
    // Cancels immediately on chart collapse, tab switch, or app background / screen lock.
    LaunchedEffect(expandedSymbol, isActiveWorkspace, lifecycleOwner) {
        val symbol = expandedSymbol
            ?.let { DeskMarketCollector.normalizeSymbol(it) }
            ?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (!isActiveWorkspace) return@LaunchedEffect

        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val initialHolding = latestPortfolioSnapshot.holdings.firstOrNull {
                DeskMarketCollector.normalizeSymbol(it.symbol) == symbol
            } ?: return@repeatOnLifecycle
            if (!DeskMarketCollector.isIntradayPollEligible(initialHolding)) {
                return@repeatOnLifecycle
            }
            while (isActive) {
                val currentHolding = latestPortfolioSnapshot.holdings.firstOrNull {
                    DeskMarketCollector.normalizeSymbol(it.symbol) == symbol
                } ?: break
                if (!DeskMarketCollector.isIntradayPollEligible(currentHolding)) break
                repository.refreshPortfolioQuotes(onlySymbol = symbol)
                delay(45_000L)
            }
        }
    }

    fun openResearchTarget(rawTarget: String) {
        val clean = rawTarget.trim()
        if (clean.isBlank()) return
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            runCatching { uriHandler.openUri(clean) }
                .onFailure {
                    Toast.makeText(context, "Unable to open URL", Toast.LENGTH_SHORT).show()
                }
        } else {
            val resolved = repository.resolveVaultFile(clean)
            if (resolved != null && resolved.exists()) {
                onOpenVaultFile(resolved)
            } else {
                Toast.makeText(context, "Vault note not found: $clean", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun runFocusedBriefNow(topicText: String) {
        val clean = topicText.trim()
        if (clean.isBlank()) return
        focusManager.clearFocus()
        focusedBriefTopic = ""
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val file = OdysseusEngine.runBriefPipeline(
                context = appContext,
                repository = repository,
                spec = BriefSpec(topic = clean),
                isBackground = false
            )
            withContext(Dispatchers.Main) {
                if (file != null) {
                    Toast.makeText(context, "Brief ready: ${file.nameWithoutExtension}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Brief aborted (check network/offline gate or model)", Toast.LENGTH_SHORT).show()
                }
            }
        }
        Toast.makeText(context, "Odysseus newsroom started on \"$clean\"", Toast.LENGTH_SHORT).show()
    }

    fun runScheduledDeskBriefNow() {
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val file = OdysseusEngine.runBriefPipeline(
                context = appContext,
                repository = repository,
                spec = null,
                isBackground = false
            )
            withContext(Dispatchers.Main) {
                if (file != null) {
                    Toast.makeText(context, "Brief published: ${file.nameWithoutExtension}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Add a Beat, Project, or Queue item first", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun submitQueueTopic() {
        val clean = queueInput.trim()
        if (clean.isBlank()) return
        repository.enqueueEditorialTopic(topic = clean)
        queueInput = ""
        focusManager.clearFocus()
        Toast.makeText(context, "Queued for tonight's brief", Toast.LENGTH_SHORT).show()
    }

    fun createStarterColorWheel() {
        val saved = repository.saveInteractiveArtifact(
            title = "Color Picker Wheel",
            summary = "Touch-interactive HSL color wheel with live Hex/RGB readout and lightness slider.",
            htmlContent = STARTER_COLOR_WHEEL_HTML
        )
        Toast.makeText(context, "Created 06_Artifacts/color_picker_wheel.html", Toast.LENGTH_SHORT).show()
        onPlayArtifact(saved)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 14.dp)
    ) {
        // --- HEADER ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val collapse = if (listState.firstVisibleItemIndex > 0) {
                        1f
                    } else {
                        (listState.firstVisibleItemScrollOffset / 180f).coerceIn(0f, 1f)
                    }
                    alpha = 1f - (collapse * 0.14f)
                    translationY = -collapse * 3f
                },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "${MarkWorkspacePage.THE_DESK.label.uppercase()} • PILLARS, PORTFOLIO & BRIEFS",
                    color = colors.accentCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = MarkWorkspacePage.THE_DESK.label,
                    color = colors.inkPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Surface(
                color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .tactilePressScale()
                    .clickable { onOpenStationChat(MarkStation.ODYSSEUS) }
            ) {
                Text(
                    text = "Chat ↗",
                    color = colors.accentCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }

        // --- LIVE RESEARCH STATUS PILL ---
        AnimatedVisibility(visible = researchStatus != null) {
            Surface(
                color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        color = colors.accentCyan,
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = researchStatus.orEmpty(),
                        color = colors.accentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // =====================================================================
            // DESK SECTION A: THREE ARCHITECTURAL MARBLE PILLARS
            // =====================================================================
            item(key = "desk_marble_pillars") {
                DeskMarblePillarsSection(
                    pillars = deskPillars,
                    selectedPillarId = selectedPillarId,
                    onSelectPillar = { selectedPillarId = it },
                    onToggleGoalStep = { pillarId, stepId ->
                        repository.togglePillarGoalStep(pillarId, stepId)
                    },
                    onAddGoalStep = { pillarId, text ->
                        repository.addPillarGoalStep(pillarId, text)
                    },
                    onAddResearchPin = { pillarId, pin ->
                        repository.addPillarResearchPin(pillarId, pin)
                    },
                    onOpenResearchTarget = ::openResearchTarget,
                    onCreatePillar = { title, subtitle, accentKey ->
                        repository.addDeskPillar(title, subtitle, accentKey)
                    }
                )
            }

            // =====================================================================
            // DESK SECTION B: PORTFOLIO BENTO, 7-DAY CANVAS GRAPHS & HOLDINGS
            // =====================================================================
            item(key = "desk_portfolio_bento") {
                DeskPortfolioBentoSection(
                    snapshot = portfolioSnapshot,
                    isRefreshing = isPortfolioRefreshing,
                    expandedSymbol = expandedSymbol,
                    onToggleExpandSymbol = { symbol ->
                        val normalized = DeskMarketCollector.normalizeSymbol(symbol)
                        expandedSymbol = if (expandedSymbol == normalized) null else normalized
                    },
                    onRefreshPortfolio = {
                        repository.refreshPortfolioQuotes(onlySymbol = null, forceDailyNav = true)
                    },
                    onUpsertHolding = { symbol, name, assetType, shares ->
                        repository.upsertPortfolioHolding(
                            symbol = symbol,
                            name = name,
                            assetType = assetType,
                            shares = shares
                        )
                    },
                    onRemoveHolding = { symbol ->
                        val normalized = DeskMarketCollector.normalizeSymbol(symbol)
                        if (expandedSymbol == normalized) {
                            expandedSymbol = null
                        }
                        repository.removePortfolioHolding(symbol)
                    }
                )
            }

            // =====================================================================
            // DESK SECTION C: READ-ONLY SECTOR REPORTER CARDS (Empty-Until-Earned)
            // =====================================================================
            if (deskSectorReports.isNotEmpty() || portfolioSnapshot.holdings.isNotEmpty()) {
                item(key = "desk_sector_reports") {
                    DeskSectorReportsSection(
                        reports = deskSectorReports,
                        onRefreshSectorReports = {
                            repository.refreshDeskSectorReports()
                        }
                    )
                }
            }

            // =====================================================================
            // SECTION 1: MORNING DESK (LATEST BRIEFS & FOCUSED BRIEF LAUNCHER)
            // =====================================================================
            item {
                Column(
                    modifier = Modifier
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
                        Text(
                            text = "🗞 MORNING DESK • LATEST BRIEFS",
                            color = colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.weight(1f).padding(end = 6.dp)
                        )
                        Surface(
                            color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable(enabled = researchStatus == null) { runScheduledDeskBriefNow() }
                        ) {
                            Text(
                                text = "⚡ Run Desk Brief",
                                color = colors.accentCyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = focusedBriefTopic,
                            onValueChange = { focusedBriefTopic = it },
                            placeholder = {
                                Text(
                                    "Run focused brief now on a topic...",
                                    color = colors.inkMuted,
                                    fontSize = 12.sp
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { runFocusedBriefNow(focusedBriefTopic) }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = colors.inkPrimary,
                                unfocusedTextColor = colors.inkPrimary,
                                focusedContainerColor = colors.glassInput,
                                unfocusedContainerColor = colors.glassInput,
                                focusedBorderColor = colors.accentCyan,
                                unfocusedBorderColor = colors.borderSubtle
                            )
                        )

                        val canRun = focusedBriefTopic.isNotBlank() && researchStatus == null
                        Surface(
                            color = if (canRun) colors.activePillBg else colors.glassRow,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (canRun) colors.activePillBg else colors.borderSubtle),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable(enabled = canRun) { runFocusedBriefNow(focusedBriefTopic) }
                        ) {
                            Text(
                                text = "Run Now",
                                color = if (canRun) colors.activePillInk else colors.inkMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 14.dp)
                            )
                        }
                    }

                    if (odysseusBriefs.isEmpty()) {
                        Text(
                            text = "No briefs compiled yet. Add a Beat or Queue topic below for the overnight newsroom, or run a focused brief right now.",
                            color = colors.inkMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            odysseusBriefs.take(8).forEach { brief ->
                                val relPath = "04_Library/${brief.name}"
                                val cleanTitle = brief.nameWithoutExtension
                                    .removePrefix("Odysseus_")
                                    .replace("_", " ")
                                    .replaceFirstChar { it.titlecase(Locale.US) }
                                var showLinkMenu by remember(brief.absolutePath) { mutableStateOf(false) }

                                Surface(
                                    color = colors.glassRow,
                                    shape = RoundedCornerShape(11.dp),
                                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.28f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .tactilePressScale()
                                        .clickable { onOpenVaultFile(brief) }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 11.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = "📄 $cleanTitle",
                                                color = colors.inkPrimary,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = dateFmt.format(Date(brief.lastModified())),
                                                color = colors.inkMuted,
                                                fontSize = 10.sp
                                            )
                                        }

                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (odysseusProfile.projects.isNotEmpty()) {
                                                Box {
                                                    Surface(
                                                        color = colors.glassInput,
                                                        shape = RoundedCornerShape(7.dp),
                                                        border = BorderStroke(1.dp, colors.borderSubtle),
                                                        modifier = Modifier
                                                            .heightIn(min = 26.dp)
                                                            .clickable { showLinkMenu = true }
                                                    ) {
                                                        Box(
                                                            contentAlignment = Alignment.Center,
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                        ) {
                                                            Text(
                                                                text = "Link ▾",
                                                                color = colors.inkSecondary,
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                maxLines = 1,
                                                                softWrap = false
                                                            )
                                                        }
                                                    }
                                                    DropdownMenu(
                                                        expanded = showLinkMenu,
                                                        onDismissRequest = { showLinkMenu = false }
                                                    ) {
                                                        odysseusProfile.projects.forEach { proj ->
                                                            DropdownMenuItem(
                                                                text = { Text("→ ${proj.title}") },
                                                                onClick = {
                                                                    showLinkMenu = false
                                                                    repository.linkBriefToOdysseusProject(proj.id, relPath)
                                                                    Toast.makeText(
                                                                        context,
                                                                        "Linked to ${proj.title}",
                                                                        Toast.LENGTH_SHORT
                                                                    ).show()
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            Text(
                                                text = "Open ↗",
                                                color = colors.accentCyan,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // =====================================================================
            // SECTION 2: ACTIVE PROJECTS
            // =====================================================================
            item {
                Column(
                    modifier = Modifier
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
                        Text(
                            text = "🧭 ACTIVE PROJECTS (${odysseusProfile.projects.size})",
                            color = colors.accentViolet,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp
                        )
                        Surface(
                            color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.50f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { showNewProjectDialog = true }
                        ) {
                            Text(
                                text = "+ New Project",
                                color = colors.accentViolet,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (odysseusProfile.projects.isEmpty()) {
                        Text(
                            text = "Track builds and long-term milestones tied to briefs.",
                            color = colors.inkMuted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            odysseusProfile.projects.forEach { project ->
                                val statusColor = when (project.status.uppercase(Locale.US)) {
                                    "DONE" -> colors.accentEmerald
                                    "PAUSED" -> colors.accentAmber
                                    else -> colors.accentViolet
                                }
                                Surface(
                                    color = colors.glassRow,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .tactilePressScale()
                                        .clickable { editingProject = project }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = project.title,
                                                color = colors.inkPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                                            )
                                            Surface(
                                                color = statusColor.copy(alpha = 0.16f),
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.55f))
                                            ) {
                                                Text(
                                                    text = project.status.uppercase(Locale.US),
                                                    color = statusColor,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        if (project.nextMilestone.isNotBlank()) {
                                            Text(
                                                text = "Next: ${project.nextMilestone}",
                                                color = colors.inkSecondary,
                                                fontSize = 11.5.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "${project.linkedBriefPaths.size} briefs • ${project.linkedArtifactIds.size} artifacts",
                                                color = colors.inkMuted,
                                                fontSize = 10.sp
                                            )
                                            Text(
                                                text = "Tap to edit",
                                                color = colors.accentViolet,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // =====================================================================
            // SECTION 3: BEATS (PILLARS) & OVERNIGHT EDITORIAL QUEUE
            // =====================================================================
            item {
                val hasEditorialItems = odysseusProfile.pillars.isNotEmpty() || queuedTopics.isNotEmpty()
                if (!hasEditorialItems && !showQueueComposer) {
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
                                text = "📡 OVERNIGHT EDITORIAL QUEUE",
                                color = colors.accentAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.sp
                            )
                            Text(
                                text = "Queue topics or beats for overnight research.",
                                color = colors.inkMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.50f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { showQueueComposer = true }
                        ) {
                            Text(
                                text = "+ Queue Topic",
                                color = colors.accentAmber,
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
                        modifier = Modifier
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
                            Text(
                                text = "📡 BEATS & EDITORIAL QUEUE",
                                color = colors.accentAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.sp
                            )
                            Surface(
                                color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.50f)),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable { showAddPillarDialog = true }
                            ) {
                                Text(
                                    text = "+ Add Beat",
                                    color = colors.accentAmber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }

                        if (odysseusProfile.pillars.isNotEmpty()) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                odysseusProfile.pillars.forEach { pillar ->
                                    val lastTs = coverageLedger["pillar:${pillar.id}"] ?: 0L
                                    val lastLabel = if (lastTs > 0L) {
                                        " · ${dateFmt.format(Date(lastTs))}"
                                    } else {
                                        " · New"
                                    }
                                    val chipAccent = if (pillar.paused) colors.inkMuted else colors.accentAmber
                                    Surface(
                                        color = if (pillar.paused) colors.glassRow else colors.accentAmber.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(1.dp, chipAccent.copy(alpha = 0.50f)),
                                        modifier = Modifier
                                            .heightIn(min = 28.dp)
                                            .clickable { repository.toggleOdysseusPillarPaused(pillar.id) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = (if (pillar.paused) "⏸ " else "") + pillar.name + lastLabel,
                                                color = if (pillar.paused) colors.inkMuted else colors.inkPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                            Text(
                                                text = "✕",
                                                color = colors.inkMuted,
                                                fontSize = 10.sp,
                                                modifier = Modifier.clickable {
                                                    repository.deleteOdysseusPillar(pillar.id)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Queue for Tonight inline input
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = queueInput,
                                onValueChange = { queueInput = it },
                                placeholder = {
                                    Text(
                                        "Queue a topic for tonight's overnight brief...",
                                        color = colors.inkMuted,
                                        fontSize = 12.sp
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { submitQueueTopic() }),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = colors.inkPrimary,
                                    unfocusedTextColor = colors.inkPrimary,
                                    focusedContainerColor = colors.glassInput,
                                    unfocusedContainerColor = colors.glassInput,
                                    focusedBorderColor = colors.accentAmber,
                                    unfocusedBorderColor = colors.borderSubtle
                                )
                            )

                            Surface(
                                color = if (queueInput.isNotBlank()) colors.activePillBg else colors.glassRow,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (queueInput.isNotBlank()) colors.activePillBg else colors.borderSubtle),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable(enabled = queueInput.isNotBlank()) { submitQueueTopic() }
                            ) {
                                Text(
                                    text = "+ Queue",
                                    color = if (queueInput.isNotBlank()) colors.activePillInk else colors.inkMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 14.dp)
                                )
                            }
                        }

                        if (queuedTopics.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "QUEUED FOR TONIGHT (${queuedTopics.size})",
                                    color = colors.inkMuted,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.8.sp
                                )
                                queuedTopics.forEach { item ->
                                    Surface(
                                        color = colors.glassRow,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.30f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                Text(
                                                    text = item.topic,
                                                    color = colors.inkPrimary,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (item.angle.isNotBlank()) {
                                                    Text(
                                                        text = item.angle,
                                                        color = colors.inkSecondary,
                                                        fontSize = 10.5.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "Remove",
                                                color = colors.inkMuted,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.clickable {
                                                    repository.removeEditorialQueueItem(item.id)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // =====================================================================
            // SECTION 4: INSPIRATIONS & SPARKS (02_Ideas_Goals_Projects)
            // =====================================================================
            item {
                if (projectNotes.isEmpty() && !showSparkComposer) {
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
                                text = "✦ SPARKS & IDEAS",
                                color = colors.accentPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.sp
                            )
                            Text(
                                text = "Capture ideas directly into Ideas & Projects.",
                                color = colors.inkMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            color = colors.accentPrimary.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentPrimary.copy(alpha = 0.50f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { showSparkComposer = true }
                        ) {
                            Text(
                                text = "+ New Spark",
                                color = colors.accentPrimary,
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "✦ INSPIRATIONS & SPARKS (02_IDEAS_GOALS_PROJECTS)",
                        color = colors.accentPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )

                    OutlinedTextField(
                        value = captureTitle,
                        onValueChange = { captureTitle = it },
                        placeholder = { Text("Idea or spark title...", color = colors.inkMuted, fontSize = 12.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = colors.inkPrimary,
                            unfocusedTextColor = colors.inkPrimary,
                            focusedContainerColor = colors.glassInput,
                            unfocusedContainerColor = colors.glassInput,
                            focusedBorderColor = colors.accentPrimary,
                            unfocusedBorderColor = colors.borderSubtle
                        )
                    )

                    OutlinedTextField(
                        value = captureBody,
                        onValueChange = { captureBody = it },
                        placeholder = {
                            Text(
                                "Concept, question, design sketch, or goal to file in 02_Ideas_Goals_Projects...",
                                color = colors.inkMuted,
                                fontSize = 12.sp
                            )
                        },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = colors.inkPrimary,
                            unfocusedTextColor = colors.inkPrimary,
                            focusedContainerColor = colors.glassInput,
                            unfocusedContainerColor = colors.glassInput,
                            focusedBorderColor = colors.accentPrimary,
                            unfocusedBorderColor = colors.borderSubtle
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        val canSave = captureTitle.isNotBlank() || captureBody.isNotBlank()
                        Surface(
                            color = if (canSave) colors.activePillBg else colors.glassRow,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (canSave) colors.activePillBg else colors.borderSubtle),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable(enabled = canSave) {
                                    val t = captureTitle
                                    val b = captureBody
                                    captureTitle = ""
                                    captureBody = ""
                                    focusManager.clearFocus()
                                    scope.launch(Dispatchers.IO) {
                                        val created = repository.createProjectOrInspirationNote(t, b)
                                        withContext(Dispatchers.Main) {
                                            if (created != null) {
                                                Toast.makeText(
                                                    context,
                                                    "Saved ${created.name} to Ideas & Projects",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    }
                                }
                        ) {
                            Text(
                                text = "Save Spark",
                                color = if (canSave) colors.activePillInk else colors.inkMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }

                    if (projectNotes.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            projectNotes.take(8).forEach { file ->
                                val noteTitle = file.nameWithoutExtension.replace("_", " ")
                                val preview = remember(file.absolutePath, file.lastModified()) {
                                    runCatching {
                                        VaultFileStore.readTextSafe(file)
                                            .lines()
                                            .map { it.trim() }
                                            .firstOrNull {
                                                it.isNotBlank() && !it.startsWith("#") && !it.startsWith("*Created:")
                                            }
                                            .orEmpty()
                                            .take(90)
                                    }.getOrDefault("")
                                }
                                Surface(
                                    color = colors.glassRow,
                                    shape = RoundedCornerShape(11.dp),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .tactilePressScale()
                                        .clickable { onOpenVaultFile(file) }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = noteTitle,
                                                color = colors.inkPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                                            )
                                            Surface(
                                                color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                                                shape = RoundedCornerShape(7.dp),
                                                border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.45f)),
                                                modifier = Modifier
                                                    .heightIn(min = 24.dp)
                                                    .clickable {
                                                        repository.upsertOdysseusProject(
                                                            OdysseusProject(
                                                                id = "proj_${UUID.randomUUID().toString().take(8)}",
                                                                title = noteTitle,
                                                                status = "ACTIVE",
                                                                notes = preview
                                                            )
                                                        )
                                                        Toast.makeText(
                                                            context,
                                                            "Promoted \"$noteTitle\" to Active Projects",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                ) {
                                                    Text(
                                                        text = "↑ Promote",
                                                        color = colors.accentViolet,
                                                        fontSize = 9.5.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                }
                                            }
                                        }
                                        if (preview.isNotBlank()) {
                                            Text(
                                                text = preview,
                                                color = colors.inkSecondary,
                                                fontSize = 11.5.sp,
                                                maxLines = 2,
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

            // --- INTERACTIVE ARTIFACTS (06_Artifacts) SHELF ---
            item {
                Column(
                    modifier = Modifier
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
                        Text(
                            text = "🧪 INTERACTIVE ARTIFACTS (06_ARTIFACTS)",
                            color = colors.accentViolet,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.weight(1f).padding(end = 6.dp)
                        )
                        Surface(
                            color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.50f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { onOpenStationChat(MarkStation.ODYSSEUS) }
                        ) {
                            Text(
                                text = "+ New Mini-App",
                                color = colors.accentViolet,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (interactiveArtifacts.isEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Self-contained HTML mini-apps in 06_Artifacts.",
                                color = colors.inkMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            )
                            Surface(
                                color = colors.activePillBg,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable { createStarterColorWheel() }
                            ) {
                                Text(
                                    text = "+ Starter",
                                    color = colors.activePillInk,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            interactiveArtifacts.take(10).forEach { artifact ->
                                Surface(
                                    color = colors.glassRow,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.30f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 11.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = artifact.taskTitle,
                                                color = colors.inkPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (artifact.summary.isNotBlank()) {
                                                Text(
                                                    text = artifact.summary,
                                                    color = colors.inkSecondary,
                                                    fontSize = 11.sp,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }

                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Surface(
                                                color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.20f else 0.14f),
                                                shape = RoundedCornerShape(8.dp),
                                                border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.50f)),
                                                modifier = Modifier
                                                    .tactilePressScale()
                                                    .clickable { onPlayArtifact(artifact) }
                                            ) {
                                                Text(
                                                    text = "▶ Play",
                                                    color = colors.accentEmerald,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                                )
                                            }
                                            Surface(
                                                color = colors.glassInput,
                                                shape = RoundedCornerShape(8.dp),
                                                border = BorderStroke(1.dp, colors.borderSubtle),
                                                modifier = Modifier
                                                    .tactilePressScale()
                                                    .clickable { onEditArtifact(artifact) }
                                            ) {
                                                Text(
                                                    text = "✎ Edit",
                                                    color = colors.inkPrimary,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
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
        }
    }

    // --- DIALOG: ADD EDITORIAL BEAT (PILLAR) ---
    if (showAddPillarDialog) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        var hints by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddPillarDialog = false },
            title = { Text("Add Editorial Beat") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Beat Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it },
                        label = { Text("Focus / Angle (optional)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = hints,
                        onValueChange = { hints = it },
                        label = { Text("Source Hints (comma-separated, e.g. site:arxiv.org)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        val parsedHints = hints.split(",").map { it.trim() }.filter { it.isNotBlank() }
                        repository.upsertOdysseusPillar(
                            OdysseusPillar(
                                id = "pil_${UUID.randomUUID().toString().take(8)}",
                                name = name.trim(),
                                description = desc.trim(),
                                sourceHints = parsedHints
                            )
                        )
                        showAddPillarDialog = false
                    }
                ) { Text("Save Beat") }
            },
            dismissButton = {
                TextButton(onClick = { showAddPillarDialog = false }) { Text("Cancel") }
            }
        )
    }

    // --- DIALOG: ADD OR EDIT PROJECT ---
    val activeProjectTarget = editingProject ?: if (showNewProjectDialog) {
        OdysseusProject(id = "proj_${UUID.randomUUID().toString().take(8)}", title = "")
    } else null

    if (activeProjectTarget != null) {
        val isNew = editingProject == null
        var title by remember(activeProjectTarget.id) { mutableStateOf(activeProjectTarget.title) }
        var milestone by remember(activeProjectTarget.id) { mutableStateOf(activeProjectTarget.nextMilestone) }
        var notes by remember(activeProjectTarget.id) { mutableStateOf(activeProjectTarget.notes) }
        var status by remember(activeProjectTarget.id) { mutableStateOf(activeProjectTarget.status) }

        AlertDialog(
            onDismissRequest = {
                editingProject = null
                showNewProjectDialog = false
            },
            title = { Text(if (isNew) "New Active Project" else "Edit Project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Project Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = milestone,
                        onValueChange = { milestone = it },
                        label = { Text("Next Milestone") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Notes") },
                        minLines = 2,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("ACTIVE", "PAUSED", "DONE").forEach { st ->
                            val selected = status.equals(st, ignoreCase = true)
                            Surface(
                                color = if (selected) colors.activePillBg else colors.glassRow,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, if (selected) colors.activePillBg else colors.borderSubtle),
                                modifier = Modifier.clickable { status = st }
                            ) {
                                Text(
                                    text = st,
                                    color = if (selected) colors.activePillInk else colors.inkPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank(),
                    onClick = {
                        repository.upsertOdysseusProject(
                            activeProjectTarget.copy(
                                title = title.trim(),
                                nextMilestone = milestone.trim(),
                                notes = notes.trim(),
                                status = status
                            )
                        )
                        editingProject = null
                        showNewProjectDialog = false
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!isNew) {
                        TextButton(
                            onClick = {
                                repository.deleteOdysseusProject(activeProjectTarget.id)
                                editingProject = null
                            }
                        ) { Text("Delete") }
                    }
                    TextButton(
                        onClick = {
                            editingProject = null
                            showNewProjectDialog = false
                        }
                    ) { Text("Cancel") }
                }
            }
        )
    }
}

private val STARTER_COLOR_WHEEL_HTML = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, user-scalable=no" />
<title>Color Picker Wheel</title>
<style>
  * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
  body {
    margin: 0; padding: 20px 16px; min-height: 100vh;
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
    background: #0b1120; color: #f8fafc;
    display: flex; flex-direction: column; align-items: center; gap: 18px;
  }
  .wheel-wrap { position: relative; width: 256px; height: 256px; touch-action: none; }
  canvas { border-radius: 50%; display: block; box-shadow: 0 12px 32px rgba(0,0,0,0.45); }
  .thumb {
    position: absolute; width: 22px; height: 22px; border-radius: 50%;
    border: 3px solid #fff; box-shadow: 0 2px 8px rgba(0,0,0,0.65);
    transform: translate(-50%, -50%); pointer-events: none;
  }
  .card {
    width: 100%; max-width: 340px; background: #1e293b;
    border: 1px solid rgba(148,163,184,0.22); border-radius: 16px; padding: 14px;
    display: flex; flex-direction: column; gap: 12px;
  }
  .swatch-row { display: flex; align-items: center; gap: 12px; }
  .swatch { width: 52px; height: 52px; border-radius: 12px; border: 1px solid rgba(255,255,255,0.25); }
  .hex { font-size: 20px; font-weight: 800; letter-spacing: 0.5px; }
  .sub { font-size: 12px; color: #94a3b8; margin-top: 2px; }
  .slider-row { display: flex; align-items: center; gap: 10px; font-size: 12px; color: #cbd5e1; }
  input[type=range] { flex: 1; accent-color: #38bdf8; }
  .palette { display: flex; gap: 8px; }
  .chip { flex: 1; height: 32px; border-radius: 8px; border: 1px solid rgba(255,255,255,0.18); cursor: pointer; }
</style>
</head>
<body>
  <div class="wheel-wrap" id="wrap">
    <canvas id="wheel" width="256" height="256"></canvas>
    <div class="thumb" id="thumb"></div>
  </div>
  <div class="card">
    <div class="swatch-row">
      <div class="swatch" id="swatch"></div>
      <div>
        <div class="hex" id="hexVal">#38BDF8</div>
        <div class="sub" id="rgbVal">RGB(56, 189, 248) • HSL(199°, 93%, 60%)</div>
      </div>
    </div>
    <div class="slider-row">
      <span>Lightness</span>
      <input type="range" id="lightness" min="15" max="85" value="55" />
      <span id="lVal">55%</span>
    </div>
    <div class="palette" id="palette"></div>
  </div>
<script>
  const canvas = document.getElementById('wheel');
  const ctx = canvas.getContext('2d');
  const thumb = document.getElementById('thumb');
  const swatch = document.getElementById('swatch');
  const hexEl = document.getElementById('hexVal');
  const rgbEl = document.getElementById('rgbVal');
  const lSlider = document.getElementById('lightness');
  const lVal = document.getElementById('lVal');
  const paletteEl = document.getElementById('palette');
  const r = canvas.width / 2;
  let hue = 199, sat = 85, light = 55;

  function drawWheel() {
    const img = ctx.createImageData(canvas.width, canvas.height);
    for (let y = 0; y < canvas.height; y++) {
      for (let x = 0; x < canvas.width; x++) {
        const dx = x - r, dy = y - r;
        const dist = Math.sqrt(dx * dx + dy * dy);
        if (dist <= r) {
          const angle = (Math.atan2(dy, dx) * 180 / Math.PI + 360) % 360;
          const s = (dist / r) * 100;
          const [rr, gg, bb] = hslToRgb(angle, s, light);
          const idx = (y * canvas.width + x) * 4;
          img.data[idx] = rr; img.data[idx + 1] = gg; img.data[idx + 2] = bb; img.data[idx + 3] = 255;
        }
      }
    }
    ctx.putImageData(img, 0, 0);
  }

  function hslToRgb(h, s, l) {
    s /= 100; l /= 100;
    const k = n => (n + h / 30) % 12;
    const a = s * Math.min(l, 1 - l);
    const f = n => l - a * Math.max(-1, Math.min(k(n) - 3, Math.min(9 - k(n), 1)));
    return [Math.round(255 * f(0)), Math.round(255 * f(8)), Math.round(255 * f(4))];
  }

  function rgbToHex(r, g, b) {
    return '#' + [r, g, b].map(v => v.toString(16).padStart(2, '0')).join('').toUpperCase();
  }

  function updateUI() {
    const [rr, gg, bb] = hslToRgb(hue, sat, light);
    const hex = rgbToHex(rr, gg, bb);
    swatch.style.background = hex;
    hexEl.textContent = hex;
    rgbEl.textContent = 'RGB(' + rr + ', ' + gg + ', ' + bb + ') • HSL(' + Math.round(hue) + '°, ' + Math.round(sat) + '%, ' + light + '%)';
    lVal.textContent = light + '%';
    const rad = hue * Math.PI / 180;
    const dist = (sat / 100) * r;
    thumb.style.left = (r + Math.cos(rad) * dist) + 'px';
    thumb.style.top = (r + Math.sin(rad) * dist) + 'px';
    thumb.style.background = hex;
    paletteEl.innerHTML = '';
    [0, 30, 180, 210].forEach(offset => {
      const h2 = (hue + offset) % 360;
      const [cr, cg, cb] = hslToRgb(h2, sat, light);
      const chip = document.createElement('div');
      chip.className = 'chip';
      chip.style.background = rgbToHex(cr, cg, cb);
      chip.onclick = () => { hue = h2; updateUI(); };
      paletteEl.appendChild(chip);
    });
  }

  function pickAt(clientX, clientY) {
    const rect = canvas.getBoundingClientRect();
    const dx = (clientX - rect.left) - r;
    const dy = (clientY - rect.top) - r;
    const dist = Math.min(r, Math.sqrt(dx * dx + dy * dy));
    hue = (Math.atan2(dy, dx) * 180 / Math.PI + 360) % 360;
    sat = (dist / r) * 100;
    updateUI();
  }

  let dragging = false;
  const wrap = document.getElementById('wrap');
  wrap.addEventListener('pointerdown', e => { dragging = true; wrap.setPointerCapture(e.pointerId); pickAt(e.clientX, e.clientY); });
  wrap.addEventListener('pointermove', e => { if (dragging) pickAt(e.clientX, e.clientY); });
  wrap.addEventListener('pointerup', () => { dragging = false; });
  lSlider.addEventListener('input', e => { light = parseInt(e.target.value, 10); drawWheel(); updateUI(); });

  drawWheel();
  updateUI();
</script>
</body>
</html>
""".trimIndent()

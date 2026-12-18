package com.example.mark2.ui.dashboard

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.PrepArtifact
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.synapse.SearchResult
import com.example.mark2.data.synapse.SynapseDatabase
import com.example.mark2.data.synapse.VectorSearch
import com.example.mark2.domain.MarkStation
import com.example.mark2.llm.LlmEngine
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkColors
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.markGlass
import com.example.mark2.ui.theme.tactilePressScale
import com.example.mark2.ui.vault.VaultGlyphs.drawHubStarGlyph
import com.example.mark2.ui.vault.VaultGlyphs.drawNoteWaypointGlyph
import com.example.mark2.ui.vault.VaultGlyphs.drawOrbitSatelliteGlyph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private enum class NoteOpenOrigin {
    SKY_GRAPH,
    FILES_VIEW,
    EXTERNAL_PANE
}

private val VAULT_ROOT_VISIBLE_EXTENSIONS = setOf("md", "json", "txt", "jsonl")
private val VAULT_SUBFOLDER_VISIBLE_EXTENSIONS = setOf("md", "json", "txt", "jsonl", "html", "htm")

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun BrainVaultUI(
    context: Context,
    repository: VaultRepository,
    onLaunchArtifact: (PrepArtifact) -> Unit,
    onEditArtifact: (PrepArtifact) -> Unit,
    onDismiss: () -> Unit,
    onOpenStationChat: (MarkStation) -> Unit = {},
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    isActive: Boolean = true,
    initialFile: File? = null,
    initialTab: String = "Nodes",
    onHorizonDragDelta: (Float) -> Unit = {},
    onHorizonDragEnd: (Float) -> Unit = {}
) {
    val colors = LocalMarkColors.current
    var selectedTab by remember(initialFile, initialTab) {
        mutableStateOf(if (initialFile != null) "Folders" else initialTab)
    }
    var activeEditorFile by remember(initialFile) { mutableStateOf(initialFile) }
    var noteOrigin by remember(initialFile) {
        mutableStateOf(if (initialFile != null) NoteOpenOrigin.EXTERNAL_PANE else NoteOpenOrigin.FILES_VIEW)
    }
    var fileNavStack by remember(initialFile) { mutableStateOf<List<File>>(emptyList()) }
    val recentMutations by repository.recentMutations.collectAsState()
    val tabs = listOf("Folders", "Nodes", "Artifacts")

    fun openNoteFromOrigin(file: File, origin: NoteOpenOrigin) {
        noteOrigin = origin
        fileNavStack = emptyList()
        activeEditorFile = file
        selectedTab = "Folders"
    }

    fun openWikiLinkNote(linkedFile: File) {
        activeEditorFile?.let { current ->
            fileNavStack = fileNavStack + current
        }
        activeEditorFile = linkedFile
    }

    fun handleNoteBack() {
        if (fileNavStack.isNotEmpty()) {
            val previous = fileNavStack.last()
            fileNavStack = fileNavStack.dropLast(1)
            activeEditorFile = previous
            return
        }
        when (noteOrigin) {
            NoteOpenOrigin.SKY_GRAPH -> {
                activeEditorFile = null
                selectedTab = "Nodes"
            }
            NoteOpenOrigin.FILES_VIEW -> {
                activeEditorFile = null
            }
            NoteOpenOrigin.EXTERNAL_PANE -> {
                activeEditorFile = null
                onDismiss()
            }
        }
    }

    BackHandler(enabled = activeEditorFile != null) {
        handleNoteBack()
    }

    // Transparent root over the shared sky backdrop (no opaque black cover)
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Frosted Top Toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .markBlur(
                        tintColor = colors.drawerBg,
                        blurRadiusDp = 22.dp,
                        tintAlpha = if (colors.isDark) 0.54f else 0.74f,
                        cornerRadius = 0.dp
                    )
                    .padding(start = 12.dp, end = 60.dp, top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                ) {
                    tabs.forEach { tab ->
                        val isSelected = selectedTab == tab
                        Surface(
                            color = if (isSelected) colors.activePillBg else colors.inactivePillBg,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) colors.activePillBg else colors.borderSubtle
                            ),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable {
                                    if (tab != "Folders") {
                                        activeEditorFile = null
                                        fileNavStack = emptyList()
                                    }
                                    selectedTab = tab
                                }
                        ) {
                            Text(
                                text = when (tab) {
                                    "Folders" -> "📁 Files"
                                    "Nodes" -> "✦ Sky Graph"
                                    else -> "📦 Artifacts"
                                },
                                color = if (isSelected) colors.activePillInk else colors.inactivePillInk,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                Surface(
                    color = colors.inactivePillBg,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.borderStrong),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { onDismiss() }
                ) {
                    Text(
                        text = "⌄ Return",
                        color = colors.inkPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Crossfade(targetState = selectedTab, label = "vault_tab_anim") { tab ->
                    when (tab) {
                        "Folders" -> FoldersView(
                            repository = repository,
                            selectedFile = activeEditorFile,
                            recentMutations = recentMutations,
                            onSelectFile = { file ->
                                if (file != null) {
                                    openNoteFromOrigin(file, NoteOpenOrigin.FILES_VIEW)
                                } else {
                                    handleNoteBack()
                                }
                            },
                            onBackFromEditor = { handleNoteBack() },
                            onOpenWikiLink = { linked -> openWikiLinkNote(linked) }
                        )
                        "Nodes" -> NodesView(
                            context = context,
                            repository = repository,
                            isActive = isActive,
                            recentMutations = recentMutations,
                            initialFocusFile = activeEditorFile,
                            onOpenFile = { file ->
                                openNoteFromOrigin(file, NoteOpenOrigin.SKY_GRAPH)
                            }
                        )
                        "Artifacts" -> ArtifactsView(
                            repository = repository,
                            onLaunchArtifact = onLaunchArtifact,
                            onEditArtifact = onEditArtifact,
                            sharedTransitionScope = sharedTransitionScope,
                            animatedVisibilityScope = animatedVisibilityScope
                        )
                    }
                }
            }

            // Subtle Horizon Swipe-Up Handle to tilt head back down to Workspaces
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                colors.drawerBg.copy(alpha = if (colors.isDark) 0.56f else 0.72f)
                            )
                        )
                    )
                    .pointerInput(Unit) {
                        var lastDelta = 0f
                        detectVerticalDragGestures(
                            onDragStart = { lastDelta = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                lastDelta = dragAmount
                                onHorizonDragDelta(dragAmount)
                            },
                            onDragEnd = { onHorizonDragEnd(lastDelta) },
                            onDragCancel = { onHorizonDragEnd(lastDelta) }
                        )
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onDismiss() }
                    .padding(top = 6.dp, bottom = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(3.5.dp)
                            .clip(RoundedCornerShape(50))
                            .background(colors.inkMuted.copy(alpha = 0.55f))
                    )
                    Text(
                        text = "⌃ Swipe up to Workspaces",
                        color = colors.inkMuted,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.4.sp
                    )
                }
            }
        }
    }
}

@Composable
fun FoldersView(
    repository: VaultRepository,
    selectedFile: File?,
    recentMutations: Map<String, Long> = emptyMap(),
    onSelectFile: (File?) -> Unit,
    onBackFromEditor: () -> Unit = { onSelectFile(null) },
    onOpenWikiLink: (File) -> Unit = { onSelectFile(it) }
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val syncConflicts by repository.syncConflicts.collectAsState()
    val memoryConflicts by repository.memoryConflicts.collectAsState()
    var hygieneRefreshNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(recentMutations, hygieneRefreshNonce) {
        withContext(Dispatchers.IO) { repository.refreshSyncConflicts() }
    }

    AnimatedContent(
        targetState = selectedFile,
        transitionSpec = {
            if (targetState != null) {
                (slideInHorizontally(tween(MarkMotionTokens.ENTER_MS)) { fullWidth -> fullWidth } + fadeIn(tween(180)))
                    .togetherWith(slideOutHorizontally(tween(MarkMotionTokens.EXIT_MS)) { fullWidth -> -fullWidth / 2 } + fadeOut(tween(140)))
            } else {
                (slideInHorizontally(tween(MarkMotionTokens.ENTER_MS)) { fullWidth -> -fullWidth / 2 } + fadeIn(tween(180)))
                    .togetherWith(slideOutHorizontally(tween(MarkMotionTokens.EXIT_MS)) { fullWidth -> fullWidth } + fadeOut(tween(140)))
            }
        },
        label = "obsidian_folder_editor_push"
    ) { activeFile ->
        if (activeFile != null) {
            ObsidianMarkdownEditorView(
                file = activeFile,
                onBackToSidebar = onBackFromEditor,
                onOpenWikiLink = onOpenWikiLink
            )
        } else {
            val anchorNames = remember {
                setOf("mark_soul.md", "preferences.md", "user_information.md")
            }
            var rootAllFiles by remember { mutableStateOf<List<File>>(emptyList()) }
            var folders by remember { mutableStateOf<List<File>>(emptyList()) }
            LaunchedEffect(recentMutations, hygieneRefreshNonce) {
                val (loadedFiles, loadedFolders) = withContext(Dispatchers.IO) {
                    val rootEntries = MarkConfig.VAULT_ROOT.listFiles().orEmpty()
                    val visibleFiles = rootEntries
                        .filter { f ->
                            f.isFile &&
                                !f.name.startsWith(".") &&
                                f.extension.lowercase(Locale.US) in VAULT_ROOT_VISIBLE_EXTENSIONS
                        }
                        .sortedWith(
                            compareByDescending<File> { it.name.lowercase(Locale.US) in anchorNames }
                                .thenBy { it.name.lowercase(Locale.US) }
                        )
                    val visibleFolders = rootEntries
                        .filter { it.isDirectory && !it.name.startsWith(".") }
                        .sortedBy { it.name.lowercase(Locale.US) }
                    visibleFiles to visibleFolders
                }
                rootAllFiles = loadedFiles
                folders = loadedFolders
            }
            val rootCoreMarkdownFiles = remember(rootAllFiles) {
                rootAllFiles.filter { it.extension.equals("md", ignoreCase = true) }
            }
            val rootTelemetryFiles = remember(rootAllFiles) {
                rootAllFiles.filterNot { it.extension.equals("md", ignoreCase = true) }
            }
            var rootCoreExpanded by remember { mutableStateOf(true) }
            var rootTelemetryExpanded by remember { mutableStateOf(false) }

            var showQuickNoteDialog by remember { mutableStateOf(false) }

            if (showQuickNoteDialog) {
                var qTitle by remember { mutableStateOf("") }
                var qBody by remember { mutableStateOf("") }
                AlertDialog(
                    onDismissRequest = { showQuickNoteDialog = false },
                    containerColor = colors.modalBg,
                    titleContentColor = colors.inkPrimary,
                    textContentColor = colors.inkSecondary,
                    title = { Text("Quick Note · 1-Tap Folder", fontWeight = FontWeight.Bold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = qTitle,
                                onValueChange = { qTitle = it },
                                label = { Text("Title") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = qBody,
                                onValueChange = { qBody = it },
                                label = { Text("Body") },
                                minLines = 3,
                                maxLines = 6,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "1-TAP SAVE TO STAR FOLDER",
                                color = colors.inkMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.sp
                            )
                            MarkConfig.NOTE_CAPTURE_FOLDERS.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    pair.forEach { folder ->
                                        Surface(
                                            color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.55f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .tactilePressScale()
                                                .clickable {
                                                    val cleanTitle = qTitle.trim()
                                                    val cleanBody = qBody.trim()
                                                    val ok = repository.saveCapture(
                                                        content = cleanBody.ifBlank { cleanTitle.ifBlank { "# Untitled Note\n" } },
                                                        subfolder = folder,
                                                        title = cleanTitle
                                                    )
                                                    if (ok) {
                                                        repository.recordFileMutation("$folder/${cleanTitle.ifBlank { "note" }}.md")
                                                        hygieneRefreshNonce++
                                                        Toast.makeText(
                                                            context,
                                                            "Saved to ${quickNoteFolderLabel(folder)}",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                        showQuickNoteDialog = false
                                                    }
                                                }
                                        ) {
                                            Text(
                                                text = quickNoteFolderLabel(folder),
                                                color = colors.accentCyan,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                val untitled = File(
                                    MarkConfig.VAULT_ROOT,
                                    "00_Inbox/Untitled_${System.currentTimeMillis() / 1000}.md"
                                )
                                untitled.parentFile?.mkdirs()
                                untitled.writeText("# Untitled Note\n\n")
                                showQuickNoteDialog = false
                                onSelectFile(untitled)
                            }
                        ) { Text("Blank in Inbox") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showQuickNoteDialog = false }) {
                            Text("Cancel", color = colors.inkMuted)
                        }
                    }
                )
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.drawerBg.copy(alpha = if (colors.isDark) 0.78f else 0.84f))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "VAULT EXPLORER",
                                color = colors.inkMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.sp
                            )
                            if (syncConflicts.isNotEmpty()) {
                                Surface(
                                    color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.22f else 0.16f),
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.7f))
                                ) {
                                    Text(
                                        text = "⚠ ${syncConflicts.size} Sync Conflict${if (syncConflicts.size == 1) "" else "s"}",
                                        color = colors.accentAmber,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                        Surface(
                            color = colors.glassCardElevated,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.borderStrong),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { showQuickNoteDialog = true }
                        ) {
                            Text(
                                text = "+ Quick Note",
                                color = colors.accentPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                // Subtle Amber Sync-Conflict Banner & Clean-Room Archive Sweep Action
                item {
                    Surface(
                        color = if (syncConflicts.isNotEmpty()) {
                            colors.accentAmber.copy(alpha = if (colors.isDark) 0.14f else 0.10f)
                        } else {
                            colors.glassCard
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (syncConflicts.isNotEmpty()) colors.accentAmber.copy(alpha = 0.65f) else colors.borderSubtle
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = if (syncConflicts.isNotEmpty()) {
                                        "${syncConflicts.size} Syncthing conflict file(s) detected"
                                    } else {
                                        "Vault Clean-Room Hygiene"
                                    },
                                    color = if (syncConflicts.isNotEmpty()) colors.accentAmber else colors.inkPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Moves legacy files & conflicts safely to 99_Archive/Legacy_Cleanup/",
                                    color = colors.inkMuted,
                                    fontSize = 10.sp
                                )
                            }
                            Surface(
                                color = if (syncConflicts.isNotEmpty()) colors.accentAmber else colors.glassCardElevated,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, if (syncConflicts.isNotEmpty()) colors.accentAmber else colors.borderStrong),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable {
                                        val msg = repository.runVaultHygieneSweep()
                                        hygieneRefreshNonce++
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }
                            ) {
                                Text(
                                    text = "Archive Legacy & Sync Conflicts",
                                    color = if (syncConflicts.isNotEmpty()) colors.heroInk else colors.inkPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                // GuardMem Risk-Gated Conflict Review Rows (only shown when high-risk conflicts exist)
                if (memoryConflicts.isNotEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.accentAmber.copy(alpha = if (colors.isDark) 0.14f else 0.10f))
                                .border(1.dp, colors.accentAmber.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "GUARDMEM MEMORY CONFLICTS (${memoryConflicts.size})",
                                color = colors.accentAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.8.sp
                            )
                            memoryConflicts.forEach { conflict ->
                                Surface(
                                    color = colors.glassCard,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(9.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(
                                            text = "${conflict.targetFile} • sim ${String.format(Locale.US, "%.2f", conflict.similarity)}",
                                            color = colors.inkMuted,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "Existing: ${conflict.existingText}",
                                            color = colors.inkSecondary,
                                            fontSize = 11.sp
                                        )
                                        Text(
                                            text = "Proposed: ${conflict.proposedText}",
                                            color = colors.inkPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(
                                                color = colors.accentEmerald,
                                                shape = RoundedCornerShape(7.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .tactilePressScale()
                                                    .clickable {
                                                        repository.resolveMemoryConflict(conflict.id, keepNew = true)
                                                        Toast.makeText(context, "Applied new entry to ${conflict.targetFile}", Toast.LENGTH_SHORT).show()
                                                    }
                                            ) {
                                                Text(
                                                    text = "Keep New",
                                                    color = colors.heroInk,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                    modifier = Modifier.padding(vertical = 6.dp)
                                                )
                                            }
                                            Surface(
                                                color = colors.glassRow,
                                                shape = RoundedCornerShape(7.dp),
                                                border = BorderStroke(1.dp, colors.borderStrong),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .tactilePressScale()
                                                    .clickable {
                                                        repository.resolveMemoryConflict(conflict.id, keepNew = false)
                                                        Toast.makeText(context, "Kept existing memory", Toast.LENGTH_SHORT).show()
                                                    }
                                            ) {
                                                Text(
                                                    text = "Keep Existing",
                                                    color = colors.inkPrimary,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                    modifier = Modifier.padding(vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Top "Core & Operational (.md)" group directly in VAULT_ROOT
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.glassCard)
                            .border(1.dp, colors.borderSubtle, RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { rootCoreExpanded = !rootCoreExpanded }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (rootCoreExpanded) "▾" else "▸",
                                    color = colors.inkMuted,
                                    fontSize = 13.sp,
                                    modifier = Modifier.width(14.dp)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(colors.accentAmber)
                                )
                                Text(
                                    text = "Core & Operational (.md)",
                                    color = colors.inkPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "${rootCoreMarkdownFiles.size}",
                                color = colors.inkMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        AnimatedVisibility(visible = rootCoreExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp, end = 8.dp, bottom = 6.dp)
                            ) {
                                if (rootCoreMarkdownFiles.isEmpty()) {
                                    Text(
                                        text = "No root markdown files found",
                                        color = colors.inkMuted,
                                        fontSize = 11.sp,
                                        fontStyle = FontStyle.Italic,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                } else {
                                    rootCoreMarkdownFiles.forEach { file ->
                                        FileRow(
                                            file = file,
                                            isAnchor = file.name.lowercase(Locale.US) in anchorNames,
                                            recentMutations = recentMutations
                                        ) { onSelectFile(file) }
                                    }
                                }
                            }
                        }

                        // Collapsible System Telemetry (.json) subgroup
                        if (rootTelemetryFiles.isNotEmpty()) {
                            HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { rootTelemetryExpanded = !rootTelemetryExpanded }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = if (rootTelemetryExpanded) "▾" else "▸",
                                        color = colors.inkMuted,
                                        fontSize = 12.sp,
                                        modifier = Modifier.width(14.dp)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(colors.accentCyan.copy(alpha = 0.8f))
                                    )
                                    Text(
                                        text = "System Telemetry (.json)",
                                        color = colors.inkSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    text = "${rootTelemetryFiles.size}",
                                    color = colors.inkMuted,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            AnimatedVisibility(visible = rootTelemetryExpanded) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 10.dp, end = 8.dp, bottom = 6.dp)
                                ) {
                                    rootTelemetryFiles.forEach { file ->
                                        FileRow(
                                            file = file,
                                            isAnchor = false,
                                            recentMutations = recentMutations
                                        ) { onSelectFile(file) }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "FOLDERS (${folders.size})",
                        color = colors.inkMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                }

                items(folders, key = { it.absolutePath }) { folder ->
                    FolderRow(
                        folder = folder,
                        depth = 0,
                        recentMutations = recentMutations,
                        onFileSelected = { onSelectFile(it) }
                    )
                }
            }
        }
    }
}

@Composable
fun FolderRow(
    folder: File,
    depth: Int = 0,
    recentMutations: Map<String, Long> = emptyMap(),
    onFileSelected: (File) -> Unit
) {
    val colors = LocalMarkColors.current
    var expanded by remember { mutableStateOf(false) }
    val folderColor = remember(folder.name, colors.isDark) {
        folderStarColor(folder.name, colors.isDark)
    }

    var directSubfolders by remember(folder) { mutableStateOf<List<File>>(emptyList()) }
    var directFiles by remember(folder) { mutableStateOf<List<File>>(emptyList()) }
    var recursiveFileCount by remember(folder) { mutableIntStateOf(0) }

    LaunchedEffect(folder, recentMutations) {
        val (loadedDirs, loadedFiles, loadedCount) = withContext(Dispatchers.IO) {
            val entries = folder.listFiles().orEmpty()
            val dirs = entries
                .filter { it.isDirectory && !it.name.startsWith(".") }
                .sortedBy { it.name.lowercase(Locale.US) }
            val files = entries
                .filter { f ->
                    f.isFile &&
                        !f.name.startsWith(".") &&
                        f.extension.lowercase(Locale.US) in VAULT_SUBFOLDER_VISIBLE_EXTENSIONS
                }
                .sortedBy { it.name.lowercase(Locale.US) }
            val count = folder.walkTopDown()
                .onEnter { !it.name.startsWith(".") }
                .count { f ->
                    f.isFile &&
                        !f.name.startsWith(".") &&
                        f.extension.lowercase(Locale.US) in VAULT_SUBFOLDER_VISIBLE_EXTENSIONS
                }
            Triple(dirs, files, count)
        }
        directSubfolders = loadedDirs
        directFiles = loadedFiles
        recursiveFileCount = loadedCount
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (expanded && depth == 0) colors.glassCard else Color.Transparent)
            .border(
                width = if (expanded && depth == 0) 1.dp else 0.dp,
                color = if (expanded && depth == 0) colors.borderSubtle else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (expanded) "▾" else "▸",
                    color = colors.inkMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.width(14.dp)
                )
                Box(
                    modifier = Modifier
                        .size(if (depth == 0) 8.dp else 6.dp)
                        .clip(CircleShape)
                        .background(folderColor)
                )
                Text(
                    text = folder.name,
                    color = colors.inkPrimary,
                    fontSize = if (depth == 0) 13.sp else 12.5.sp,
                    fontWeight = if (depth == 0) FontWeight.SemiBold else FontWeight.Medium
                )
            }
            Text(
                text = "$recursiveFileCount",
                color = colors.inkMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 6.dp, bottom = 6.dp)
                    .border(width = 1.dp, color = colors.borderSubtle, shape = RoundedCornerShape(8.dp))
                    .padding(vertical = 2.dp)
            ) {
                if (directSubfolders.isEmpty() && directFiles.isEmpty()) {
                    Text(
                        text = "Empty folder",
                        color = colors.inkMuted,
                        fontSize = 11.sp,
                        fontStyle = FontStyle.Italic,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                } else {
                    directSubfolders.forEach { sub ->
                        FolderRow(
                            folder = sub,
                            depth = depth + 1,
                            recentMutations = recentMutations,
                            onFileSelected = onFileSelected
                        )
                    }
                    directFiles.forEach { file ->
                        FileRow(file, recentMutations = recentMutations) { onFileSelected(file) }
                    }
                }
            }
        }
    }
}

@Composable
fun FileRow(
    file: File,
    isAnchor: Boolean = false,
    recentMutations: Map<String, Long> = emptyMap(),
    onClick: () -> Unit
) {
    val colors = LocalMarkColors.current
    val now = System.currentTimeMillis()
    val ext = file.extension.lowercase(Locale.US)
    val isTwinkling = recentMutations.entries.any { (k, ts) ->
        (now - ts < 30 * 60_000L) && (k.equals(file.name, true) || file.absolutePath.endsWith(k, true))
    } || (now - file.lastModified() < 15 * 60_000L)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = when {
                    isTwinkling -> "✦"
                    isAnchor -> "◈"
                    ext == "json" || ext == "jsonl" -> "{}"
                    ext == "html" || ext == "htm" -> "<>"
                    else -> "≡"
                },
                color = when {
                    isTwinkling -> colors.accentPrimary
                    isAnchor -> colors.accentAmber
                    ext == "json" || ext == "jsonl" -> colors.accentEmerald
                    ext == "html" || ext == "htm" -> colors.accentCyan
                    else -> colors.inkMuted
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = file.nameWithoutExtension,
                color = when {
                    isTwinkling -> colors.accentPrimary
                    isAnchor -> colors.inkPrimary
                    else -> colors.inkSecondary
                },
                fontSize = 13.sp,
                fontWeight = if (isAnchor || isTwinkling) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = ".$ext",
            color = colors.inkMuted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
fun ObsidianMarkdownEditorView(
    file: File,
    onBackToSidebar: () -> Unit,
    onOpenWikiLink: (File) -> Unit
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current

    var rawText by remember(file.absolutePath) {
        mutableStateOf(if (file.exists()) runCatching { file.readText() }.getOrDefault("") else "")
    }
    var activeLineIdx by remember(file.absolutePath) { mutableIntStateOf(-1) }
    var isRawSourceMode by remember(file.absolutePath) {
        mutableStateOf(
            file.extension.lowercase(Locale.US) in setOf("json", "jsonl", "html", "htm", "txt")
        )
    }
    var showActionMenu by remember { mutableStateOf(false) }
    var exportStatusBanner by remember { mutableStateOf<String?>(null) }
    var activePrintWebView by remember { mutableStateOf<WebView?>(null) }

    val saveAsMime = if (file.extension.equals("json", ignoreCase = true)) "application/json" else "text/markdown"
    val saveAsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(saveAsMime)
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(rawText.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                exportStatusBanner = "Saved copy of ${file.name}"
                Toast.makeText(context, "Saved copy of ${file.name}", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "Save failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(exportStatusBanner) {
        if (exportStatusBanner != null) {
            delay(2600L)
            exportStatusBanner = null
        }
    }

    fun launchNativeShare() {
        runCatching {
            val exportDir = File(context.cacheDir, "shared_exports").apply { mkdirs() }
            val exportFile = File(exportDir, file.name)
            exportFile.writeText(rawText)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                exportFile
            )
            val mime = if (file.extension.equals("json", ignoreCase = true)) "application/json" else "text/plain"
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(sendIntent, "Share ${file.name}"))
        }.onFailure { err ->
            Toast.makeText(context, "Share failed: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchNativePrint() {
        runCatching {
            val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            if (printManager == null) {
                Toast.makeText(context, "Print service unavailable", Toast.LENGTH_SHORT).show()
                return
            }
            val html = buildPrintableHtml(
                title = file.nameWithoutExtension,
                content = rawText,
                isJson = file.extension.equals("json", ignoreCase = true)
            )
            val webView = WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
            }
            activePrintWebView = webView
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    val jobName = "Mark - ${file.nameWithoutExtension}"
                    val adapter = view.createPrintDocumentAdapter(jobName)
                    printManager.print(jobName, adapter, PrintAttributes.Builder().build())
                    activePrintWebView = null
                }
            }
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        }.onFailure { err ->
            activePrintWebView = null
            Toast.makeText(context, "Print failed: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    val lines = remember(rawText) { rawText.lines() }

    fun updateLine(index: Int, newLineContent: String) {
        val mutable = lines.toMutableList()
        if (index in mutable.indices) {
            if (newLineContent.contains("\n")) {
                val split = newLineContent.split("\n")
                mutable[index] = split.first()
                mutable.addAll(index + 1, split.drop(1))
                activeLineIdx = index + 1
            } else {
                mutable[index] = newLineContent
            }
            rawText = mutable.joinToString("\n")
            runCatching { file.writeText(rawText) }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.modalBg.copy(alpha = if (colors.isDark) 0.90f else 0.94f))
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Editor Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.drawerBg.copy(alpha = if (colors.isDark) 0.88f else 0.92f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = colors.glassCardElevated,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { onBackToSidebar() }
                    ) {
                        Text(
                            text = "← Back",
                            color = colors.accentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                    Text(
                        text = "${file.parentFile?.name ?: "Vault"} / ${file.name}",
                        color = colors.inkPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = if (isRawSourceMode) colors.accentViolet.copy(alpha = 0.18f) else colors.glassCardElevated,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (isRawSourceMode) colors.accentViolet else colors.borderSubtle),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable {
                                activeLineIdx = -1
                                isRawSourceMode = !isRawSourceMode
                            }
                    ) {
                        Text(
                            text = if (isRawSourceMode) "</> Source" else "👁 Preview",
                            color = if (isRawSourceMode) colors.accentViolet else colors.inkSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }

                    Surface(
                        color = if (showActionMenu) colors.activePillBg else colors.glassCardElevated,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (showActionMenu) colors.activePillBg else colors.borderStrong),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { showActionMenu = !showActionMenu }
                    ) {
                        Text(
                            text = "⋮",
                            color = if (showActionMenu) colors.activePillInk else colors.inkPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

            AnimatedVisibility(
                visible = exportStatusBanner != null,
                enter = fadeIn(tween(MarkMotionTokens.MENU_ENTER_MS)) + expandVertically(),
                exit = fadeOut(tween(MarkMotionTokens.MENU_EXIT_MS)) + shrinkVertically()
            ) {
                Surface(
                    color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.20f else 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "✓ ${exportStatusBanner.orEmpty()}",
                        color = colors.accentEmerald,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
            }

            if (isRawSourceMode) {
                BasicTextField(
                    value = rawText,
                    onValueChange = {
                        rawText = it
                        runCatching { file.writeText(it) }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    textStyle = TextStyle(
                        color = colors.inkPrimary,
                        fontSize = 14.sp,
                        lineHeight = 22.sp,
                        fontFamily = if (file.extension.equals("json", ignoreCase = true)) FontFamily.Monospace else FontFamily.Default
                    ),
                    cursorBrush = SolidColor(colors.accentPrimary)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    contentPadding = PaddingValues(top = 16.dp, bottom = 80.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(lines) { idx, line ->
                        val isEditingLine = activeLineIdx == idx
                        val trimmed = line.trimStart()

                        if (isEditingLine) {
                            BasicTextField(
                                value = line,
                                onValueChange = { updateLine(idx, it) },
                                textStyle = TextStyle(
                                    color = colors.inkPrimary,
                                    fontSize = 15.sp,
                                    lineHeight = 22.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                cursorBrush = SolidColor(colors.accentPrimary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.glassCardElevated, RoundedCornerShape(6.dp))
                                    .border(1.dp, colors.borderStrong, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { activeLineIdx = idx }
                                    .padding(vertical = 2.dp)
                            ) {
                                when {
                                    trimmed.startsWith("# ") -> Text(
                                        text = trimmed.removePrefix("# "),
                                        color = colors.inkPrimary,
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                                    )
                                    trimmed.startsWith("## ") -> Text(
                                        text = trimmed.removePrefix("## "),
                                        color = colors.accentCyan,
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                    )
                                    trimmed.startsWith("### ") -> Text(
                                        text = trimmed.removePrefix("### "),
                                        color = colors.accentViolet,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                    trimmed.startsWith("- [ ] ") || trimmed.startsWith("- [x] ") || trimmed.startsWith("- [X] ") -> {
                                        val isChecked = trimmed.startsWith("- [x]", ignoreCase = true)
                                        val itemText = trimmed.substring(6)
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Checkbox(
                                                checked = isChecked,
                                                onCheckedChange = { checked ->
                                                    val replacement = if (checked) "- [x] $itemText" else "- [ ] $itemText"
                                                    updateLine(idx, replacement)
                                                },
                                                colors = CheckboxDefaults.colors(
                                                    checkedColor = colors.accentPrimary,
                                                    uncheckedColor = colors.inkMuted
                                                ),
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Text(
                                                text = formatObsidianInlineMarkdown(itemText, colors),
                                                color = if (isChecked) colors.inkMuted else colors.inkPrimary,
                                                fontSize = 15.sp,
                                                textDecoration = if (isChecked) TextDecoration.LineThrough else TextDecoration.None
                                            )
                                        }
                                    }
                                    trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                                        val indentCount = (line.length - trimmed.length) / 2
                                        Row(
                                            modifier = Modifier.padding(start = (indentCount * 14).dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            Text("•  ", color = colors.accentPrimary, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                            ObsidianInlineText(
                                                rawLine = trimmed.substring(2),
                                                onTapEdit = { activeLineIdx = idx },
                                                onFollowWikiLink = onOpenWikiLink
                                            )
                                        }
                                    }
                                    trimmed.startsWith("> ") -> {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(colors.glassCard, RoundedCornerShape(6.dp))
                                                .padding(8.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .width(3.dp)
                                                    .height(20.dp)
                                                    .background(colors.accentPrimary)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = trimmed.removePrefix("> "),
                                                color = colors.inkSecondary,
                                                fontSize = 14.sp,
                                                fontStyle = FontStyle.Italic
                                            )
                                        }
                                    }
                                    trimmed.isEmpty() -> Spacer(modifier = Modifier.height(10.dp))
                                    else -> ObsidianInlineText(
                                        rawLine = line,
                                        onTapEdit = { activeLineIdx = idx },
                                        onFollowWikiLink = onOpenWikiLink
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.drawerBg.copy(alpha = if (colors.isDark) 0.88f else 0.92f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val targetIdx = if (activeLineIdx in lines.indices) activeLineIdx else (lines.size - 1).coerceAtLeast(0)
                val currentLine = lines.getOrElse(targetIdx) { "" }

                val actions = listOf(
                    "H1" to { updateLine(targetIdx, "# " + currentLine.removePrefix("# ").removePrefix("## ").removePrefix("### ")) },
                    "H2" to { updateLine(targetIdx, "## " + currentLine.removePrefix("# ").removePrefix("## ").removePrefix("### ")) },
                    "H3" to { updateLine(targetIdx, "### " + currentLine.removePrefix("# ").removePrefix("## ").removePrefix("### ")) },
                    "• List" to { updateLine(targetIdx, if (currentLine.startsWith("- ")) currentLine.removePrefix("- ") else "- $currentLine") },
                    "☑ Task" to { updateLine(targetIdx, if (currentLine.startsWith("- [ ] ")) currentLine.removePrefix("- [ ] ") else "- [ ] $currentLine") },
                    "**B**" to { updateLine(targetIdx, "**$currentLine**") },
                    "*I*" to { updateLine(targetIdx, "*$currentLine*") },
                    "[[Link]]" to { updateLine(targetIdx, "$currentLine [[Note]]") },
                    "+ Line" to {
                        rawText = "$rawText\n"
                        runCatching { file.writeText(rawText) }
                        activeLineIdx = lines.size
                    }
                )

                actions.forEach { (label, action) ->
                    Surface(
                        color = colors.glassCardElevated,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { action() }
                    ) {
                        Text(
                            text = label,
                            color = colors.inkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        // Transparent dismiss scrim when anchored overflow menu is open
        if (showActionMenu) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showActionMenu = false }
            )
        }

        // Anchored Top-Right Document Actions Menu (Share / Print / Save As)
        AnimatedVisibility(
            visible = showActionMenu,
            enter = MarkMotionTokens.anchoredMenuEnter(MarkMotionTokens.AnchoredMenuOriginTopRight),
            exit = MarkMotionTokens.anchoredMenuExit(MarkMotionTokens.AnchoredMenuOriginTopRight),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 48.dp, end = 12.dp)
        ) {
            Surface(
                color = colors.drawerBg.copy(alpha = if (colors.isDark) 0.96f else 0.98f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, colors.borderStrong),
                shadowElevation = 10.dp,
                modifier = Modifier.widthIn(min = 186.dp)
            ) {
                Column(modifier = Modifier.padding(vertical = 6.dp)) {
                    EditorOverflowActionRow(
                        icon = "📤",
                        title = "Share",
                        subtitle = "Send file via Android sheet",
                        onClick = {
                            showActionMenu = false
                            launchNativeShare()
                        }
                    )
                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)
                    EditorOverflowActionRow(
                        icon = "🖨️",
                        title = "Print / PDF",
                        subtitle = "Styled document or Save PDF",
                        onClick = {
                            showActionMenu = false
                            launchNativePrint()
                        }
                    )
                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)
                    EditorOverflowActionRow(
                        icon = "💾",
                        title = "Save As…",
                        subtitle = "Export copy to device",
                        onClick = {
                            showActionMenu = false
                            saveAsLauncher.launch(file.name)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorOverflowActionRow(
    icon: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val colors = LocalMarkColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(text = icon, fontSize = 15.sp)
        Column {
            Text(
                text = title,
                color = colors.inkPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                color = colors.inkMuted,
                fontSize = 10.sp
            )
        }
    }
}

private fun escapeHtml(raw: String): String = raw
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&#39;")

private fun formatInlineHtml(raw: String): String {
    var escaped = escapeHtml(raw)
    escaped = escaped.replace(Regex("`([^`]+)`")) { "<code>${it.groupValues[1]}</code>" }
    escaped = escaped.replace(Regex("\\*\\*([^*]+)\\*\\*")) { "<strong>${it.groupValues[1]}</strong>" }
    escaped = escaped.replace(Regex("\\*([^*]+)\\*")) { "<em>${it.groupValues[1]}</em>" }
    escaped = escaped.replace(Regex("\\[\\[([^\\]|]+)(?:\\|([^\\]]+))?\\]\\]")) { match ->
        val label = match.groupValues[2].ifBlank { match.groupValues[1] }
        "<span class=\"wiki\">$label</span>"
    }
    return escaped
}

private fun buildPrintableHtml(title: String, content: String, isJson: Boolean): String {
    val safeTitle = escapeHtml(title)
    val bodyHtml = if (isJson) {
        "<pre class=\"code-block\"><code>${escapeHtml(content)}</code></pre>"
    } else {
        buildString {
            var inCodeBlock = false
            var inList = false
            val codeBuffer = StringBuilder()
            fun closeList() {
                if (inList) {
                    appendLine("</ul>")
                    inList = false
                }
            }
            content.lines().forEach { line ->
                val trimmed = line.trimStart()
                if (trimmed.startsWith("```")) {
                    closeList()
                    if (!inCodeBlock) {
                        inCodeBlock = true
                        codeBuffer.clear()
                    } else {
                        inCodeBlock = false
                        appendLine("<pre class=\"code-block\"><code>${escapeHtml(codeBuffer.toString().trimEnd())}</code></pre>")
                    }
                    return@forEach
                }
                if (inCodeBlock) {
                    codeBuffer.appendLine(line)
                    return@forEach
                }
                when {
                    trimmed.startsWith("# ") -> {
                        closeList()
                        appendLine("<h1>${formatInlineHtml(trimmed.removePrefix("# "))}</h1>")
                    }
                    trimmed.startsWith("## ") -> {
                        closeList()
                        appendLine("<h2>${formatInlineHtml(trimmed.removePrefix("## "))}</h2>")
                    }
                    trimmed.startsWith("### ") -> {
                        closeList()
                        appendLine("<h3>${formatInlineHtml(trimmed.removePrefix("### "))}</h3>")
                    }
                    trimmed.startsWith("- [x] ", ignoreCase = true) -> {
                        if (!inList) {
                            appendLine("<ul class=\"checklist\">")
                            inList = true
                        }
                        appendLine("<li class=\"done\">☑ ${formatInlineHtml(trimmed.substring(6))}</li>")
                    }
                    trimmed.startsWith("- [ ] ") -> {
                        if (!inList) {
                            appendLine("<ul class=\"checklist\">")
                            inList = true
                        }
                        appendLine("<li>☐ ${formatInlineHtml(trimmed.substring(6))}</li>")
                    }
                    trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                        if (!inList) {
                            appendLine("<ul>")
                            inList = true
                        }
                        appendLine("<li>${formatInlineHtml(trimmed.substring(2))}</li>")
                    }
                    trimmed.startsWith("> ") -> {
                        closeList()
                        appendLine("<blockquote>${formatInlineHtml(trimmed.removePrefix("> "))}</blockquote>")
                    }
                    trimmed.isEmpty() -> {
                        closeList()
                    }
                    else -> {
                        closeList()
                        appendLine("<p>${formatInlineHtml(line)}</p>")
                    }
                }
            }
            if (inCodeBlock) {
                appendLine("<pre class=\"code-block\"><code>${escapeHtml(codeBuffer.toString().trimEnd())}</code></pre>")
            }
            closeList()
        }
    }

    return """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8" />
            <title>$safeTitle</title>
            <style>
                @page { margin: 18mm; }
                body {
                    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                    color: #18181b;
                    line-height: 1.55;
                    font-size: 13px;
                    margin: 0;
                }
                .doc-header {
                    border-bottom: 1.5px solid #e4e4e7;
                    padding-bottom: 8px;
                    margin-bottom: 16px;
                    font-size: 11px;
                    color: #71717a;
                    text-transform: uppercase;
                    letter-spacing: 0.08em;
                }
                h1 { font-size: 22px; margin: 14px 0 8px; color: #18181b; }
                h2 { font-size: 17px; margin: 14px 0 6px; color: #0369a1; }
                h3 { font-size: 14px; margin: 12px 0 4px; color: #6d28d9; }
                p { margin: 6px 0; }
                ul { margin: 6px 0 10px 20px; padding: 0; }
                ul.checklist { list-style: none; margin-left: 4px; }
                li { margin: 4px 0; }
                li.done { color: #71717a; text-decoration: line-through; }
                blockquote {
                    border-left: 3px solid #e05a47;
                    background: #faf6f3;
                    padding: 8px 12px;
                    margin: 8px 0;
                    color: #3f3f46;
                    font-style: italic;
                }
                code {
                    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
                    background: #f4f4f5;
                    padding: 1px 4px;
                    border-radius: 3px;
                    font-size: 12px;
                }
                pre.code-block {
                    background: #f4f4f5;
                    border: 1px solid #e4e4e7;
                    border-radius: 6px;
                    padding: 12px;
                    white-space: pre-wrap;
                    word-break: break-word;
                    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
                    font-size: 11.5px;
                    line-height: 1.45;
                }
                pre.code-block code { background: transparent; padding: 0; }
                .wiki { color: #6d28d9; font-weight: 600; text-decoration: underline; }
            </style>
        </head>
        <body>
            <div class="doc-header">Mark Vault · $safeTitle</div>
            $bodyHtml
        </body>
        </html>
    """.trimIndent()
}

private val OBSIDIAN_MD_HTTP_LINK_REGEX = Regex("""\[([^\]\n]+)\]\((https?://[^)\s]+)\)""")

private fun formatObsidianInlineMarkdown(text: String, colors: MarkColors) = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("[[", i) -> {
                val end = text.indexOf("]]", i + 2)
                if (end != -1) {
                    val linkContent = text.substring(i + 2, end).substringAfter("|")
                    withStyle(
                        SpanStyle(
                            color = colors.accentViolet,
                            fontWeight = FontWeight.SemiBold,
                            textDecoration = TextDecoration.Underline
                        )
                    ) {
                        append(linkContent)
                    }
                    i = end + 2
                } else {
                    append(text[i])
                    i++
                }
            }
            text[i] == '[' -> {
                val linkMatch = OBSIDIAN_MD_HTTP_LINK_REGEX.matchAt(text, i)
                if (linkMatch != null) {
                    val label = linkMatch.groupValues[1]
                    val url = linkMatch.groupValues[2]
                    if (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) {
                        withLink(
                            LinkAnnotation.Url(
                                url = url,
                                styles = TextLinkStyles(
                                    style = SpanStyle(
                                        color = colors.accentCyan,
                                        fontWeight = FontWeight.SemiBold,
                                        textDecoration = TextDecoration.Underline
                                    )
                                )
                            )
                        ) {
                            append(label)
                        }
                    } else {
                        append(label)
                    }
                    i = linkMatch.range.last + 1
                } else {
                    append(text[i])
                    i++
                }
            }
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end != -1) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = colors.inkPrimary)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(text[i])
                    i++
                }
            }
            text.startsWith("*", i) -> {
                val end = text.indexOf("*", i + 1)
                if (end != -1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(text[i])
                    i++
                }
            }
            else -> {
                append(text[i])
                i++
            }
        }
    }
}

@Composable
private fun ObsidianInlineText(
    rawLine: String,
    onTapEdit: () -> Unit,
    onFollowWikiLink: (File) -> Unit
) {
    val colors = LocalMarkColors.current
    val wikiMatch = remember(rawLine) { Regex("\\[\\[([^\\]|]+)(?:\\|[^\\]]+)?\\]\\]").find(rawLine) }
    val hasExternalLink = remember(rawLine) { OBSIDIAN_MD_HTTP_LINK_REGEX.containsMatchIn(rawLine) }

    val rowModifier = if (hasExternalLink) {
        Modifier.fillMaxWidth()
    } else {
        Modifier.fillMaxWidth().clickable { onTapEdit() }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = rowModifier
    ) {
        Text(
            text = formatObsidianInlineMarkdown(rawLine, colors),
            color = colors.inkSecondary,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            modifier = Modifier.weight(1f)
        )
        if (hasExternalLink) {
            Surface(
                color = colors.glassRow,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, colors.borderSubtle),
                modifier = Modifier.clickable { onTapEdit() }
            ) {
                Text(
                    text = "✎",
                    color = colors.inkMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        if (wikiMatch != null) {
            val targetName = wikiMatch.groupValues[1].trim()
            Surface(
                color = colors.accentViolet.copy(alpha = 0.16f),
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.7f)),
                modifier = Modifier.clickable {
                    val found = MarkConfig.VAULT_ROOT.walkTopDown().firstOrNull {
                        it.isFile && it.nameWithoutExtension.equals(targetName, ignoreCase = true)
                    }
                    if (found != null) onFollowWikiLink(found)
                }
            ) {
                Text(
                    text = "↗ $targetName",
                    color = colors.accentViolet,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

enum class EdgeType {
    WIKI_LINK,
    TAG_OR_FOLDER,
    SEMANTIC,
    ORBIT
}

data class NodeInfo(
    val file: File,
    val title: String,
    var x: Float,
    var y: Float,
    val role: String = "note",
    val folderName: String = "Vault",
    val shortLabel: String = title,
    var isMatched: Boolean = true
)

data class GraphEdge(
    val fromPath: String,
    val toPath: String,
    val type: EdgeType = EdgeType.WIKI_LINK,
    val weight: Float = 1f
)

private fun resolveFolderKey(file: File): String {
    val rel = runCatching { file.relativeTo(MarkConfig.VAULT_ROOT).path }.getOrDefault(file.name)
    val normalized = rel.replace('\\', '/')
    return if (normalized.contains('/')) normalized.substringBefore('/') else "Vault"
}

private fun folderDisplayLabel(folderKey: String): String = when {
    folderKey.startsWith("00_") -> "Inbox"
    folderKey.startsWith("01_") -> folderKey.removePrefix("01_").replace('_', ' ')
    folderKey.startsWith("02_") -> "Projects"
    folderKey.startsWith("03_") -> "Life Admin"
    folderKey.startsWith("04_") -> "Library"
    folderKey.startsWith("05_") -> "Work"
    folderKey.startsWith("10_") -> "System"
    folderKey.startsWith("99_") -> "Archive"
    else -> folderKey.replace('_', ' ')
}

private fun folderStarColor(folderKey: String, isDark: Boolean): Color = when {
    folderKey.startsWith("00_") -> if (isDark) Color(0xFFFBBF24) else Color(0xFFB45309) // Warm Amber / Ochre
    folderKey.startsWith("01_") -> if (isDark) Color(0xFFFB7185) else Color(0xFFE05A47) // Coral / Vermilion
    folderKey.startsWith("02_") -> if (isDark) Color(0xFF38BDF8) else Color(0xFF0369A1) // Celestial Cyan / Cobalt
    folderKey.startsWith("03_") -> if (isDark) Color(0xFF34D399) else Color(0xFF047857) // Emerald / Pine
    folderKey.startsWith("04_") -> if (isDark) Color(0xFFC084FC) else Color(0xFF7C3AED) // Amethyst / Plum
    folderKey.startsWith("05_") -> if (isDark) Color(0xFF818CF8) else Color(0xFF4338CA) // Indigo / Royal Blue
    folderKey.startsWith("10_") -> if (isDark) Color(0xFF94A3B8) else Color(0xFF475569) // Silver / Slate
    folderKey.startsWith("99_") -> if (isDark) Color(0xFF9CA3AF) else Color(0xFF6B7280) // Muted Taupe
    else -> if (isDark) Color(0xFF67E8F9) else Color(0xFF0E7490)
}

private fun satelliteShortLabel(file: File): String = when (file.name.lowercase(Locale.US)) {
    "grocery_list.md" -> "GROCERY"
    "meal_plan.md" -> "MEALS"
    "household_inventory.md" -> "PANTRY"
    "active_tasks.json" -> "TASKS"
    "recurring_chores.json" -> "CHORES"
    "habits.json" -> "HABITS"
    "calendar_events.json" -> "CALENDAR"
    "athletics_log.md" -> "ATHLETICS"
    "cron_jobs.json" -> "CRON"
    "context_zones.json" -> "ZONES"
    "active_memory.json" -> "MEMORY"
    "entity_cards.json" -> "ENTITIES"
    "today_board_manifest.json" -> "MANIFEST"
    "greeting_playbook.json" -> "PLAYBOOK"
    "proposals.json" -> "PROPOSALS"
    "prep_artifacts.json" -> "ARTIFACTS"
    "health_snapshot.json" -> "HEALTH"
    "coach_telemetry.json" -> "TELEMETRY"
    "station_sitreps.json" -> "SITREPS"
    "persistent_trackers.json" -> "TRACKERS"
    "odysseus_profile.json" -> "ODYSSEUS"
    "editorial_queue.json" -> "EDITORIAL"
    "wellness_checkins.json" -> "WELLNESS"
    "workspace_ui_state.json" -> "UI STATE"
    "fridge_postits.json" -> "POST-ITS"
    "activity_log.jsonl" -> "ACTIVITY"
    "relevance_state.json" -> "RELEVANCE"
    "desk_pillars.json" -> "PILLARS"
    "portfolio.json" -> "PORTFOLIO"
    "desk_sector_reports.json" -> "SECTORS"
    else -> file.nameWithoutExtension.take(10).uppercase(Locale.US)
}

private fun normalizedEdgePair(a: String, b: String): Pair<String, String> =
    if (a <= b) a to b else b to a

private fun cosineSimilarity(a: List<Float>, b: List<Float>): Float {
    if (a.isEmpty() || a.size != b.size) return 0f
    var dot = 0f
    for (i in a.indices) dot += a[i] * b[i]
    return dot
}

@Composable
fun NodesView(
    context: Context,
    repository: VaultRepository,
    isActive: Boolean = true,
    recentMutations: Map<String, Long> = emptyMap(),
    initialFocusFile: File? = null,
    onOpenFile: (File) -> Unit = {}
) {
    val colors = LocalMarkColors.current
    val activeEmbedModelName by LlmEngine.activeEmbedModelName.collectAsState()
    val isNativeEmbeddingActive by LlmEngine.isNativeEmbeddingActive.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    var nodes by remember { mutableStateOf<List<NodeInfo>>(emptyList()) }
    var structuralEdges by remember { mutableStateOf<List<GraphEdge>>(emptyList()) }
    var semanticEdges by remember { mutableStateOf<List<GraphEdge>>(emptyList()) }
    var wikiLinkPairs by remember { mutableStateOf<Set<Pair<String, String>>>(emptySet()) }

    var showSemanticEdges by remember { mutableStateOf(true) }
    var showAllLinks by remember { mutableStateOf(false) }
    var isIndexingSemantic by remember { mutableStateOf(false) }
    var semanticRefreshTick by remember { mutableIntStateOf(0) }
    var showModelMenu by remember { mutableStateOf(false) }
    var selectedFolderFilter by remember { mutableStateOf<String?>(null) }
    var showFolderLegend by remember { mutableStateOf(true) }

    var orbitArcSpanX by remember { mutableFloatStateOf(1000f) }
    var orbitApexY by remember { mutableFloatStateOf(800f) }
    var orbitDropPx by remember { mutableFloatStateOf(110f) }

    var canvasWidth by remember { mutableFloatStateOf(1000f) }
    var canvasHeight by remember { mutableFloatStateOf(1000f) }

    var zoomScale by remember { mutableFloatStateOf(0.76f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var selectedNodePath by remember(initialFocusFile) {
        mutableStateOf(initialFocusFile?.absolutePath)
    }

    var availableModels by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(showModelMenu) {
        availableModels = withContext(Dispatchers.IO) {
            LlmEngine.discoverAvailableModels().sortedByDescending {
                it.contains("embed", ignoreCase = true)
            }
        }
    }

    // Default strictly to explicit [[wiki-links]] + EmbeddingGemma 2 semantic edges.
    // Structural (sameSubfolder / #tag / hub fallback) edges appear only when `All Links` is toggled ON.
    val allEdges = remember(structuralEdges, semanticEdges, showSemanticEdges, showAllLinks) {
        val visibleStructural = if (showAllLinks) {
            structuralEdges
        } else {
            structuralEdges.filter { it.type == EdgeType.WIKI_LINK }
        }
        if (showSemanticEdges) visibleStructural + semanticEdges else visibleStructural
    }

    val degreeByPath = remember(allEdges) {
        val counts = HashMap<String, Int>()
        allEdges.forEach { e ->
            if (e.type != EdgeType.ORBIT) {
                counts[e.fromPath] = (counts[e.fromPath] ?: 0) + 1
                counts[e.toPath] = (counts[e.toPath] ?: 0) + 1
            }
        }
        counts
    }

    val presentFolders = remember(nodes) {
        nodes.filter { it.role == "note" }
            .map { it.folderName }
            .distinct()
            .sorted()
    }

    // Continuous subtle twinkle animation for recently modified nodes
    val infiniteTransition = rememberInfiniteTransition(label = "node_twinkle")
    val twinklePulse by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "twinkle_alpha"
    )
    val twinkleRadiusMultiplier by infiniteTransition.animateFloat(
        initialValue = 1.6f,
        targetValue = 2.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "twinkle_radius"
    )

    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }
    val monoLabelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }

    LaunchedEffect(canvasWidth, canvasHeight, recentMutations.size) {
        if (canvasWidth <= 1f || canvasHeight <= 1f) return@LaunchedEffect

        val built = withContext(Dispatchers.IO) {
            com.example.mark2.domain.CoreMemoryManager.ensureCoreThreeFilesExist()
            val markSoulFile = MarkConfig.SOUL_FILE
            val prefsMdFile = MarkConfig.PREFERENCES_FILE
            val userInfoFile = MarkConfig.USER_INFO_FILE

            val operationalFiles = MarkConfig.canonicalSatelliteFiles()
                .filter { it.exists() }
                .distinctBy { it.absolutePath }

            val operationalPaths = operationalFiles.map { it.absolutePath }.toSet()
            val coreThreePaths = setOf(
                markSoulFile.absolutePath,
                prefsMdFile.absolutePath,
                userInfoFile.absolutePath
            )

            val starDirMdFiles = MarkConfig.CANONICAL_STAR_DIRS.flatMap { dir ->
                if (!dir.exists()) emptyList()
                else dir.walkTopDown()
                    .onEnter { sub ->
                        !VaultFileStore.isIgnoredSyncFile(sub) &&
                            !sub.name.equals("99_Archive", ignoreCase = true) &&
                            !sub.name.equals("10_System", ignoreCase = true) &&
                            !sub.name.equals(".artifacts", ignoreCase = true)
                    }
                    .filter { it.isFile && it.extension.equals("md", ignoreCase = true) && !VaultFileStore.isIgnoredSyncFile(it) }
                    .toList()
            }
            val rootMdFiles = MarkConfig.VAULT_ROOT.listFiles()
                ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) && !VaultFileStore.isIgnoredSyncFile(it) }
                .orEmpty()

            val allMdFiles = (starDirMdFiles + rootMdFiles).distinctBy { it.absolutePath }

            val builtNodes = mutableListOf<NodeInfo>()
            val cx = canvasWidth / 2f
            val cy = canvasHeight * 0.36f

            val regularMdFiles = allMdFiles.filterNot {
                it.absolutePath in operationalPaths ||
                    it.absolutePath in coreThreePaths ||
                    it.name.equals("Mark_Soul.md", true) ||
                    it.name.equals("User_Information.md", true) ||
                    it.name.equals("Preferences.md", true) ||
                    it.name.equals("Grocery_List.md", true) ||
                    it.name.equals("Household_Inventory.md", true) ||
                    it.name.equals("Meal_Plan.md", true) ||
                    it.name.equals("Athletics_Log.md", true)
            }.sortedWith(compareBy<File> { resolveFolderKey(it) }.thenBy { it.name })

            val stepPx = 74f
            val maxSpiralRadius = (135f + stepPx * sqrt(regularMdFiles.size.toFloat().coerceAtLeast(1f)))
                .coerceAtLeast(canvasWidth * 0.54f)
            val anchorSpanX = (maxSpiralRadius * 0.92f + 165f).coerceAtLeast(canvasWidth * 0.56f)

            // 3 Primary Celestial Hub Anchors in the Upper Sky
            builtNodes.add(
                NodeInfo(
                    file = markSoulFile,
                    title = "Mark_Soul.md",
                    x = cx - anchorSpanX,
                    y = cy + 16f,
                    role = "left_anchor",
                    folderName = "Core"
                )
            )
            builtNodes.add(
                NodeInfo(
                    file = prefsMdFile,
                    title = "Preferences.md",
                    x = cx,
                    y = cy - 26f,
                    role = "center_hub",
                    folderName = "Core"
                )
            )
            builtNodes.add(
                NodeInfo(
                    file = userInfoFile,
                    title = "User_Information.md",
                    x = cx + anchorSpanX,
                    y = cy + 16f,
                    role = "right_anchor",
                    folderName = "Core"
                )
            )

            // Folder-clustered golden-angle spiral so folder constellations form natural star groups
            val folderGroups = regularMdFiles.groupBy { resolveFolderKey(it) }
            val folderKeys = folderGroups.keys.sorted()
            val sectorSize = if (folderKeys.isEmpty()) 6.283185f else (2f * Math.PI.toFloat()) / folderKeys.size
            val goldenAngle = 2.3999632f

            var globalIdx = 0
            folderKeys.forEachIndexed { fIdx, fKey ->
                val filesInFolder = folderGroups[fKey].orEmpty()
                val sectorCenter = -Math.PI.toFloat() / 2f + fIdx * sectorSize
                filesInFolder.forEachIndexed { localIdx, file ->
                    val r = 132f + stepPx * sqrt((globalIdx + 1).toFloat())
                    val spread = if (filesInFolder.size <= 1) 0f else {
                        ((localIdx.toFloat() / (filesInFolder.size - 1)) - 0.5f) * (sectorSize * 0.78f)
                    }
                    val jitter = sin(localIdx * goldenAngle) * 0.14f
                    val theta = sectorCenter + spread + jitter
                    builtNodes.add(
                        NodeInfo(
                            file = file,
                            title = file.nameWithoutExtension,
                            x = cx + cos(theta) * r,
                            y = cy + sin(theta) * r * 0.80f,
                            role = "note",
                            folderName = fKey
                        )
                    )
                    globalIdx++
                }
            }

            // Low-Orbit Operational Satellite Band along curved planetary horizon arc
            val satCount = operationalFiles.size.coerceAtLeast(1)
            val arcSpan = (182f * (satCount - 1)).coerceAtLeast(canvasWidth * 1.08f)
            val apexY = cy + maxSpiralRadius * 0.86f + 165f
            val dropPx = 112f

            operationalFiles.forEachIndexed { idx, opFile ->
                val u = if (satCount == 1) 0f else -1f + 2f * (idx.toFloat() / (satCount - 1))
                val sx = cx + u * (arcSpan / 2f)
                val sy = apexY + (u * u) * dropPx
                builtNodes.add(
                    NodeInfo(
                        file = opFile,
                        title = opFile.name,
                        x = sx,
                        y = sy,
                        role = "satellite",
                        folderName = "Orbit",
                        shortLabel = satelliteShortLabel(opFile)
                    )
                )
            }

            val edgeMap = LinkedHashMap<Pair<String, String>, GraphEdge>()
            val directWikiPairs = mutableSetOf<Pair<String, String>>()
            val centerHub = builtNodes.firstOrNull { it.role == "center_hub" }
            val wikiRegex = Regex("\\[\\[([^\\]|]+)(?:\\|[^\\]]+)?\\]\\]")
            val mdLinkRegex = Regex("\\]\\(([^)]+\\.md)\\)")
            val tagRegex = Regex("(?<=\\s|^)#([a-zA-Z0-9_-]+)")
            val fileTags = mutableMapOf<String, Set<String>>()

            fun putEdge(from: String, to: String, type: EdgeType, weight: Float = 1f) {
                if (from == to) return
                val key = normalizedEdgePair(from, to)
                val existing = edgeMap[key]
                // Priority: WIKI_LINK > ORBIT > TAG_OR_FOLDER
                if (existing == null || (type == EdgeType.WIKI_LINK && existing.type != EdgeType.WIKI_LINK)) {
                    edgeMap[key] = GraphEdge(from, to, type, weight)
                }
            }

            builtNodes.forEach { sourceNode ->
                if (sourceNode.file.extension.equals("md", true) && sourceNode.file.exists()) {
                    val content = runCatching { sourceNode.file.readText() }.getOrDefault("")

                    wikiRegex.findAll(content).forEach { match ->
                        val targetName = match.groupValues[1].trim()
                        val targetNode = builtNodes.firstOrNull {
                            it.file.nameWithoutExtension.equals(targetName, ignoreCase = true) ||
                                it.file.name.equals(targetName, ignoreCase = true)
                        }
                        if (targetNode != null && targetNode.file.absolutePath != sourceNode.file.absolutePath) {
                            putEdge(sourceNode.file.absolutePath, targetNode.file.absolutePath, EdgeType.WIKI_LINK)
                            directWikiPairs.add(normalizedEdgePair(sourceNode.file.absolutePath, targetNode.file.absolutePath))
                        }
                    }

                    mdLinkRegex.findAll(content).forEach { match ->
                        val targetFile = match.groupValues[1].substringAfterLast("/").trim()
                        val targetNode = builtNodes.firstOrNull { it.file.name.equals(targetFile, ignoreCase = true) }
                        if (targetNode != null && targetNode.file.absolutePath != sourceNode.file.absolutePath) {
                            putEdge(sourceNode.file.absolutePath, targetNode.file.absolutePath, EdgeType.WIKI_LINK)
                            directWikiPairs.add(normalizedEdgePair(sourceNode.file.absolutePath, targetNode.file.absolutePath))
                        }
                    }

                    val tags = tagRegex.findAll(content).map { it.groupValues[1].lowercase() }.toSet()
                    if (tags.isNotEmpty()) fileTags[sourceNode.file.absolutePath] = tags
                }
            }

            // Constellation tag & folder proximity links (chain within same folder so constellations stay crisp)
            for (i in builtNodes.indices) {
                for (j in i + 1 until builtNodes.size) {
                    val a = builtNodes[i]
                    val b = builtNodes[j]
                    if (a.role == "satellite" || b.role == "satellite") continue
                    val tagsA = fileTags[a.file.absolutePath] ?: emptySet()
                    val tagsB = fileTags[b.file.absolutePath] ?: emptySet()
                    if (tagsA.intersect(tagsB).isNotEmpty()) {
                        putEdge(a.file.absolutePath, b.file.absolutePath, EdgeType.TAG_OR_FOLDER, 0.7f)
                    }
                }
            }
            folderKeys.forEach { fKey ->
                val folderNodes = builtNodes.filter { it.role == "note" && it.folderName == fKey }
                for (k in 0 until folderNodes.size - 1) {
                    putEdge(
                        folderNodes[k].file.absolutePath,
                        folderNodes[k + 1].file.absolutePath,
                        EdgeType.TAG_OR_FOLDER,
                        0.45f
                    )
                }
            }

            // Orbital chain linking satellites along the low-orbit arc
            val satNodes = builtNodes.filter { it.role == "satellite" }
            for (k in 0 until satNodes.size - 1) {
                putEdge(satNodes[k].file.absolutePath, satNodes[k + 1].file.absolutePath, EdgeType.ORBIT, 0.8f)
            }

            if (centerHub != null) {
                builtNodes.forEach { n ->
                    when (n.role) {
                        "left_anchor", "right_anchor" -> {
                            putEdge(centerHub.file.absolutePath, n.file.absolutePath, EdgeType.TAG_OR_FOLDER, 0.7f)
                        }
                        "note" -> {
                            val hasAnyLink = edgeMap.values.any {
                                it.fromPath == n.file.absolutePath || it.toPath == n.file.absolutePath
                            }
                            if (!hasAnyLink) {
                                putEdge(centerHub.file.absolutePath, n.file.absolutePath, EdgeType.TAG_OR_FOLDER, 0.4f)
                            }
                        }
                    }
                }
            }

            Triple(builtNodes, edgeMap.values.toList(), directWikiPairs) to Triple(arcSpan, apexY, dropPx)
        }

        nodes = built.first.first
        structuralEdges = built.first.second
        wikiLinkPairs = built.first.third
        orbitArcSpanX = built.second.first
        orbitApexY = built.second.second
        orbitDropPx = built.second.third
    }

    // Async EmbeddingGemma semantic edge indexing (cached per file + lastModified + active model)
    val noteFilesSignature = remember(nodes) {
        nodes.filter { it.role != "satellite" }.joinToString("|") { "${it.file.absolutePath}:${it.file.lastModified()}" }
    }
    LaunchedEffect(noteFilesSignature, activeEmbedModelName, isNativeEmbeddingActive, showSemanticEdges, isActive, semanticRefreshTick) {
        if (!showSemanticEdges) {
            semanticEdges = emptyList()
            isIndexingSemantic = false
            return@LaunchedEffect
        }
        if (!isActive || nodes.isEmpty()) return@LaunchedEffect

        isIndexingSemantic = true
        val computed = withContext(Dispatchers.IO) {
            val mdNodes = nodes.filter {
                it.role != "satellite" && it.file.extension.equals("md", ignoreCase = true) && it.file.exists()
            }
            if (mdNodes.size < 2) return@withContext emptyList<GraphEdge>()

            val embeddings = ArrayList<Pair<String, List<Float>>>(mdNodes.size)
            for (node in mdNodes) {
                val vec = LlmEngine.generateFileEmbedding(node.file) {
                    val snippet = runCatching { node.file.readText().take(1200) }.getOrDefault("")
                    "${node.title}\n$snippet"
                }
                if (vec.isNotEmpty()) {
                    embeddings.add(node.file.absolutePath to vec)
                }
            }

            val threshold = if (isNativeEmbeddingActive) 0.76f else 0.55f
            val maxNeighborsPerNote = if (isNativeEmbeddingActive) 2 else 1
            val bestSemantic = LinkedHashMap<Pair<String, String>, GraphEdge>()

            for (i in embeddings.indices) {
                val (pathA, vecA) = embeddings[i]
                val candidates = ArrayList<Pair<String, Float>>()
                for (j in embeddings.indices) {
                    if (i == j) continue
                    val (pathB, vecB) = embeddings[j]
                    val pairKey = normalizedEdgePair(pathA, pathB)
                    if (pairKey in wikiLinkPairs) continue
                    val sim = cosineSimilarity(vecA, vecB)
                    if (sim >= threshold) {
                        candidates.add(pathB to sim)
                    }
                }
                candidates.sortByDescending { it.second }
                candidates.take(maxNeighborsPerNote).forEach { (pathB, sim) ->
                    val pairKey = normalizedEdgePair(pathA, pathB)
                    val existing = bestSemantic[pairKey]
                    if (existing == null || sim > existing.weight) {
                        bestSemantic[pairKey] = GraphEdge(
                            fromPath = pairKey.first,
                            toPath = pairKey.second,
                            type = EdgeType.SEMANTIC,
                            weight = sim
                        )
                    }
                }
            }

            bestSemantic.values.toList()
        }
        semanticEdges = computed
        isIndexingSemantic = false
    }

    LaunchedEffect(searchQuery) {
        if (searchQuery.length >= 2) {
            val db = SynapseDatabase.getDatabase(context)
            searchResults = VectorSearch.hybridSearch(db, searchQuery, topK = 10)
            val matchedTitles = searchResults.map { it.title }
            nodes = nodes.map { node ->
                node.copy(
                    isMatched = node.title.contains(searchQuery, ignoreCase = true) ||
                        node.shortLabel.contains(searchQuery, ignoreCase = true) ||
                        matchedTitles.any { node.file.name.contains(it, ignoreCase = true) }
                )
            }
        } else {
            searchResults = emptyList()
            nodes = nodes.map { it.copy(isMatched = true) }
        }
    }

    val connectedPaths = remember(selectedNodePath, allEdges) {
        val sel = selectedNodePath ?: return@remember emptySet<String>()
        buildSet {
            add(sel)
            allEdges.forEach { e ->
                if (e.fromPath == sel) add(e.toPath)
                if (e.toPath == sel) add(e.fromPath)
            }
        }
    }

    val semanticDash = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 9f), 0f) }
    val orbitDash = remember { PathEffect.dashPathEffect(floatArrayOf(14f, 12f), 0f) }

    // Transparent canvas container over the shared sky backdrop
    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val oldZoom = zoomScale
                        val newZoom = (oldZoom * zoom).coerceIn(0.28f, 12.0f)
                        val zoomFactor = newZoom / oldZoom
                        val cx = size.width / 2f
                        val cy = size.height * 0.36f
                        panOffset = Offset(
                            x = (panOffset.x + cx - centroid.x) * zoomFactor + centroid.x - cx + pan.x,
                            y = (panOffset.y + cy - centroid.y) * zoomFactor + centroid.y - cy + pan.y
                        )
                        zoomScale = newZoom
                    }
                }
                .pointerInput(nodes, zoomScale, panOffset, selectedNodePath) {
                    detectTapGestures { tapPos ->
                        val cx = size.width / 2f
                        val cy = size.height * 0.36f
                        val hitThresholdPx = 24.dp.toPx()
                        val tappedNode = nodes
                            .map { node ->
                                val sx = (node.x - cx) * zoomScale + cx + panOffset.x
                                val sy = (node.y - cy) * zoomScale + cy + panOffset.y
                                node to hypot(tapPos.x - sx, tapPos.y - sy)
                            }
                            .filter { it.second <= hitThresholdPx }
                            .minByOrNull { it.second }
                            ?.first

                        if (tappedNode != null) {
                            if (selectedNodePath == tappedNode.file.absolutePath) {
                                onOpenFile(tappedNode.file)
                            } else {
                                selectedNodePath = tappedNode.file.absolutePath
                            }
                        } else {
                            selectedNodePath = null
                        }
                    }
                }
        ) {
            canvasWidth = size.width
            canvasHeight = size.height
            val cx = size.width / 2f
            val cy = size.height * 0.36f
            val nowMillis = System.currentTimeMillis()

            fun toScreen(wx: Float, wy: Float): Offset = Offset(
                x = (wx - cx) * zoomScale + cx + panOffset.x,
                y = (wy - cy) * zoomScale + cy + panOffset.y
            )

            fun isNodeTwinkling(node: NodeInfo): Boolean {
                val mutatedInMap = recentMutations.entries.any { (key, ts) ->
                    (nowMillis - ts < 30 * 60_000L) && (
                        key.equals(node.file.name, ignoreCase = true) ||
                            key.equals(node.title, ignoreCase = true) ||
                            node.file.absolutePath.endsWith(key, ignoreCase = true)
                        )
                }
                val modifiedRecentlyOnDisk = (nowMillis - node.file.lastModified()) in 1..(20 * 60_000L)
                return mutatedInMap || modifiedRecentlyOnDisk
            }

            // 0. Draw Low-Orbit Horizon Trajectory Curve
            if (nodes.any { it.role == "satellite" }) {
                val orbitPath = Path()
                val samples = 44
                for (s in 0..samples) {
                    val u = -1.16f + (2.32f * s / samples)
                    val wx = cx + u * (orbitArcSpanX / 2f)
                    val wy = orbitApexY + (u * u) * orbitDropPx
                    val pt = toScreen(wx, wy)
                    if (s == 0) orbitPath.moveTo(pt.x, pt.y) else orbitPath.lineTo(pt.x, pt.y)
                }
                drawPath(
                    path = orbitPath,
                    color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.28f else 0.36f),
                    style = Stroke(
                        width = 1.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = orbitDash
                    )
                )
            }

            val nodeByPath = nodes.associateBy { it.file.absolutePath }
            val semanticColor = if (colors.isDark) colors.accentViolet else colors.accentPrimary
            val wikiBaseColor = if (colors.isDark) Color.White else colors.inkPrimary

            // 1. Draw Graph Edges (Wiki, Tag/Folder, Semantic, Orbit)
            allEdges.forEach { edge ->
                if (edge.type == EdgeType.ORBIT) return@forEach // Smooth orbital arc already drawn above
                val fromNode = nodeByPath[edge.fromPath] ?: return@forEach
                val toNode = nodeByPath[edge.toPath] ?: return@forEach

                val isHighlightedEdge = selectedNodePath != null &&
                    (edge.fromPath == selectedNodePath || edge.toPath == selectedNodePath)
                val folderFilteredOut = selectedFolderFilter != null &&
                    fromNode.folderName != selectedFolderFilter &&
                    toNode.folderName != selectedFolderFilter
                val touchesTwinkle = isNodeTwinkling(fromNode) || isNodeTwinkling(toNode)

                val fromPt = toScreen(fromNode.x, fromNode.y)
                val toPt = toScreen(toNode.x, toNode.y)

                when (edge.type) {
                    EdgeType.SEMANTIC -> {
                        val baseAlpha = when {
                            selectedNodePath != null -> if (isHighlightedEdge) 0.92f else 0.04f
                            folderFilteredOut -> 0.05f
                            searchQuery.length >= 2 -> if (fromNode.isMatched && toNode.isMatched) 0.72f else 0.04f
                            else -> if (colors.isDark) 0.44f else 0.48f
                        }
                        // Soft luminous glow underlay
                        if (baseAlpha > 0.15f) {
                            drawLine(
                                color = semanticColor.copy(alpha = baseAlpha * 0.26f),
                                start = fromPt,
                                end = toPt,
                                strokeWidth = if (isHighlightedEdge) 4.5.dp.toPx() else 3.0.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                        drawLine(
                            color = semanticColor.copy(alpha = baseAlpha),
                            start = fromPt,
                            end = toPt,
                            strokeWidth = if (isHighlightedEdge) 2.0.dp.toPx() else 1.25.dp.toPx(),
                            cap = StrokeCap.Round,
                            pathEffect = semanticDash
                        )
                    }
                    EdgeType.WIKI_LINK -> {
                        val edgeAlpha = when {
                            selectedNodePath != null -> if (isHighlightedEdge) 0.88f else 0.04f
                            folderFilteredOut -> 0.05f
                            touchesTwinkle -> 0.48f * twinklePulse
                            searchQuery.length >= 2 -> if (fromNode.isMatched && toNode.isMatched) 0.52f else 0.04f
                            else -> if (colors.isDark) 0.28f else 0.24f
                        }
                        val edgeColor = when {
                            isHighlightedEdge -> colors.accentCyan
                            touchesTwinkle -> colors.accentPrimary
                            else -> wikiBaseColor
                        }
                        drawLine(
                            color = edgeColor.copy(alpha = edgeAlpha),
                            start = fromPt,
                            end = toPt,
                            strokeWidth = if (isHighlightedEdge || touchesTwinkle) 1.8.dp.toPx() else 1.05.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                    EdgeType.TAG_OR_FOLDER -> {
                        val folderTint = if (fromNode.folderName == toNode.folderName) {
                            folderStarColor(fromNode.folderName, colors.isDark)
                        } else {
                            wikiBaseColor
                        }
                        val edgeAlpha = when {
                            selectedNodePath != null -> if (isHighlightedEdge) 0.65f else 0.02f
                            folderFilteredOut -> 0.03f
                            searchQuery.length >= 2 -> if (fromNode.isMatched && toNode.isMatched) 0.32f else 0.02f
                            else -> if (colors.isDark) 0.14f else 0.16f
                        }
                        drawLine(
                            color = folderTint.copy(alpha = edgeAlpha),
                            start = fromPt,
                            end = toPt,
                            strokeWidth = if (isHighlightedEdge) 1.3.dp.toPx() else 0.75.dp.toPx()
                        )
                    }
                    EdgeType.ORBIT -> Unit
                }
            }

            // 2. Draw Celestial Hub Stars, Folder-Colored Note Stars, and Low-Orbit Geometric Satellites
            val occupiedLabelRects = mutableListOf<android.graphics.RectF>()

            val sortedForDraw = nodes.sortedByDescending { node ->
                when {
                    node.file.absolutePath == selectedNodePath -> 5
                    isNodeTwinkling(node) -> 4
                    node.role == "center_hub" || node.role == "left_anchor" || node.role == "right_anchor" -> 3
                    node.role == "satellite" -> 2
                    node.file.absolutePath in connectedPaths -> 1
                    else -> 0
                }
            }

            sortedForDraw.forEach { node ->
                val screenPos = toScreen(node.x, node.y)
                if (screenPos.x < -140f || screenPos.x > size.width + 140f ||
                    screenPos.y < -100f || screenPos.y > size.height + 100f
                ) return@forEach

                val isSelected = node.file.absolutePath == selectedNodePath
                val isConnected = node.file.absolutePath in connectedPaths
                val isTwinkling = isNodeTwinkling(node)
                val isHub = node.role == "center_hub" || node.role == "left_anchor" || node.role == "right_anchor"
                val isSatellite = node.role == "satellite"

                val matchesFolder = selectedFolderFilter == null ||
                    isHub ||
                    isSatellite ||
                    node.folderName == selectedFolderFilter

                val nodeAlpha = when {
                    selectedNodePath != null -> if (isConnected || isTwinkling) 1f else 0.14f
                    !matchesFolder -> 0.14f
                    searchQuery.length >= 2 && !node.isMatched -> 0.16f
                    else -> 1f
                }

                if (isSatellite) {
                    val satRadius = if (isSelected) 9.0.dp.toPx() else 7.2.dp.toPx()
                    val satColor = when {
                        isSelected -> colors.accentPrimary
                        isTwinkling -> colors.accentAmber
                        else -> colors.accentEmerald
                    }

                    drawOrbitSatelliteGlyph(
                        center = screenPos,
                        radius = satRadius,
                        color = satColor,
                        alpha = nodeAlpha,
                        isDark = colors.isDark,
                        isSelected = isSelected,
                        isTwinkling = isTwinkling,
                        twinklePulse = twinklePulse,
                        twinkleRadiusMultiplier = twinkleRadiusMultiplier,
                        accentCyan = colors.accentCyan
                    )

                    // Monospace Satellite Short Label
                    val fontPx = 8.6.sp.toPx()
                    monoLabelPaint.textSize = fontPx
                    val displayLabel = node.shortLabel
                    val textWidth = monoLabelPaint.measureText(displayLabel)
                    val labelX = screenPos.x
                    val labelY = screenPos.y + satRadius + 13.dp.toPx()
                    val candidateRect = android.graphics.RectF(
                        labelX - textWidth / 2f - 4f,
                        labelY - fontPx - 2f,
                        labelX + textWidth / 2f + 4f,
                        labelY + 4f
                    )
                    val overlaps = occupiedLabelRects.any { android.graphics.RectF.intersects(it, candidateRect) }
                    if (isSelected || isTwinkling || !overlaps) {
                        occupiedLabelRects.add(candidateRect)
                        monoLabelPaint.color = (if (isSelected) colors.accentPrimary else colors.inkSecondary)
                            .copy(alpha = nodeAlpha)
                            .toArgb()
                        drawContext.canvas.nativeCanvas.drawText(displayLabel, labelX, labelY, monoLabelPaint)
                    }
                } else {
                    val starColor = when {
                        isSelected -> colors.accentPrimary
                        isHub -> colors.accentAmber
                        isTwinkling -> colors.accentCyan
                        else -> folderStarColor(node.folderName, colors.isDark)
                    }

                    val visualRadius: Float
                    if (isHub) {
                        val hubRadius = if (node.role == "center_hub") 12.2.dp.toPx() else 10.4.dp.toPx()
                        visualRadius = hubRadius
                        drawHubStarGlyph(
                            center = screenPos,
                            radius = hubRadius,
                            color = starColor,
                            hubRole = node.role,
                            alpha = nodeAlpha,
                            isDark = colors.isDark,
                            isSelected = isSelected
                        )
                    } else {
                        val baseR = if (isTwinkling) 5.8.dp.toPx() else 4.5.dp.toPx()
                        val degree = degreeByPath[node.file.absolutePath] ?: 0
                        visualRadius = baseR * (1f + degree.coerceIn(0, 6) * 0.085f)
                        drawNoteWaypointGlyph(
                            center = screenPos,
                            baseRadius = baseR,
                            degree = degree,
                            color = starColor,
                            alpha = nodeAlpha,
                            isDark = colors.isDark,
                            isSelected = isSelected,
                            isTwinkling = isTwinkling,
                            twinklePulse = twinklePulse,
                            twinkleRadiusMultiplier = twinkleRadiusMultiplier,
                            accentCyan = colors.accentCyan,
                            accentAmber = colors.accentAmber
                        )
                    }

                    val wantsLabel = isHub ||
                        isSelected ||
                        isTwinkling ||
                        (selectedNodePath != null && isConnected) ||
                        (selectedFolderFilter != null && node.folderName == selectedFolderFilter) ||
                        (searchQuery.length >= 2 && node.isMatched) ||
                        zoomScale >= 1.28f

                    if (wantsLabel) {
                        val fontPx = if (isHub || isTwinkling) 10.5.sp.toPx() else 9.5.sp.toPx()
                        labelPaint.textSize = fontPx

                        val displayLabel = node.title
                        val textWidth = labelPaint.measureText(displayLabel)
                        val labelX = screenPos.x
                        val labelY = screenPos.y + visualRadius + 14.dp.toPx()

                        val candidateRect = android.graphics.RectF(
                            labelX - textWidth / 2f - 6f,
                            labelY - fontPx - 2f,
                            labelX + textWidth / 2f + 6f,
                            labelY + 4f
                        )
                        val overlaps = occupiedLabelRects.any { android.graphics.RectF.intersects(it, candidateRect) }
                        if (isSelected || isTwinkling || isHub || !overlaps) {
                            occupiedLabelRects.add(candidateRect)
                            labelPaint.color = when {
                                isSelected -> colors.accentPrimary.toArgb()
                                isTwinkling -> colors.accentCyan.toArgb()
                                isHub -> colors.accentAmber.copy(alpha = nodeAlpha).toArgb()
                                else -> colors.inkPrimary.copy(alpha = 0.88f * nodeAlpha).toArgb()
                            }
                            drawContext.canvas.nativeCanvas.drawText(displayLabel, labelX, labelY, labelPaint)
                        }
                    }
                }
            }
        }

        // Top Overlay Controls: EmbeddingGemma Status / Model Picker + Semantic Toggle + Zoom Reset + Folder Legend
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // EmbeddingGemma Status & Semantic Edges Pill Cluster
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box {
                        Surface(
                            color = if (isNativeEmbeddingActive) {
                                colors.accentViolet.copy(alpha = if (colors.isDark) 0.24f else 0.14f)
                            } else {
                                colors.inactivePillBg
                            },
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(
                                1.dp,
                                if (isNativeEmbeddingActive) colors.accentViolet.copy(alpha = 0.72f) else colors.borderStrong
                            ),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { showModelMenu = true }
                        ) {
                            val badgeText = buildString {
                                append(if (isNativeEmbeddingActive) "✦ EmbeddingGemma" else "◈ Hash Fallback")
                                if (isIndexingSemantic) append(" …")
                                else if (showSemanticEdges && semanticEdges.isNotEmpty()) append(" (${semanticEdges.size})")
                            }
                            Text(
                                text = badgeText,
                                color = if (isNativeEmbeddingActive) colors.accentViolet else colors.inkPrimary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = showModelMenu,
                            onDismissRequest = { showModelMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (showSemanticEdges) "Hide Semantic Edges" else "Show Semantic Edges",
                                        fontWeight = FontWeight.Bold
                                    )
                                },
                                onClick = {
                                    showSemanticEdges = !showSemanticEdges
                                    showModelMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("↻ Re-index Semantic Edges") },
                                onClick = {
                                    showSemanticEdges = true
                                    semanticRefreshTick++
                                    showModelMenu = false
                                }
                            )
                            HorizontalDivider()
                            availableModels.forEach { model ->
                                val isCurrent = model.equals(activeEmbedModelName, ignoreCase = true)
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (isCurrent) "✓ $model" else model,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        repository.setEmbedModel(model)
                                        LlmEngine.switchEmbeddingModel(model)
                                        semanticRefreshTick++
                                        showModelMenu = false
                                    }
                                )
                            }
                        }
                    }

                    Surface(
                        color = if (showAllLinks) {
                            colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
                        } else {
                            colors.inactivePillBg
                        },
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(
                            1.dp,
                            if (showAllLinks) colors.accentCyan.copy(alpha = 0.65f) else colors.borderSubtle
                        ),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { showAllLinks = !showAllLinks }
                    ) {
                        Text(
                            text = if (showAllLinks) "All Links ✓" else "All Links",
                            color = if (showAllLinks) colors.accentCyan else colors.inkMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }

                // Right Zoom Reset + Legend Toggle
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (presentFolders.isNotEmpty()) {
                        Surface(
                            color = colors.inactivePillBg,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { showFolderLegend = !showFolderLegend }
                        ) {
                            Text(
                                text = if (showFolderLegend) "● Legend" else "○ Legend",
                                color = colors.inkSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Surface(
                        color = colors.inactivePillBg,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable {
                                zoomScale = 0.76f
                                panOffset = Offset.Zero
                                selectedNodePath = null
                                selectedFolderFilter = null
                            }
                    ) {
                        Text(
                            text = "${String.format(Locale.US, "%.1fx", zoomScale)} ⟲",
                            color = colors.inkPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            // Sleek Collapsible Horizontal Folder Color Legend Strip + Selection Prompt
            AnimatedVisibility(visible = showFolderLegend && presentFolders.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    presentFolders.forEach { folderKey ->
                        val dotColor = folderStarColor(folderKey, colors.isDark)
                        val isFiltered = selectedFolderFilter == folderKey
                        Surface(
                            color = if (isFiltered) dotColor.copy(alpha = 0.22f) else colors.inactivePillBg,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(
                                1.dp,
                                if (isFiltered) dotColor else colors.borderSubtle
                            ),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable {
                                    selectedFolderFilter = if (isFiltered) null else folderKey
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                Text(
                                    text = folderDisplayLabel(folderKey),
                                    color = if (isFiltered) colors.inkPrimary else colors.inkSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    // Low-Orbit Telemetry badge in legend
                    Surface(
                        color = colors.inactivePillBg,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.45f))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "◇",
                                color = colors.accentEmerald,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "Orbit Ops",
                                color = colors.inkSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            // Active node hint / recent mutations pill
            if (selectedNodePath != null || recentMutations.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selectedNodePath != null) {
                        Surface(
                            color = colors.accentPrimary.copy(alpha = if (colors.isDark) 0.24f else 0.16f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentPrimary)
                        ) {
                            Text(
                                text = "Tap node again to open ↗",
                                color = colors.inkPrimary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    if (recentMutations.isNotEmpty()) {
                        Surface(
                            color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = "✨ ${recentMutations.size} Live Update(s)",
                                color = colors.accentCyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Bottom Floating Search Bar (Frosted Glass over Shared Sky)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .fillMaxWidth()
                .markBlur(
                    tintColor = colors.glassInput,
                    blurRadiusDp = 18.dp,
                    tintAlpha = if (colors.isDark) 0.58f else 0.80f,
                    cornerRadius = 14.dp
                )
                .border(1.dp, colors.borderStrong, RoundedCornerShape(14.dp))
        ) {
            BasicTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                textStyle = TextStyle(color = colors.inkPrimary, fontSize = 13.5.sp),
                cursorBrush = SolidColor(colors.accentPrimary),
                decorationBox = { innerTextField ->
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Filter constellations, satellites, or semantic vector search…",
                            color = colors.inkMuted,
                            fontSize = 12.5.sp
                        )
                    }
                    innerTextField()
                }
            )
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun ArtifactsView(
    repository: VaultRepository,
    onLaunchArtifact: (PrepArtifact) -> Unit,
    onEditArtifact: (PrepArtifact) -> Unit,
    sharedTransitionScope: SharedTransitionScope?,
    animatedVisibilityScope: AnimatedVisibilityScope?
) {
    val artifacts by repository.artifacts.collectAsState()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(top = 16.dp, bottom = 40.dp)
        ) {
            items(artifacts, key = { it.id }) { artifact ->
                ArtifactGlassCard(
                    artifact = artifact,
                    onLaunch = { onLaunchArtifact(artifact) },
                    onEdit = { onEditArtifact(artifact) },
                    onDelete = { repository.deleteArtifact(artifact.id) },
                    sharedTransitionScope = sharedTransitionScope,
                    animatedVisibilityScope = animatedVisibilityScope
                )
            }
        }
    }
}

@Composable
fun ArtifactScreenOverlay(
    artifact: PrepArtifact,
    initialEditMode: Boolean = false,
    onSaveHtml: ((PrepArtifact, String) -> Unit)? = null,
    onTweakWithMark: ((PrepArtifact) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    androidx.activity.compose.BackHandler { onDismiss() }

    val initialDiskHtml = remember(artifact.id, artifact.filePath, artifact.htmlContent) {
        if (artifact.htmlContent.isNotBlank()) {
            artifact.htmlContent
        } else if (artifact.filePath.isNotBlank()) {
            val f = File(artifact.filePath)
            if (f.exists()) runCatching { f.readText() }.getOrDefault("") else ""
        } else ""
    }

    val isWebApp = artifact.artifactType == "WEB_APP" || initialDiskHtml.isNotBlank()
    var activeHtml by remember(artifact.id) { mutableStateOf(initialDiskHtml) }
    var editableHtml by remember(artifact.id) { mutableStateOf(initialDiskHtml) }
    var isEditMode by remember(artifact.id, initialEditMode) { mutableStateOf(initialEditMode && isWebApp) }
    var reloadNonce by remember(artifact.id) { mutableIntStateOf(0) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.modalBg.copy(alpha = 0.97f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // --- HEADER ROW ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = if (isWebApp) "🧪 INTERACTIVE ARTIFACT" else "✨ PREP ARTIFACT",
                        color = colors.accentViolet,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = artifact.taskTitle,
                        color = colors.inkPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    color = colors.glassCardElevated,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, colors.borderStrong),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { onDismiss() }
                ) {
                    Text(
                        text = "✕",
                        color = colors.inkPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                    )
                }
            }

            // --- ACTION BAR: [▶ Play | ✎ Edit] + [✦ Tweak with Mark] ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isWebApp) {
                    Surface(
                        color = colors.glassCard,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle)
                    ) {
                        Row(modifier = Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Surface(
                                color = if (!isEditMode) colors.activePillBg else Color.Transparent,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable { isEditMode = false }
                            ) {
                                Text(
                                    text = "▶ Play",
                                    color = if (!isEditMode) colors.activePillInk else colors.inkSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                            Surface(
                                color = if (isEditMode) colors.activePillBg else Color.Transparent,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable { isEditMode = true }
                            ) {
                                Text(
                                    text = "✎ Edit",
                                    color = if (isEditMode) colors.activePillInk else colors.inkSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                if (onTweakWithMark != null) {
                    Surface(
                        color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.50f)),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { onTweakWithMark(artifact.copy(htmlContent = activeHtml)) }
                    ) {
                        Text(
                            text = "✦ Tweak with Mark",
                            color = colors.accentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            // --- BODY: PLAY WEBVIEW / EDIT CODE / LEGACY PREP STEPS ---
            if (isWebApp && !isEditMode) {
                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colors.borderStrong),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                ) {
                    androidx.compose.ui.viewinterop.AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = false
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                webViewClient = object : WebViewClient() {
                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse? {
                                        val urlStr = request?.url?.toString().orEmpty()
                                        val scheme = request?.url?.scheme?.lowercase(Locale.US).orEmpty()
                                        if (urlStr.equals("about:blank", ignoreCase = true) ||
                                            scheme == "data" ||
                                            scheme == "about"
                                        ) {
                                            return null
                                        }
                                        return WebResourceResponse(
                                            "text/plain",
                                            "utf-8",
                                            403,
                                            "Blocked",
                                            emptyMap(),
                                            ByteArrayInputStream(ByteArray(0))
                                        )
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean = true
                                }
                                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                setOnTouchListener { v, _ ->
                                    v.parent?.requestDisallowInterceptTouchEvent(true)
                                    false
                                }
                                loadDataWithBaseURL(null, activeHtml, "text/html", "utf-8", null)
                                tag = reloadNonce
                            }
                        },
                        update = { webView ->
                            if (webView.tag != reloadNonce) {
                                webView.tag = reloadNonce
                                webView.loadDataWithBaseURL(null, activeHtml, "text/html", "utf-8", null)
                            }
                        }
                    )
                }
            } else if (isWebApp && isEditMode) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = colors.glassInput,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            BasicTextField(
                                value = editableHtml,
                                onValueChange = { editableHtml = it },
                                textStyle = TextStyle(
                                    color = colors.inkPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp
                                ),
                                cursorBrush = SolidColor(colors.accentCyan),
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = artifact.filePath.substringAfterLast('/').ifBlank { "06_Artifacts/*.html" },
                            color = colors.inkMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Surface(
                            color = colors.accentEmerald,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable {
                                    activeHtml = editableHtml
                                    reloadNonce++
                                    onSaveHtml?.invoke(artifact, editableHtml)
                                    isEditMode = false
                                    Toast.makeText(context, "Saved & reloaded mini-app", Toast.LENGTH_SHORT).show()
                                }
                        ) {
                            Text(
                                text = "▶ Save & Play",
                                color = colors.heroInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            } else {
                // Legacy PREP artifact fallback
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (artifact.summary.isNotBlank()) {
                        Text(text = artifact.summary, color = colors.inkSecondary, fontSize = 14.sp)
                    }

                    artifact.steps.forEachIndexed { idx, step ->
                        Surface(
                            color = colors.glassCard,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${idx + 1}. $step",
                                color = colors.inkPrimary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun ArtifactGlassCard(
    artifact: PrepArtifact,
    onLaunch: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    sharedTransitionScope: SharedTransitionScope?,
    animatedVisibilityScope: AnimatedVisibilityScope?
) {
    val colors = LocalMarkColors.current
    var drawerOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(160.dp)
                .markGlass(cornerRadius = 24.dp)
                .border(1.dp, colors.borderGlass, RoundedCornerShape(24.dp))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onLongPress = { onDelete() },
                        onTap = {
                            if (drawerOpen) {
                                onLaunch()
                            } else {
                                drawerOpen = true
                            }
                        }
                    )
                }
        ) {
            val modifierWithSharedBounds = if (sharedTransitionScope != null && animatedVisibilityScope != null) {
                with(sharedTransitionScope) {
                    Modifier.sharedBounds(
                        sharedContentState = rememberSharedContentState(key = "artifact_${artifact.id}"),
                        animatedVisibilityScope = animatedVisibilityScope
                    )
                }
            } else Modifier

            Column(
                modifier = modifierWithSharedBounds
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(colors.accentCyan.copy(alpha = 0.18f))
                        .border(1.dp, colors.accentCyan, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("📦", fontSize = 32.sp)
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = artifact.taskTitle,
                    color = colors.inkPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        AnimatedVisibility(
            visible = drawerOpen,
            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.glassCardElevated)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                Text(
                    text = "✏️",
                    fontSize = 20.sp,
                    modifier = Modifier.clickable {
                        drawerOpen = false
                        onEdit()
                    }
                )
                Text(
                    text = "▶️",
                    fontSize = 20.sp,
                    modifier = Modifier.clickable {
                        drawerOpen = false
                        onLaunch()
                    }
                )
            }
        }
    }
}

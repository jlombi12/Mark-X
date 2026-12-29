package com.example.mark2.ui.dashboard

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.BriefSpec
import com.example.mark2.data.BriefTagMetadata
import com.example.mark2.data.DeskMetadataCodec
import com.example.mark2.data.OdysseusProject
import com.example.mark2.data.ResolvedProjectNote
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

@Composable
fun OdysseusPane(
    repository: VaultRepository,
    onOpenVaultFile: (File) -> Unit,
    onOpenStationChat: (MarkStation) -> Unit = {},
    onAskMarkWithContext: (station: MarkStation, contextPayload: String, contextLabel: String) -> Unit = { st, _, _ ->
        onOpenStationChat(st)
    }
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()

    val deskPillars by repository.deskPillars.collectAsState()
    val odysseusProfile by repository.odysseusProfile.collectAsState()
    val editorialQueue by repository.editorialQueue.collectAsState()
    val projectNotes by repository.projectNotes.collectAsState()
    val odysseusBriefs by repository.odysseusBriefs.collectAsState()
    val coachTelemetry by repository.coachTelemetry.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val recentMutations by repository.recentMutations.collectAsState()
    val researchStatus by OdysseusEngine.activeResearchStatus.collectAsState()

    var selectedPillarId by remember { mutableStateOf<String?>(null) }
    var expandedProjectId by remember { mutableStateOf<String?>(null) }
    var briefsExpanded by remember { mutableStateOf(false) }

    var showNewProjectDialog by remember { mutableStateOf(false) }
    var showQueueComposer by remember { mutableStateOf(false) }
    var showSparkComposer by remember { mutableStateOf(false) }
    var queueInput by remember { mutableStateOf("") }
    var captureTitle by remember { mutableStateOf("") }
    var captureBody by remember { mutableStateOf("") }

    var briefMetadataList by remember { mutableStateOf<List<BriefTagMetadata>>(emptyList()) }
    var pinnedNotesByProject by remember { mutableStateOf<Map<String, List<ResolvedProjectNote>>>(emptyMap()) }
    var allVaultNoteFiles by remember { mutableStateOf<List<File>>(emptyList()) }

    val queuedTopics = remember(editorialQueue) {
        editorialQueue.filter { it.status.equals("QUEUED", ignoreCase = true) }
    }
    val pillarsById = remember(deskPillars) { deskPillars.associateBy { it.id } }
    val selectedPillar = remember(deskPillars, selectedPillarId) {
        deskPillars.firstOrNull { it.id == selectedPillarId }
    }

    LaunchedEffect(deskPillars, selectedPillarId) {
        if (selectedPillarId != null && deskPillars.none { it.id == selectedPillarId }) {
            selectedPillarId = null
        }
    }

    LaunchedEffect(odysseusProfile.projects, expandedProjectId) {
        if (expandedProjectId != null && odysseusProfile.projects.none { it.id == expandedProjectId }) {
            expandedProjectId = null
        }
    }

    val filteredProjects = remember(odysseusProfile.projects, selectedPillar) {
        val sorted = odysseusProfile.projects.sortedWith(
            compareByDescending<OdysseusProject> { it.status.equals("ACTIVE", ignoreCase = true) }
                .thenByDescending { it.isOnFinalMilestone() }
                .thenByDescending { it.updatedAt }
        )
        if (selectedPillar == null) sorted
        else sorted.filter { it.pillarId == selectedPillar.id }
    }

    val expandedProject = remember(odysseusProfile.projects, expandedProjectId) {
        odysseusProfile.projects.firstOrNull { it.id == expandedProjectId }
    }

    LaunchedEffect(Unit) {
        repository.refreshWorkspaceFiles()
    }

    LaunchedEffect(researchStatus) {
        if (researchStatus == null) {
            repository.reloadOdysseusBriefs()
        }
    }

    // Parse brief tags & resolve pinned notes by stable note ID off the UI thread
    LaunchedEffect(odysseusBriefs, odysseusProfile.projects, recentMutations) {
        val loaded = withContext(Dispatchers.IO) {
            val root = MarkConfig.VAULT_ROOT
            val parsedBriefs = odysseusBriefs.map { file ->
                DeskMetadataCodec.parseBriefMetadata(root, file)
            }
            val resolvedMap = odysseusProfile.projects.associate { proj ->
                proj.id to DeskMetadataCodec.resolvePinnedNotesForProject(root, proj)
            }
            val visibleNotes = if (root.exists() && root.isDirectory) {
                root.walkTopDown()
                    .onEnter { dir ->
                        val lower = dir.name.lowercase(Locale.US)
                        !dir.name.startsWith(".") &&
                            lower !in setOf(
                                "10_system", "01_system", "sessions", "models",
                                "99_archive", ".artifacts", "chat_attachments",
                                "chat-attachments", "chat attachments", "mark-ui", "mark_ui"
                            )
                    }
                    .filter { f ->
                        f.isFile &&
                            f.extension.equals("md", ignoreCase = true) &&
                            !f.name.startsWith(".") &&
                            !f.name.equals("_Project_Overview.md", ignoreCase = true) &&
                            !VaultFileStore.isIgnoredSyncFile(f)
                    }
                    .sortedByDescending { it.lastModified() }
                    .toList()
            } else emptyList()
            Triple(parsedBriefs, resolvedMap, visibleNotes)
        }
        briefMetadataList = loaded.first
        pinnedNotesByProject = loaded.second
        allVaultNoteFiles = loaded.third
    }

    val filteredBriefs = remember(briefMetadataList, selectedPillar, expandedProject, odysseusProfile.projects) {
        DeskMetadataCodec.filterBriefsForFocus(
            briefs = briefMetadataList,
            selectedPillar = selectedPillar,
            selectedProject = expandedProject,
            allProjects = odysseusProfile.projects
        )
    }

    val optInTrackers = remember(filteredProjects) {
        filteredProjects.flatMap { proj ->
            proj.trackers.filter { it.showOnDesk }.map { tr -> proj to tr }
        }
    }

    fun runFocusedBriefNow(topic: String) {
        val clean = topic.trim()
        if (clean.isEmpty()) return
        if (researchStatus != null) {
            Toast.makeText(context, "Research brief already in progress.", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch(Dispatchers.IO) {
            val activeProj = expandedProject ?: filteredProjects.firstOrNull()
            val activePil = selectedPillar ?: activeProj?.pillarId?.let { pillarsById[it] }
            val resultFile = OdysseusEngine.runBriefPipeline(
                context = context,
                repository = repository,
                spec = BriefSpec(
                    topic = clean,
                    pillarId = activePil?.id.orEmpty(),
                    pillarTitle = activePil?.title.orEmpty(),
                    projectId = activeProj?.id.orEmpty(),
                    projectTitle = activeProj?.title.orEmpty()
                ),
                isBackground = false
            )
            withContext(Dispatchers.Main) {
                if (resultFile != null) {
                    Toast.makeText(context, "Brief saved: ${resultFile.name}", Toast.LENGTH_SHORT).show()
                    repository.reloadOdysseusBriefs()
                } else {
                    Toast.makeText(context, "Could not compile brief (check model/network).", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun submitQueueTopic() {
        val clean = queueInput.trim()
        if (clean.isEmpty()) return
        val activeProj = expandedProject ?: filteredProjects.firstOrNull()
        repository.enqueueEditorialTopic(
            topic = clean,
            projectId = activeProj?.id.orEmpty()
        )
        queueInput = ""
        focusManager.clearFocus()
        showQueueComposer = false
        briefsExpanded = true
        Toast.makeText(context, "Queued: $clean", Toast.LENGTH_SHORT).show()
    }

    fun promoteSparkToProject(file: File) {
        val title = file.nameWithoutExtension.replace('_', ' ').trim()
        val preview = readSparkPreview(file)
        val created = repository.upsertOdysseusProject(
            OdysseusProject(
                id = "proj_${UUID.randomUUID().toString().take(8)}",
                title = title,
                status = "ACTIVE",
                pillarId = selectedPillarId.orEmpty(),
                summary = preview,
                notes = preview
            )
        )
        scope.launch(Dispatchers.IO) {
            repository.pinNoteToProject(created.id, file)
        }
        Toast.makeText(context, "Promoted \"$title\" to project", Toast.LENGTH_SHORT).show()
    }

    AnimatedContent(
        targetState = expandedProject,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "desk_workspace_transition"
    ) { activeProject ->
        if (activeProject != null) {
            DeskProjectWorkspaceSheet(
                project = activeProject,
                pillars = deskPillars,
                resolvedNotes = pinnedNotesByProject[activeProject.id].orEmpty(),
                filteredBriefs = filteredBriefs,
                allVaultNoteFiles = allVaultNoteFiles,
                onBack = { expandedProjectId = null },
                onUpdateProject = { updated -> repository.upsertOdysseusProject(updated) },
                onDeleteProject = { id ->
                    repository.deleteOdysseusProject(id)
                    expandedProjectId = null
                },
                onToggleMilestone = { msId -> repository.toggleProjectMilestone(activeProject.id, msId) },
                onAddMilestone = { text -> repository.addProjectMilestone(activeProject.id, text) },
                onUpdateMilestoneWeight = { msId, weightValue ->
                    repository.updateProjectMilestoneWeight(activeProject.id, msId, weightValue)
                },
                onDeleteMilestone = { msId -> repository.deleteProjectMilestone(activeProject.id, msId) },
                onAddSubStep = { msId, text ->
                    repository.addMilestoneSubStep(activeProject.id, msId, text)
                },
                onToggleSubStep = { msId, subStepId ->
                    repository.toggleMilestoneSubStep(activeProject.id, msId, subStepId)
                },
                onDeleteSubStep = { msId, subStepId ->
                    repository.deleteMilestoneSubStep(activeProject.id, msId, subStepId)
                },
                onAddDeadline = { label, dateIso, milestoneId, milestoneTitle ->
                    repository.addProjectDeadline(activeProject.id, label, dateIso, milestoneId, milestoneTitle)
                },
                onToggleDeadline = { dlId ->
                    repository.toggleProjectDeadline(activeProject.id, dlId)
                },
                onDeleteDeadline = { dlId ->
                    repository.deleteProjectDeadline(activeProject.id, dlId)
                },
                onOpenNoteFile = onOpenVaultFile,
                onPinExistingNote = { file ->
                    scope.launch(Dispatchers.IO) {
                        repository.pinNoteToProject(activeProject.id, file)
                    }
                    Toast.makeText(context, "Pinned ${file.nameWithoutExtension.replace('_', ' ')}", Toast.LENGTH_SHORT).show()
                },
                onUnpinNote = { note ->
                    repository.unpinNoteFromProject(activeProject.id, note.noteId, note.file)
                },
                onCreateProjectNote = { title, body ->
                    scope.launch(Dispatchers.IO) {
                        val created = repository.createNoteInProject(activeProject.id, title, body)
                        withContext(Dispatchers.Main) {
                            if (created != null) {
                                Toast.makeText(context, "Saved to ${activeProject.title}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
                onAskMarkAboutProject = { ctx, label ->
                    onAskMarkWithContext(MarkStation.MAIN, ctx, label)
                }
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val collapse = if (listState.firstVisibleItemIndex > 0) 1f
                            else (listState.firstVisibleItemScrollOffset / 180f).coerceIn(0f, 1f)
                            alpha = 1f - (collapse * 0.14f)
                            translationY = -collapse * 3f
                        },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "${MarkWorkspacePage.THE_DESK.label.uppercase(Locale.US)} · PROJECTS & BRIEFS",
                            color = colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = MarkWorkspacePage.THE_DESK.label,
                            color = colors.inkPrimary,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = colors.activePillBg,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { showNewProjectDialog = true }
                        ) {
                            Text(
                                text = "+ Project",
                                color = colors.activePillInk,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                            )
                        }
                        Surface(
                            color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { onOpenStationChat(MarkStation.ODYSSEUS) }
                        ) {
                            Text(
                                text = "Chat ↗",
                                color = colors.accentCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Live research status pill
                AnimatedVisibility(visible = researchStatus != null) {
                    Surface(
                        color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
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

                Spacer(modifier = Modifier.height(10.dp))

                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Editable & Deletable Pillars Filter Rail
                    item(key = "desk_pillars_filter_rail") {
                        DeskPillarsFilterRail(
                            pillars = deskPillars,
                            selectedPillarId = selectedPillarId,
                            onSelectPillar = { selectedPillarId = it },
                            onCreatePillar = { title, subtitle, accentKey ->
                                repository.addDeskPillar(title, subtitle, accentKey)
                            },
                            onUpdatePillar = { id, title, subtitle, accentKey ->
                                repository.updateDeskPillar(id, title, subtitle, accentKey)
                            },
                            onDeletePillar = { id ->
                                repository.deleteDeskPillar(id)
                            }
                        )
                    }

                    // 2. Empty OR Populated Modular Asymmetrical Bento Grid
                    item(key = "desk_bento_grid") {
                        if (filteredProjects.isEmpty()) {
                            DeskEmptyBentoGrid(
                                sparkFiles = projectNotes,
                                optInTrackers = optInTrackers,
                                telemetry = coachTelemetry,
                                onNewProject = { showNewProjectDialog = true },
                                onOpenSparkComposer = { showSparkComposer = true },
                                onOpenVaultFile = onOpenVaultFile,
                                onPromoteSpark = ::promoteSparkToProject,
                                onOpenQueueComposer = { showQueueComposer = true }
                            )
                        } else {
                            DeskPopulatedBentoGrid(
                                projects = filteredProjects,
                                pillarsById = pillarsById,
                                pinnedNotesByProjectId = pinnedNotesByProject,
                                optInTrackers = optInTrackers,
                                telemetry = coachTelemetry,
                                sparkFiles = projectNotes,
                                onExpandProject = { proj -> expandedProjectId = proj.id },
                                onAskMarkForProject = { proj, pil, notes ->
                                    val ctx = DeskMetadataCodec.buildProjectAskMarkContext(proj, pil, notes)
                                    onAskMarkWithContext(MarkStation.MAIN, ctx, "Project: ${proj.title}")
                                },
                                onOpenVaultFile = onOpenVaultFile,
                                onNewProject = { showNewProjectDialog = true },
                                onOpenSparkComposer = { showSparkComposer = true },
                                onPromoteSpark = ::promoteSparkToProject
                            )
                        }
                    }

                    // 3. Collapsible Research Briefs Bento (when populated, or if briefs/queue exist)
                    if (filteredProjects.isNotEmpty() || briefMetadataList.isNotEmpty() || queuedTopics.isNotEmpty()) {
                        item(key = "desk_research_briefs") {
                            DeskResearchBriefsBento(
                                filteredBriefs = filteredBriefs,
                                queuedTopics = queuedTopics,
                                projects = odysseusProfile.projects,
                                pillars = deskPillars,
                                focusLabel = selectedPillar?.title ?: "All",
                                isExpanded = briefsExpanded,
                                onToggleExpanded = { briefsExpanded = !briefsExpanded },
                                onOpenQueueComposer = { showQueueComposer = true },
                                onOpenBriefFile = onOpenVaultFile,
                                onTagBrief = { file, projectId, pillarId ->
                                    repository.tagBriefForDesk(file, projectId, pillarId)
                                    Toast.makeText(context, "Updated brief tags", Toast.LENGTH_SHORT).show()
                                },
                                onRunTopicNow = ::runFocusedBriefNow,
                                onDeleteQueueItem = { id -> repository.removeEditorialQueueItem(id) }
                            )
                        }
                    }
                }
            }
        }
    }

    // --- FULL-SCREEN VOICE-FIRST "+ NEW PROJECT" 4-SLIDE SLIDESHOW ---
    if (showNewProjectDialog) {
        NewProjectVoiceSlideshow(
            existingPillars = deskPillars,
            initialPillarId = selectedPillarId,
            allVaultNoteFiles = allVaultNoteFiles,
            preferences = preferences,
            onDismiss = { showNewProjectDialog = false },
            onSaveProject = { builtProject, suggestedNewPillar, pinnedFiles ->
                var finalPillarId = builtProject.pillarId
                if (finalPillarId.isBlank() && suggestedNewPillar != null) {
                    val createdPillar = repository.addDeskPillar(
                        title = suggestedNewPillar.defaultPillarTitle,
                        subtitle = suggestedNewPillar.defaultPillarSubtitle,
                        accentKey = suggestedNewPillar.accentKey
                    )
                    if (createdPillar != null) {
                        finalPillarId = createdPillar.id
                    }
                }
                val saved = repository.upsertOdysseusProject(
                    builtProject.copy(pillarId = finalPillarId)
                )
                if (pinnedFiles.isNotEmpty()) {
                    scope.launch(Dispatchers.IO) {
                        pinnedFiles.forEach { file ->
                            repository.pinNoteToProject(saved.id, file)
                        }
                    }
                }
                showNewProjectDialog = false
                Toast.makeText(context, "Saved project: ${saved.title}", Toast.LENGTH_SHORT).show()
            }
        )
    }

    // --- DIALOG: QUEUE RESEARCH TOPIC ---
    if (showQueueComposer) {
        AlertDialog(
            onDismissRequest = { showQueueComposer = false },
            containerColor = colors.modalBg,
            titleContentColor = colors.inkPrimary,
            title = { Text("Queue Research Topic", fontWeight = FontWeight.ExtraBold) },
            text = {
                OutlinedTextField(
                    value = queueInput,
                    onValueChange = { queueInput = it },
                    placeholder = { Text("Topic for a focused research brief...") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitQueueTopic() }),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentAmber,
                        unfocusedBorderColor = colors.borderSubtle
                    )
                )
            },
            confirmButton = {
                TextButton(
                    enabled = queueInput.isNotBlank(),
                    onClick = ::submitQueueTopic
                ) { Text("Queue", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = queueInput.isNotBlank(),
                        onClick = {
                            val t = queueInput.trim()
                            queueInput = ""
                            showQueueComposer = false
                            runFocusedBriefNow(t)
                        }
                    ) { Text("Run Now", color = colors.accentCyan) }
                    TextButton(onClick = { showQueueComposer = false }) {
                        Text("Cancel", color = colors.inkMuted)
                    }
                }
            }
        )
    }

    // --- DIALOG: CAPTURE SPARK ---
    if (showSparkComposer) {
        AlertDialog(
            onDismissRequest = { showSparkComposer = false },
            containerColor = colors.modalBg,
            titleContentColor = colors.inkPrimary,
            title = { Text("New Spark", fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = captureTitle,
                        onValueChange = { captureTitle = it },
                        label = { Text("Idea Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = captureBody,
                        onValueChange = { captureBody = it },
                        label = { Text("Quick note...") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = captureTitle.isNotBlank() || captureBody.isNotBlank(),
                    onClick = {
                        val created = repository.createProjectOrInspirationNote(captureTitle, captureBody)
                        if (created != null) {
                            captureTitle = ""
                            captureBody = ""
                            showSparkComposer = false
                            Toast.makeText(context, "Saved spark", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) { Text("Save Spark", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showSparkComposer = false }) {
                    Text("Cancel", color = colors.inkMuted)
                }
            }
        )
    }
}

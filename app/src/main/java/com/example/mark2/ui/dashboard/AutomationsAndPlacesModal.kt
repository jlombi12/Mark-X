package com.example.mark2.ui.dashboard

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import com.example.mark2.ui.theme.MarkIcons
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.core.CronJobItem
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkCronScheduler
import com.example.mark2.core.ScheduleTimeFormatter
import com.example.mark2.data.ProposalItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.ActivityLogEntry
import com.example.mark2.domain.ActivityLogStore
import com.example.mark2.domain.CoreMemoryManager
import com.example.mark2.domain.GeocodedPlaceCandidate
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.PlaceRadiusPreset
import com.example.mark2.domain.ProposalEngine
import com.example.mark2.domain.SavedPlace
import com.example.mark2.domain.SavedPlacesManager
import com.example.mark2.domain.VaultUndoManager
import com.example.mark2.ui.components.MarkGlassDialog
import com.example.mark2.ui.theme.LocalMarkColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ModalBg: Color @Composable get() = LocalMarkColors.current.modalBg
private val CardBg: Color @Composable get() = LocalMarkColors.current.glassCard
private val InputBg: Color @Composable get() = LocalMarkColors.current.glassInput
private val AccentCyan: Color @Composable get() = LocalMarkColors.current.accentCyan
private val AccentGold: Color @Composable get() = LocalMarkColors.current.accentAmber
private val AccentEmerald: Color @Composable get() = LocalMarkColors.current.accentEmerald
private val AccentCoral: Color @Composable get() = LocalMarkColors.current.accentCoral
private val AccentPurple: Color @Composable get() = LocalMarkColors.current.accentPrimary
private val TextWhite: Color @Composable get() = LocalMarkColors.current.inkPrimary
private val TextSoft: Color @Composable get() = LocalMarkColors.current.inkSecondary
private val BorderSubtle: Color @Composable get() = LocalMarkColors.current.borderSubtle

private data class AutomationsInitialSnapshot(
    val jobs: List<CronJobItem>,
    val places: List<SavedPlace>,
    val activities: List<ActivityLogEntry>,
    val availableUndoIds: Set<String>,
    val activityFileExists: Boolean,
    val telemetry: List<CoreMemoryManager.TelemetryEntry>,
    val telemetryFileExists: Boolean
)

@Composable
fun AutomationsAndPlacesModal(
    repository: VaultRepository,
    initialTab: Int = 0,
    showTelemetryTab: Boolean = false,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val workSchedule by repository.workSchedule.collectAsState()
    val scheduleOverrides by repository.scheduleOverrides.collectAsState()
    val proposals by repository.proposals.collectAsState()

    var selectedTab by remember(initialTab, showTelemetryTab) {
        mutableIntStateOf(if (!showTelemetryTab && initialTab == 4) 0 else initialTab)
    } // 0 = Cron, 1 = Proposals, 2 = Places, 3 = Activity, 4 = Telemetry
    var jobs by remember { mutableStateOf<List<CronJobItem>>(emptyList()) }
    var places by remember { mutableStateOf<List<SavedPlace>>(emptyList()) }
    var activities by remember { mutableStateOf<List<ActivityLogEntry>>(emptyList()) }
    var availableUndoIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var activityFileExists by remember { mutableStateOf(false) }
    var telemetry by remember { mutableStateOf<List<CoreMemoryManager.TelemetryEntry>>(emptyList()) }
    var telemetryFileExists by remember { mutableStateOf(false) }

    suspend fun refreshActivitiesOnIo() {
        val (loaded, undoIds, exists) = withContext(Dispatchers.IO) {
            val entries = ActivityLogStore.readRecentEntries(40)
            val ids = entries.asSequence()
                .filter { !it.undone }
                .mapNotNull { it.undoSnapshotId?.takeIf { id -> id.isNotBlank() } }
                .filter { id -> ActivityLogStore.hasSnapshot(id) }
                .toSet()
            Triple(entries, ids, MarkConfig.ACTIVITY_LOG_JSONL.exists())
        }
        activities = loaded
        availableUndoIds = undoIds
        activityFileExists = exists
    }

    suspend fun refreshTelemetryOnIo() {
        val (loaded, exists) = withContext(Dispatchers.IO) {
            CoreMemoryManager.readRecentToolTelemetry(15) to MarkConfig.TOOL_TELEMETRY_LOG.exists()
        }
        telemetry = loaded
        telemetryFileExists = exists
    }

    LaunchedEffect(Unit) {
        val snapshot = withContext(Dispatchers.IO) {
            val loadedJobs = MarkCronScheduler.loadJobs()
            val loadedPlaces = SavedPlacesManager.loadPlaces()
            val loadedActivities = ActivityLogStore.readRecentEntries(40)
            val undoIds = loadedActivities.asSequence()
                .filter { !it.undone }
                .mapNotNull { it.undoSnapshotId?.takeIf { id -> id.isNotBlank() } }
                .filter { id -> ActivityLogStore.hasSnapshot(id) }
                .toSet()
            val loadedTelemetry = CoreMemoryManager.readRecentToolTelemetry(15)
            AutomationsInitialSnapshot(
                jobs = loadedJobs,
                places = loadedPlaces,
                activities = loadedActivities,
                availableUndoIds = undoIds,
                activityFileExists = MarkConfig.ACTIVITY_LOG_JSONL.exists(),
                telemetry = loadedTelemetry,
                telemetryFileExists = MarkConfig.TOOL_TELEMETRY_LOG.exists()
            )
        }
        jobs = snapshot.jobs
        places = snapshot.places
        activities = snapshot.activities
        availableUndoIds = snapshot.availableUndoIds
        activityFileExists = snapshot.activityFileExists
        telemetry = snapshot.telemetry
        telemetryFileExists = snapshot.telemetryFileExists
    }

    // Upgraded cron composer state
    var newJobTitle by remember { mutableStateOf("") }
    var newJobStation by remember { mutableStateOf("MAIN") }
    var newJobType by remember { mutableStateOf("DAILY") }
    var newJobTime by remember { mutableStateOf("09:00") }
    var newJobDayOfWeek by remember { mutableStateOf("") }
    var newJobActionMode by remember { mutableStateOf("STATION_PROMPT") }
    var newJobGate by remember { mutableStateOf("ALWAYS") }
    var newJobPayload by remember { mutableStateOf("") }

    // Quick-pin GPS place + one-shot address search state
    var newZoneTag by remember { mutableStateOf("") }
    var newZoneNote by remember { mutableStateOf("") }
    var selectedRadiusPreset by remember { mutableStateOf(PlaceRadiusPreset.MEDIUM) }
    var isPinning by remember { mutableStateOf(false) }
    var pendingPinAfterPerm by remember { mutableStateOf(false) }
    var addressQuery by remember { mutableStateOf("") }
    var isSearchingAddress by remember { mutableStateOf(false) }
    var addressResults by remember { mutableStateOf<List<GeocodedPlaceCandidate>>(emptyList()) }
    var addressSearchRan by remember { mutableStateOf(false) }

    fun executePinCurrentGps() {
        val tag = newZoneTag.trim()
        if (tag.isBlank()) {
            Toast.makeText(context, "Enter a place name first (e.g. Home)", Toast.LENGTH_SHORT).show()
            return
        }
        isPinning = true
        scope.launch {
            val (msg, reloadedPlaces) = withContext(Dispatchers.IO) {
                val res = SavedPlacesManager.pinCurrentSpot(
                    context = context,
                    name = tag,
                    radiusMeters = selectedRadiusPreset.meters,
                    notes = newZoneNote.trim(),
                    repository = repository
                )
                res.message to SavedPlacesManager.loadPlaces()
            }
            places = reloadedPlaces
            newZoneTag = ""
            newZoneNote = ""
            isPinning = false
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val shouldPin = pendingPinAfterPerm
        pendingPinAfterPerm = false
        if (granted && shouldPin) {
            executePinCurrentGps()
        } else if (!granted) {
            Toast.makeText(context, "Location access is needed to pin this place.", Toast.LENGTH_SHORT).show()
        }
    }

    val pendingProposalCount = remember(proposals) {
        proposals.count { it.status.equals("PENDING", ignoreCase = true) }
    }

    val timeFmt = remember { SimpleDateFormat("EEE h:mm a", Locale.US) }
    val logTimeFmt = remember { SimpleDateFormat("MM/dd HH:mm:ss", Locale.US) }

    MarkGlassDialog(
        onDismissRequest = onDismiss,
        cornerRadius = 22.dp,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier.fillMaxHeight(0.86f)
    ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Automations, Proposals & Places",
                            color = TextWhite,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Scheduled routines, suggestions & saved places",
                            color = TextSoft,
                            fontSize = 10.sp
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = TextSoft,
                        modifier = Modifier
                            .clickable { onDismiss() }
                            .padding(6.dp)
                            .size(18.dp)
                    )
                }

                // Scrollable Tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val tabItems = buildList {
                        add("Routines (${jobs.size})")
                        add("Suggestions ($pendingProposalCount)")
                        add("Places (${places.size})")
                        add("Activity (${activities.size})")
                        if (showTelemetryTab) {
                            add("Logs (${telemetry.size})")
                        }
                    }
                    tabItems.forEachIndexed { idx, label ->
                        val active = selectedTab == idx
                        Surface(
                            color = if (active) AccentCyan else CardBg,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, if (active) AccentCyan else BorderSubtle),
                            modifier = Modifier.clickable {
                                selectedTab = idx
                                scope.launch {
                                    when (idx) {
                                        0 -> jobs = withContext(Dispatchers.IO) { MarkCronScheduler.loadJobs() }
                                        2 -> places = withContext(Dispatchers.IO) { SavedPlacesManager.loadPlaces() }
                                        3 -> refreshActivitiesOnIo()
                                        4 -> refreshTelemetryOnIo()
                                    }
                                }
                            }
                        ) {
                            Text(
                                text = label,
                                color = if (active) ModalBg else TextWhite,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Body
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (selectedTab) {
                        0 -> CronJobsTab(
                            jobs = jobs,
                            timeFmt = timeFmt,
                            newJobTitle = newJobTitle,
                            onTitleChange = { newJobTitle = it },
                            newJobStation = newJobStation,
                            onStationChange = { newJobStation = it },
                            newJobType = newJobType,
                            onTypeChange = { t ->
                                newJobType = t
                                if (t == "PRE_SHIFT" && newJobTime.contains(":")) newJobTime = "60"
                                else if (t == "POST_SHIFT" && newJobTime.contains(":")) newJobTime = "30"
                                else if (t != "PRE_SHIFT" && t != "POST_SHIFT" && !newJobTime.contains(":")) newJobTime = "09:00"
                            },
                            newJobTime = newJobTime,
                            onTimeChange = { newJobTime = it },
                            newJobDayOfWeek = newJobDayOfWeek,
                            onDayOfWeekChange = { newJobDayOfWeek = it },
                            newJobActionMode = newJobActionMode,
                            onActionModeChange = { newJobActionMode = it },
                            newJobGate = newJobGate,
                            onGateChange = { newJobGate = it },
                            newJobPayload = newJobPayload,
                            onPayloadChange = { newJobPayload = it },
                            onToggleJob = { job ->
                                scope.launch {
                                    jobs = withContext(Dispatchers.IO) {
                                        MarkCronScheduler.toggleJobEnabled(context, job.id, workSchedule, scheduleOverrides)
                                    }
                                }
                            },
                            onRunNow = { job ->
                                scope.launch(Dispatchers.IO) {
                                    MarkCronScheduler.triggerJobNow(context, job.id)
                                }
                                Toast.makeText(context, "Running '${job.title}' now...", Toast.LENGTH_SHORT).show()
                            },
                            onDeleteJob = { job ->
                                scope.launch {
                                    jobs = withContext(Dispatchers.IO) {
                                        MarkCronScheduler.deleteJobByQuery(context, job.id)
                                        MarkCronScheduler.loadJobs()
                                    }
                                }
                            },
                            onAddJob = {
                                if (newJobTitle.isNotBlank()) {
                                    val draftTitle = newJobTitle.trim()
                                    val draftPayload = newJobPayload.trim().ifBlank { draftTitle }
                                    val draftDay = newJobDayOfWeek.trim()
                                    val draftStation = newJobStation
                                    val draftType = newJobType
                                    val draftTime = newJobTime.trim().ifBlank { "09:00" }
                                    val draftAction = newJobActionMode
                                    val draftGate = newJobGate
                                    newJobTitle = ""
                                    newJobPayload = ""
                                    newJobDayOfWeek = ""
                                    scope.launch {
                                        jobs = withContext(Dispatchers.IO) {
                                            MarkCronScheduler.addOrUpdateJob(
                                                context = context,
                                                title = draftTitle,
                                                station = draftStation,
                                                scheduleType = draftType,
                                                timeHhmm = draftTime,
                                                dayOfWeek = draftDay,
                                                actionMode = draftAction,
                                                conditionGate = draftGate,
                                                payload = draftPayload,
                                                createdBy = "user",
                                                workSchedule = workSchedule,
                                                scheduleOverrides = scheduleOverrides
                                            )
                                            MarkCronScheduler.loadJobs()
                                        }
                                        Toast.makeText(context, "Smart cron job scheduled", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        )

                        1 -> ProposalsTab(
                            proposals = proposals,
                            onScanNow = {
                                scope.launch {
                                    val found = withContext(Dispatchers.IO) {
                                        repository.syncAndroidCalendar()
                                        ProposalEngine.scanAndQueueProposals(
                                            context = context,
                                            repository = repository,
                                            deliverProactively = false
                                        )
                                    }
                                    val msg = if (found.isEmpty()) {
                                        "Board clear — no new proposals detected"
                                    } else {
                                        "Found ${found.size} new proposal(s)"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            onApprove = { proposal ->
                                scope.launch {
                                    val (_, msg) = withContext(Dispatchers.IO) {
                                        ProposalEngine.approveProposal(
                                            context = context,
                                            proposalId = proposal.id,
                                            repository = repository,
                                            onLaunchResearch = { topic ->
                                                repository.appendAiProactiveMessage(
                                                    sessionId = MarkStation.ODYSSEUS.sessionFileName,
                                                    markText = "Research brief queued: $topic. Open The Desk or reply 'go' to run it now.",
                                                    title = MarkStation.ODYSSEUS.title
                                                )
                                            }
                                        )
                                    }
                                    jobs = withContext(Dispatchers.IO) { MarkCronScheduler.loadJobs() }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            onDismissProposal = { proposal ->
                                scope.launch {
                                    val (_, msg) = withContext(Dispatchers.IO) {
                                        ProposalEngine.dismissProposal(proposal.id, repository)
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        )

                        2 -> PlacesTab(
                            places = places,
                            newZoneTag = newZoneTag,
                            onTagChange = { newZoneTag = it },
                            newZoneNote = newZoneNote,
                            onNoteChange = { newZoneNote = it },
                            selectedRadiusPreset = selectedRadiusPreset,
                            onRadiusPresetChange = { selectedRadiusPreset = it },
                            isPinning = isPinning,
                            onPinCurrentGps = {
                                val tag = newZoneTag.trim()
                                if (tag.isBlank()) {
                                    Toast.makeText(context, "Enter a place name first (e.g. Home)", Toast.LENGTH_SHORT).show()
                                } else {
                                    val hasFine = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.ACCESS_FINE_LOCATION
                                    ) == PackageManager.PERMISSION_GRANTED
                                    val hasCoarse = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (hasFine || hasCoarse) {
                                        executePinCurrentGps()
                                    } else {
                                        pendingPinAfterPerm = true
                                        locationPermissionLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION
                                            )
                                        )
                                    }
                                }
                            },
                            addressQuery = addressQuery,
                            onAddressQueryChange = { addressQuery = it },
                            isSearchingAddress = isSearchingAddress,
                            addressSearchRan = addressSearchRan,
                            addressResults = addressResults,
                            onSubmitAddressSearch = {
                                val q = addressQuery.trim()
                                if (q.isNotBlank() && !isSearchingAddress) {
                                    isSearchingAddress = true
                                    scope.launch {
                                        val found = withContext(Dispatchers.IO) {
                                            SavedPlacesManager.searchAddressOneShot(context, q)
                                        }
                                        addressResults = found
                                        addressSearchRan = true
                                        isSearchingAddress = false
                                    }
                                }
                            },
                            onSaveGeocodedCandidate = { candidate ->
                                scope.launch {
                                    val (saved, reloaded) = withContext(Dispatchers.IO) {
                                        val customTitle = newZoneTag.trim().ifBlank { candidate.displayName }
                                        val s = SavedPlacesManager.savePlace(
                                            place = SavedPlace(
                                                name = SavedPlacesManager.formatPlaceTitle(customTitle),
                                                latitude = candidate.latitude,
                                                longitude = candidate.longitude,
                                                radiusMeters = selectedRadiusPreset.meters,
                                                addressHint = candidate.addressLine,
                                                notes = newZoneNote.trim()
                                            ),
                                            repository = repository
                                        )
                                        s to SavedPlacesManager.loadPlaces()
                                    }
                                    places = reloaded
                                    addressResults = emptyList()
                                    addressQuery = ""
                                    addressSearchRan = false
                                    Toast.makeText(context, "Saved ${saved.name} (${saved.radiusMeters}m)", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onDeletePlace = { place ->
                                scope.launch {
                                    places = withContext(Dispatchers.IO) {
                                        SavedPlacesManager.deletePlace(place.id, repository)
                                        SavedPlacesManager.loadPlaces()
                                    }
                                }
                            }
                        )

                        3 -> RecentActivityTab(
                            entries = activities,
                            availableUndoIds = availableUndoIds,
                            fileExists = activityFileExists,
                            logTimeFmt = logTimeFmt,
                            onRefresh = {
                                scope.launch { refreshActivitiesOnIo() }
                            },
                            onUndo = { entry ->
                                val snapId = entry.undoSnapshotId ?: return@RecentActivityTab
                                scope.launch {
                                    val (_, msg) = withContext(Dispatchers.IO) {
                                        VaultUndoManager.restore(snapId, repository)
                                    }
                                    refreshActivitiesOnIo()
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        )

                        4 -> if (showTelemetryTab) {
                            TelemetryTab(
                                entries = telemetry,
                                fileExists = telemetryFileExists,
                                logTimeFmt = logTimeFmt,
                                onRefresh = {
                                    scope.launch { refreshTelemetryOnIo() }
                                }
                            )
                        }
                    }
                }
            }
    }
}

@Composable
private fun ProposalsTab(
    proposals: List<ProposalItem>,
    onScanNow: () -> Unit,
    onApprove: (ProposalItem) -> Unit,
    onDismissProposal: (ProposalItem) -> Unit
) {
    val pending = remember(proposals) { proposals.filter { it.status.equals("PENDING", true) }.reversed() }
    val history = remember(proposals) { proposals.filterNot { it.status.equals("PENDING", true) }.reversed().take(12) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Surface(
                color = AccentGold.copy(alpha = 0.16f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onScanNow() }
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = MarkIcons.Spark,
                                contentDescription = null,
                                tint = AccentGold,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Run Daily Check Now",
                                color = AccentGold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        Text(
                            text = "Quick scan for schedule conflicts, paused tasks, and meal-plan gaps",
                            color = TextSoft,
                            fontSize = 10.sp
                        )
                    }
                    Text(
                        text = "Scan",
                        color = AccentGold,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        if (pending.isEmpty()) {
            item {
                Text(
                    text = "No pending suggestions yet. Tap Scan above to check your schedule and lists.",
                    color = TextSoft,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(8.dp)
                )
            }
        } else {
            items(pending, key = { it.id }) { prop ->
                val card = remember(prop) { ProposalEngine.toInjectedCard(prop) }
                Surface(
                    color = CardBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = prop.type.replace("_", " "),
                            color = AccentGold,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = prop.title.ifBlank { prop.type },
                            color = TextWhite,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (prop.content.isNotBlank()) {
                            Text(text = prop.content, color = TextSoft, fontSize = 11.5.sp)
                        }
                        if (card.previewLines.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.Black.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                card.previewLines.forEach { line ->
                                    Text(
                                        text = line,
                                        color = AccentCyan,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = AccentEmerald.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, AccentEmerald),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onApprove(prop) }
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 7.dp)) {
                                    Text(
                                        text = "✓ ${prop.actionLabel.ifBlank { "Approve" }}",
                                        color = AccentEmerald,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                            Surface(
                                color = AccentCoral.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, AccentCoral.copy(alpha = 0.7f)),
                                modifier = Modifier.clickable { onDismissProposal(prop) }
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)) {
                                    Text(
                                        text = "✕ Snooze 14d",
                                        color = AccentCoral,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (history.isNotEmpty()) {
            item {
                Text(
                    text = "RECENT HISTORY",
                    color = TextSoft,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            items(history, key = { "hist_${it.id}" }) { prop ->
                val isApproved = prop.status.equals("APPROVED", true)
                Surface(
                    color = CardBg.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, BorderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = prop.title.ifBlank { prop.type },
                            color = TextSoft,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Text(
                            text = if (isApproved) "✓ Approved" else "✕ Snoozed",
                            color = if (isApproved) AccentEmerald else TextSoft,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CronJobsTab(
    jobs: List<CronJobItem>,
    timeFmt: SimpleDateFormat,
    newJobTitle: String,
    onTitleChange: (String) -> Unit,
    newJobStation: String,
    onStationChange: (String) -> Unit,
    newJobType: String,
    onTypeChange: (String) -> Unit,
    newJobTime: String,
    onTimeChange: (String) -> Unit,
    newJobDayOfWeek: String,
    onDayOfWeekChange: (String) -> Unit,
    newJobActionMode: String,
    onActionModeChange: (String) -> Unit,
    newJobGate: String,
    onGateChange: (String) -> Unit,
    newJobPayload: String,
    onPayloadChange: (String) -> Unit,
    onToggleJob: (CronJobItem) -> Unit,
    onRunNow: (CronJobItem) -> Unit,
    onDeleteJob: (CronJobItem) -> Unit,
    onAddJob: () -> Unit
) {
    val needsOffsetTime = newJobType == "PRE_SHIFT" || newJobType == "POST_SHIFT"
    val needsDayField = newJobType == "WEEKLY" || newJobType == "ONCE"
    val needsPayloadField = newJobActionMode == "STATION_PROMPT" || newJobActionMode == "PROPOSAL_PITCH"

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("ADD SMART CRON JOB", color = AccentCyan, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    OutlinedTextField(
                        value = newJobTitle,
                        onValueChange = onTitleChange,
                        placeholder = { Text("Routine title (e.g. Evening Wind-Down)", color = TextSoft, fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextWhite,
                            unfocusedTextColor = TextWhite,
                            focusedContainerColor = InputBg,
                            unfocusedContainerColor = InputBg
                        )
                    )

                    // Station selector
                    Text("AREA", color = TextSoft, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "MAIN" to "Mark",
                            "TASKER" to "Tasks",
                            "SOUS_CHEF" to "Kitchen",
                            "COACH" to "Wellness",
                            "ODYSSEUS" to "Research"
                        ).forEach { (st, label) ->
                            val sel = newJobStation == st
                            Surface(
                                color = if (sel) AccentPurple else InputBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.clickable { onStationChange(st) }
                            ) {
                                Text(
                                    text = label,
                                    color = if (sel) ModalBg else TextWhite,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    // Cadence selector
                    Text("CADENCE", color = TextSoft, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("DAILY", "WEEKLY", "OFF_DAY_MORNING", "PRE_OFF_DAY_EVE", "PRE_SHIFT", "POST_SHIFT", "ONCE").forEach { t ->
                            val sel = newJobType == t
                            Surface(
                                color = if (sel) AccentGold else InputBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.clickable { onTypeChange(t) }
                            ) {
                                Text(
                                    text = t,
                                    color = if (sel) ModalBg else TextWhite,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    // Action mode selector
                    Text("ACTION MODE", color = TextSoft, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("STATION_PROMPT", "REMINDER_TEXT", "PROPOSAL_PITCH", "PROPOSAL_SCAN").forEach { m ->
                            val sel = newJobActionMode == m
                            Surface(
                                color = if (sel) AccentCyan else InputBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.clickable { onActionModeChange(m) }
                            ) {
                                Text(
                                    text = m,
                                    color = if (sel) ModalBg else TextWhite,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    // Condition selector
                    Text("CONDITION", color = TextSoft, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "ALWAYS" to "Always",
                            "ONLY_IF_MEAL_PLAN_EMPTY" to "Meal Plan < 3",
                            "ONLY_IF_SHIFT_COLLISION" to "Schedule Conflict",
                            "ONLY_IF_OFF_DAY" to "Open Day",
                            "ONLY_IF_OFF_DAY_TOMORROW" to "Open Tomorrow",
                            "ONLY_IF_WORKDAY" to "Scheduled Day",
                            "ONLY_IF_GROCERIES_OPEN" to "Groceries Open"
                        ).forEach { (code, label) ->
                            val sel = newJobGate == code
                            Surface(
                                color = if (sel) AccentEmerald else InputBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.clickable { onGateChange(code) }
                            ) {
                                Text(
                                    text = label,
                                    color = if (sel) ModalBg else TextWhite,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    if (needsDayField) {
                        OutlinedTextField(
                            value = newJobDayOfWeek,
                            onValueChange = onDayOfWeekChange,
                            placeholder = {
                                Text(
                                    if (newJobType == "WEEKLY") "Day of week (e.g. Tue)" else "Date (YYYY-MM-DD)",
                                    color = TextSoft,
                                    fontSize = 11.sp
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = TextWhite,
                                unfocusedTextColor = TextWhite,
                                focusedContainerColor = InputBg,
                                unfocusedContainerColor = InputBg
                            )
                        )
                    }

                    if (needsPayloadField) {
                        OutlinedTextField(
                            value = newJobPayload,
                            onValueChange = onPayloadChange,
                            placeholder = {
                                Text(
                                    if (newJobActionMode == "STATION_PROMPT") "Prompt for station (e.g. Check tomorrow's collisions & prep)" else "Proposal pitch description...",
                                    color = TextSoft,
                                    fontSize = 11.sp
                                )
                            },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = TextWhite,
                                unfocusedTextColor = TextWhite,
                                focusedContainerColor = InputBg,
                                unfocusedContainerColor = InputBg
                            )
                        )
                    }

                    val context = LocalContext.current
                    val is24Hour = remember(context) { ScheduleTimeFormatter.isDevice24Hour(context) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (needsOffsetTime) {
                            OutlinedTextField(
                                value = newJobTime,
                                onValueChange = onTimeChange,
                                placeholder = {
                                    Text(
                                        "Offset mins (e.g. 60)",
                                        color = TextSoft,
                                        fontSize = 11.sp
                                    )
                                },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = TextWhite,
                                    unfocusedTextColor = TextWhite,
                                    focusedContainerColor = InputBg,
                                    unfocusedContainerColor = InputBg
                                )
                            )
                        } else {
                            Surface(
                                color = InputBg,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, BorderSubtle),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        val parsed = ScheduleTimeFormatter.parseTimeString(newJobTime)
                                        showNativeTimePicker(
                                            context = context,
                                            isDark = true,
                                            initialHour = parsed?.first ?: 9,
                                            initialMinute = parsed?.second ?: 0
                                        ) { h, m ->
                                            onTimeChange(ScheduleTimeFormatter.formatCanonical24h(h, m))
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "⏰ ${ScheduleTimeFormatter.formatTimeStringForDisplay(newJobTime.ifBlank { "09:00" }, is24Hour)}",
                                        color = TextWhite,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Pick",
                                        color = AccentCyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        Button(
                            onClick = onAddJob,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = ModalBg)
                        ) {
                            Text("+ Add", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        items(jobs, key = { it.id }) { job ->
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (job.enabled) AccentCyan.copy(alpha = 0.45f) else BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = job.title,
                                color = TextWhite,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val nextStr = if (job.nextRunAt > 0L) timeFmt.format(Date(job.nextRunAt)) else "Paused"
                            Text(
                                text = "${job.station} • ${job.actionMode} • ${job.scheduleType} @ ${job.timeHhmm}",
                                color = AccentCyan,
                                fontSize = 10.5.sp
                            )
                            Text(
                                text = buildString {
                                    append("Next: $nextStr")
                                    if (job.conditionGate.isNotBlank() && job.conditionGate != "ALWAYS") {
                                        append(" • ${job.conditionGate}")
                                    }
                                },
                                color = TextSoft,
                                fontSize = 10.5.sp
                            )
                            if (job.lastStatus.isNotBlank()) {
                                Text(
                                    text = "Last: ${job.lastStatus}",
                                    color = if (job.lastStatus.startsWith("Error")) AccentCoral else AccentEmerald,
                                    fontSize = 10.sp
                                )
                            }
                        }
                        Switch(
                            checked = job.enabled,
                            onCheckedChange = { onToggleJob(job) },
                            colors = SwitchDefaults.colors(checkedThumbColor = ModalBg, checkedTrackColor = AccentEmerald)
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            color = AccentEmerald.copy(alpha = 0.22f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, AccentEmerald),
                            modifier = Modifier.clickable { onRunNow(job) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = AccentEmerald,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Run Now",
                                    color = AccentEmerald,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                        if (job.createdBy != "system") {
                            Surface(
                                color = AccentCoral.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, AccentCoral),
                                modifier = Modifier.clickable { onDeleteJob(job) }
                            ) {
                                Text(
                                    text = "Delete",
                                    color = AccentCoral,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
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
private fun PlacesTab(
    places: List<SavedPlace>,
    newZoneTag: String,
    onTagChange: (String) -> Unit,
    newZoneNote: String,
    onNoteChange: (String) -> Unit,
    selectedRadiusPreset: PlaceRadiusPreset,
    onRadiusPresetChange: (PlaceRadiusPreset) -> Unit,
    isPinning: Boolean,
    onPinCurrentGps: () -> Unit,
    addressQuery: String,
    onAddressQueryChange: (String) -> Unit,
    isSearchingAddress: Boolean,
    addressSearchRan: Boolean,
    addressResults: List<GeocodedPlaceCandidate>,
    onSubmitAddressSearch: () -> Unit,
    onSaveGeocodedCandidate: (GeocodedPlaceCandidate) -> Unit,
    onDeletePlace: (SavedPlace) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SAVE THIS SPOT (100% OFFLINE)", color = AccentEmerald, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    OutlinedTextField(
                        value = newZoneTag,
                        onValueChange = onTagChange,
                        placeholder = { Text("Place name (e.g. Home, Work, Trader Joe's)", color = TextSoft, fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextWhite,
                            unfocusedTextColor = TextWhite,
                            focusedContainerColor = InputBg,
                            unfocusedContainerColor = InputBg
                        )
                    )
                    OutlinedTextField(
                        value = newZoneNote,
                        onValueChange = onNoteChange,
                        placeholder = { Text("Optional note (e.g. grab produce here)", color = TextSoft, fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextWhite,
                            unfocusedTextColor = TextWhite,
                            focusedContainerColor = InputBg,
                            unfocusedContainerColor = InputBg
                        )
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PlaceRadiusPreset.entries.forEach { preset ->
                            val selected = selectedRadiusPreset == preset
                            Surface(
                                color = if (selected) AccentEmerald.copy(alpha = 0.22f) else InputBg,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, if (selected) AccentEmerald else BorderSubtle),
                                modifier = Modifier.clickable { onRadiusPresetChange(preset) }
                            ) {
                                Text(
                                    text = "${preset.label} ${preset.meters}m",
                                    color = if (selected) TextWhite else TextSoft,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    Button(
                        onClick = onPinCurrentGps,
                        enabled = !isPinning,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = ModalBg),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Place,
                                contentDescription = null,
                                tint = ModalBg,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (isPinning) "Reading GPS..." else "Save This Spot",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }

        item {
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, BorderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OPTIONAL ADDRESS / PLACE SEARCH", color = AccentCyan, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    Text(
                        text = "Mark stays offline by default and only knows places you save.",
                        color = TextSoft,
                        fontSize = 11.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = addressQuery,
                            onValueChange = onAddressQueryChange,
                            placeholder = { Text("Search an address or store once...", color = TextSoft, fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = TextWhite,
                                unfocusedTextColor = TextWhite,
                                focusedContainerColor = InputBg,
                                unfocusedContainerColor = InputBg
                            )
                        )
                        Button(
                            onClick = onSubmitAddressSearch,
                            enabled = addressQuery.isNotBlank() && !isSearchingAddress,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = ModalBg)
                        ) {
                            Text(if (isSearchingAddress) "..." else "Find", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                    if (addressResults.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            addressResults.forEach { cand ->
                                Surface(
                                    color = InputBg,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSaveGeocodedCandidate(cand) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(cand.displayName, color = TextWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            Text(cand.addressLine, color = TextSoft, fontSize = 10.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text("Save", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            }
                        }
                    } else if (addressSearchRan && !isSearchingAddress) {
                        Text("No matching address found on this device.", color = TextSoft, fontSize = 11.sp)
                    }
                }
            }
        }

        if (places.isEmpty()) {
            item {
                Text(
                    text = "No places saved yet. Pin your current spot, share from Google Maps, or search once above.",
                    color = TextSoft,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(8.dp)
                )
            }
        } else {
            items(places, key = { it.id }) { place ->
                Surface(
                    color = CardBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, BorderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Place,
                                    contentDescription = null,
                                    tint = AccentEmerald,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(text = place.name, color = TextWhite, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "${place.radiusMeters}m",
                                    color = TextSoft,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = place.addressHint.ifBlank {
                                    if (place.hasValidCoordinates()) {
                                        String.format(Locale.US, "%.4f, %.4f", place.latitude, place.longitude)
                                    } else {
                                        "Saved by name (no GPS pin yet)"
                                    }
                                },
                                color = AccentCyan,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val linkedSummary = buildList {
                                if (place.linkedListPaths.isNotEmpty()) add("${place.linkedListPaths.size} list(s)")
                                if (place.linkedNotePaths.isNotEmpty()) add("${place.linkedNotePaths.size} note(s)")
                                if (place.linkedTaskTitles.isNotEmpty()) add("${place.linkedTaskTitles.size} task(s)")
                            }.joinToString(" • ")
                            if (linkedSummary.isNotBlank()) {
                                Text(
                                    text = "Auto-linked: $linkedSummary",
                                    color = AccentEmerald,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            if (place.notes.isNotBlank()) {
                                Text(text = place.notes, color = TextSoft, fontSize = 11.sp)
                            }
                        }
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Delete place",
                            tint = AccentCoral,
                            modifier = Modifier
                                .clickable { onDeletePlace(place) }
                                .padding(6.dp)
                                .size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryTab(
    entries: List<CoreMemoryManager.TelemetryEntry>,
    fileExists: Boolean,
    logTimeFmt: SimpleDateFormat,
    onRefresh: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (fileExists) "Log active: .artifacts/tool_telemetry.jsonl" else "No tool_telemetry.jsonl file created yet",
                color = if (fileExists) AccentEmerald else AccentGold,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, AccentCyan),
                modifier = Modifier.clickable { onRefresh() }
            ) {
                Text(
                    text = "↻ Refresh",
                    color = AccentCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        if (entries.isEmpty()) {
            Text(
                text = "No native tool calls logged yet. Send a tool-triggering message (e.g. schedule override or grocery add) and tap Refresh.",
                color = TextSoft,
                fontSize = 12.sp,
                modifier = Modifier.padding(8.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(
                    items = entries,
                    key = { idx, e -> "${e.timestampMs}_${e.station}_${e.tool}_$idx" }
                ) { _, e ->
                    Surface(
                        color = CardBg,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (e.ok) AccentEmerald.copy(alpha = 0.45f) else AccentCoral.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${if (e.ok) "✓" else "✕"} ${e.station} • ${e.tool}",
                                    color = if (e.ok) AccentEmerald else AccentCoral,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = "${e.latencyMs}ms • ${logTimeFmt.format(Date(e.timestampMs))}",
                                    color = TextSoft,
                                    fontSize = 10.sp
                                )
                            }
                            if (e.args.isNotBlank()) {
                                Text(
                                    text = "args: ${e.args}",
                                    color = AccentCyan,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = e.receipt,
                                color = TextWhite,
                                fontSize = 11.sp,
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

@Composable
private fun RecentActivityTab(
    entries: List<ActivityLogEntry>,
    availableUndoIds: Set<String>,
    fileExists: Boolean,
    logTimeFmt: SimpleDateFormat,
    onRefresh: () -> Unit,
    onUndo: (ActivityLogEntry) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (fileExists) "Recent activity history" else "No activity recorded yet",
                color = if (fileExists) AccentEmerald else AccentGold,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Surface(
                color = CardBg,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, AccentCyan),
                modifier = Modifier.clickable { onRefresh() }
            ) {
                Text(
                    text = "↻ Refresh",
                    color = AccentCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        if (entries.isEmpty()) {
            Text(
                text = "Recent tool and background vault changes will appear here with 1-Tap Undo.",
                color = TextSoft,
                fontSize = 12.sp,
                modifier = Modifier.padding(8.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(entries, key = { it.id }) { entry ->
                    val canUndo = !entry.undone && !entry.undoSnapshotId.isNullOrBlank() &&
                        entry.undoSnapshotId in availableUndoIds
                    Surface(
                        color = CardBg,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            1.dp,
                            if (entry.undone) BorderSubtle else AccentCyan.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "${entry.station} • ${entry.action}",
                                    color = if (entry.undone) TextSoft else AccentCyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = entry.summary,
                                    color = if (entry.undone) TextSoft else TextWhite,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val filesLabel = entry.affectedFiles.joinToString(", ")
                                val meta = listOf(
                                    logTimeFmt.format(Date(entry.timestampMs)),
                                    filesLabel
                                ).filter { it.isNotBlank() }.joinToString(" • ")
                                Text(
                                    text = meta,
                                    color = TextSoft,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            when {
                                entry.undone -> {
                                    Text(
                                        text = "Undone",
                                        color = TextSoft,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                canUndo -> {
                                    Surface(
                                        color = AccentGold.copy(alpha = 0.18f),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.7f)),
                                        modifier = Modifier.clickable { onUndo(entry) }
                                    ) {
                                        Text(
                                            text = "↩ Undo",
                                            color = AccentGold,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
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
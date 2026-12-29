package com.example.mark2.ui.dashboard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.AndroidCalendarBridge
import com.example.mark2.data.HealthConnectBridge
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.VaultFolderSelectionResult
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.domain.MarkEvalHarness
import com.example.mark2.domain.NetworkProofMonitor
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.ModelDownloadManager
import com.example.mark2.ui.components.MarkGlassCard
import com.example.mark2.ui.components.MarkGlassDialog
import com.example.mark2.ui.components.MarkTactileButton
import com.example.mark2.ui.components.MarkTactileButtonVariant
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkAnimatedSkyBackdrop
import com.example.mark2.ui.theme.MarkBrandPalette
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.MarkThemeMode
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private enum class SettingsSubScreen(val title: String) {
    ROOT("Settings"),
    CALENDAR("Calendar"),
    HEALTH_CONNECT("Health Connect"),
    NOTIFICATIONS("Notifications"),
    PRIVATE_FOLDER("Private Folder"),
    DEVELOPER_DIAGNOSTICS("Developer & Diagnostics")
}

/**
 * Calm, full-screen Settings destination organized around strict progressive disclosure:
 * 1. Appearance (System | Light | Dark)
 * 2. Connections & Storage (Calendar, Health Connect, Notifications, Private Folder)
 * 3. Workspace Packs (Kitchen, Wellness, Research Desk)
 * 4. Privacy & Help (Web Lookup, Replay Intro, Developer & Diagnostics)
 */
@Composable
fun MarkVDiagnosticsModal(
    repository: VaultRepository,
    @Suppress("UNUSED_PARAMETER") backendStatus: String,
    preferences: MarkPreferences,
    @Suppress("UNUSED_PARAMETER") onOpenVoiceStudio: () -> Unit,
    onOpenAutomations: () -> Unit,
    onOpenToolTelemetry: () -> Unit = {},
    onPreviewOnboarding: () -> Unit = {},
    onReplayWalkthrough: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LocalMarkColors.current
    val reducedMotion = rememberReducedMotionEnabled()
    val currentThemeMode = MarkThemeMode.fromStorage(preferences.themeMode)

    var subScreen by remember { mutableStateOf(SettingsSubScreen.ROOT) }
    var showFirecrawlWizard by remember { mutableStateOf(false) }

    val persistedTreeUri by VaultStorageManager.persistedTreeUri.collectAsState()
    val folderDisplayName by VaultStorageManager.vaultFolderDisplayName.collectAsState()
    val persistedModelsTreeUri by VaultStorageManager.persistedModelsTreeUri.collectAsState()
    val customModelsFolderDisplayName by VaultStorageManager.customModelsFolderDisplayName.collectAsState()
    val activeModelsLocation = VaultStorageManager.resolveActiveModelsLocationLabel(
        vaultTreeUri = persistedTreeUri,
        vaultFolderName = folderDisplayName,
        customModelsTreeUri = persistedModelsTreeUri,
        customModelsFolderName = customModelsFolderDisplayName
    )
    var vaultFolderError by remember { mutableStateOf("") }
    val searchApiKeys by repository.searchApiKeys.collectAsState()
    val availableCalendars by repository.availableCalendars.collectAsState()
    val deviceCalendarEvents by repository.deviceCalendarEvents.collectAsState()
    val syncConflicts by repository.syncConflicts.collectAsState()
    val memoryConflicts by repository.memoryConflicts.collectAsState()
    val activeWebProvider by NetworkProofMonitor.activeWebProvider.collectAsState()
    val metrics by LlmEngine.lastMetrics.collectAsState()
    val evalState by MarkEvalHarness.state.collectAsState()
    val healthSnapshot by repository.healthSnapshot.collectAsState()

    var hasCalendarPerms by remember { mutableStateOf(AndroidCalendarBridge.hasFullPermissions(context)) }
    var hasNotificationPerm by remember { mutableStateOf(areNotificationsAllowed(context)) }
    var healthAvailable by remember { mutableStateOf(false) }
    var healthConnected by remember { mutableStateOf(healthSnapshot.permissionsGranted) }

    var expandedWriteCalMenu by remember { mutableStateOf(false) }
    var expandedWorkCalMenu by remember { mutableStateOf(false) }
    var sessionTxBytes by remember { mutableLongStateOf(NetworkProofMonitor.sessionTxBytes()) }
    var sessionRxBytes by remember { mutableLongStateOf(NetworkProofMonitor.sessionRxBytes()) }
    var isAirGapped by remember { mutableStateOf(NetworkProofMonitor.isAirGapped(context)) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCalendarPerms = AndroidCalendarBridge.hasFullPermissions(context)
                hasNotificationPerm = areNotificationsAllowed(context)
                repository.refreshCalendarPermissionState()
                scope.launch {
                    val avail = withContext(Dispatchers.IO) { HealthConnectBridge.isAvailable(context) }
                    healthAvailable = avail
                    if (avail) {
                        healthConnected = withContext(Dispatchers.IO) {
                            HealthConnectBridge.hasAnyPermission(context)
                        }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            repository.refreshSyncConflicts()
        }
        repository.refreshCalendarPermissionState()
        val avail = withContext(Dispatchers.IO) { HealthConnectBridge.isAvailable(context) }
        healthAvailable = avail
        if (avail) {
            healthConnected = withContext(Dispatchers.IO) {
                HealthConnectBridge.hasAnyPermission(context)
            }
        }
    }

    LaunchedEffect(subScreen) {
        if (subScreen != SettingsSubScreen.DEVELOPER_DIAGNOSTICS) return@LaunchedEffect
        while (subScreen == SettingsSubScreen.DEVELOPER_DIAGNOSTICS) {
            sessionTxBytes = NetworkProofMonitor.sessionTxBytes()
            sessionRxBytes = NetworkProofMonitor.sessionRxBytes()
            isAirGapped = NetworkProofMonitor.isAirGapped(context)
            delay(1000L)
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            when (val selection = VaultStorageManager.persistTreeUriDetailed(context, uri)) {
                is VaultFolderSelectionResult.Success -> {
                    vaultFolderError = ""
                    repository.onVaultTreeUriGranted(selection.uri)
                    scope.launch(Dispatchers.IO) {
                        ModelDownloadManager.refreshLocalScanOnly(context)
                        val foundChat = ModelDownloadManager.listInstalledLocalChatModels(context).firstOrNull()
                        if (foundChat != null) {
                            VaultStorageManager.setSelectedChatModelName(context, foundChat.fileName)
                            LlmEngine.loadModels(
                                context = context,
                                chatModelName = foundChat.fileName,
                                embedModelName = preferences.embedModel,
                                forceReload = true
                            )
                        }
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                context,
                                "Saving to /${selection.displayName}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                is VaultFolderSelectionResult.Error -> {
                    vaultFolderError = selection.userMessage
                    Toast.makeText(context, selection.userMessage, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val calendarPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val ok = (grants[Manifest.permission.READ_CALENDAR] == true) &&
            (grants[Manifest.permission.WRITE_CALENDAR] == true)
        hasCalendarPerms = ok
        repository.refreshCalendarPermissionState()
        if (ok) {
            repository.syncAndroidCalendar()
            Toast.makeText(context, "Calendar connected", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Calendar access stays optional", Toast.LENGTH_SHORT).show()
        }
    }

    val healthPermissionLauncher = rememberLauncherForActivityResult(
        contract = HealthConnectBridge.createPermissionRequestContract()
    ) { grantedSet ->
        scope.launch {
            val anyGranted = HealthConnectBridge.REQUIRED_PERMISSIONS.any { it in grantedSet }
            healthConnected = anyGranted
            if (anyGranted) {
                repository.syncHealthConnect()
                Toast.makeText(context, "Health Connect synced", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Health Connect stays optional", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        hasNotificationPerm = areNotificationsAllowed(context)
        Toast.makeText(
            context,
            if (hasNotificationPerm) "Notifications enabled" else "You can enable notifications in system settings",
            Toast.LENGTH_SHORT
        ).show()
    }

    BackHandler {
        if (subScreen != SettingsSubScreen.ROOT) subScreen = SettingsSubScreen.ROOT
        else onDismiss()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        MarkAnimatedSkyBackdrop(
            skyProgress = 0.12f,
            colors = colors,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Standard full-screen Top App Bar (replaces cramped dialog & floating Close button)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = colors.glassCard.copy(alpha = 0.72f),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier
                        .size(38.dp)
                        .tactilePressScale()
                        .semantics {
                            contentDescription = "Back"
                            role = Role.Button
                        }
                        .clickable {
                            if (subScreen != SettingsSubScreen.ROOT) subScreen = SettingsSubScreen.ROOT
                            else onDismiss()
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = MarkIcons.ArrowBack,
                            contentDescription = null,
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text(
                    text = subScreen.title,
                    color = colors.inkPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            AnimatedContent(
                targetState = subScreen,
                transitionSpec = {
                    if (reducedMotion) fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                    else fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(140, easing = FastOutSlowInEasing))
                },
                label = "settings_subscreen",
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) { current ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    when (current) {
                        SettingsSubScreen.ROOT -> {
                            // 1. APPEARANCE — Inline System | Light | Dark segmented pill
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSectionLabel("APPEARANCE")
                                MarkGlassCard(
                                    cornerRadius = 18.dp,
                                    contentPadding = PaddingValues(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        listOf(
                                            MarkThemeMode.SYSTEM to "System",
                                            MarkThemeMode.LIGHT to "Light",
                                            MarkThemeMode.DARK to "Dark"
                                        ).forEach { (mode, label) ->
                                            val selected = currentThemeMode == mode
                                            Surface(
                                                color = if (selected) colors.activePillBg else Color.Transparent,
                                                shape = RoundedCornerShape(13.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .tactilePressScale()
                                                    .clickable { repository.setThemeMode(mode) }
                                            ) {
                                                Text(
                                                    text = label,
                                                    color = if (selected) colors.activePillInk else colors.inkSecondary,
                                                    fontSize = 13.sp,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    textAlign = TextAlign.Center,
                                                    modifier = Modifier.padding(vertical = 10.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // 2. CONNECTIONS & STORAGE — crisp single-line rows
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSectionLabel("CONNECTIONS & STORAGE")
                                MarkGlassCard(
                                    cornerRadius = 18.dp,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column {
                                        SettingsNavRow(
                                            icon = Icons.Rounded.DateRange,
                                            title = "Calendar",
                                            value = if (hasCalendarPerms) "Connected" else "Off",
                                            valueColor = if (hasCalendarPerms) colors.accentEmerald else colors.inkMuted,
                                            onClick = { subScreen = SettingsSubScreen.CALENDAR }
                                        )
                                        SettingsDivider()
                                        SettingsNavRow(
                                            icon = MarkIcons.Wellness,
                                            title = "Health Connect",
                                            value = when {
                                                !healthAvailable -> "Not installed"
                                                healthConnected -> "Connected"
                                                else -> "Off"
                                            },
                                            valueColor = if (healthConnected) colors.accentEmerald else colors.inkMuted,
                                            onClick = { subScreen = SettingsSubScreen.HEALTH_CONNECT }
                                        )
                                        SettingsDivider()
                                        SettingsNavRow(
                                            icon = Icons.Rounded.Notifications,
                                            title = "Notifications",
                                            value = if (hasNotificationPerm) "On" else "Off",
                                            valueColor = if (hasNotificationPerm) colors.accentEmerald else colors.inkMuted,
                                            onClick = { subScreen = SettingsSubScreen.NOTIFICATIONS }
                                        )
                                        SettingsDivider()
                                        SettingsNavRow(
                                            icon = MarkIcons.Folder,
                                            title = "Private Folder",
                                            value = if (persistedTreeUri != null) {
                                                folderDisplayName.ifBlank { "Custom" }
                                            } else {
                                                "App Storage"
                                            },
                                            valueColor = if (persistedTreeUri != null) colors.accentEmerald else colors.inkMuted,
                                            onClick = { subScreen = SettingsSubScreen.PRIVATE_FOLDER }
                                        )
                                    }
                                }
                            }

                            // 3. WORKSPACE PACKS — clean toggles with 3-word subtitles
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSectionLabel("WORKSPACE PACKS")
                                MarkGlassCard(
                                    cornerRadius = 18.dp,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column {
                                        SettingsPackToggleRow(
                                            icon = MarkIcons.Utensils,
                                            title = "Kitchen",
                                            subtitle = "Meals & groceries",
                                            checked = preferences.enableKitchenPack,
                                            onCheckedChange = { repository.setKitchenPackEnabled(it) }
                                        )
                                        SettingsDivider()
                                        SettingsPackToggleRow(
                                            icon = MarkIcons.Wellness,
                                            title = "Wellness",
                                            subtitle = "Habits & sleep",
                                            checked = preferences.enableHealthPack,
                                            onCheckedChange = { repository.setHealthPackEnabled(it) }
                                        )
                                        SettingsDivider()
                                        SettingsPackToggleRow(
                                            icon = MarkIcons.Library,
                                            title = "Research Desk",
                                            subtitle = "Projects & notes",
                                            checked = preferences.enableDeskPack,
                                            onCheckedChange = { repository.setDeskPackEnabled(it) }
                                        )
                                    }
                                }
                            }

                            // 4. PRIVACY & HELP — Web Lookup toggle, Replay Intro, Developer & Diagnostics
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsSectionLabel("PRIVACY & HELP")
                                MarkGlassCard(
                                    cornerRadius = 18.dp,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column {
                                        SettingsPackToggleRow(
                                            icon = MarkIcons.Globe,
                                            title = "Web Lookup",
                                            subtitle = "Check live facts when you ask",
                                            checked = preferences.allowWebLookup,
                                            onCheckedChange = { repository.setAllowWebLookup(it) }
                                        )
                                        SettingsDivider()
                                        SettingsNavRow(
                                            icon = MarkIcons.Spark,
                                            title = "Replay Intro",
                                            value = "",
                                            onClick = {
                                                onDismiss()
                                                onPreviewOnboarding()
                                            }
                                        )
                                        SettingsDivider()
                                        SettingsNavRow(
                                            icon = MarkIcons.Sliders,
                                            title = "Developer & Diagnostics",
                                            value = "",
                                            onClick = { subScreen = SettingsSubScreen.DEVELOPER_DIAGNOSTICS }
                                        )
                                    }
                                }
                            }
                        }

                        SettingsSubScreen.CALENDAR -> {
                            SubScreenIntroText("Sync your calendar so Mark sees upcoming events and protects your free time.")
                            MarkGlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (hasCalendarPerms) "${deviceCalendarEvents.size} events synced" else "Not connected",
                                            color = colors.inkPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        StatusBadgePill(
                                            text = if (hasCalendarPerms) "Connected" else "Off",
                                            color = if (hasCalendarPerms) colors.accentEmerald else colors.inkMuted
                                        )
                                    }
                                    MarkTactileButton(
                                        onClick = {
                                            if (hasCalendarPerms) {
                                                openAppDetailsSettings(context)
                                            } else {
                                                calendarPermLauncher.launch(
                                                    arrayOf(
                                                        Manifest.permission.READ_CALENDAR,
                                                        Manifest.permission.WRITE_CALENDAR
                                                    )
                                                )
                                            }
                                        },
                                        variant = if (hasCalendarPerms) MarkTactileButtonVariant.SECONDARY else MarkTactileButtonVariant.PRIMARY,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = if (hasCalendarPerms) "Manage Permission" else "Connect Calendar",
                                            color = if (hasCalendarPerms) colors.inkPrimary else Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    if (hasCalendarPerms) {
                                        val writableCals = availableCalendars.filter { it.isWritable }
                                        val selectedWriteLabel = writableCals
                                            .firstOrNull { it.id == preferences.calendarWriteId }
                                            ?.displayName ?: "Auto (Primary Calendar)"
                                        Box {
                                            Surface(
                                                color = colors.glassInput,
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, colors.borderSubtle),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { expandedWriteCalMenu = true }
                                            ) {
                                                Text(
                                                    text = "Save new events to: $selectedWriteLabel  ▾",
                                                    color = colors.inkPrimary,
                                                    fontSize = 12.5.sp,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = expandedWriteCalMenu,
                                                onDismissRequest = { expandedWriteCalMenu = false }
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("Auto (Primary Calendar)") },
                                                    onClick = {
                                                        repository.setCalendarWriteId(-1L)
                                                        expandedWriteCalMenu = false
                                                    }
                                                )
                                                writableCals.forEach { cal ->
                                                    DropdownMenuItem(
                                                        text = { Text("${cal.displayName} (${cal.accountName})") },
                                                        onClick = {
                                                            repository.setCalendarWriteId(cal.id)
                                                            expandedWriteCalMenu = false
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        val selectedWorkLabel = availableCalendars
                                            .firstOrNull { it.id == preferences.calendarWorkShiftId }
                                            ?.displayName ?: "None"
                                        Box {
                                            Surface(
                                                color = colors.glassInput,
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, colors.borderSubtle),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { expandedWorkCalMenu = true }
                                            ) {
                                                Text(
                                                    text = "Work schedule calendar: $selectedWorkLabel  ▾",
                                                    color = colors.inkSecondary,
                                                    fontSize = 12.5.sp,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = expandedWorkCalMenu,
                                                onDismissRequest = { expandedWorkCalMenu = false }
                                            ) {
                                                DropdownMenuItem(
                                                    text = { Text("None") },
                                                    onClick = {
                                                        repository.setCalendarWorkShiftId(-1L)
                                                        expandedWorkCalMenu = false
                                                    }
                                                )
                                                availableCalendars.forEach { cal ->
                                                    DropdownMenuItem(
                                                        text = { Text("${cal.displayName} (${cal.accountName})") },
                                                        onClick = {
                                                            repository.setCalendarWorkShiftId(cal.id)
                                                            expandedWorkCalMenu = false
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        if (preferences.calendarWorkShiftId > 0L) {
                                            var keywordDraft by remember(preferences.calendarWorkShiftKeyword) {
                                                mutableStateOf(preferences.calendarWorkShiftKeyword)
                                            }
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                OutlinedTextField(
                                                    value = keywordDraft,
                                                    onValueChange = { keywordDraft = it },
                                                    placeholder = {
                                                        Text("Schedule keyword (optional)", color = colors.inkMuted, fontSize = 12.sp)
                                                    },
                                                    singleLine = true,
                                                    modifier = Modifier.weight(1f),
                                                    shape = RoundedCornerShape(10.dp),
                                                    textStyle = LocalTextStyle.current.copy(fontSize = 12.5.sp),
                                                    colors = OutlinedTextFieldDefaults.colors(
                                                        focusedTextColor = colors.inkPrimary,
                                                        unfocusedTextColor = colors.inkPrimary,
                                                        focusedContainerColor = colors.glassInput,
                                                        unfocusedContainerColor = colors.glassInput,
                                                        focusedBorderColor = MarkBrandPalette.BrandOrange,
                                                        unfocusedBorderColor = colors.borderSubtle
                                                    )
                                                )
                                                Surface(
                                                    color = MarkBrandPalette.BrandOrange,
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier.clickable {
                                                        repository.setCalendarWorkShiftKeyword(keywordDraft)
                                                        Toast.makeText(
                                                            context,
                                                            if (keywordDraft.isBlank()) "Filter cleared" else "Filter saved",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                ) {
                                                    Text(
                                                        text = "Save",
                                                        color = Color.White,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        SettingsSubScreen.HEALTH_CONNECT -> {
                            SubScreenIntroText("Read sleep, steps, and workouts locally on your phone for Wellness summaries.")
                            MarkGlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = when {
                                                !healthAvailable -> "Health Connect is not installed"
                                                healthConnected -> "Connected on-device"
                                                else -> "Not connected"
                                            },
                                            color = colors.inkPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        StatusBadgePill(
                                            text = when {
                                                !healthAvailable -> "Unavailable"
                                                healthConnected -> "Connected"
                                                else -> "Off"
                                            },
                                            color = if (healthConnected) colors.accentEmerald else colors.inkMuted
                                        )
                                    }
                                    if (healthAvailable) {
                                        MarkTactileButton(
                                            onClick = {
                                                if (healthConnected) {
                                                    scope.launch {
                                                        repository.syncHealthConnect()
                                                        Toast.makeText(context, "Health Connect synced", Toast.LENGTH_SHORT).show()
                                                    }
                                                } else {
                                                    healthPermissionLauncher.launch(HealthConnectBridge.REQUIRED_PERMISSIONS)
                                                }
                                            },
                                            variant = if (healthConnected) MarkTactileButtonVariant.SECONDARY else MarkTactileButtonVariant.PRIMARY,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = if (healthConnected) "Sync Now" else "Connect Health Connect",
                                                color = if (healthConnected) colors.inkPrimary else Color.White,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        SettingsSubScreen.NOTIFICATIONS -> {
                            SubScreenIntroText("Allow Mark to send timely reminders and scheduled check-ins.")
                            MarkGlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (hasNotificationPerm) "Notifications are turned on" else "Notifications are turned off",
                                            color = colors.inkPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        StatusBadgePill(
                                            text = if (hasNotificationPerm) "On" else "Off",
                                            color = if (hasNotificationPerm) colors.accentEmerald else colors.inkMuted
                                        )
                                    }
                                    MarkTactileButton(
                                        onClick = {
                                            if (hasNotificationPerm || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                                openNotificationSettings(context)
                                            } else {
                                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        },
                                        variant = if (hasNotificationPerm) MarkTactileButtonVariant.SECONDARY else MarkTactileButtonVariant.PRIMARY,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = if (hasNotificationPerm) "Open System Settings" else "Enable Notifications",
                                            color = if (hasNotificationPerm) colors.inkPrimary else Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        SettingsSubScreen.PRIVATE_FOLDER -> {
                            SubScreenIntroText("Choose a folder you own so all your notes, tasks, and memories live as regular files.")
                            MarkGlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (persistedTreeUri != null) {
                                                "/${folderDisplayName.ifBlank { "Selected Folder" }}"
                                            } else {
                                                "App Storage"
                                            },
                                            color = colors.inkPrimary,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        StatusBadgePill(
                                            text = if (persistedTreeUri != null) "Custom" else "Default",
                                            color = if (persistedTreeUri != null) colors.accentEmerald else colors.inkMuted
                                        )
                                    }
                                    if (vaultFolderError.isNotBlank()) {
                                        Text(
                                            text = vaultFolderError,
                                            color = colors.accentCoral,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp
                                        )
                                    }
                                    MarkTactileButton(
                                        onClick = { folderPickerLauncher.launch(null) },
                                        variant = MarkTactileButtonVariant.PRIMARY,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = if (persistedTreeUri != null) "Change Folder" else "Choose Folder",
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        SettingsSubScreen.DEVELOPER_DIAGNOSTICS -> {
                            // 1. Page Tooltips & Experimental
                            SettingsSectionLabel("TOOLS & EXPERIMENTAL")
                            MarkGlassCard(
                                cornerRadius = 14.dp,
                                contentPadding = PaddingValues(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onReplayWalkthrough() }
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Replay Page Tooltips",
                                        color = colors.inkPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Reset first-time tooltips across Today and add-on pages.",
                                        color = colors.inkMuted,
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            MarkGlassCard(
                                cornerRadius = 14.dp,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                SettingsToggleRow(
                                    title = "Today Briefings & Countdowns",
                                    subtitle = "Show daily updates and countdowns when available",
                                    checked = preferences.showTodayBriefings,
                                    onCheckedChange = { repository.setShowTodayBriefings(it) }
                                )
                            }

                            // 2. Power Profile
                            SettingsSectionLabel("POWER PROFILE")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("QUALITY", "PERFORMANCE").forEach { mode ->
                                    val active = preferences.powerMode == mode
                                    Surface(
                                        color = if (active) colors.activePillBg else colors.glassCard,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, if (active) colors.activePillBg else colors.borderSubtle),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { repository.setPowerMode(mode) }
                                    ) {
                                        Text(
                                            text = if (mode == "QUALITY") "Quality (Default)" else "Performance",
                                            color = if (active) colors.activePillInk else colors.inkPrimary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
                                        )
                                    }
                                }
                            }

                            // 3. Raw Model Files & Integrity (raw filenames live ONLY here)
                            SettingsSectionLabel("MODEL FILES & INTEGRITY ($activeModelsLocation)")
                            ModelDownloadSection(
                                repository = repository,
                                isPreviewMode = false,
                                onModelInstalled = {
                                    scope.launch {
                                        val targetChat = VaultStorageManager.selectedChatModelName.value
                                            ?: MarkConfig.DEFAULT_CHAT_MODEL
                                        LlmEngine.loadModels(
                                            context = context,
                                            chatModelName = targetChat,
                                            embedModelName = preferences.embedModel,
                                            forceReload = true
                                        )
                                    }
                                }
                            )

                            // 4. Local Readout & Telemetry
                            SettingsSectionLabel("NETWORK & LOCAL TELEMETRY")
                            MarkGlassCard(
                                cornerRadius = 14.dp,
                                contentPadding = PaddingValues(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "100% LOCAL READOUT",
                                            color = colors.inkSecondary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            letterSpacing = 0.8.sp
                                        )
                                        ZeroNetworkProofPill(
                                            repository = repository,
                                            preferences = preferences,
                                            compact = false
                                        )
                                    }
                                    Text(
                                        text = "Session Tx: ${NetworkProofMonitor.formatBytes(sessionTxBytes)}  •  Rx: ${NetworkProofMonitor.formatBytes(sessionRxBytes)}",
                                        color = colors.inkPrimary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Provider: ${activeWebProvider ?: "None"}  •  Air-Gapped: ${if (isAirGapped) "Yes" else "No"}",
                                        color = colors.inkMuted,
                                        fontSize = 10.sp
                                    )
                                    Text(
                                        text = "Lane: ${metrics.laneUsed}  •  KV: ${if (metrics.kvCacheHit) "Warm Hit" else "Cold"}  •  Audio-In: ${if (LlmEngine.isAudioInputSupported) "Native" else "STT"}",
                                        color = colors.accentEmerald,
                                        fontSize = 10.sp
                                    )
                                    if (metrics.batteryTempC > 0f) {
                                        Text(
                                            text = "Init: ${metrics.initDurationMs}ms  •  Device Temp: ${String.format(Locale.US, "%.1f", metrics.batteryTempC)}°C",
                                            color = colors.accentAmber,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                            }

                            // 5. Logs & Automations
                            MarkGlassCard(
                                cornerRadius = 12.dp,
                                contentPadding = PaddingValues(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenToolTelemetry() }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(MarkIcons.Sliders, null, tint = colors.accentCyan, modifier = Modifier.size(16.dp))
                                    Text(
                                        text = "View Native Tool Telemetry Logs",
                                        color = colors.accentCyan,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            MarkGlassCard(
                                cornerRadius = 12.dp,
                                contentPadding = PaddingValues(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenAutomations() }
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(MarkIcons.Clock, null, tint = colors.inkPrimary, modifier = Modifier.size(15.dp))
                                        Text(
                                            text = "Automations, Cron & Logs",
                                            color = colors.inkPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(
                                        text = "Scheduled routines • Saved places • Recent activity",
                                        color = colors.inkMuted,
                                        fontSize = 10.sp
                                    )
                                }
                            }

                            // 6. Storage Cleanup & Conflicts
                            SettingsSectionLabel("STORAGE CLEANUP & CONFLICTS")
                            MarkGlassCard(
                                cornerRadius = 12.dp,
                                contentPadding = PaddingValues(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = if (syncConflicts.isNotEmpty()) "${syncConflicts.size} Sync Conflict(s) Detected" else "Syncthing & Legacy Cleanup",
                                        color = if (syncConflicts.isNotEmpty()) colors.accentAmber else colors.inkPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Moves legacy files and Syncthing conflict copies safely to archive.",
                                        color = colors.inkMuted,
                                        fontSize = 10.5.sp
                                    )
                                    Surface(
                                        color = if (syncConflicts.isNotEmpty()) colors.accentAmber else colors.activePillBg,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val msg = repository.runVaultHygieneSweep()
                                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                            }
                                    ) {
                                        Text(
                                            text = "Archive Legacy & Sync Conflicts",
                                            color = if (syncConflicts.isNotEmpty()) colors.heroInk else colors.activePillInk,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        )
                                    }

                                    if (memoryConflicts.isNotEmpty()) {
                                        HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
                                        Text(
                                            text = "GUARDMEM CONFLICTS (${memoryConflicts.size})",
                                            color = colors.accentAmber,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                        memoryConflicts.take(3).forEach { c ->
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(colors.glassRow)
                                                    .padding(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text("${c.targetFile} (sim ${String.format(Locale.US, "%.2f", c.similarity)})", color = colors.inkMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                                Text("Old: ${c.existingText}", color = colors.inkSecondary, fontSize = 10.sp)
                                                Text("New: ${c.proposedText}", color = colors.inkPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Surface(
                                                        color = colors.accentEmerald,
                                                        shape = RoundedCornerShape(6.dp),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .clickable {
                                                                repository.resolveMemoryConflict(c.id, keepNew = true)
                                                                Toast.makeText(context, "Kept new memory", Toast.LENGTH_SHORT).show()
                                                            }
                                                    ) {
                                                        Text("Keep New", color = colors.heroInk, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 5.dp))
                                                    }
                                                    Surface(
                                                        color = colors.glassCard,
                                                        shape = RoundedCornerShape(6.dp),
                                                        border = BorderStroke(1.dp, colors.borderStrong),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .clickable {
                                                                repository.resolveMemoryConflict(c.id, keepNew = false)
                                                                Toast.makeText(context, "Kept existing memory", Toast.LENGTH_SHORT).show()
                                                            }
                                                    ) {
                                                        Text("Keep Existing", color = colors.inkPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 5.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // 7. Optional Web Search API Keys (MarkSecretStore only)
                            SettingsSectionLabel("OPTIONAL WEB SEARCH API KEYS")
                            MarkGlassCard(
                                cornerRadius = 12.dp,
                                contentPadding = PaddingValues(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                val isFirecrawlConnected = searchApiKeys.firecrawl.isNotBlank()
                                var tavilyDraft by remember(searchApiKeys.tavily) { mutableStateOf(searchApiKeys.tavily) }
                                var exaDraft by remember(searchApiKeys.exa) { mutableStateOf(searchApiKeys.exa) }
                                var showBackupKeys by remember { mutableStateOf(false) }
                                val vis = if (showBackupKeys) VisualTransformation.None else PasswordVisualTransformation()
                                val fieldColors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = colors.inkPrimary,
                                    unfocusedTextColor = colors.inkPrimary,
                                    focusedContainerColor = colors.glassInput,
                                    unfocusedContainerColor = colors.glassInput,
                                    focusedBorderColor = colors.accentCyan,
                                    unfocusedBorderColor = colors.borderSubtle
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { showFirecrawlWizard = true }
                                            .padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(MarkIcons.Globe, null, tint = colors.accentCyan, modifier = Modifier.size(16.dp))
                                            Text("Firecrawl Key Setup", color = colors.inkPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                        StatusBadgePill(
                                            text = if (isFirecrawlConnected) "Connected" else "Optional",
                                            color = if (isFirecrawlConnected) colors.accentEmerald else colors.inkMuted
                                        )
                                    }
                                    HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Fallback order: Firecrawl → Tavily → Exa → Key-free", color = colors.inkMuted, fontSize = 9.5.sp)
                                        Text(
                                            text = if (showBackupKeys) "Hide" else "Show",
                                            color = colors.accentCyan,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.clickable { showBackupKeys = !showBackupKeys }
                                        )
                                    }
                                    OutlinedTextField(
                                        value = tavilyDraft,
                                        onValueChange = { tavilyDraft = it },
                                        placeholder = { Text("Tavily key (tvly-...)", color = colors.inkMuted, fontSize = 11.sp) },
                                        singleLine = true,
                                        visualTransformation = vis,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                        colors = fieldColors
                                    )
                                    OutlinedTextField(
                                        value = exaDraft,
                                        onValueChange = { exaDraft = it },
                                        placeholder = { Text("Exa key (optional)", color = colors.inkMuted, fontSize = 11.sp) },
                                        singleLine = true,
                                        visualTransformation = vis,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                        colors = fieldColors
                                    )
                                    Surface(
                                        color = colors.activePillBg,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                repository.setSearchApiKeys(
                                                    firecrawlApiKey = searchApiKeys.firecrawl,
                                                    tavilyApiKey = tavilyDraft,
                                                    exaApiKey = exaDraft
                                                )
                                                Toast.makeText(context, "Optional search keys saved", Toast.LENGTH_SHORT).show()
                                            }
                                    ) {
                                        Text(
                                            text = "Save Optional Keys",
                                            color = colors.activePillInk,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        )
                                    }
                                }
                            }

                            // 8. On-Device Eval Harness
                            SettingsSectionLabel("ON-DEVICE EVAL HARNESS")
                            MarkGlassCard(
                                cornerRadius = 12.dp,
                                contentPadding = PaddingValues(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Surface(
                                            color = if (evalState.isRunning) colors.glassRow else colors.activePillBg,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable(enabled = !evalState.isRunning) {
                                                    MarkEvalHarness.runEvalSuite(
                                                        context = context,
                                                        repository = repository,
                                                        full100Mode = false
                                                    )
                                                }
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(vertical = 8.dp)
                                            ) {
                                                Icon(Icons.Rounded.PlayArrow, null, tint = if (evalState.isRunning) colors.inkMuted else colors.activePillInk, modifier = Modifier.size(14.dp))
                                                Text("Quick (95)", color = if (evalState.isRunning) colors.inkMuted else colors.activePillInk, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                            }
                                        }
                                        Surface(
                                            color = if (evalState.isRunning) colors.glassRow else colors.accentAmber,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable(enabled = !evalState.isRunning) {
                                                    MarkEvalHarness.runEvalSuite(
                                                        context = context,
                                                        repository = repository,
                                                        full100Mode = true
                                                    )
                                                }
                                        ) {
                                            Text("Full 114-Case", color = if (evalState.isRunning) colors.inkMuted else colors.heroInk, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(vertical = 8.dp), textAlign = TextAlign.Center)
                                        }
                                    }
                                    if (evalState.isRunning || evalState.completed > 0) {
                                        val progress = if (evalState.total > 0) {
                                            (evalState.completed.toFloat() / evalState.total.toFloat()).coerceIn(0f, 1f)
                                        } else 0f
                                        LinearProgressIndicator(
                                            progress = { progress },
                                            color = if (evalState.failed == 0) colors.accentEmerald else colors.accentAmber,
                                            trackColor = colors.borderSubtle,
                                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp))
                                        )
                                        Text(
                                            text = if (evalState.isRunning) {
                                                "${evalState.currentStepLabel}  (${evalState.passed} pass / ${evalState.failed} fail)"
                                            } else {
                                                evalState.summaryLine.ifBlank { "${evalState.passed}/${evalState.total} passed" }
                                            },
                                            color = if (evalState.isRunning) colors.accentCyan else colors.accentEmerald,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        evalState.lastReportRelativePath?.let { relPath ->
                                            Text("Saved scorecard: $relPath", color = colors.inkMuted, fontSize = 9.sp)
                                        }
                                    } else {
                                        Text("91 sandboxed checks + 4 or 23 live Gemma 4 probes. Never mutates your notes.", color = colors.inkSecondary, fontSize = 10.sp)
                                    }
                                }
                            }

                            // 9. Proactive Research Check-In Trigger
                            SettingsSectionLabel("PROACTIVE RESEARCH CHECK-IN")
                            MarkGlassCard(
                                cornerRadius = 12.dp,
                                contentPadding = PaddingValues(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        OdysseusEngine.runAutonomousSecondBrainPulse(
                                            context = context,
                                            repository = repository,
                                            forceTrigger = true
                                        )
                                        Toast.makeText(context, "Research check-in triggered", Toast.LENGTH_LONG).show()
                                        onDismiss()
                                    }
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(MarkIcons.Spark, null, tint = colors.accentCyan, modifier = Modifier.size(16.dp))
                                    Text("Trigger Research Check-In Now", color = colors.inkPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFirecrawlWizard) {
        FirecrawlSetupWizardDialog(
            currentKey = searchApiKeys.firecrawl,
            onSave = { newKey ->
                repository.setSearchApiKeys(
                    firecrawlApiKey = newKey,
                    tavilyApiKey = searchApiKeys.tavily,
                    exaApiKey = searchApiKeys.exa
                )
                showFirecrawlWizard = false
                Toast.makeText(
                    context,
                    if (newKey.isBlank()) "Firecrawl key removed" else "Firecrawl key saved",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onDismiss = { showFirecrawlWizard = false }
        )
    }
}

@Composable
private fun SubScreenIntroText(text: String) {
    val colors = LocalMarkColors.current
    Text(
        text = text,
        color = colors.inkSecondary,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun SettingsDivider() {
    val colors = LocalMarkColors.current
    HorizontalDivider(color = colors.borderSubtle.copy(alpha = 0.65f), thickness = 0.75.dp)
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    value: String,
    valueColor: Color? = null,
    onClick: () -> Unit
) {
    val colors = LocalMarkColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.inkSecondary,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = title,
            color = colors.inkPrimary,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (value.isNotBlank()) {
            Text(
                text = value,
                color = valueColor ?: colors.inkMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.inkMuted,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun SettingsPackToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LocalMarkColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.inkSecondary,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.inkPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = colors.inkMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MarkBrandPalette.BrandOrange,
                uncheckedThumbColor = colors.inkMuted,
                uncheckedTrackColor = colors.glassRow
            )
        )
    }
}

@Composable
private fun FirecrawlSetupWizardDialog(
    currentKey: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current

    var keyDraft by remember(currentKey) { mutableStateOf(currentKey) }
    var showKey by remember { mutableStateOf(false) }
    val isConnected = currentKey.isNotBlank()

    MarkGlassDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Firecrawl Search Key",
                    color = colors.inkPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                StatusBadgePill(
                    text = if (isConnected) "Connected" else "Optional",
                    color = if (isConnected) colors.accentEmerald else colors.inkMuted
                )
            }
        },
        actions = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.inkSecondary)
            }
            MarkTactileButton(
                onClick = { onSave(keyDraft.trim()) },
                variant = MarkTactileButtonVariant.PRIMARY,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 9.dp)
            ) {
                Text("Save", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Optional enhanced web search key. Your notes stay private on this device — only searches you ask for are sent when web lookup is turned on.",
                color = colors.inkSecondary,
                fontSize = 12.5.sp,
                lineHeight = 17.5.sp
            )
            Surface(
                color = colors.glassCard,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, colors.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. Create a free account at firecrawl.dev and copy your API key.", color = colors.inkPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Surface(
                        color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .tactilePressScale()
                            .clickable {
                                runCatching {
                                    uriHandler.openUri("https://www.firecrawl.dev/app/api-keys")
                                }.onFailure {
                                    Toast.makeText(context, "Visit firecrawl.dev to get a free key", Toast.LENGTH_SHORT).show()
                                }
                            }
                    ) {
                        Text("Get Free Firecrawl Key ↗", color = colors.accentCyan, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 9.dp))
                    }
                    Text("2. Paste it below. Keys are stored in encrypted app-private storage.", color = colors.inkMuted, fontSize = 11.sp)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("API KEY", color = colors.inkMuted, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Paste",
                            color = colors.accentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable {
                                val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                if (pasted.isNotEmpty()) keyDraft = pasted
                                else Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                            }
                        )
                        Text(
                            text = if (showKey) "Hide" else "Show",
                            color = colors.accentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { showKey = !showKey }
                        )
                    }
                }
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = { keyDraft = it },
                    placeholder = { Text("fc-...", color = colors.inkMuted, fontSize = 12.sp) },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.5.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = colors.inkPrimary,
                        unfocusedTextColor = colors.inkPrimary,
                        focusedContainerColor = colors.glassInput,
                        unfocusedContainerColor = colors.glassInput,
                        focusedBorderColor = colors.accentCyan,
                        unfocusedBorderColor = colors.borderSubtle
                    )
                )
            }
            if (isConnected) {
                TextButton(onClick = { onSave("") }, modifier = Modifier.align(Alignment.Start)) {
                    Text("Remove Firecrawl Key", color = colors.accentCoral, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    val colors = LocalMarkColors.current
    Text(
        text = text,
        color = colors.inkMuted,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 1.0.sp,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LocalMarkColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, color = colors.inkPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            Text(text = subtitle, color = colors.inkMuted, fontSize = 10.5.sp, lineHeight = 14.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.activePillInk,
                checkedTrackColor = colors.accentCyan,
                uncheckedThumbColor = colors.inkMuted,
                uncheckedTrackColor = colors.glassRow
            )
        )
    }
}

@Composable
private fun StatusBadgePill(
    text: String,
    color: Color
) {
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

private fun areNotificationsAllowed(context: android.content.Context): Boolean {
    val systemEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    if (!systemEnabled) return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

private fun openAppDetailsSettings(context: android.content.Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun openNotificationSettings(context: android.content.Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
        .onFailure { openAppDetailsSettings(context) }
}

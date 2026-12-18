package com.example.mark2.ui.dashboard

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.OnboardingIntakeSubmission
import com.example.mark2.data.VaultRepository
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private data class LocalModelDetectionSnapshot(
    val detectedFiles: List<String> = emptyList(),
    val hasDeepChat: Boolean = false,
    val hasFastChat: Boolean = false,
    val hasEmbedding: Boolean = false
)

private fun scanLocalLitertlmModels(): LocalModelDetectionSnapshot {
    val downloadDir = runCatching {
        File(android.os.Environment.getExternalStorageDirectory(), "Download")
    }.getOrNull()
    val dirs = listOfNotNull(
        MarkConfig.MODELS_DIR,
        File(MarkConfig.VAULT_ROOT, "10_System/models"),
        downloadDir
    )
    val found = linkedSetOf<String>()
    dirs.forEach { dir ->
        if (dir.exists() && dir.isDirectory) {
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.length() > 0L && f.name.endsWith(".litertlm", ignoreCase = true)) {
                    found.add(f.name)
                }
            }
        }
    }
    val names = found.toList().sorted()
    val hasEmbed = names.any { it.contains("embed", ignoreCase = true) }
    val hasFast = names.any { it.contains("e2b", ignoreCase = true) }
    val hasDeep = names.any {
        !it.contains("embed", ignoreCase = true) && !it.contains("e2b", ignoreCase = true)
    }
    return LocalModelDetectionSnapshot(
        detectedFiles = names,
        hasDeepChat = hasDeep,
        hasFastChat = hasFast,
        hasEmbedding = hasEmbed
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingModal(
    repository: VaultRepository,
    isPreviewMode: Boolean = false,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = LocalMarkColors.current

    // Step & intake draft state kept in rememberSaveable to survive rotation/config changes
    var currentStep by rememberSaveable { mutableIntStateOf(0) }
    val totalSteps = 4

    // Step 2: Schedule & Off-Days drafts
    var shiftTemplate by rememberSaveable { mutableStateOf("9:00 AM - 5:00 PM") }
    var monWork by rememberSaveable { mutableStateOf(false) }
    var tueWork by rememberSaveable { mutableStateOf(false) }
    var wedWork by rememberSaveable { mutableStateOf(false) }
    var thuWork by rememberSaveable { mutableStateOf(false) }
    var friWork by rememberSaveable { mutableStateOf(false) }
    var satWork by rememberSaveable { mutableStateOf(false) }
    var sunWork by rememberSaveable { mutableStateOf(false) }
    var scheduleModified by rememberSaveable { mutableStateOf(false) }

    // Step 3: Optional Web Search Keys drafts (never pre-filled; written only to MarkSecretStore)
    var firecrawlDraft by rememberSaveable { mutableStateOf("") }
    var tavilyDraft by rememberSaveable { mutableStateOf("") }
    var exaDraft by rememberSaveable { mutableStateOf("") }
    var showKeys by rememberSaveable { mutableStateOf(false) }

    // Step 4: 100% Opt-In Starting Seeds (never pre-filled with personal data)
    var pillarTitleDraft by rememberSaveable { mutableStateOf("") }
    var pillarSubtitleDraft by rememberSaveable { mutableStateOf("") }
    var habitNameDraft by rememberSaveable { mutableStateOf("") }
    var habitTargetDraft by rememberSaveable { mutableIntStateOf(5) }
    var groceryStoreDraft by rememberSaveable { mutableStateOf("") }

    var modelSnapshot by remember { mutableStateOf(LocalModelDetectionSnapshot()) }
    LaunchedEffect(Unit) {
        modelSnapshot = withContext(Dispatchers.IO) { scanLocalLitertlmModels() }
    }

    val scrollState = rememberScrollState()
    LaunchedEffect(currentStep) {
        scrollState.scrollTo(0)
    }

    fun handleSkipOrClose() {
        if (!isPreviewMode) {
            repository.completeOnboarding()
        }
        onDismiss()
    }

    fun buildScheduleMap(): Map<String, String> {
        val activeShift = shiftTemplate.trim().ifBlank { "9:00 AM - 5:00 PM" }
        return linkedMapOf(
            "Mon" to if (monWork) activeShift else "Off",
            "Tue" to if (tueWork) activeShift else "Off",
            "Wed" to if (wedWork) activeShift else "Off",
            "Thu" to if (thuWork) activeShift else "Off",
            "Fri" to if (friWork) activeShift else "Off",
            "Sat" to if (satWork) activeShift else "Off",
            "Sun" to if (sunWork) activeShift else "Off"
        )
    }

    fun handleFinish() {
        if (isPreviewMode) {
            Toast.makeText(
                context,
                "Preview finished — existing vault unchanged",
                Toast.LENGTH_SHORT
            ).show()
            onDismiss()
            return
        }

        val submission = OnboardingIntakeSubmission(
            weeklySchedule = if (scheduleModified) buildScheduleMap() else null,
            firecrawlApiKey = firecrawlDraft,
            tavilyApiKey = tavilyDraft,
            exaApiKey = exaDraft,
            firstDeskPillarTitle = pillarTitleDraft,
            firstDeskPillarSubtitle = pillarSubtitleDraft,
            firstHabitName = habitNameDraft,
            firstHabitTargetPerWeek = habitTargetDraft,
            preferredGroceryStore = groceryStoreDraft
        )
        repository.applyOnboardingIntake(submission, isPreviewMode = false)
        Toast.makeText(context, "Mark setup complete", Toast.LENGTH_SHORT).show()
        onDismiss()
    }

    BackHandler(enabled = true) {
        if (currentStep > 0) {
            currentStep -= 1
        } else {
            handleSkipOrClose()
        }
    }

    val textFieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.inkPrimary,
        unfocusedTextColor = colors.inkPrimary,
        focusedContainerColor = colors.glassInput,
        unfocusedContainerColor = colors.glassInput,
        focusedBorderColor = colors.accentCyan,
        unfocusedBorderColor = colors.borderSubtle
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { /* consume background taps */ }
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = colors.modalBg,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.2.dp, colors.accentCyan.copy(alpha = 0.55f)),
            modifier = Modifier
                .widthIn(max = 620.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // --- HEADER (Always pinned) ---
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "STEP ${currentStep + 1} OF $totalSteps",
                                color = colors.accentCyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.sp
                            )
                            if (isPreviewMode) {
                                Surface(
                                    color = colors.accentAmber.copy(alpha = 0.20f),
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.65f))
                                ) {
                                    Text(
                                        text = "PREVIEW MODE",
                                        color = colors.accentAmber,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = when (currentStep) {
                                0 -> "Meet Your 5 Human Folders"
                                1 -> "Schedule & Off-Days"
                                2 -> "Local Models & Search Keys"
                                else -> "Quick Starting Seeds"
                            },
                            color = colors.inkPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }

                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { handleSkipOrClose() }
                    ) {
                        Text(
                            text = if (isPreviewMode) "Close" else "Skip",
                            color = colors.inkSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                // Step progress bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    repeat(totalSteps) { idx ->
                        val active = idx <= currentStep
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (active) colors.accentCyan else colors.borderSubtle
                                )
                        )
                    }
                }

                if (isPreviewMode) {
                    Text(
                        text = "Replay mode active — stepping through or finishing will not overwrite your existing vault.",
                        color = colors.inkMuted,
                        fontSize = 11.sp
                    )
                }

                // --- SCROLLABLE BODY ---
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (currentStep) {
                        0 -> {
                            Text(
                                text = "Mark stores everything as plain, readable files inside your local Second Brain vault. Only 5 human folders matter day-to-day:",
                                color = colors.inkSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )

                            val folders = listOf(
                                Triple("01_Weekend_Action", "Time-sensitive weekend plans & errands", colors.accentAmber),
                                Triple("02_Ideas_Goals_Projects", "Brainstorms, goals & multi-step project notes", colors.accentViolet),
                                Triple("03_Life_Admin", "Health logs, finances & household admin", colors.accentEmerald),
                                Triple("04_Library", "Recipes, reading notes & reference knowledge", colors.accentCyan),
                                Triple("05_Work", "Shift notes, work projects & schedules", colors.accentCoral)
                            )

                            folders.forEach { (folderName, desc, accent) ->
                                Surface(
                                    color = colors.glassCard,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.40f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = folderName,
                                            color = accent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                        Text(
                                            text = desc,
                                            color = colors.inkSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }

                            Surface(
                                color = colors.glassRow,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "CORE-3 LIVING DOCUMENTS",
                                        color = colors.inkMuted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.8.sp
                                    )
                                    Text(
                                        text = "• Mark_Soul.md — Mark's voice & brief style\n• User_Information.md — Personal context you share\n• Preferences.md — Learned routines & rules",
                                        color = colors.inkSecondary,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                            }
                        }

                        1 -> {
                            Text(
                                text = "Set your typical workdays so Today's phase and briefings know when you are on shift vs. off. Saved cleanly to Work_Schedule.md.",
                                color = colors.inkSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )

                            Text(
                                text = "QUICK PRESETS",
                                color = colors.inkMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.8.sp
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = colors.glassCard,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.55f)),
                                    modifier = Modifier.clickable {
                                        shiftTemplate = "9:00 AM - 5:00 PM"
                                        monWork = true; tueWork = true; wedWork = true; thuWork = true; friWork = true
                                        satWork = false; sunWork = false
                                        scheduleModified = true
                                    }
                                ) {
                                    Text(
                                        text = "Mon–Fri 9–5",
                                        color = colors.inkPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                                Surface(
                                    color = colors.glassCard,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.55f)),
                                    modifier = Modifier.clickable {
                                        shiftTemplate = "8:00 AM - 6:00 PM"
                                        monWork = true; tueWork = true; wedWork = true; thuWork = true
                                        friWork = false; satWork = false; sunWork = false
                                        scheduleModified = true
                                    }
                                ) {
                                    Text(
                                        text = "Mon–Thu 4×10s",
                                        color = colors.inkPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                                Surface(
                                    color = colors.glassCard,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier.clickable {
                                        monWork = false; tueWork = false; wedWork = false; thuWork = false
                                        friWork = false; satWork = false; sunWork = false
                                        scheduleModified = false
                                    }
                                ) {
                                    Text(
                                        text = "All Off / Skip",
                                        color = colors.inkSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                    )
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "DEFAULT SHIFT HOURS",
                                    color = colors.inkMuted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.8.sp
                                )
                                OutlinedTextField(
                                    value = shiftTemplate,
                                    onValueChange = {
                                        shiftTemplate = it
                                        if (monWork || tueWork || wedWork || thuWork || friWork || satWork || sunWork) {
                                            scheduleModified = true
                                        }
                                    },
                                    placeholder = { Text("9:00 AM - 5:00 PM", color = colors.inkMuted, fontSize = 12.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(10.dp),
                                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                    colors = textFieldColors,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            Text(
                                text = "TAP WORKDAYS (OTHERS STAY OFF)",
                                color = colors.inkMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.8.sp
                            )

                            val dayStates = listOf(
                                Triple("Mon", monWork) { monWork = !monWork; scheduleModified = true },
                                Triple("Tue", tueWork) { tueWork = !tueWork; scheduleModified = true },
                                Triple("Wed", wedWork) { wedWork = !wedWork; scheduleModified = true },
                                Triple("Thu", thuWork) { thuWork = !thuWork; scheduleModified = true },
                                Triple("Fri", friWork) { friWork = !friWork; scheduleModified = true },
                                Triple("Sat", satWork) { satWork = !satWork; scheduleModified = true },
                                Triple("Sun", sunWork) { sunWork = !sunWork; scheduleModified = true }
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                dayStates.forEach { (label, isWork, toggle) ->
                                    Surface(
                                        color = if (isWork) colors.activePillBg else colors.glassRow,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (isWork) colors.accentCyan else colors.borderSubtle
                                        ),
                                        modifier = Modifier.clickable { toggle() }
                                    ) {
                                        Text(
                                            text = if (isWork) "$label • Work" else "$label • Off",
                                            color = if (isWork) colors.activePillInk else colors.inkSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }

                        2 -> {
                            Text(
                                text = "Mark runs 100% locally with on-device .litertlm models. Optional web search keys are encrypted in Android Keystore.",
                                color = colors.inkSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )

                            // Local Models Status Card
                            Surface(
                                color = colors.glassCard,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "LOCAL MODELS (${MarkConfig.MODELS_DIR.name}/)",
                                        color = colors.accentCyan,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.8.sp
                                    )
                                    OnboardingModelRow(
                                        label = "Deep Lane (${MarkConfig.DEFAULT_CHAT_MODEL})",
                                        detected = modelSnapshot.hasDeepChat
                                    )
                                    OnboardingModelRow(
                                        label = "Fast Lane (${MarkConfig.FAST_CHAT_MODEL})",
                                        detected = modelSnapshot.hasFastChat
                                    )
                                    OnboardingModelRow(
                                        label = "Embeddings (${MarkConfig.DEFAULT_EMBED_MODEL})",
                                        detected = modelSnapshot.hasEmbedding
                                    )
                                    Text(
                                        text = if (modelSnapshot.detectedFiles.isNotEmpty()) {
                                            "Detected ${modelSnapshot.detectedFiles.size} .litertlm file(s) in Models/."
                                        } else {
                                            "Drop .litertlm models into Second Brain/Models/ anytime — you can still browse and organize notes without them."
                                        },
                                        color = colors.inkMuted,
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp
                                    )
                                }
                            }

                            // Optional Search API Keys Card (strictly MarkSecretStore)
                            Surface(
                                color = colors.glassCard,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "OPTIONAL WEB SEARCH KEYS",
                                            color = colors.inkSecondary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            letterSpacing = 0.8.sp
                                        )
                                        Text(
                                            text = if (showKeys) "Hide" else "Show",
                                            color = colors.accentCyan,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.clickable { showKeys = !showKeys }
                                        )
                                    }
                                    Text(
                                        text = "Encrypted in Android Keystore (MarkSecretStore) — never written to mark_preferences.json or your synced vault.",
                                        color = colors.inkMuted,
                                        fontSize = 10.sp,
                                        lineHeight = 14.sp
                                    )
                                    val keyVisual = if (showKeys) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    }
                                    OutlinedTextField(
                                        value = firecrawlDraft,
                                        onValueChange = { firecrawlDraft = it },
                                        label = { Text("Firecrawl API Key (optional)", fontSize = 11.sp) },
                                        placeholder = { Text("fc-...", color = colors.inkMuted, fontSize = 11.sp) },
                                        singleLine = true,
                                        visualTransformation = keyVisual,
                                        shape = RoundedCornerShape(10.dp),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                        colors = textFieldColors,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = tavilyDraft,
                                        onValueChange = { tavilyDraft = it },
                                        label = { Text("Tavily API Key (optional)", fontSize = 11.sp) },
                                        placeholder = { Text("tvly-...", color = colors.inkMuted, fontSize = 11.sp) },
                                        singleLine = true,
                                        visualTransformation = keyVisual,
                                        shape = RoundedCornerShape(10.dp),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                        colors = textFieldColors,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = exaDraft,
                                        onValueChange = { exaDraft = it },
                                        label = { Text("Exa API Key (optional)", fontSize = 11.sp) },
                                        placeholder = { Text("exa key (optional)", color = colors.inkMuted, fontSize = 11.sp) },
                                        singleLine = true,
                                        visualTransformation = keyVisual,
                                        shape = RoundedCornerShape(10.dp),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                        colors = textFieldColors,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }

                        else -> {
                            Text(
                                text = "Optional starting seeds — leave anything blank to keep a clean empty workspace until you're ready.",
                                color = colors.inkSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )

                            // Opt-in Seed 1: First Desk Pillar
                            Surface(
                                color = colors.glassCard,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "FIRST DESK PILLAR (OPTIONAL)",
                                        color = colors.accentViolet,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.8.sp
                                    )
                                    OutlinedTextField(
                                        value = pillarTitleDraft,
                                        onValueChange = { pillarTitleDraft = it },
                                        placeholder = { Text("e.g., Learning Rust, Home Studio, Career Growth", color = colors.inkMuted, fontSize = 11.sp) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(10.dp),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                        colors = textFieldColors,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = pillarSubtitleDraft,
                                        onValueChange = { pillarSubtitleDraft = it },
                                        placeholder = { Text("Short focus note (optional)", color = colors.inkMuted, fontSize = 11.sp) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(10.dp),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                        colors = textFieldColors,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }

                            // Opt-in Seed 2: First Habit
                            Surface(
                                color = colors.glassCard,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "FIRST HABIT (OPTIONAL)",
                                        color = colors.accentEmerald,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.8.sp
                                    )
                                    OutlinedTextField(
                                        value = habitNameDraft,
                                        onValueChange = { habitNameDraft = it },
                                        placeholder = { Text("e.g., Morning Walk, Reading, Stretching", color = colors.inkMuted, fontSize = 11.sp) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(10.dp),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                        colors = textFieldColors,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Weekly target:",
                                            color = colors.inkMuted,
                                            fontSize = 11.sp
                                        )
                                        listOf(3, 5, 7).forEach { target ->
                                            val sel = habitTargetDraft == target
                                            Surface(
                                                color = if (sel) colors.activePillBg else colors.glassRow,
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (sel) colors.accentEmerald else colors.borderSubtle
                                                ),
                                                modifier = Modifier.clickable { habitTargetDraft = target }
                                            ) {
                                                Text(
                                                    text = "${target}×/wk",
                                                    color = if (sel) colors.activePillInk else colors.inkSecondary,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Opt-in Seed 3: Preferred Grocery Store
                            Surface(
                                color = colors.glassCard,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "PREFERRED GROCERY STORE (OPTIONAL)",
                                        color = colors.accentAmber,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.8.sp
                                    )
                                    OutlinedTextField(
                                        value = groceryStoreDraft,
                                        onValueChange = { groceryStoreDraft = it },
                                        placeholder = { Text("e.g., Trader Joe's, Costco, Local Market", color = colors.inkMuted, fontSize = 11.sp) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(10.dp),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                        colors = textFieldColors,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

                // --- FOOTER ACTIONS (Always pinned above keyboard & nav bar) ---
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (currentStep > 0) {
                        Surface(
                            color = colors.glassRow,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { currentStep -= 1 }
                        ) {
                            Text(
                                text = "Back",
                                color = colors.inkPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.height(1.dp))
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (currentStep < totalSteps - 1) {
                            Surface(
                                color = Color.Transparent,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.clickable { handleSkipOrClose() }
                            ) {
                                Text(
                                    text = if (isPreviewMode) "Exit Preview" else "Skip Setup",
                                    color = colors.inkMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                                )
                            }

                            Surface(
                                color = colors.activePillBg,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable { currentStep += 1 }
                            ) {
                                Text(
                                    text = "Next",
                                    color = colors.activePillInk,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
                                )
                            }
                        } else {
                            Surface(
                                color = colors.accentEmerald,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable { handleFinish() }
                            ) {
                                Text(
                                    text = if (isPreviewMode) "Finish Preview" else "Finish Setup",
                                    color = colors.heroInk,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp)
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
private fun OnboardingModelRow(
    label: String,
    detected: Boolean
) {
    val colors = LocalMarkColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = colors.inkPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Text(
            text = if (detected) "✓ Detected" else "Not found",
            color = if (detected) colors.accentEmerald else colors.inkMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

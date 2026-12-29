package com.example.mark2.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.StationVoiceProfile
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.MarkStation
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.ui.components.MarkGlassDialog
import com.example.mark2.ui.theme.LocalMarkColors
import java.util.Locale

private val StudioPanelDark: Color @Composable get() = LocalMarkColors.current.glassCard
private val StudioInputDark: Color @Composable get() = LocalMarkColors.current.glassInput
private val StudioBorder: Color @Composable get() = LocalMarkColors.current.borderSubtle
private val StudioPurple: Color @Composable get() = LocalMarkColors.current.accentPrimary
private val StudioCyan: Color @Composable get() = LocalMarkColors.current.accentCyan
private val StudioGold: Color @Composable get() = LocalMarkColors.current.accentAmber
private val StudioEmerald: Color @Composable get() = LocalMarkColors.current.accentEmerald
private val StudioCoral: Color @Composable get() = LocalMarkColors.current.accentCoral
private val StudioDarkPill: Color @Composable get() = LocalMarkColors.current.activePillInk
private val StudioWhite: Color @Composable get() = LocalMarkColors.current.inkPrimary
private val StudioSoftWhite: Color @Composable get() = LocalMarkColors.current.inkSecondary
private val StudioMuted: Color @Composable get() = LocalMarkColors.current.inkMuted

@Composable
fun VoiceStudioModal(
    repository: VaultRepository,
    preferences: MarkPreferences,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val voiceStatus by MarkVoiceEngine.voiceBackendStatus.collectAsState()
    val isSpeaking by MarkVoiceEngine.isSpeaking.collectAsState()

    var activeTab by remember { mutableIntStateOf(0) } // 0 = Voices, 1 = Agents, 2 = Tuning
    var testPhrase by remember {
        mutableStateOf("Systems online. Speaking speed and pitch adjustments are live.")
    }

    LaunchedEffect(preferences.ttsModelName) {
        MarkVoiceEngine.initialize(context, preferences.ttsModelName)
    }

    MarkGlassDialog(
        onDismissRequest = {
            MarkVoiceEngine.stopSpeaking()
            onDismiss()
        },
        cornerRadius = 22.dp,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier.fillMaxHeight(0.88f)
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "VOICE STUDIO",
                            color = StudioCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Kokoro-82M Full Suite",
                            color = StudioWhite,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = voiceStatus,
                            color = StudioEmerald,
                            fontSize = 11.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isSpeaking) {
                            Surface(
                                color = StudioCoral.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, StudioCoral),
                                modifier = Modifier.clickable { MarkVoiceEngine.stopSpeaking() }
                            ) {
                                Text(
                                    text = "Stop",
                                    color = StudioCoral,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                        Surface(
                            color = StudioPanelDark,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, StudioBorder),
                            modifier = Modifier.clickable {
                                MarkVoiceEngine.stopSpeaking()
                                onDismiss()
                            }
                        ) {
                            Text(
                                text = "Done ✕",
                                color = StudioWhite,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // 3-Tab Segmented Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("🗣️ Voices (${MarkVoiceEngine.AVAILABLE_VOICES.size})", "🎛️ Agents", "⚙️ Tuning")
                        .forEachIndexed { idx, title ->
                            val selected = activeTab == idx
                            Surface(
                                color = if (selected) StudioPurple.copy(alpha = 0.24f) else StudioPanelDark,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (selected) StudioPurple else StudioBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { activeTab = idx }
                            ) {
                                Text(
                                    text = title,
                                    color = if (selected) StudioWhite else StudioMuted,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                                )
                            }
                        }
                }

                // Active Tab Body
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeTab) {
                        0 -> VoicesCatalogTab(
                            repository = repository,
                            preferences = preferences,
                            testPhrase = testPhrase
                        )
                        1 -> AgentMixerTab(
                            repository = repository,
                            preferences = preferences
                        )
                        2 -> VoiceTuningTab(
                            repository = repository,
                            preferences = preferences,
                            testPhrase = testPhrase,
                            onTestPhraseChange = { testPhrase = it }
                        )
                    }
                }
            }
    }
}

@Composable
private fun VoicesCatalogTab(
    repository: VaultRepository,
    preferences: MarkPreferences,
    testPhrase: String
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedLanguage by remember { mutableStateOf("All") }
    var selectedGender by remember { mutableStateOf("All") }

    val languages = remember {
        listOf("All") + MarkVoiceEngine.AVAILABLE_VOICES.map { it.language }.distinct()
    }

    val filteredVoices = remember(searchQuery, selectedLanguage, selectedGender) {
        MarkVoiceEngine.AVAILABLE_VOICES.filter { v ->
            val langOk = selectedLanguage == "All" || v.language == selectedLanguage
            val genderOk = selectedGender == "All" || v.gender == selectedGender
            val qOk = searchQuery.isBlank() ||
                    v.displayName.contains(searchQuery, true) ||
                    v.id.contains(searchQuery, true) ||
                    v.language.contains(searchQuery, true) ||
                    v.vibe.contains(searchQuery, true)
            langOk && genderOk && qOk
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            singleLine = true,
            placeholder = { Text("Search 54 voices (e.g. Michael, Heart, UK, Japanese)...", color = StudioMuted, fontSize = 12.sp) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = StudioWhite,
                unfocusedTextColor = StudioWhite,
                focusedContainerColor = StudioInputDark,
                unfocusedContainerColor = StudioInputDark,
                focusedBorderColor = StudioCyan,
                unfocusedBorderColor = StudioBorder
            )
        )

        // Language filter pills
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            languages.forEach { lang ->
                val sel = selectedLanguage == lang
                Surface(
                    color = if (sel) StudioCyan.copy(alpha = 0.22f) else StudioPanelDark,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, if (sel) StudioCyan else StudioBorder),
                    modifier = Modifier.clickable { selectedLanguage = lang }
                ) {
                    Text(
                        text = lang,
                        color = if (sel) StudioCyan else StudioSoftWhite,
                        fontSize = 10.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Gender filter pills
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("All", "Male", "Female").forEach { g ->
                val sel = selectedGender == g
                Surface(
                    color = if (sel) StudioPurple.copy(alpha = 0.22f) else StudioPanelDark,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, if (sel) StudioPurple else StudioBorder),
                    modifier = Modifier.clickable { selectedGender = g }
                ) {
                    Text(
                        text = g,
                        color = if (sel) StudioPurple else StudioSoftWhite,
                        fontSize = 10.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(filteredVoices, key = { it.id }) { preset ->
                val isSelected = preferences.ttsVoiceId == preset.id
                Surface(
                    color = if (isSelected) StudioCyan.copy(alpha = 0.16f) else StudioPanelDark,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, if (isSelected) StudioCyan else StudioBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { repository.setTtsVoiceId(preset.id) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = preset.displayName,
                                    color = StudioWhite,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Surface(
                                    color = StudioInputDark,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "Grade ${preset.grade}",
                                        color = if (preset.grade.startsWith("A") || preset.grade.startsWith("B")) StudioEmerald else StudioGold,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                    )
                                }
                                if (isSelected) {
                                    Text(
                                        text = "✓ ACTIVE",
                                        color = StudioCyan,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                            Text(
                                text = "${preset.language} • ${preset.gender} • ${preset.vibe} (${preset.id})",
                                color = StudioMuted,
                                fontSize = 10.sp
                            )
                        }

                        Surface(
                            color = StudioPurple.copy(alpha = 0.24f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StudioPurple),
                            modifier = Modifier.clickable {
                                MarkVoiceEngine.speakImmediate(
                                    text = testPhrase,
                                    station = MarkStation.MAIN,
                                    preferences = preferences,
                                    overrideVoiceId = preset.id
                                )
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Preview",
                                tint = StudioWhite,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp).size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentMixerTab(
    repository: VaultRepository,
    preferences: MarkPreferences
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Surface(
                color = StudioPanelDark,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Per-Agent Tone Variation",
                            color = StudioWhite,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Applies each area's speed & pitch variation to your base voice. Research tools share one unified profile.",
                            color = StudioMuted,
                            fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = preferences.ttsVaryAgentTones,
                        onCheckedChange = { repository.setTtsVaryAgentTones(it) }
                    )
                }
            }
        }

        items(MarkStation.activeStations, key = { it.stationId }) { station ->
            val defaultTone = MarkVoiceEngine.defaultToneForStation(station)
            val saved = preferences.stationVoiceProfiles[station.stationId]

            var speedOffset by remember(station.stationId, saved?.speedOffset) {
                mutableFloatStateOf(saved?.speedOffset ?: defaultTone.speedOffset)
            }
            var pitchOffset by remember(station.stationId, saved?.pitchOffset) {
                mutableFloatStateOf(saved?.pitchOffset ?: defaultTone.pitchOffset)
            }
            val voiceOverride = saved?.voiceOverride.orEmpty()
            var showVoicePicker by remember { mutableStateOf(false) }

            val overrideLabel = if (voiceOverride.isBlank()) {
                "Inherit Base (${preferences.ttsVoiceId})"
            } else {
                MarkVoiceEngine.AVAILABLE_VOICES.firstOrNull { it.id == voiceOverride }?.displayName ?: voiceOverride
            }

            Surface(
                color = StudioPanelDark,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${station.badge} ${station.title}",
                                color = StudioWhite,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = defaultTone.label,
                                color = StudioCyan,
                                fontSize = 10.sp
                            )
                        }
                        Surface(
                            color = StudioPurple.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StudioPurple),
                            modifier = Modifier.clickable {
                                MarkVoiceEngine.speakImmediate(
                                    text = defaultTone.sampleLine,
                                    station = station,
                                    preferences = preferences
                                )
                            }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = StudioWhite,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Preview",
                                    color = StudioWhite,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    // Optional per-station voice override dropdown
                    Box {
                        Surface(
                            color = StudioInputDark,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StudioBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showVoicePicker = true }
                        ) {
                            Text(
                                text = "Voice: $overrideLabel  ▾",
                                color = StudioSoftWhite,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showVoicePicker,
                            onDismissRequest = { showVoicePicker = false },
                            modifier = Modifier.heightIn(max = 320.dp)
                        ) {
                            DropdownMenuItem(
                                text = { Text("Use Base Voice (${preferences.ttsVoiceId})") },
                                onClick = {
                                    repository.updateStationVoiceProfile(
                                        station.stationId,
                                        StationVoiceProfile("", speedOffset, pitchOffset)
                                    )
                                    showVoicePicker = false
                                }
                            )
                            MarkVoiceEngine.AVAILABLE_VOICES.forEach { v ->
                                DropdownMenuItem(
                                    text = { Text("${v.displayName} • ${v.language} (${v.gender}, ${v.grade})") },
                                    onClick = {
                                        repository.updateStationVoiceProfile(
                                            station.stationId,
                                            StationVoiceProfile(v.id, speedOffset, pitchOffset)
                                        )
                                        showVoicePicker = false
                                    }
                                )
                            }
                        }
                    }

                    if (preferences.ttsVaryAgentTones) {
                        val fmtSign = { v: Float -> if (v >= 0f) "+${String.format(Locale.US, "%.2f", v)}" else String.format(Locale.US, "%.2f", v) }
                        Text(
                            text = "Speed Offset: ${fmtSign(speedOffset)}x",
                            color = StudioSoftWhite,
                            fontSize = 10.sp
                        )
                        Slider(
                            value = speedOffset,
                            onValueChange = { speedOffset = it },
                            onValueChangeFinished = {
                                repository.updateStationVoiceProfile(
                                    station.stationId,
                                    StationVoiceProfile(voiceOverride, speedOffset, pitchOffset)
                                )
                            },
                            valueRange = -0.25f..0.25f,
                            steps = 19,
                            modifier = Modifier.height(28.dp)
                        )

                        Text(
                            text = "Pitch Offset: ${fmtSign(pitchOffset)}x",
                            color = StudioSoftWhite,
                            fontSize = 10.sp
                        )
                        Slider(
                            value = pitchOffset,
                            onValueChange = { pitchOffset = it },
                            onValueChangeFinished = {
                                repository.updateStationVoiceProfile(
                                    station.stationId,
                                    StationVoiceProfile(voiceOverride, speedOffset, pitchOffset)
                                )
                            },
                            valueRange = -0.15f..0.15f,
                            steps = 14,
                            modifier = Modifier.height(28.dp)
                        )
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = { repository.resetAllStationVoiceProfiles() },
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("↺ Reset All Agent Tones to Default", color = StudioSoftWhite, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun VoiceTuningTab(
    repository: VaultRepository,
    preferences: MarkPreferences,
    testPhrase: String,
    onTestPhraseChange: (String) -> Unit
) {
    var localSpeed by remember(preferences.ttsSpeed) { mutableFloatStateOf(preferences.ttsSpeed) }
    var localPitch by remember(preferences.ttsPitch) { mutableFloatStateOf(preferences.ttsPitch) }
    val discoveredModels = remember {
        (MarkVoiceEngine.discoverTtsModels() + preferences.ttsModelName).filter { it.isNotBlank() }.distinct()
    }
    var showModelMenu by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Base Speed (Native Kokoro speakingRate)
        Surface(
            color = StudioPanelDark,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, StudioBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Base Speaking Speed (Native Kokoro)", color = StudioWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("${String.format(Locale.US, "%.2f", localSpeed)}x", color = StudioCyan, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                }
                Slider(
                    value = localSpeed,
                    onValueChange = { localSpeed = it },
                    onValueChangeFinished = { repository.setTtsSpeed(localSpeed) },
                    valueRange = 0.60f..1.60f,
                    steps = 19
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.80f, 1.00f, 1.15f, 1.30f, 1.50f).forEach { spd ->
                        val active = kotlin.math.abs(localSpeed - spd) < 0.03f
                        Surface(
                            color = if (active) StudioCyan else StudioInputDark,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.clickable {
                                localSpeed = spd
                                repository.setTtsSpeed(spd)
                            }
                        ) {
                            Text(
                                text = "${spd}x",
                                color = if (active) StudioDarkPill else StudioWhite,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Base Pitch
        Surface(
            color = StudioPanelDark,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, StudioBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Base Voice Pitch", color = StudioWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("${String.format(Locale.US, "%.2f", localPitch)}x", color = StudioPurple, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                }
                Slider(
                    value = localPitch,
                    onValueChange = { localPitch = it },
                    onValueChangeFinished = { repository.setTtsPitch(localPitch) },
                    valueRange = 0.80f..1.20f,
                    steps = 19
                )
            }
        }

        // Hardware Delegate & Streaming Mode
        Surface(
            color = StudioPanelDark,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, StudioBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("KOKORO HARDWARE ACCELERATION", color = StudioMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("GPU" to "GPU (FP16 Fast)", "CPU" to "CPU (Low VRAM)").forEach { (key, label) ->
                        val active = preferences.ttsDelegate.equals(key, true)
                        Surface(
                            color = if (active) StudioGold else StudioInputDark,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { repository.setTtsDelegate(key) }
                        ) {
                            Text(
                                text = label,
                                color = if (active) StudioDarkPill else StudioWhite,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Sentence-by-Sentence Streaming", color = StudioWhite, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Speaks as soon as each sentence finishes generating.", color = StudioMuted, fontSize = 10.sp)
                    }
                    Switch(
                        checked = preferences.ttsStreamSentences,
                        onCheckedChange = { repository.setTtsStreamSentences(it) }
                    )
                }

                Text("MOUNTED TTS MODEL FILE", color = StudioMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Box {
                    Surface(
                        color = StudioInputDark,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, StudioBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showModelMenu = true }
                    ) {
                        Text(
                            text = "${preferences.ttsModelName}  ▾",
                            color = StudioWhite,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                        discoveredModels.forEach { fileName ->
                            DropdownMenuItem(
                                text = { Text(fileName) },
                                onClick = {
                                    repository.setTtsModelName(fileName)
                                    showModelMenu = false
                                }
                            )
                        }
                    }
                }
            }
        }

        // Custom Live Test Phrase
        Surface(
            color = StudioPanelDark,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, StudioBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("LIVE TEST PHRASE", color = StudioMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = testPhrase,
                    onValueChange = onTestPhraseChange,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = StudioWhite,
                        unfocusedTextColor = StudioWhite,
                        focusedContainerColor = StudioInputDark,
                        unfocusedContainerColor = StudioInputDark,
                        focusedBorderColor = StudioCyan,
                        unfocusedBorderColor = StudioBorder
                    )
                )
                Button(
                    onClick = {
                        MarkVoiceEngine.speakImmediate(
                            text = testPhrase,
                            station = repository.activeStation.value,
                            preferences = preferences
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Speak With Current Settings")
                }
            }
        }
    }
}
package com.example.mark2.ui.dashboard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.ChatSession
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.SessionTurn
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.NetworkProofMonitor
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.llm.OfflineAudioRecorder
import kotlinx.coroutines.delay
import com.example.mark2.ui.components.MarkGlassCard
import com.example.mark2.ui.components.MarkGlassSheet
import com.example.mark2.ui.theme.LocalHazeState
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkBrandPalette
import com.example.mark2.ui.theme.MarkColors
import com.example.mark2.ui.theme.MarkGlyphIcon
import com.example.mark2.ui.theme.MarkGlyphStyle
import com.example.mark2.ui.theme.MarkHazeLayers
import com.example.mark2.ui.theme.MarkHeroEmblem
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.markGlass
import com.example.mark2.ui.theme.markMeniscusBorder
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun formatChatDayDividerLabel(
    timestampMs: Long,
    clock: Clock = Clock.systemDefaultZone()
): String {
    if (timestampMs <= 1000L) return ""
    val zone = clock.zone
    val msgDate = Instant.ofEpochMilli(timestampMs).atZone(zone).toLocalDate()
    val today = LocalDate.now(clock)
    return when {
        msgDate == today -> "Today"
        msgDate == today.minusDays(1) -> "Yesterday"
        msgDate.year == today.year -> msgDate.format(DateTimeFormatter.ofPattern("MMM d", Locale.US))
        else -> msgDate.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
    }
}

internal fun formatChatMessageTime(
    timestampMs: Long,
    is24Hour: Boolean = false,
    zoneId: ZoneId = ZoneId.systemDefault()
): String {
    if (timestampMs <= 1000L) return ""
    val pattern = if (is24Hour) "HH:mm" else "h:mm a"
    return Instant.ofEpochMilli(timestampMs)
        .atZone(zoneId)
        .format(DateTimeFormatter.ofPattern(pattern, Locale.US))
}

internal fun shouldShowDayDividerBefore(
    previousTimestampMs: Long?,
    currentTimestampMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault()
): Boolean {
    if (currentTimestampMs <= 1000L) return false
    if (previousTimestampMs == null || previousTimestampMs <= 1000L) return true
    val prevDate = Instant.ofEpochMilli(previousTimestampMs).atZone(zoneId).toLocalDate()
    val curDate = Instant.ofEpochMilli(currentTimestampMs).atZone(zoneId).toLocalDate()
    return prevDate != curDate
}

@Composable
private fun ChatDayDivider(
    label: String,
    modifier: Modifier = Modifier
) {
    if (label.isBlank()) return
    val colors = LocalMarkColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = colors.borderSubtle.copy(alpha = 0.55f),
            thickness = 0.7.dp
        )
        Surface(
            color = colors.glassRow.copy(alpha = if (colors.isDark) 0.72f else 0.82f),
            shape = RoundedCornerShape(50),
            border = BorderStroke(0.8.dp, colors.borderSubtle)
        ) {
            Text(
                text = label,
                color = colors.inkMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = colors.borderSubtle.copy(alpha = 0.55f),
            thickness = 0.7.dp
        )
    }
}

internal data class ParsedChatContent(
    val cleanedText: String,
    val fileTokens: List<String>
)

private val CHAT_FILE_TOKEN_REGEX = Regex("""\[FILE:([^\]]+)]""")
private val INLINE_MD_TOKEN_REGEX = Regex("""(\[[^\]\n]+\]\(https?://[^)\s]+\)|\*\*[^*\n]+\*\*|`[^`\n]+`|\*[^*\n]+\*)""")
private val MD_HTTP_LINK_REGEX = Regex("""^\[([^\]\n]+)\]\((https?://[^)\s]+)\)$""")

/**
 * Extracts `[FILE:path]` tokens out of an assistant reply so they render as tappable glass chips
 * instead of raw inline markers.
 */
internal fun parseChatMarkdownAndFiles(rawText: String): ParsedChatContent {
    val files = CHAT_FILE_TOKEN_REGEX
        .findAll(rawText)
        .map { it.groupValues[1].trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .toList()
    val cleaned = rawText
        .replace(CHAT_FILE_TOKEN_REGEX, "")
        .replace(Regex("""[ \t]+\."""), ".")
        .replace(Regex("""[ \t]{2,}"""), " ")
        .replace(Regex("""\n{3,}"""), "\n\n")
        .trim()
    return ParsedChatContent(cleanedText = cleaned, fileTokens = files)
}

/**
 * Renders lightweight Markdown (`## Headings`, `**bold**`, `*italic*`, bullet lists, inline `` `code` ``)
 * cleanly into a Compose [AnnotatedString] for drawer and chat bubbles.
 */
internal fun buildChatMarkdownAnnotatedString(
    text: String,
    colors: MarkColors,
    baseTextColor: Color
): AnnotatedString {
    return buildAnnotatedString {
        val lines = text.lines()
        lines.forEachIndexed { lineIdx, rawLine ->
            val trimmed = rawLine.trimStart()
            when {
                trimmed.startsWith("### ") -> {
                    withStyle(
                        SpanStyle(
                            color = colors.accentCyan,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    ) {
                        appendInlineMarkdown(trimmed.removePrefix("### ").trim(), colors, colors.accentCyan)
                    }
                }
                trimmed.startsWith("## ") -> {
                    withStyle(
                        SpanStyle(
                            color = colors.inkPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    ) {
                        appendInlineMarkdown(trimmed.removePrefix("## ").trim(), colors, colors.inkPrimary)
                    }
                }
                trimmed.startsWith("# ") -> {
                    withStyle(
                        SpanStyle(
                            color = colors.inkPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    ) {
                        appendInlineMarkdown(trimmed.removePrefix("# ").trim(), colors, colors.inkPrimary)
                    }
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    withStyle(SpanStyle(color = colors.accentPrimary, fontWeight = FontWeight.Bold)) {
                        append("  • ")
                    }
                    appendInlineMarkdown(trimmed.drop(2).trim(), colors, baseTextColor)
                }
                else -> {
                    appendInlineMarkdown(rawLine, colors, baseTextColor)
                }
            }
            if (lineIdx < lines.lastIndex) append("\n")
        }
    }
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    line: String,
    colors: MarkColors,
    baseTextColor: Color
) {
    var cursor = 0
    for (match in INLINE_MD_TOKEN_REGEX.findAll(line)) {
        if (match.range.first > cursor) {
            withStyle(SpanStyle(color = baseTextColor)) {
                append(line.substring(cursor, match.range.first))
            }
        }
        val token = match.value
        val linkMatch = MD_HTTP_LINK_REGEX.matchEntire(token)
        when {
            linkMatch != null -> {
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
                    withStyle(SpanStyle(color = baseTextColor)) { append(label) }
                }
            }
            token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                withStyle(SpanStyle(color = baseTextColor, fontWeight = FontWeight.Bold)) {
                    append(token.substring(2, token.length - 2))
                }
            }
            token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                withStyle(
                    SpanStyle(
                        color = colors.accentCyan,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        background = colors.drawerBg.copy(alpha = if (colors.isDark) 0.72f else 0.60f)
                    )
                ) {
                    append(" ${token.substring(1, token.length - 1)} ")
                }
            }
            token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                withStyle(SpanStyle(color = baseTextColor, fontStyle = FontStyle.Italic)) {
                    append(token.substring(1, token.length - 1))
                }
            }
            else -> {
                withStyle(SpanStyle(color = baseTextColor)) {
                    append(token)
                }
            }
        }
        cursor = match.range.last + 1
    }
    if (cursor < line.length) {
        withStyle(SpanStyle(color = baseTextColor)) {
            append(line.substring(cursor))
        }
    }
}

@Composable
internal fun ZeroNetworkProofPill(
    repository: VaultRepository,
    preferences: MarkPreferences,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LocalMarkColors.current
    val activeProvider by NetworkProofMonitor.activeWebProvider.collectAsState()
    var sessionTx by remember { mutableLongStateOf(NetworkProofMonitor.sessionTxBytes()) }
    var sessionRx by remember { mutableLongStateOf(NetworkProofMonitor.sessionRxBytes()) }
    var airGapped by remember { mutableStateOf(NetworkProofMonitor.isAirGapped(context)) }
    var showProofPopover by remember { mutableStateOf(false) }

    LaunchedEffect(activeProvider, preferences.offlineHardGate, showProofPopover) {
        while (true) {
            sessionTx = NetworkProofMonitor.sessionTxBytes()
            sessionRx = NetworkProofMonitor.sessionRxBytes()
            airGapped = NetworkProofMonitor.isAirGapped(context)
            delay(if (activeProvider != null || showProofPopover) 800L else 2500L)
        }
    }

    val isSearchingWeb = !activeProvider.isNullOrBlank()
    val reducedMotion = rememberReducedMotionEnabled()
    val pulseAlpha = if (reducedMotion) {
        0.85f
    } else {
        val pulseTransition = rememberInfiniteTransition(label = "net_proof_pulse")
        pulseTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "net_proof_dot_alpha"
        ).value
    }

    val txFormatted = NetworkProofMonitor.formatBytes(sessionTx)
    val dotColor = when {
        isSearchingWeb -> colors.accentAmber
        preferences.offlineHardGate -> colors.accentEmerald
        airGapped -> colors.accentEmerald
        sessionTx == 0L -> colors.accentEmerald
        else -> colors.accentCyan
    }
    val pillLabel = when {
        isSearchingWeb -> "Web • $activeProvider"
        preferences.offlineHardGate -> "Local Lock • $txFormatted"
        airGapped -> "Air-Gapped • $txFormatted"
        else -> "Local • $txFormatted"
    }

    Surface(
        color = when {
            isSearchingWeb -> colors.accentAmber.copy(alpha = if (colors.isDark) 0.18f else 0.14f)
            preferences.offlineHardGate -> colors.accentEmerald.copy(alpha = if (colors.isDark) 0.16f else 0.12f)
            else -> colors.drawerSurface.copy(alpha = if (colors.isDark) 0.88f else 0.92f)
        },
        shape = RoundedCornerShape(50),
        border = BorderStroke(
            1.dp,
            when {
                isSearchingWeb -> colors.accentAmber.copy(alpha = 0.70f)
                preferences.offlineHardGate || sessionTx == 0L -> colors.accentEmerald.copy(alpha = 0.55f)
                else -> colors.borderSubtle
            }
        ),
        modifier = modifier
            .height(if (compact) 26.dp else 32.dp)
            .widthIn(max = if (compact) 96.dp else 184.dp)
            .tactilePressScale()
            .clickable { showProofPopover = true }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
            modifier = Modifier.padding(horizontal = if (compact) 7.dp else 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 6.dp else 7.dp)
                    .clip(CircleShape)
                    .background(dotColor.copy(alpha = if (isSearchingWeb) pulseAlpha else 1f))
            )
            if (compact) {
                Text(
                    text = when {
                        isSearchingWeb -> "Web"
                        preferences.offlineHardGate -> "Lock"
                        else -> txFormatted
                    },
                    color = if (isSearchingWeb) colors.accentAmber else colors.inkPrimary,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Text(
                    text = pillLabel,
                    color = if (isSearchingWeb) colors.accentAmber else colors.inkPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    if (showProofPopover) {
        ZeroNetworkProofPopoverDialog(
            repository = repository,
            preferences = preferences,
            sessionTxBytes = sessionTx,
            sessionRxBytes = sessionRx,
            airGapped = airGapped,
            activeProvider = activeProvider,
            onDismiss = { showProofPopover = false }
        )
    }
}

@Composable
private fun ZeroNetworkProofPopoverDialog(
    repository: VaultRepository,
    preferences: MarkPreferences,
    sessionTxBytes: Long,
    sessionRxBytes: Long,
    airGapped: Boolean,
    activeProvider: String?,
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    val chatModel by LlmEngine.activeChatModelName.collectAsState()
    val embedModel by LlmEngine.activeEmbedModelName.collectAsState()

    val statusHeadline = when {
        !activeProvider.isNullOrBlank() -> "Web Lookup Active ($activeProvider)"
        preferences.offlineHardGate -> "Local-Only Lock Enabled"
        airGapped -> "Offline • No Active Network"
        sessionTxBytes == 0L -> "100% On-Device • 0 B Sent"
        else -> "On-Device • Web Used When Requested"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.modalBg,
        titleContentColor = colors.inkPrimary,
        textContentColor = colors.inkSecondary,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (!activeProvider.isNullOrBlank()) colors.accentAmber else colors.accentEmerald
                        )
                )
                Text(
                    text = "Local Privacy Status",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = statusHeadline,
                    color = if (!activeProvider.isNullOrBlank()) colors.accentAmber else colors.accentEmerald,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )

                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "SESSION NETWORK ACTIVITY",
                            color = colors.inkMuted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = "Sent: ${NetworkProofMonitor.formatBytes(sessionTxBytes)}  •  Received: ${NetworkProofMonitor.formatBytes(sessionRxBytes)}",
                            color = colors.inkPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "ON-DEVICE MODELS",
                            color = colors.inkMuted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = "• Chat: $chatModel",
                            color = colors.inkPrimary,
                            fontSize = 11.sp
                        )
                        Text(
                            text = "• Smart Links: $embedModel",
                            color = colors.inkPrimary,
                            fontSize = 11.sp
                        )
                    }
                }

                HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Local-Only Lock",
                            color = colors.inkPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Blocks all outgoing web requests and downloads on this phone.",
                            color = colors.inkMuted,
                            fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = preferences.offlineHardGate,
                        onCheckedChange = { enabled -> repository.setOfflineHardGate(enabled) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.heroInk,
                            checkedTrackColor = colors.accentEmerald
                        )
                    )
                }

                Surface(
                    color = colors.glassRow,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "100% private — zero analytics, zero crash reporters, zero cloud AI.",
                        color = colors.inkSecondary,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(9.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = colors.accentCyan, fontWeight = FontWeight.Bold)
            }
        }
    )
}

// =============================================================================
// FIRST-CLASS ASK MARK TAB & "WHAT MARK REMEMBERS" EDITOR
// =============================================================================

internal enum class RememberedFactSource {
    PROFILE,
    PREFERENCE,
    RECENT_MEMORY
}

internal data class RememberedFactItem(
    val id: String,
    val text: String,
    val categoryLabel: String,
    val source: RememberedFactSource,
    val lineIndex: Int = -1,
    val activeMemoryId: String? = null
)

internal object MarkMemoryEditor {
    private val TIMESTAMP_PREFIX_REGEX = Regex("""^\[\d{4}-\d{2}-\d{2}]\s*""")
    private val PLACEHOLDER_FRAGMENTS = listOf(
        "(add your",
        "(summarize your",
        "(add long-term",
        "(add ongoing",
        "add recurring workflow, kitchen, scheduling, or communication preferences here."
    )

    fun parseBulletFacts(
        markdown: String,
        source: RememberedFactSource,
        categoryLabel: String
    ): List<RememberedFactItem> {
        if (markdown.isBlank()) return emptyList()
        val lines = markdown.replace("\r\n", "\n").split("\n")
        return buildList {
            lines.forEachIndexed { idx, rawLine ->
                val trimmed = rawLine.trim()
                if (!trimmed.startsWith("- ")) return@forEachIndexed
                if (trimmed.startsWith("<!--")) return@forEachIndexed
                val withoutDash = trimmed.removePrefix("- ").trim()
                if (withoutDash.isBlank()) return@forEachIndexed
                val lower = withoutDash.lowercase()
                if (PLACEHOLDER_FRAGMENTS.any { lower.contains(it) }) return@forEachIndexed
                val displayText = withoutDash.replaceFirst(TIMESTAMP_PREFIX_REGEX, "").trim()
                if (displayText.isBlank()) return@forEachIndexed
                add(
                    RememberedFactItem(
                        id = "${source.name}_$idx",
                        text = displayText,
                        categoryLabel = categoryLabel,
                        source = source,
                        lineIndex = idx
                    )
                )
            }
        }
    }

    fun appendBulletFact(
        markdown: String,
        newFact: String,
        defaultHeader: String
    ): String {
        val clean = newFact.trim().removePrefix("- ").trim()
        if (clean.isBlank()) return markdown
        val normalized = markdown.replace("\r\n", "\n").trimEnd()
        val base = normalized.ifBlank { defaultHeader.trimEnd() }
        return "$base\n- $clean\n"
    }

    fun updateBulletFactAtLine(
        markdown: String,
        lineIndex: Int,
        updatedFact: String
    ): String {
        val clean = updatedFact.trim().removePrefix("- ").trim()
        if (clean.isBlank()) return markdown
        val lines = markdown.replace("\r\n", "\n").split("\n").toMutableList()
        if (lineIndex !in lines.indices) return markdown
        val existingTrimmed = lines[lineIndex].trim().removePrefix("- ").trim()
        val prefix = TIMESTAMP_PREFIX_REGEX.find(existingTrimmed)?.value.orEmpty()
        lines[lineIndex] = "- $prefix$clean"
        return lines.joinToString("\n").trimEnd() + "\n"
    }

    fun deleteBulletFactAtLine(
        markdown: String,
        lineIndex: Int
    ): String {
        val lines = markdown.replace("\r\n", "\n").split("\n").toMutableList()
        if (lineIndex !in lines.indices) return markdown
        lines.removeAt(lineIndex)
        return lines.joinToString("\n").trimEnd() + "\n"
    }

    suspend fun loadAllFacts(repository: VaultRepository): List<RememberedFactItem> =
        withContext(Dispatchers.IO) {
            val profileFile = MarkConfig.USER_INFO_FILE
            val prefsFile = MarkConfig.PREFERENCES_FILE
            val profileFacts = if (profileFile.exists()) {
                parseBulletFacts(
                    markdown = VaultFileStore.readTextSafe(profileFile),
                    source = RememberedFactSource.PROFILE,
                    categoryLabel = "About you"
                )
            } else emptyList()
            val prefFacts = if (prefsFile.exists()) {
                parseBulletFacts(
                    markdown = VaultFileStore.readTextSafe(prefsFile),
                    source = RememberedFactSource.PREFERENCE,
                    categoryLabel = "Your preferences"
                )
            } else emptyList()
            val recentFacts = repository.activeMemories.value.map { item ->
                RememberedFactItem(
                    id = "RECENT_${item.id}",
                    text = item.fact,
                    categoryLabel = "Recent context",
                    source = RememberedFactSource.RECENT_MEMORY,
                    activeMemoryId = item.id
                )
            }
            profileFacts + prefFacts + recentFacts
        }

    suspend fun addFact(repository: VaultRepository, fact: String): Boolean =
        withContext(Dispatchers.IO) {
            val clean = fact.trim()
            if (clean.isBlank()) return@withContext false
            val targetFile = MarkConfig.PREFERENCES_FILE
            val existing = if (targetFile.exists()) VaultFileStore.readTextSafe(targetFile) else ""
            val updated = appendBulletFact(
                markdown = existing,
                newFact = clean,
                defaultHeader = "# Preferences"
            )
            val saved = VaultFileStore.atomicWriteText(targetFile, updated, allowShrinkToEmpty = true)
            if (saved) {
                repository.reloadRestoredFiles(listOf(targetFile))
                repository.recordFileMutation(targetFile.name)
            }
            saved
        }

    suspend fun editFact(
        repository: VaultRepository,
        item: RememberedFactItem,
        updatedText: String
    ): Boolean = withContext(Dispatchers.IO) {
        val clean = updatedText.trim()
        if (clean.isBlank()) return@withContext false
        when (item.source) {
            RememberedFactSource.PROFILE,
            RememberedFactSource.PREFERENCE -> {
                val targetFile = if (item.source == RememberedFactSource.PROFILE) {
                    MarkConfig.USER_INFO_FILE
                } else {
                    MarkConfig.PREFERENCES_FILE
                }
                val existing = VaultFileStore.readTextSafe(targetFile)
                val updated = updateBulletFactAtLine(existing, item.lineIndex, clean)
                val saved = VaultFileStore.atomicWriteText(targetFile, updated, allowShrinkToEmpty = true)
                if (saved) {
                    repository.reloadRestoredFiles(listOf(targetFile))
                    repository.recordFileMutation(targetFile.name)
                }
                saved
            }

            RememberedFactSource.RECENT_MEMORY -> {
                val memId = item.activeMemoryId ?: return@withContext false
                val updatedList = repository.activeMemories.value.map { mem ->
                    if (mem.id == memId) mem.copy(fact = clean) else mem
                }
                repository.saveActiveMemories(updatedList)
                true
            }
        }
    }

    suspend fun deleteFact(
        repository: VaultRepository,
        item: RememberedFactItem
    ): Boolean = withContext(Dispatchers.IO) {
        when (item.source) {
            RememberedFactSource.PROFILE,
            RememberedFactSource.PREFERENCE -> {
                val targetFile = if (item.source == RememberedFactSource.PROFILE) {
                    MarkConfig.USER_INFO_FILE
                } else {
                    MarkConfig.PREFERENCES_FILE
                }
                val existing = VaultFileStore.readTextSafe(targetFile)
                val updated = deleteBulletFactAtLine(existing, item.lineIndex)
                val saved = VaultFileStore.atomicWriteText(targetFile, updated, allowShrinkToEmpty = true)
                if (saved) {
                    repository.reloadRestoredFiles(listOf(targetFile))
                    repository.recordFileMutation(targetFile.name)
                }
                saved
            }

            RememberedFactSource.RECENT_MEMORY -> {
                val memId = item.activeMemoryId ?: item.text
                repository.removeActiveMemory(memId)
            }
        }
    }
}

internal val ASK_MARK_STARTER_CHIPS: List<Pair<String, Boolean>> = listOf(
    "Plan my day from a brain dump" to true,
    "What did I save about...?" to false,
    "Turn this into a checklist" to true
)

@Composable
private fun WhatMarkRemembersSheet(
    repository: VaultRepository,
    onFactSaved: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activeMemories by repository.activeMemories.collectAsState()

    var facts by remember { mutableStateOf<List<RememberedFactItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var newFactText by remember { mutableStateOf("") }
    var editingId by remember { mutableStateOf<String?>(null) }
    var editingDraft by remember { mutableStateOf("") }

    suspend fun refreshFacts() {
        isLoading = true
        facts = MarkMemoryEditor.loadAllFacts(repository)
        isLoading = false
    }

    LaunchedEffect(activeMemories) {
        refreshFacts()
    }

    MarkGlassSheet(
        onDismissRequest = onDismiss,
        title = "What Mark Remembers",
        subtitle = "Private & stored on this phone"
    ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Everything Mark keeps in mind to personalize your day. Edit or remove any item anytime.",
                    color = colors.inkSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp
                )

                // Add a new remembered fact
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = newFactText,
                        onValueChange = { newFactText = it },
                        placeholder = {
                            Text(
                                text = "Remember something new...",
                                color = colors.inkMuted,
                                fontSize = 12.5.sp
                            )
                        },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(
                            color = colors.inkPrimary,
                            fontSize = 13.sp
                        ),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MarkBrandPalette.BrandOrange,
                            unfocusedBorderColor = colors.borderSubtle,
                            focusedContainerColor = colors.glassInput,
                            unfocusedContainerColor = colors.glassInput,
                            cursorColor = MarkBrandPalette.BrandOrange
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    val canAdd = newFactText.isNotBlank()
                    Surface(
                        color = if (canAdd) MarkBrandPalette.BrandOrange else colors.glassRow,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, if (canAdd) MarkBrandPalette.BrandOrange else colors.borderSubtle),
                        modifier = Modifier
                            .size(42.dp)
                            .tactilePressScale()
                            .semantics {
                                contentDescription = "Save remembered fact"
                                role = Role.Button
                            }
                            .clip(CircleShape)
                            .clickable(enabled = canAdd) {
                                val toSave = newFactText.trim()
                                newFactText = ""
                                scope.launch {
                                    if (MarkMemoryEditor.addFact(repository, toSave)) {
                                        refreshFacts()
                                        onFactSaved()
                                        Toast.makeText(context, "Saved to memory", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = MarkIcons.Plus,
                                contentDescription = null,
                                tint = if (canAdd) Color.White else colors.inkMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                color = MarkBrandPalette.BrandOrange,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    facts.isEmpty() -> {
                        Surface(
                            color = colors.glassRow,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Nothing saved yet. Add a preference or personal detail above so Mark can tailor plans to you.",
                                color = colors.inkMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(facts, key = { it.id }) { item ->
                                val isEditing = editingId == item.id
                                Surface(
                                    color = colors.glassRow,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isEditing) MarkBrandPalette.BrandOrange.copy(alpha = 0.65f)
                                        else colors.borderSubtle
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (isEditing) {
                                        Column(
                                            modifier = Modifier.padding(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedTextField(
                                                value = editingDraft,
                                                onValueChange = { editingDraft = it },
                                                textStyle = LocalTextStyle.current.copy(
                                                    color = colors.inkPrimary,
                                                    fontSize = 12.5.sp
                                                ),
                                                shape = RoundedCornerShape(10.dp),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedBorderColor = MarkBrandPalette.BrandOrange,
                                                    unfocusedBorderColor = colors.borderSubtle,
                                                    cursorColor = MarkBrandPalette.BrandOrange
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.End,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                TextButton(
                                                    onClick = {
                                                        editingId = null
                                                        editingDraft = ""
                                                    }
                                                ) {
                                                    Text("Cancel", color = colors.inkMuted, fontSize = 12.sp)
                                                }
                                                Surface(
                                                    color = MarkBrandPalette.BrandOrange,
                                                    shape = RoundedCornerShape(50),
                                                    modifier = Modifier
                                                        .tactilePressScale()
                                                        .clickable(enabled = editingDraft.isNotBlank()) {
                                                            val nextText = editingDraft.trim()
                                                            scope.launch {
                                                                if (MarkMemoryEditor.editFact(repository, item, nextText)) {
                                                                    editingId = null
                                                                    editingDraft = ""
                                                                    refreshFacts()
                                                                    onFactSaved()
                                                                }
                                                            }
                                                        }
                                                ) {
                                                    Text(
                                                        text = "Save",
                                                        color = Color.White,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Text(
                                                    text = item.categoryLabel.uppercase(),
                                                    color = MarkBrandPalette.BrandOrange,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    letterSpacing = 0.8.sp
                                                )
                                                Text(
                                                    text = item.text,
                                                    color = colors.inkPrimary,
                                                    fontSize = 12.5.sp,
                                                    lineHeight = 17.sp
                                                )
                                            }
                                            Icon(
                                                imageVector = MarkIcons.Edit,
                                                contentDescription = "Edit fact",
                                                tint = colors.inkSecondary,
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .tactilePressScale()
                                                    .clickable {
                                                        editingId = item.id
                                                        editingDraft = item.text
                                                    }
                                                    .padding(6.dp)
                                            )
                                            Icon(
                                                imageVector = MarkIcons.Trash,
                                                contentDescription = "Delete fact",
                                                tint = colors.accentCoral,
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .tactilePressScale()
                                                    .clickable {
                                                        scope.launch {
                                                            if (MarkMemoryEditor.deleteFact(repository, item)) {
                                                                refreshFacts()
                                                                Toast.makeText(
                                                                    context,
                                                                    "Removed from memory",
                                                                    Toast.LENGTH_SHORT
                                                                ).show()
                                                            }
                                                        }
                                                    }
                                                    .padding(6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Done", color = MarkBrandPalette.BrandOrange, fontWeight = FontWeight.Bold)
                }
            }
    }
}

internal const val ASK_MARK_GREETING_KEY = "ask_mark_greeting_anchor"

internal data class FlowingHistoryEntry(
    val bubble: ChatBubbleItem,
    val isFromArchivedHistory: Boolean
)

internal fun buildFlowingHistoryEntries(
    chatSessions: List<ChatSession>,
    activeSessionId: String?,
    activeMessages: List<ChatBubbleItem>,
    showGreetingLanding: Boolean,
    maxHistoryBubbles: Int = 10
): List<FlowingHistoryEntry> {
    if (maxHistoryBubbles <= 0) return emptyList()
    val isMainMarkChat = activeSessionId == null || activeSessionId == MarkStation.MAIN.sessionFileName
    if (!isMainMarkChat) return emptyList()

    val archivedSessions = chatSessions
        .filter { it.kind == "mark_history" && it.turns.isNotEmpty() }
        .sortedBy { it.updatedAt }

    val archivedEntries = buildList {
        archivedSessions.forEachIndexed { sessionIdx, session ->
            session.turns.forEachIndexed { turnIdx, turn ->
                val isUser = turn.role.equals("user", ignoreCase = true) ||
                    turn.role.equals("you", ignoreCase = true)
                val (thought, visible) = if (!isUser) {
                    LlmEngine.splitThoughtAndReply(turn.text)
                } else {
                    "" to turn.text
                }
                val cleanVisible = visible.ifEmpty { turn.text }
                if (cleanVisible.isNotBlank()) {
                    add(
                        FlowingHistoryEntry(
                            bubble = ChatBubbleItem(
                                id = -(1_000_000L + sessionIdx * 10_000L + turnIdx),
                                sender = if (isUser) "You" else "Mark",
                                visibleText = cleanVisible,
                                thoughtText = thought,
                                toolTraceSummary = turn.toolTraceSummary,
                                mutatedFiles = turn.mutatedFiles,
                                injectedCards = turn.injectedCards,
                                timestamp = turn.timestamp
                            ),
                            isFromArchivedHistory = true
                        )
                    )
                }
            }
        }
    }

    if (!showGreetingLanding) {
        return archivedEntries.takeLast(maxHistoryBubbles)
    }

    val isSyntheticPlaceholder = activeMessages.size == 1 &&
        activeMessages.first().id == 1L &&
        activeMessages.first().sender == "Mark"
    val realActiveEntries = if (isSyntheticPlaceholder) {
        emptyList()
    } else {
        activeMessages
            .filter { it.visibleText.isNotBlank() }
            .map { FlowingHistoryEntry(bubble = it, isFromArchivedHistory = false) }
    }

    val combined = mutableListOf<FlowingHistoryEntry>()
    (archivedEntries + realActiveEntries).forEach { entry ->
        val prev = combined.lastOrNull()
        val isAdjacentDuplicate = prev != null &&
            prev.bubble.sender == entry.bubble.sender &&
            prev.bubble.visibleText.trim() == entry.bubble.visibleText.trim()
        if (!isAdjacentDuplicate) {
            combined.add(entry)
        }
    }
    return combined.takeLast(maxHistoryBubbles)
}

internal fun computeHistoryFadeAlpha(
    itemOffsetPx: Int,
    itemSizePx: Int,
    viewportStartPx: Int,
    @Suppress("UNUSED_PARAMETER") viewportEndPx: Int,
    greetingOffsetPx: Int?
): Float {
    val revealRamp = when {
        greetingOffsetPx == null -> 1f
        greetingOffsetPx <= 4 -> 0f
        else -> {
            val rampSpan = minOf(120f, (itemSizePx.toFloat() * 0.75f).coerceAtLeast(56f))
            (greetingOffsetPx.toFloat() / rampSpan).coerceIn(0f, 1f)
        }
    }
    val enteredPx = (itemOffsetPx + itemSizePx - viewportStartPx).toFloat()
    val bandPx = (itemSizePx.toFloat() * 0.85f).coerceIn(48f, 160f)
    val topEntryFactor = (enteredPx / bandPx).coerceIn(0f, 1f)
    val raw = (revealRamp * topEntryFactor).coerceIn(0f, 1f)
    return raw * raw * (3f - 2f * raw)
}

@Composable
private fun EmptyAskMarkCanvas(
    confirmNodTrigger: Int,
    onStarterChipClick: (label: String, sendImmediately: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        MarkHeroEmblem(
            modifier = Modifier.size(76.dp),
            confirmNodTrigger = confirmNodTrigger,
            enableOpticalFocus = true,
            contentDescription = "Mark emblem"
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "What can I help sort out?",
            color = colors.inkPrimary,
            fontSize = 21.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Ask a question, plan your day, or paste a messy note.",
            color = colors.inkSecondary,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(20.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ASK_MARK_STARTER_CHIPS.forEach { (label, sendImmediately) ->
                MarkGlassCard(
                    cornerRadius = 16.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    onClick = { onStarterChipClick(label, sendImmediately) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            color = colors.inkPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = MarkIcons.ChevronRight,
                            contentDescription = null,
                            tint = MarkBrandPalette.BrandOrange,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * First-class Ask Mark tab promoted out of the slide-over drawer.
 * Features Mark's planted solid astromech emblem, 3 tappable starter chips when empty,
 * and the "What Mark Remembers" plain-English memory sheet.
 */
@Composable
fun AskMarkTabScreen(
    repository: VaultRepository,
    preferences: MarkPreferences,
    backendStatus: String,
    chatSessions: List<ChatSession>,
    activeSessionId: String?,
    recentSession: List<SessionTurn>,
    resolvedProposalStates: Map<String, String>,
    station: MarkStation = MarkStation.MAIN,
    initialDraft: String = "",
    onDraftConsumed: () -> Unit = {},
    initialAttachedFile: File? = null,
    onAttachedFileConsumed: () -> Unit = {},
    initialShowHistory: Boolean = false,
    onHistoryConsumed: () -> Unit = {},
    initialScopedContext: String = "",
    initialScopedContextLabel: String = "",
    onScopedContextConsumed: () -> Unit = {},
    onOpenVaultFile: (String) -> Unit = {},
    onOpenMarksBrain: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val hazeState = LocalHazeState.current
    val reducedMotion = rememberReducedMotionEnabled()
    val context = LocalContext.current
    val density = LocalDensity.current
    val effectiveStation = if (station == MarkStation.TASKER) MarkStation.OPS else station
    val accentColor = MarkBrandPalette.BrandOrange

    val chatViewModel: ChatViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
        factory = ChatViewModel.Factory(context, repository)
    )
    val chatState by chatViewModel.uiState.collectAsState()
    val researchStatus by OdysseusEngine.activeResearchStatus.collectAsState()
    val isRecordingAudio by OfflineAudioRecorder.isRecording.collectAsState()
    val audioElapsedSec by OfflineAudioRecorder.elapsedSeconds.collectAsState()
    val audioInputReady = remember(backendStatus) { LlmEngine.isAudioInputSupported }
    val proposals by repository.proposals.collectAsState()
    val followups by repository.followups.collectAsState()
    val liveProposalStates = remember(proposals, resolvedProposalStates) {
        resolvedProposalStates + proposals.associate { it.id to it.status }
    }

    var messageText by remember { mutableStateOf("") }
    var attachedFileRef by remember { mutableStateOf<File?>(null) }
    var activeScopedContext by remember { mutableStateOf("") }
    var activeScopedContextLabel by remember { mutableStateOf("") }
    var showHistoryCatalog by remember { mutableStateOf(false) }
    var showRemembersSheet by remember { mutableStateOf(false) }
    var emblemNodCount by remember { mutableIntStateOf(0) }
    var showGreetingLanding by rememberSaveable { mutableStateOf(true) }
    var greetingAnchorTrigger by remember { mutableIntStateOf(0) }
    var hasUserScrolledHistory by remember { mutableStateOf(false) }

    LaunchedEffect(initialDraft) {
        if (initialDraft.isNotBlank()) {
            messageText = initialDraft
            onDraftConsumed()
        }
    }
    LaunchedEffect(initialAttachedFile) {
        if (initialAttachedFile != null) {
            attachedFileRef = initialAttachedFile
            onAttachedFileConsumed()
        }
    }
    LaunchedEffect(initialScopedContext, initialScopedContextLabel) {
        if (initialScopedContext.isNotBlank()) {
            activeScopedContext = initialScopedContext
            activeScopedContextLabel = initialScopedContextLabel.ifBlank { "Project Context" }
            showGreetingLanding = false
            showHistoryCatalog = false
            onScopedContextConsumed()
        }
    }
    LaunchedEffect(initialShowHistory) {
        if (initialShowHistory) {
            showHistoryCatalog = true
            onHistoryConsumed()
        }
    }

    LaunchedEffect(activeSessionId, recentSession) {
        chatViewModel.syncFromSession(activeSessionId, recentSession)
    }

    LaunchedEffect(chatState.undoToastMessage) {
        val msg = chatState.undoToastMessage
        if (!msg.isNullOrBlank()) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            chatViewModel.clearUndoToast()
        }
    }

    val isMainMarkSession = activeSessionId == null || activeSessionId == MarkStation.MAIN.sessionFileName
    val effectiveShowGreeting = showGreetingLanding &&
        isMainMarkSession &&
        !chatState.isGenerating &&
        researchStatus == null

    val flowingHistory = remember(chatSessions, activeSessionId, chatState.messages, effectiveShowGreeting) {
        buildFlowingHistoryEntries(
            chatSessions = chatSessions,
            activeSessionId = activeSessionId,
            activeMessages = chatState.messages,
            showGreetingLanding = effectiveShowGreeting,
            maxHistoryBubbles = 10
        )
    }

    val activeDisplayMessages = remember(chatState.messages, effectiveShowGreeting) {
        if (effectiveShowGreeting) {
            emptyList()
        } else {
            val isSyntheticPlaceholder = chatState.messages.size == 1 &&
                chatState.messages.first().id == 1L &&
                chatState.messages.first().sender == "Mark"
            if (isSyntheticPlaceholder) emptyList() else chatState.messages
        }
    }

    val greetingItemIndex = if (flowingHistory.isNotEmpty()) flowingHistory.size + 2 else 0
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = if (effectiveShowGreeting) greetingItemIndex else 0
    )
    val isUserDraggingList by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(isUserDraggingList) {
        if (isUserDraggingList) hasUserScrolledHistory = true
    }

    LaunchedEffect(effectiveShowGreeting, greetingAnchorTrigger, greetingItemIndex, showHistoryCatalog) {
        if (!showHistoryCatalog && effectiveShowGreeting && !hasUserScrolledHistory) {
            if (greetingAnchorTrigger > 0 && !reducedMotion) {
                runCatching { listState.animateScrollToItem(greetingItemIndex, 0) }
            } else {
                runCatching { listState.scrollToItem(greetingItemIndex, 0) }
            }
        }
    }

    LaunchedEffect(
        effectiveShowGreeting,
        showHistoryCatalog,
        activeDisplayMessages.size,
        activeDisplayMessages.lastOrNull()?.visibleText?.length
    ) {
        if (!showHistoryCatalog && !effectiveShowGreeting && activeDisplayMessages.isNotEmpty()) {
            val historyOffset = if (flowingHistory.isNotEmpty()) flowingHistory.size + 2 else 0
            val indicatorOffset = if (chatState.isGenerating || researchStatus != null) 1 else 0
            val targetIdx = (historyOffset + activeDisplayMessages.size + indicatorOffset - 1).coerceAtLeast(0)
            runCatching { listState.animateScrollToItem(targetIdx) }
        }
    }

    fun sendPrompt(prompt: String) {
        val clean = prompt.trim()
        if ((clean.isEmpty() && attachedFileRef == null) || chatState.isGenerating) return
        val fileToSend = attachedFileRef
        attachedFileRef = null
        messageText = ""
        showHistoryCatalog = false
        showGreetingLanding = false
        emblemNodCount++
        chatViewModel.sendMessage(
            rawUserPrompt = clean,
            activeStation = effectiveStation,
            activeSessionId = activeSessionId,
            recentSession = recentSession,
            preferences = preferences,
            attachedFile = fileToSend,
            scopedContext = activeScopedContext
        )
    }

    fun dispatchAudioClip(clip: OfflineAudioRecorder.RecordedClip) {
        val fileToSend = attachedFileRef
        attachedFileRef = null
        showHistoryCatalog = false
        showGreetingLanding = false
        emblemNodCount++
        val caption = messageText.trim()
        messageText = ""
        chatViewModel.sendMessage(
            rawUserPrompt = caption,
            activeStation = effectiveStation,
            activeSessionId = activeSessionId,
            recentSession = recentSession,
            preferences = preferences,
            attachedFile = fileToSend,
            audioWavBytes = clip.wavBytes,
            audioDurationSec = clip.durationSec,
            scopedContext = activeScopedContext
        )
    }

    fun startOfflineCapture() {
        MarkVoiceEngine.stopSpeaking()
        val started = OfflineAudioRecorder.startRecording(
            onMaxDurationReached = { clip -> dispatchAudioClip(clip) }
        )
        if (!started) {
            Toast.makeText(context, "Unable to open microphone", Toast.LENGTH_SHORT).show()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startOfflineCapture()
        } else {
            Toast.makeText(context, "Microphone permission is needed for offline voice", Toast.LENGTH_SHORT).show()
        }
    }

    val sttLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            if (!matches.isNullOrEmpty()) {
                messageText = matches[0]
            }
        }
    }

    val attachLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            attachedFileRef = repository.copyAttachmentToVault(context, uri, "chat_attachments")
        }
    }

    val imeOpen = WindowInsets.ime.getBottom(density) > 0
    val navBarBottomDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    val activeSession = chatSessions.find { it.id == activeSessionId }
    val subtitleText = if (activeSession == null || activeSession.kind == "station") {
        "Private & on-device"
    } else {
        activeSession.title
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 14.dp)
            .padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header with planted solid Mark emblem + What Mark Remembers / History / New
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                MarkHeroEmblem(
                    modifier = Modifier
                        .size(40.dp)
                        .tactilePressScale()
                        .semantics {
                            contentDescription = "Mark's Brain"
                            role = Role.Button
                        }
                        .clickable { onOpenMarksBrain() },
                    confirmNodTrigger = emblemNodCount,
                    isThinking = chatState.isGenerating || researchStatus != null,
                    enableOpticalFocus = true,
                    contentDescription = "Mark's Brain"
                )
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "Ask Mark",
                        color = colors.inkPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitleText,
                        color = colors.inkMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = Color.Transparent,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.borderGlass),
                    modifier = Modifier
                        .markBlur(
                            tintColor = colors.glassCard,
                            blurRadiusDp = 16.dp,
                            tintAlpha = if (colors.isDark) 0.56f else 0.78f,
                            cornerRadius = 50.dp
                        )
                        .tactilePressScale()
                        .semantics {
                            contentDescription = "What Mark Remembers"
                            role = Role.Button
                        }
                        .clickable { showRemembersSheet = true }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = MarkIcons.Memory,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Remembers",
                            color = colors.inkPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Surface(
                    color = if (showHistoryCatalog) colors.activePillBg else colors.glassRow,
                    shape = CircleShape,
                    border = BorderStroke(
                        1.dp,
                        if (showHistoryCatalog) colors.activePillBg else colors.borderSubtle
                    ),
                    modifier = Modifier
                        .size(32.dp)
                        .tactilePressScale()
                        .semantics {
                            contentDescription = if (showHistoryCatalog) "Back to chat" else "History"
                            role = Role.Button
                        }
                        .clip(CircleShape)
                        .clickable { showHistoryCatalog = !showHistoryCatalog }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (showHistoryCatalog) MarkIcons.Close else MarkIcons.Clock,
                            contentDescription = null,
                            tint = if (showHistoryCatalog) colors.activePillInk else colors.inkPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                Surface(
                    color = colors.glassRow,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier
                        .size(32.dp)
                        .tactilePressScale()
                        .semantics {
                            contentDescription = "Start new chat"
                            role = Role.Button
                        }
                        .clip(CircleShape)
                        .clickable {
                            showHistoryCatalog = false
                            hasUserScrolledHistory = false
                            if (effectiveStation == MarkStation.ODYSSEUS) {
                                repository.startNewOdysseusThread()
                                showGreetingLanding = false
                            } else {
                                repository.startFreshMarkChat()
                                showGreetingLanding = true
                                greetingAnchorTrigger++
                                Toast.makeText(context, "Started a fresh chat", Toast.LENGTH_SHORT).show()
                            }
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = MarkIcons.Refresh,
                            contentDescription = null,
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        // Scrollable conversation layer behind floating composer & bottom nav (no parent blur recursion)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (showHistoryCatalog) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (hazeState != null) {
                                Modifier.hazeSource(
                                    state = hazeState,
                                    zIndex = MarkHazeLayers.SCROLL_CONTENT_Z,
                                    key = "ask_mark_scroll"
                                )
                            } else {
                                Modifier
                            }
                        )
                        .padding(bottom = if (imeOpen) 80.dp else navBarBottomDp + 162.dp)
                ) {
                    ChatCatalogScreen(
                        sessions = chatSessions,
                        followups = followups,
                        repository = repository,
                        activeSessionId = activeSessionId,
                        onStepBack = {
                            showHistoryCatalog = false
                            if (repository.activeSessionId.value == MarkStation.MAIN.sessionFileName &&
                                repository.recentSession.value.isEmpty()
                            ) {
                                showGreetingLanding = true
                                hasUserScrolledHistory = false
                                greetingAnchorTrigger++
                            }
                        },
                        onSelect = { sessionId ->
                            repository.selectChatSession(sessionId)
                            showHistoryCatalog = false
                            val selectedTurns = repository.chatSessions.value.find { it.id == sessionId }?.turns
                            showGreetingLanding = sessionId == MarkStation.MAIN.sessionFileName &&
                                selectedTurns.isNullOrEmpty()
                            hasUserScrolledHistory = false
                            greetingAnchorTrigger++
                        },
                        onTogglePin = { repository.togglePinChatSession(it) },
                        onDelete = { repository.deleteChatSession(it) }
                    )
                }
            } else {
                val bottomContentPad = if (imeOpen) 92.dp else navBarBottomDp + 168.dp
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val availableGreetingHeight = (maxHeight - bottomContentPad - 12.dp).coerceAtLeast(300.dp)
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (hazeState != null) {
                                    Modifier.hazeSource(
                                        state = hazeState,
                                        zIndex = MarkHazeLayers.SCROLL_CONTENT_Z,
                                        key = "ask_mark_scroll"
                                    )
                                } else {
                                    Modifier
                                }
                            ),
                        contentPadding = PaddingValues(
                            start = 4.dp,
                            end = 4.dp,
                            top = 8.dp,
                            bottom = bottomContentPad
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (flowingHistory.isNotEmpty()) {
                            item(key = "history_top_label") {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 2.dp)
                                        .graphicsLayer {
                                            val layoutInfo = listState.layoutInfo
                                            val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull {
                                                it.key == "history_top_label"
                                            }
                                            val greetingInfo = layoutInfo.visibleItemsInfo.firstOrNull {
                                                it.key == ASK_MARK_GREETING_KEY
                                            }
                                            val fade = if (itemInfo != null) {
                                                computeHistoryFadeAlpha(
                                                    itemOffsetPx = itemInfo.offset,
                                                    itemSizePx = itemInfo.size,
                                                    viewportStartPx = layoutInfo.viewportStartOffset,
                                                    viewportEndPx = layoutInfo.viewportEndOffset,
                                                    greetingOffsetPx = greetingInfo?.offset
                                                )
                                            } else {
                                                0f
                                            }
                                            alpha = fade
                                            translationY = if (reducedMotion) 0f else -(1f - fade) * 14.dp.toPx()
                                        }
                                ) {
                                    Text(
                                        text = "RECENT CONVERSATION",
                                        color = colors.inkMuted,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 1.1.sp
                                    )
                                }
                            }

                            itemsIndexed(flowingHistory, key = { _, it -> "hist_${it.bubble.id}" }) { idx, entry ->
                                val itemKey = "hist_${entry.bubble.id}"
                                val prevTs = if (idx == 0) null else flowingHistory[idx - 1].bubble.timestamp
                                val showDivider = shouldShowDayDividerBefore(prevTs, entry.bubble.timestamp)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            val layoutInfo = listState.layoutInfo
                                            val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull {
                                                it.key == itemKey
                                            }
                                            val greetingInfo = layoutInfo.visibleItemsInfo.firstOrNull {
                                                it.key == ASK_MARK_GREETING_KEY
                                            }
                                            val fade = if (itemInfo != null) {
                                                computeHistoryFadeAlpha(
                                                    itemOffsetPx = itemInfo.offset,
                                                    itemSizePx = itemInfo.size,
                                                    viewportStartPx = layoutInfo.viewportStartOffset,
                                                    viewportEndPx = layoutInfo.viewportEndOffset,
                                                    greetingOffsetPx = greetingInfo?.offset
                                                )
                                            } else {
                                                0f
                                            }
                                            alpha = fade
                                            translationY = if (reducedMotion) 0f else -(1f - fade) * 14.dp.toPx()
                                        }
                                ) {
                                    if (showDivider) {
                                        ChatDayDivider(label = formatChatDayDividerLabel(entry.bubble.timestamp))
                                    }
                                    GlassChatBubble(
                                        msg = entry.bubble,
                                        undoneSnapshotIds = chatState.undoneSnapshotIds,
                                        onUndoAction = { snapId -> chatViewModel.undoAction(snapId) },
                                        resolvedProposalStates = liveProposalStates,
                                        onApproveProposal = { proposalId ->
                                            chatViewModel.approveProposal(proposalId) { toastMsg ->
                                                Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        onDismissProposal = { proposalId ->
                                            chatViewModel.dismissProposal(proposalId) { toastMsg ->
                                                Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        onOpenVaultFile = onOpenVaultFile
                                    )
                                }
                            }

                            item(key = "history_divider") {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp)
                                        .graphicsLayer {
                                            val layoutInfo = listState.layoutInfo
                                            val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull {
                                                it.key == "history_divider"
                                            }
                                            val greetingInfo = layoutInfo.visibleItemsInfo.firstOrNull {
                                                it.key == ASK_MARK_GREETING_KEY
                                            }
                                            val fade = if (itemInfo != null) {
                                                computeHistoryFadeAlpha(
                                                    itemOffsetPx = itemInfo.offset,
                                                    itemSizePx = itemInfo.size,
                                                    viewportStartPx = layoutInfo.viewportStartOffset,
                                                    viewportEndPx = layoutInfo.viewportEndOffset,
                                                    greetingOffsetPx = greetingInfo?.offset
                                                )
                                            } else {
                                                0f
                                            }
                                            alpha = fade
                                        }
                                ) {
                                    HorizontalDivider(
                                        modifier = Modifier.weight(1f),
                                        color = colors.borderSubtle.copy(alpha = 0.65f),
                                        thickness = 0.75.dp
                                    )
                                    if (!effectiveShowGreeting) {
                                        Text(
                                            text = "Earlier",
                                            color = colors.inkMuted,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        HorizontalDivider(
                                            modifier = Modifier.weight(1f),
                                            color = colors.borderSubtle.copy(alpha = 0.65f),
                                            thickness = 0.75.dp
                                        )
                                    }
                                }
                            }
                        }

                        if (effectiveShowGreeting) {
                            item(key = ASK_MARK_GREETING_KEY) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = availableGreetingHeight)
                                ) {
                                    if (flowingHistory.isNotEmpty()) {
                                        Text(
                                            text = "↑ Scroll up for recent conversation",
                                            color = colors.inkMuted,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .align(Alignment.TopCenter)
                                                .padding(top = 4.dp)
                                                .graphicsLayer {
                                                    val greetingOffset = listState.layoutInfo.visibleItemsInfo
                                                        .firstOrNull { it.key == ASK_MARK_GREETING_KEY }
                                                        ?.offset ?: 0
                                                    val progress = (greetingOffset.coerceAtLeast(0).toFloat() / 60f)
                                                        .coerceIn(0f, 1f)
                                                    alpha = 0.72f * (1f - progress)
                                                }
                                        )
                                    }
                                    EmptyAskMarkCanvas(
                                        confirmNodTrigger = emblemNodCount,
                                        onStarterChipClick = { label, sendNow ->
                                            if (sendNow) {
                                                sendPrompt(label)
                                            } else {
                                                messageText = "What did I save about "
                                            }
                                        },
                                        modifier = Modifier.align(Alignment.Center)
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(activeDisplayMessages, key = { _, it -> it.id }) { idx, msg ->
                                val prevTs = if (idx == 0) {
                                    flowingHistory.lastOrNull()?.bubble?.timestamp
                                } else {
                                    activeDisplayMessages[idx - 1].timestamp
                                }
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    if (shouldShowDayDividerBefore(prevTs, msg.timestamp)) {
                                        ChatDayDivider(label = formatChatDayDividerLabel(msg.timestamp))
                                    }
                                    GlassChatBubble(
                                        msg = msg,
                                        undoneSnapshotIds = chatState.undoneSnapshotIds,
                                        onUndoAction = { snapId -> chatViewModel.undoAction(snapId) },
                                        resolvedProposalStates = liveProposalStates,
                                        onApproveProposal = { proposalId ->
                                            chatViewModel.approveProposal(proposalId) { toastMsg ->
                                                Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        onDismissProposal = { proposalId ->
                                            chatViewModel.dismissProposal(proposalId) { toastMsg ->
                                                Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        onOpenVaultFile = onOpenVaultFile
                                    )
                                }
                            }

                            if (chatState.isGenerating || researchStatus != null) {
                                item(key = "typing_indicator") {
                                    TypingIndicatorRow(
                                        statusText = if (chatState.isGenerating) {
                                            chatState.liveStatusText
                                        } else {
                                            researchStatus.orEmpty()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .then(if (imeOpen) Modifier else Modifier.navigationBarsPadding())
                    .padding(bottom = if (imeOpen) 8.dp else 88.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {

        // Scoped project context chip preview
        AnimatedVisibility(visible = activeScopedContext.isNotBlank()) {
            Surface(
                color = accentColor.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = MarkIcons.Spark,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Scoped: $activeScopedContextLabel",
                        color = colors.inkPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 220.dp)
                    )
                    Icon(
                        imageVector = MarkIcons.Close,
                        contentDescription = "Clear project context",
                        tint = colors.inkMuted,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable {
                                activeScopedContext = ""
                                activeScopedContextLabel = ""
                            }
                    )
                }
            }
        }

        // Attached file chip preview
        AnimatedVisibility(visible = attachedFileRef != null) {
            val file = attachedFileRef
            if (file != null) {
                Surface(
                    color = colors.glassRow,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.borderStrong)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = MarkIcons.Paperclip,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = file.name,
                            color = colors.inkPrimary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 220.dp)
                        )
                        Icon(
                            imageVector = MarkIcons.Close,
                            contentDescription = "Remove attachment",
                            tint = colors.inkMuted,
                            modifier = Modifier
                                .size(14.dp)
                                .clickable { attachedFileRef = null }
                        )
                    }
                }
            }
        }

        // Recording banner
        AnimatedVisibility(visible = isRecordingAudio) {
            Surface(
                color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.24f else 0.16f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recording voice... ${audioElapsedSec}s",
                        color = colors.inkPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Cancel",
                            color = colors.inkSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clickable { OfflineAudioRecorder.cancelRecording() }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                        Surface(
                            color = colors.accentCoral,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable {
                                    val clip = OfflineAudioRecorder.stopAndBuildWav()
                                    if (clip != null) dispatchAudioClip(clip)
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    imageVector = MarkIcons.Stop,
                                    contentDescription = "Stop recording",
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "Send",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        // Unified Liquid Glass composer bar with vector Camera, Mic, Speaker, and burnt-orange Send
        Surface(
            color = Color.Transparent,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier
                .fillMaxWidth()
                .markGlass(
                    tintColor = colors.glassInput,
                    cornerRadius = 22.dp,
                    glassAlpha = if (colors.isDark) 0.32f else 0.56f
                )
                .markMeniscusBorder(shape = RoundedCornerShape(22.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = MarkIcons.Camera,
                    contentDescription = "Attach photo or file",
                    tint = colors.inkSecondary,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .tactilePressScale()
                        .clickable { attachLauncher.launch("*/*") }
                        .padding(8.dp)
                )

                OutlinedTextField(
                    value = messageText,
                    onValueChange = { messageText = it },
                    placeholder = {
                        Text(
                            text = "Ask Mark anything...",
                            color = colors.inkMuted,
                            fontSize = 13.5.sp
                        )
                    },
                    textStyle = LocalTextStyle.current.copy(
                        color = colors.inkPrimary,
                        fontSize = 13.5.sp
                    ),
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { sendPrompt(messageText) }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        cursorColor = accentColor
                    ),
                    modifier = Modifier.weight(1f)
                )

                Icon(
                    imageVector = if (preferences.voiceOutputEnabled) MarkIcons.SpeakerOn else MarkIcons.SpeakerOff,
                    contentDescription = "Toggle voice readout",
                    tint = if (preferences.voiceOutputEnabled) accentColor else colors.inkSecondary,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .tactilePressScale()
                        .clickable {
                            val nextEnabled = !preferences.voiceOutputEnabled
                            repository.setVoiceOutputEnabled(nextEnabled)
                            if (!nextEnabled) MarkVoiceEngine.stopSpeaking()
                        }
                        .padding(7.dp)
                )

                Surface(
                    color = if (isRecordingAudio) colors.accentCoral else colors.glassRow,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, if (isRecordingAudio) colors.accentCoral else colors.borderSubtle),
                    modifier = Modifier
                        .size(34.dp)
                        .tactilePressScale()
                        .semantics {
                            contentDescription = if (isRecordingAudio) "Stop recording" else "Voice input"
                            role = Role.Button
                        }
                        .clip(CircleShape)
                        .clickable(enabled = !chatState.isGenerating) {
                            if (isRecordingAudio) {
                                val clip = OfflineAudioRecorder.stopAndBuildWav()
                                if (clip != null) dispatchAudioClip(clip)
                            } else if (audioInputReady) {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) startOfflineCapture()
                                else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Mark...")
                                }
                                runCatching { sttLauncher.launch(intent) }
                                    .onFailure {
                                        Toast.makeText(context, "Speech input unavailable", Toast.LENGTH_SHORT).show()
                                    }
                            }
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isRecordingAudio) MarkIcons.Stop else MarkIcons.Mic,
                            contentDescription = null,
                            tint = if (isRecordingAudio) Color.White else colors.inkPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                val canSend = (messageText.isNotBlank() || attachedFileRef != null) && !chatState.isGenerating
                val isMarkReplying = chatState.isGenerating
                Surface(
                    color = when {
                        isMarkReplying -> colors.opticalNavy
                        canSend -> accentColor
                        else -> colors.glassRow
                    },
                    shape = CircleShape,
                    border = BorderStroke(
                        1.dp,
                        when {
                            isMarkReplying -> colors.opticalCyan.copy(alpha = 0.72f)
                            canSend -> accentColor
                            else -> colors.borderSubtle
                        }
                    ),
                    modifier = Modifier
                        .size(36.dp)
                        .tactilePressScale(enabled = !isMarkReplying)
                        .semantics {
                            contentDescription = if (isMarkReplying) "Mark is replying" else "Send message"
                            role = Role.Button
                        }
                        .clip(CircleShape)
                        .clickable(enabled = canSend) { sendPrompt(messageText) }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isMarkReplying) {
                            MarkGlyphIcon(
                                tint = MarkBrandPalette.BrandOrangeBright,
                                style = MarkGlyphStyle.ILLUMINATED,
                                isActive = true,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = MarkIcons.Send,
                                contentDescription = null,
                                tint = if (canSend) Color.White else colors.inkMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
            } // Closes floating composer Column
        } // Closes conversation + floating composer Box
    } // Closes outer AskMarkTabScreen Column

    if (showRemembersSheet) {
        WhatMarkRemembersSheet(
            repository = repository,
            onFactSaved = { emblemNodCount++ },
            onDismiss = { showRemembersSheet = false }
        )
    }
}




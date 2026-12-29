package com.example.mark2.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.core.MarkNotificationHelper
import com.example.mark2.data.MarkPreferences
import com.example.mark2.domain.MarkStation
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkBrandPalette
import com.example.mark2.ui.theme.MarkCompactAvatar
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.markMeniscusBorder
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.delay

/**
 * Sleek foreground Liquid Glass proactive caption banner that displays Mark's full alert text
 * and highlights words live as [MarkVoiceEngine] speaks them — strictly respecting device
 * silent/mute state and system reducedMotion settings.
 */
@Composable
fun ProactiveNotificationCaptionBanner(
    banner: MarkNotificationHelper.InAppProactiveBanner,
    preferences: MarkPreferences,
    onOpenChat: () -> Unit,
    onDismiss: () -> Unit,
    onOpenList: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LocalMarkColors.current
    val reducedMotion = rememberReducedMotionEnabled()
    val captionProgress by MarkVoiceEngine.captionProgress.collectAsState()

    val isDeviceMuted = remember(banner.id) { MarkVoiceEngine.isDeviceAudioMuted(context) }
    val shouldSpeak = preferences.spokenInAppCaptions && !isDeviceMuted
    var userMuted by remember(banner.id, preferences.spokenInAppCaptions) { mutableStateOf(!shouldSpeak) }
    var activeUtteranceId by remember(banner.id) { mutableStateOf("") }

    val words = remember(banner.message) {
        banner.message.split(Regex("""\s+""")).filter { it.isNotBlank() }
    }

    LaunchedEffect(banner.id, shouldSpeak) {
        if (shouldSpeak) {
            MarkVoiceEngine.initialize(context, preferences.ttsModelName)
            activeUtteranceId = MarkVoiceEngine.speakWithWordTracking(
                text = banner.message,
                station = MarkStation.MAIN,
                preferences = preferences,
                respectDeviceMute = true
            )
        } else {
            activeUtteranceId = ""
        }
    }

    DisposableEffect(banner.id) {
        onDispose {
            if (activeUtteranceId.isNotEmpty() &&
                MarkVoiceEngine.captionProgress.value.utteranceId == activeUtteranceId
            ) {
                MarkVoiceEngine.stopSpeaking()
            }
        }
    }

    val matchesUtterance = !userMuted &&
        activeUtteranceId.isNotEmpty() &&
        captionProgress.utteranceId == activeUtteranceId

    val isCurrentlySpeaking = matchesUtterance && captionProgress.isSpeaking

    // Auto-dismiss gracefully after speech completes (or 7s when silent/muted)
    LaunchedEffect(banner.id, userMuted, matchesUtterance, captionProgress.completed) {
        if (userMuted || isDeviceMuted || (matchesUtterance && captionProgress.completed)) {
            delay(if (userMuted || isDeviceMuted) 7000L else 4500L)
            onDismiss()
        }
    }

    val highlightedIdx = when {
        userMuted || isDeviceMuted || reducedMotion -> words.lastIndex
        matchesUtterance && captionProgress.completed -> words.lastIndex
        matchesUtterance -> captionProgress.activeWordIndex
        else -> words.lastIndex
    }

    val annotatedMessage = remember(words, highlightedIdx, isCurrentlySpeaking, userMuted, isDeviceMuted, reducedMotion, colors) {
        buildAnnotatedString {
            words.forEachIndexed { idx, word ->
                val isActiveWord = isCurrentlySpeaking && !reducedMotion && !userMuted && idx == highlightedIdx
                val isSpoken = idx <= highlightedIdx
                val wordColor = when {
                    isActiveWord -> MarkBrandPalette.BrandOrangeBright
                    isSpoken -> colors.inkPrimary
                    else -> colors.inkMuted.copy(alpha = 0.62f)
                }
                withStyle(
                    SpanStyle(
                        color = wordColor,
                        fontWeight = if (isActiveWord) FontWeight.ExtraBold else if (isSpoken) FontWeight.SemiBold else FontWeight.Normal
                    )
                ) {
                    append(word)
                }
                if (idx < words.lastIndex) append(" ")
            }
        }
    }

    val shape = RoundedCornerShape(18.dp)
    Surface(
        color = Color.Transparent,
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .markBlur(
                tintColor = colors.modalBg,
                blurRadiusDp = 24.dp,
                tintAlpha = if (colors.isDark) 0.80f else 0.90f,
                cornerRadius = 18.dp
            )
            .markMeniscusBorder(
                shape = shape,
                borderWidth = 1.15.dp,
                accentBorderColor = if (isCurrentlySpeaking) MarkBrandPalette.LensCyan else MarkBrandPalette.BrandOrange
            )
            .clickable {
                MarkVoiceEngine.stopSpeaking()
                onOpenChat()
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MarkCompactAvatar(
                sizeDp = 30.dp,
                isIlluminated = isCurrentlySpeaking,
                isThinking = false,
                modifier = Modifier.padding(top = 2.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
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
                        Text(
                            text = banner.title,
                            color = MarkBrandPalette.BrandOrangeBright,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.6.sp
                        )
                        if (isDeviceMuted || userMuted) {
                            Surface(
                                color = colors.glassRow,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(0.8.dp, colors.borderSubtle)
                            ) {
                                Text(
                                    text = "Silent",
                                    color = colors.inkMuted,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isDeviceMuted) {
                            Surface(
                                color = colors.glassRow,
                                shape = CircleShape,
                                border = BorderStroke(0.8.dp, colors.borderSubtle),
                                modifier = Modifier
                                    .size(24.dp)
                                    .tactilePressScale()
                                    .clickable {
                                        if (!userMuted) {
                                            userMuted = true
                                            MarkVoiceEngine.stopSpeaking()
                                        } else {
                                            userMuted = false
                                            activeUtteranceId = MarkVoiceEngine.speakWithWordTracking(
                                                text = banner.message,
                                                station = MarkStation.MAIN,
                                                preferences = preferences,
                                                respectDeviceMute = true
                                            )
                                        }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (userMuted) MarkIcons.SpeakerOff else MarkIcons.SpeakerOn,
                                        contentDescription = if (userMuted) "Unmute caption" else "Mute caption",
                                        tint = colors.inkSecondary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                        Surface(
                            color = colors.glassRow,
                            shape = CircleShape,
                            border = BorderStroke(0.8.dp, colors.borderSubtle),
                            modifier = Modifier
                                .size(24.dp)
                                .tactilePressScale()
                                .clickable {
                                    MarkVoiceEngine.stopSpeaking()
                                    onDismiss()
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "✕",
                                    color = colors.inkPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
                Text(
                    text = annotatedMessage,
                    fontSize = 12.5.sp,
                    lineHeight = 17.5.sp
                )
                val targetList = banner.openListPath
                if (!targetList.isNullOrBlank() && banner.actionLabel.isNotBlank() && onOpenList != null) {
                    Surface(
                        color = colors.accentEmerald.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.accentEmerald),
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .tactilePressScale()
                            .clickable {
                                MarkVoiceEngine.stopSpeaking()
                                onOpenList(targetList)
                            }
                    ) {
                        Text(
                            text = banner.actionLabel,
                            color = colors.accentEmerald,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

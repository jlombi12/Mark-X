package com.example.mark2.capture

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.IntentCompat
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.domain.GoogleMapsLinkParser
import com.example.mark2.domain.LibrarianRouter
import com.example.mark2.domain.ParsedMapsLink
import com.example.mark2.domain.PlaceRadiusPreset
import com.example.mark2.domain.Planner
import com.example.mark2.domain.SavedPlace
import com.example.mark2.domain.SavedPlacesManager
import com.example.mark2.domain.Tier0FastPath
import com.example.mark2.llm.PromptBudgeter
import com.example.mark2.ui.theme.MarkBrandPalette
import com.example.mark2.ui.theme.MarkIcons
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Lightweight Obsidian/Burnt-Orange overlay Activity for outside-app capture:
 * - Home Screen Widget (text or 1-tap voice thought)
 * - Quick Settings Tile ("Quick Note to Mark")
 * - Android Share Sheet target (ACTION_SEND text/plain, Google Maps links, URLs, and images)
 */
class QuickCaptureOverlayActivity : ComponentActivity() {

    private lateinit var repository: VaultRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        MarkConfig.init(applicationContext)
        VaultStorageManager.init(applicationContext)
        repository = VaultRepository.getInstance(applicationContext)

        val request = parseLaunchRequest(intent)

        setContent {
            MaterialTheme {
                QuickCaptureOverlayContent(
                    repository = repository,
                    request = request,
                    onDone = { finish() }
                )
            }
        }
    }

    private fun parseLaunchRequest(incoming: Intent?): CaptureRequest {
        if (incoming == null) return CaptureRequest(mode = MODE_TEXT)
        if (incoming.action == Intent.ACTION_SEND) {
            val mime = incoming.type.orEmpty().lowercase()
            return if (mime.startsWith("image/")) {
                val rawStreamUri = IntentCompat.getParcelableExtra(incoming, Intent.EXTRA_STREAM, Uri::class.java)
                val streamUri = filterAllowedIncomingUri(rawStreamUri, packageName)
                val caption = OutsideAppCaptureRouter.sanitizeSharedText(
                    incoming.getStringExtra(Intent.EXTRA_TEXT).orEmpty(),
                    maxChars = 4000
                )
                CaptureRequest(
                    mode = MODE_SHARE,
                    sharedText = caption,
                    sharedImageUri = streamUri
                )
            } else {
                val subject = incoming.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
                val text = incoming.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                CaptureRequest(
                    mode = MODE_SHARE,
                    sharedSubject = subject,
                    sharedText = text
                )
            }
        }
        val explicitMode = incoming.getStringExtra(EXTRA_CAPTURE_MODE) ?: MODE_TEXT
        return CaptureRequest(mode = explicitMode)
    }

    data class CaptureRequest(
        val mode: String,
        val sharedSubject: String = "",
        val sharedText: String = "",
        val sharedImageUri: Uri? = null
    )

    companion object {
        const val EXTRA_CAPTURE_MODE = "extra_mark_capture_mode"
        const val MODE_TEXT = "TEXT"
        const val MODE_VOICE = "VOICE"
        const val MODE_SHARE = "SHARE"

        /**
         * Accepts only `content://` URIs that do NOT point at this app's own FileProvider
         * (`<packageName>.fileprovider`), blocking `file://` local-file probing and
         * self-FileProvider exfiltration.
         */
        fun isAllowedIncomingAttachmentUri(
            scheme: String?,
            authority: String?,
            appPackageName: String
        ): Boolean {
            if (!scheme.equals("content", ignoreCase = true)) return false
            val selfFileProvider = "${appPackageName.trim()}.fileprovider"
            if (authority.isNullOrBlank()) return false
            return !authority.equals(selfFileProvider, ignoreCase = true)
        }

        fun filterAllowedIncomingUri(uri: Uri?, appPackageName: String): Uri? {
            if (uri == null) return null
            return if (isAllowedIncomingAttachmentUri(uri.scheme, uri.authority, appPackageName)) uri else null
        }
    }
}

private enum class QuickCaptureDestination(val label: String, val folderName: String?) {
    BRAIN_DUMP("Brain Dump", null),
    TASK("Task", null),
    IDEAS("Ideas & Projects", LibrarianRouter.FOLDER_PROJECTS),
    LIFE_ADMIN("Life Admin", LibrarianRouter.FOLDER_LIFE_ADMIN),
    LIBRARY("Library", LibrarianRouter.FOLDER_LIBRARY),
    WORK("Work", LibrarianRouter.FOLDER_WORK)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickCaptureOverlayContent(
    repository: VaultRepository,
    request: QuickCaptureOverlayActivity.CaptureRequest,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val obsidianBg = Color(0xFF0C0D0F)
    val cardBorder = MarkBrandPalette.BrandOrange.copy(alpha = 0.65f)
    val surfaceMuted = Color(0xFF18191D)

    var draftText by remember { mutableStateOf(OutsideAppCaptureRouter.sanitizeSharedText(request.sharedText)) }
    var shareTitle by remember { mutableStateOf(request.sharedSubject.trim()) }
    var selectedDest by remember {
        mutableStateOf(
            if (request.mode == QuickCaptureOverlayActivity.MODE_SHARE) QuickCaptureDestination.LIBRARY
            else QuickCaptureDestination.BRAIN_DUMP
        )
    }
    var isSaving by remember { mutableStateOf(false) }
    var isPreparing by remember { mutableStateOf(request.mode == QuickCaptureOverlayActivity.MODE_SHARE) }
    var ocrExcerpt by remember { mutableStateOf("") }
    var voiceLaunchedOnce by remember { mutableStateOf(false) }

    // Google Maps ACTION_SEND -> Saved Place confirmation state
    var parsedMapsLink by remember { mutableStateOf<ParsedMapsLink?>(null) }
    var saveAsPlaceMode by remember { mutableStateOf(false) }
    var placeNameDraft by remember { mutableStateOf("") }
    var selectedRadiusPreset by remember { mutableStateOf(PlaceRadiusPreset.MEDIUM) }
    var isLookingUpRedirect by remember { mutableStateOf(false) }
    var redirectLookupFailed by remember { mutableStateOf(false) }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotBlank()) {
                draftText = if (draftText.isBlank()) spoken else "$draftText $spoken"
            }
        }
    }

    fun launchSpeechRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak a quick note to Mark")
        }
        runCatching { speechLauncher.launch(intent) }.onFailure {
            Toast.makeText(context, "Voice input unavailable — type below", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(request.mode) {
        if (request.mode == QuickCaptureOverlayActivity.MODE_VOICE && !voiceLaunchedOnce) {
            voiceLaunchedOnce = true
            launchSpeechRecognizer()
        }
    }

    LaunchedEffect(request.mode, request.sharedSubject, request.sharedText, request.sharedImageUri) {
        if (request.mode != QuickCaptureOverlayActivity.MODE_SHARE) {
            isPreparing = false
            return@LaunchedEffect
        }
        if (request.sharedImageUri != null) {
            ocrExcerpt = withContext(Dispatchers.IO) {
                extractImageOcrPreview(context, request.sharedImageUri)
            }
            if (shareTitle.isBlank()) {
                shareTitle = "Shared Image"
            }
            selectedDest = QuickCaptureDestination.LIBRARY
            isPreparing = false
        } else {
            val mapsCheck = GoogleMapsLinkParser.parseSharedText(
                subject = request.sharedSubject,
                sharedText = request.sharedText
            )
            if (mapsCheck.isMapsLink) {
                parsedMapsLink = mapsCheck
                saveAsPlaceMode = true
                placeNameDraft = mapsCheck.suggestedName.ifBlank { request.sharedSubject.trim() }
            }
            val prepared = withContext(Dispatchers.IO) {
                OutsideAppCaptureRouter.prepareSharedTextCapture(
                    subject = request.sharedSubject,
                    sharedText = request.sharedText
                )
            }
            shareTitle = prepared.title
            draftText = prepared.body
            selectedDest = when (prepared.suggestedFolder) {
                LibrarianRouter.FOLDER_PROJECTS -> QuickCaptureDestination.IDEAS
                LibrarianRouter.FOLDER_LIFE_ADMIN -> QuickCaptureDestination.LIFE_ADMIN
                LibrarianRouter.FOLDER_WORK -> QuickCaptureDestination.WORK
                else -> QuickCaptureDestination.LIBRARY
            }
            isPreparing = false
        }
    }

    fun resolveShortMapsRedirectOnce() {
        val rawUrl = parsedMapsLink?.rawUrl ?: return
        if (isLookingUpRedirect) return
        if (repository.preferences.value.offlineHardGate) {
            redirectLookupFailed = true
            return
        }
        isLookingUpRedirect = true
        redirectLookupFailed = false
        scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                GoogleMapsLinkParser.resolveShortMapsLinkOnce(
                    shortUrl = rawUrl,
                    offlineHardGate = repository.preferences.value.offlineHardGate
                )
            }
            isLookingUpRedirect = false
            if (resolved != null && resolved.hasCoordinates) {
                parsedMapsLink = resolved
                if (placeNameDraft.isBlank() && resolved.suggestedName.isNotBlank()) {
                    placeNameDraft = resolved.suggestedName
                }
            } else {
                redirectLookupFailed = true
            }
        }
    }

    fun saveSharedMapsPlace() {
        val cleanName = SavedPlacesManager.formatPlaceTitle(placeNameDraft)
        if (cleanName.isBlank() || isSaving) return
        isSaving = true
        scope.launch {
            val toastMessage = withContext(Dispatchers.IO) {
                repository.awaitInitialized()
                val current = parsedMapsLink
                val saved = SavedPlacesManager.savePlace(
                    place = SavedPlace(
                        name = cleanName,
                        latitude = current?.latitude ?: 0.0,
                        longitude = current?.longitude ?: 0.0,
                        radiusMeters = selectedRadiusPreset.meters,
                        addressHint = "",
                        notes = ""
                    ),
                    repository = repository
                )
                repository.logCrossAppInteraction("SavedPlaces", "Saved '${saved.name}' from Google Maps")
                val linkedCount = saved.linkedListPaths.size + saved.linkedNotePaths.size + saved.linkedTaskTitles.size
                if (linkedCount > 0) {
                    "Saved ${saved.name} (${saved.radiusMeters}m) • linked $linkedCount item(s)"
                } else {
                    "Saved ${saved.name} (${saved.radiusMeters}m) to places.json"
                }
            }
            isSaving = false
            Toast.makeText(context, toastMessage, Toast.LENGTH_LONG).show()
            onDone()
        }
    }

    fun saveCapture() {
        val hasImage = request.sharedImageUri != null
        val cleanText = draftText.trim()
        if (!hasImage && cleanText.isEmpty()) return
        if (isSaving) return
        isSaving = true

        scope.launch {
            val toastMessage = withContext(Dispatchers.IO) {
                repository.awaitInitialized()
                val today = LocalDate.now()

                val imageUri = request.sharedImageUri
                if (imageUri != null) {
                    val copied = repository.copyAttachmentToVault(context, imageUri, "00_Inbox")
                    val relPath = copied?.let { "00_Inbox/${it.name}" }.orEmpty()
                    val destFolder = selectedDest.folderName ?: LibrarianRouter.FOLDER_LIBRARY
                    val noteBody = OutsideAppCaptureRouter.buildImageCaptureNoteMarkdown(
                        caption = cleanText,
                        savedRelativePath = relPath,
                        ocrExcerpt = ocrExcerpt
                    )
                    val title = shareTitle.ifBlank { "Shared Image" }
                    repository.resolveCaptureTargetFile(destFolder, title)?.let { (_, file) ->
                        repository.saveCaptureToFile(file, noteBody, title)
                    } ?: repository.saveCapture(content = noteBody, subfolder = destFolder, title = title)
                    repository.logCrossAppInteraction("ShareCapture", "Saved image note '$title'")
                    "Saved to ${LibrarianRouter.consumerFolderLabel(destFolder)}"
                } else {
                    when (selectedDest) {
                        QuickCaptureDestination.TASK -> {
                            val title = PromptBudgeter.sanitizeUntrustedText(
                                cleanText.lineSequence().firstOrNull()?.trim().orEmpty()
                            ).ifBlank { cleanText.lineSequence().firstOrNull()?.trim().orEmpty() }
                            val newTask = TaskItem(
                                title = title.take(180),
                                kind = "task",
                                source = "outside_quick_capture",
                                priority = "medium",
                                weight = "auto",
                                assignedDay = "Today",
                                scheduledDate = today.toString(),
                                created = today.toString(),
                                completed = false,
                                slotStatus = "CONFIRMED"
                            )
                            repository.saveTasks(repository.activeTasks.value + newTask)
                            repository.logCrossAppInteraction("QuickCapture", "Added task '$title'")
                            "Added task for Today"
                        }
                        QuickCaptureDestination.BRAIN_DUMP -> {
                            val sanitizedBrainDump = PromptBudgeter.sanitizeUntrustedText(cleanText)
                                .ifBlank { cleanText }
                            val fast = Tier0FastPath.executeFirstBrainDump(
                                rawInput = sanitizedBrainDump,
                                repository = repository,
                                isPreviewMode = false
                            )
                            if (fast != null) {
                                fast.summary
                            } else {
                                Planner(repository).processQuickAutoCapture(sanitizedBrainDump)
                                    .replace(Regex("""\[FILE:[^]]+]"""), "")
                                    .trim()
                                    .ifBlank { "Saved to Mark" }
                            }
                        }
                        else -> {
                            val destFolder = selectedDest.folderName ?: LibrarianRouter.FOLDER_LIBRARY
                            val title = shareTitle.ifBlank {
                                LibrarianRouter.humanizeNoteTitle("Capture", cleanText)
                            }
                            repository.resolveCaptureTargetFile(destFolder, title)?.let { (_, file) ->
                                repository.saveCaptureToFile(file, cleanText, title)
                            } ?: repository.saveCapture(content = cleanText, subfolder = destFolder, title = title)
                            repository.logCrossAppInteraction("OutsideCapture", "Saved '$title' to $destFolder")
                            "Saved to ${LibrarianRouter.consumerFolderLabel(destFolder)}"
                        }
                    }
                }
            }
            isSaving = false
            Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
            onDone()
        }
    }

    val destinations = remember(request.mode) {
        if (request.mode == QuickCaptureOverlayActivity.MODE_SHARE) {
            listOf(
                QuickCaptureDestination.IDEAS,
                QuickCaptureDestination.LIFE_ADMIN,
                QuickCaptureDestination.LIBRARY,
                QuickCaptureDestination.WORK,
                QuickCaptureDestination.TASK
            )
        } else {
            listOf(
                QuickCaptureDestination.BRAIN_DUMP,
                QuickCaptureDestination.TASK,
                QuickCaptureDestination.IDEAS,
                QuickCaptureDestination.LIFE_ADMIN,
                QuickCaptureDestination.LIBRARY,
                QuickCaptureDestination.WORK
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable { onDone() }
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 20.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            color = obsidianBg,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(
                1.2.dp,
                if (saveAsPlaceMode && parsedMapsLink != null) Color(0xFF34D399).copy(alpha = 0.7f) else cardBorder
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) { /* absorb clicks */ }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = when {
                                saveAsPlaceMode && parsedMapsLink != null -> "Save Place to Mark"
                                request.mode == QuickCaptureOverlayActivity.MODE_SHARE -> "Save to Mark"
                                request.mode == QuickCaptureOverlayActivity.MODE_VOICE -> "Voice Note to Mark"
                                else -> "Quick Note to Mark"
                            },
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = when {
                                saveAsPlaceMode && parsedMapsLink != null -> "Stored privately in places.json for arrival reminders"
                                request.sharedImageUri != null -> "Image attached — add a caption or folder"
                                else -> "Saves privately to your on-device vault"
                            },
                            color = Color(0xFFA0A3AB),
                            fontSize = 11.5.sp
                        )
                    }

                    if (!(saveAsPlaceMode && parsedMapsLink != null)) {
                        Surface(
                            color = MarkBrandPalette.BrandOrange,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(38.dp)
                                .clickable { launchSpeechRecognizer() }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = MarkIcons.Mic,
                                    contentDescription = "Speak note",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                if (isPreparing) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MarkBrandPalette.BrandOrange,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Preparing shared item...",
                            color = Color(0xFFD0D3DA),
                            fontSize = 13.sp
                        )
                    }
                } else if (saveAsPlaceMode && parsedMapsLink != null) {
                    val mapsInfo = parsedMapsLink!!
                    Surface(
                        color = Color(0xFF121A16),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "GOOGLE MAPS PLACE",
                                color = Color(0xFF34D399),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.8.sp
                            )
                            OutlinedTextField(
                                value = placeNameDraft,
                                onValueChange = { placeNameDraft = it },
                                label = { Text("Place name", color = Color(0xFFA0A3AB), fontSize = 12.sp) },
                                placeholder = { Text("e.g., Trader Joe's, Gym, Work", color = Color(0xFF7B7F88), fontSize = 13.sp) },
                                singleLine = true,
                                textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 14.sp),
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Color(0xFF34D399),
                                    unfocusedBorderColor = Color(0xFF2F323A),
                                    focusedContainerColor = surfaceMuted,
                                    unfocusedContainerColor = surfaceMuted,
                                    cursorColor = Color(0xFF34D399)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (mapsInfo.hasCoordinates) {
                                Text(
                                    text = "Coordinates ready: ${String.format(Locale.US, "%.5f, %.5f", mapsInfo.latitude, mapsInfo.longitude)} • saved locally forever.",
                                    color = Color(0xFF6EE7B7),
                                    fontSize = 11.5.sp
                                )
                            } else if (mapsInfo.needsRedirectLookup) {
                                Surface(
                                    color = surfaceMuted,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, MarkBrandPalette.BrandOrange.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "Look up coordinates from this link?",
                                            color = Color.White,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "Shortened maps.app.goo.gl links hide coordinates until resolved once. After lookup, Mark saves them offline forever.",
                                            color = Color(0xFFA0A3AB),
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp
                                        )
                                        if (redirectLookupFailed) {
                                            Text(
                                                text = "Could not resolve coordinates right now — retry or save by name.",
                                                color = Color(0xFFFCA5A5),
                                                fontSize = 11.sp
                                            )
                                        }
                                        Surface(
                                            color = MarkBrandPalette.BrandOrange.copy(alpha = 0.22f),
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(1.dp, MarkBrandPalette.BrandOrange),
                                            modifier = Modifier.clickable(enabled = !isLookingUpRedirect) {
                                                resolveShortMapsRedirectOnce()
                                            }
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                            ) {
                                                if (isLookingUpRedirect) {
                                                    CircularProgressIndicator(
                                                        strokeWidth = 2.dp,
                                                        color = Color.White,
                                                        modifier = Modifier.size(12.dp)
                                                    )
                                                }
                                                Text(
                                                    text = if (isLookingUpRedirect) "Looking up coordinates..." else "Look Up Coordinates Once",
                                                    color = Color.White,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PlaceRadiusPreset.entries.forEach { preset ->
                                    val chosen = selectedRadiusPreset == preset
                                    Surface(
                                        color = if (chosen) Color(0xFF34D399).copy(alpha = 0.22f) else surfaceMuted,
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(
                                            1.dp,
                                            if (chosen) Color(0xFF34D399) else Color(0xFF2F323A)
                                        ),
                                        modifier = Modifier.clickable { selectedRadiusPreset = preset }
                                    ) {
                                        Text(
                                            text = "${preset.label} ${preset.meters}m",
                                            color = if (chosen) Color.White else Color(0xFFB4B8C2),
                                            fontSize = 11.sp,
                                            fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Save as note instead",
                            color = Color(0xFFA0A3AB),
                            fontSize = 11.5.sp,
                            modifier = Modifier
                                .clickable { saveAsPlaceMode = false }
                                .padding(vertical = 6.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                color = surfaceMuted,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, Color(0xFF2F323A)),
                                modifier = Modifier.clickable { onDone() }
                            ) {
                                Text(
                                    text = "Cancel",
                                    color = Color(0xFFD0D3DA),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                                )
                            }
                            val canSavePlace = !isSaving && placeNameDraft.isNotBlank()
                            Surface(
                                color = if (canSavePlace) Color(0xFF10B981) else Color(0xFF393C44),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.clickable(enabled = canSavePlace) { saveSharedMapsPlace() }
                            ) {
                                Text(
                                    text = if (isSaving) "Saving..." else "Save Place",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }
                } else {
                    if (request.mode == QuickCaptureOverlayActivity.MODE_SHARE && shareTitle.isNotBlank()) {
                        Surface(
                            color = surfaceMuted,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.8.dp, Color(0xFF2B2D34)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = shareTitle,
                                color = MarkBrandPalette.BrandOrangeBright,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        placeholder = {
                            Text(
                                text = if (request.sharedImageUri != null) {
                                    "Add a note about this image (optional)..."
                                } else {
                                    "Jot a thought, task, link, or reminder..."
                                },
                                color = Color(0xFF7B7F88),
                                fontSize = 13.5.sp
                            )
                        },
                        textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 14.sp),
                        minLines = 3,
                        maxLines = 6,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { saveCapture() }),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MarkBrandPalette.BrandOrange,
                            unfocusedBorderColor = Color(0xFF2F323A),
                            focusedContainerColor = surfaceMuted,
                            unfocusedContainerColor = surfaceMuted,
                            cursorColor = MarkBrandPalette.BrandOrange
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 96.dp)
                    )

                    if (ocrExcerpt.isNotBlank()) {
                        Text(
                            text = "Detected text: ${ocrExcerpt.take(110)}",
                            color = Color(0xFF9EA2AB),
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        destinations.forEach { dest ->
                            val selected = selectedDest == dest
                            Surface(
                                color = if (selected) MarkBrandPalette.BrandOrange.copy(alpha = 0.24f) else surfaceMuted,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MarkBrandPalette.BrandOrange else Color(0xFF2F323A)
                                ),
                                modifier = Modifier.clickable { selectedDest = dest }
                            ) {
                                Text(
                                    text = dest.label,
                                    color = if (selected) Color.White else Color(0xFFB4B8C2),
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = surfaceMuted,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, Color(0xFF2F323A)),
                            modifier = Modifier.clickable { onDone() }
                        ) {
                            Text(
                                text = "Cancel",
                                color = Color(0xFFD0D3DA),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                            )
                        }

                        val canSave = !isSaving && (draftText.isNotBlank() || request.sharedImageUri != null)
                        Surface(
                            color = if (canSave) MarkBrandPalette.BrandOrange else Color(0xFF393C44),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.clickable(enabled = canSave) { saveCapture() }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                            ) {
                                if (isSaving) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        color = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Text(
                                    text = "Save to Mark",
                                    color = Color.White,
                                    fontSize = 13.sp,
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

private suspend fun extractImageOcrPreview(context: android.content.Context, uri: Uri): String =
    runCatching {
        val image = InputImage.fromFilePath(context, uri)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    recognizer.close()
                    if (cont.isActive) cont.resume(visionText.text.trim())
                }
                .addOnFailureListener {
                    recognizer.close()
                    if (cont.isActive) cont.resume("")
                }
        }
    }.getOrDefault("")

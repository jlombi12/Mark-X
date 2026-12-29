package com.example.mark2.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.GeocodedPlaceCandidate
import com.example.mark2.domain.PlaceRadiusPreset
import com.example.mark2.domain.SavedPlace
import com.example.mark2.domain.SavedPlacesManager
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Top-right persistent Location Bubble replacing the legacy top-right Camera button.
 * - Inside a saved place on launch: opens briefly (~1.75s) as a green-outlined pill (`At <PlaceName>`),
 *   then smoothly compresses into a green-outlined circle bubble with just the green pin icon.
 * - Outside all saved places (or location unknown): displays as a quiet grayed-out circle bubble
 *   with just the pin icon (never shows "Out" text).
 */
@Composable
fun TopBarLocationBubble(
    currentPlace: SavedPlace?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val reducedMotion = rememberReducedMotionEnabled()
    val insidePlace = currentPlace != null

    var showPlaceLabelPill by remember(currentPlace?.id) {
        mutableStateOf(currentPlace != null && !reducedMotion)
    }

    LaunchedEffect(currentPlace?.id, reducedMotion) {
        if (currentPlace != null) {
            if (reducedMotion) {
                showPlaceLabelPill = false
            } else {
                showPlaceLabelPill = true
                delay(1750L)
                showPlaceLabelPill = false
            }
        } else {
            showPlaceLabelPill = false
        }
    }

    val outlineColor by animateColorAsState(
        targetValue = if (insidePlace) colors.accentEmerald else colors.borderSubtle,
        animationSpec = tween(
            durationMillis = MarkMotionTokens.resolveTransitionDurationMs(260, reducedMotion),
            easing = FastOutSlowInEasing
        ),
        label = "location_bubble_outline"
    )
    val pinTint by animateColorAsState(
        targetValue = if (insidePlace) colors.accentEmerald else colors.inkMuted.copy(alpha = 0.62f),
        animationSpec = tween(
            durationMillis = MarkMotionTokens.resolveTransitionDurationMs(260, reducedMotion),
            easing = FastOutSlowInEasing
        ),
        label = "location_bubble_tint"
    )

    val accessibilityLabel = if (currentPlace != null) {
        "Saved Places — At ${currentPlace.name}"
    } else {
        "Saved Places"
    }

    Surface(
        color = Color.Transparent,
        shape = RoundedCornerShape(50),
        border = BorderStroke(if (insidePlace) 1.35.dp else 1.dp, outlineColor),
        modifier = modifier
            .height(36.dp)
            .defaultMinSize(minWidth = 36.dp)
            .animateContentSize(
                animationSpec = tween(
                    durationMillis = MarkMotionTokens.resolveTransitionDurationMs(320, reducedMotion),
                    easing = FastOutSlowInEasing
                )
            )
            .tactilePressScale()
            .markBlur(blurRadiusDp = 16.dp, cornerRadius = 50.dp, skyOnly = false)
            .semantics {
                contentDescription = accessibilityLabel
                role = Role.Button
            }
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = if (showPlaceLabelPill) 11.dp else 9.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Place,
                contentDescription = null,
                tint = pinTint,
                modifier = Modifier.size(17.dp)
            )
            AnimatedVisibility(
                visible = showPlaceLabelPill && currentPlace != null,
                enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(200)) + expandHorizontally(tween(260, easing = FastOutSlowInEasing)),
                exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(180)) + shrinkHorizontally(tween(280, easing = FastOutSlowInEasing))
            ) {
                Text(
                    text = "At ${currentPlace?.name.orEmpty()}",
                    color = colors.accentEmerald,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .widthIn(max = 128.dp)
                )
            }
        }
    }
}

/**
 * Smooth drift-in + fade-in Saved Places pop-up opened from the top-right Location Bubble.
 * Supports 1-tap Save This Spot (offline GPS), radius choice (150m/250m/400m),
 * linked list shortcuts, and optional one-shot Geocoder address search.
 */
@Composable
fun SavedPlacesPopupOverlay(
    visible: Boolean,
    places: List<SavedPlace>,
    currentPlace: SavedPlace?,
    repository: VaultRepository,
    onPlacesChanged: (List<SavedPlace>) -> Unit,
    onOpenListPath: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LocalMarkColors.current
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotionEnabled()

    var spotTitle by remember(visible) { mutableStateOf("") }
    var selectedPreset by remember(visible) { mutableStateOf(PlaceRadiusPreset.MEDIUM) }
    var isPinning by remember(visible) { mutableStateOf(false) }
    var pendingPinAfterPerm by remember(visible) { mutableStateOf(false) }

    var showAddressSearch by remember(visible) { mutableStateOf(false) }
    var addressQuery by remember(visible) { mutableStateOf("") }
    var isSearchingAddress by remember(visible) { mutableStateOf(false) }
    var addressResults by remember(visible) { mutableStateOf<List<GeocodedPlaceCandidate>>(emptyList()) }
    var addressSearchRan by remember(visible) { mutableStateOf(false) }

    fun executePinCurrentSpot() {
        val cleanTitle = spotTitle.trim()
        if (cleanTitle.isBlank()) {
            Toast.makeText(context, "Enter a name like Home, Work, or Trader Joe's", Toast.LENGTH_SHORT).show()
            return
        }
        isPinning = true
        scope.launch {
            val (result, updated) = withContext(Dispatchers.IO) {
                val res = SavedPlacesManager.pinCurrentSpot(
                    context = context,
                    name = cleanTitle,
                    radiusMeters = selectedPreset.meters,
                    repository = repository
                )
                res to SavedPlacesManager.loadPlaces()
            }
            isPinning = false
            spotTitle = ""
            onPlacesChanged(updated)
            Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val ok = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val shouldPin = pendingPinAfterPerm
        pendingPinAfterPerm = false
        if (shouldPin) {
            if (ok) {
                executePinCurrentSpot()
            } else {
                Toast.makeText(context, "Location permission needed to pin GPS coordinates", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun requestSaveThisSpot() {
        val cleanTitle = spotTitle.trim()
        if (cleanTitle.isBlank()) {
            Toast.makeText(context, "Enter a name like Home, Work, or Trader Joe's", Toast.LENGTH_SHORT).show()
            return
        }
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            executePinCurrentSpot()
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

    fun submitAddressSearch() {
        val q = addressQuery.trim()
        if (q.isBlank() || isSearchingAddress) return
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

    BackHandler(enabled = visible) { onDismiss() }

    AnimatedVisibility(
        visible = visible,
        enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)),
        exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)),
        modifier = modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 54.dp),
            contentAlignment = Alignment.TopEnd
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = if (reducedMotion) {
                    EnterTransition.None
                } else {
                    fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) +
                        slideInVertically(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) { -it / 10 } +
                        scaleIn(
                            initialScale = 0.96f,
                            transformOrigin = MarkMotionTokens.AnchoredMenuOriginTopRight,
                            animationSpec = tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)
                        )
                },
                exit = if (reducedMotion) {
                    ExitTransition.None
                } else {
                    fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) +
                        slideOutVertically(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) { -it / 12 } +
                        scaleOut(
                            targetScale = 0.96f,
                            transformOrigin = MarkMotionTokens.AnchoredMenuOriginTopRight,
                            animationSpec = tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)
                        )
                }
            ) {
                MarkGlassCard(
                    cornerRadius = 24.dp,
                    useRefraction = true,
                    tintColor = if (colors.isDark) colors.drawerSurface else colors.glassCardElevated,
                    tintAlpha = if (colors.isDark) 0.56f else 0.84f,
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 380.dp)
                        .heightIn(max = 560.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { /* absorb clicks */ }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        // Header
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Saved Places",
                                    color = colors.inkPrimary,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = if (currentPlace != null) {
                                        "Currently at ${currentPlace.name}"
                                    } else {
                                        "100% private in places.json"
                                    },
                                    color = if (currentPlace != null) colors.accentEmerald else colors.inkMuted,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (currentPlace != null) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                            Surface(
                                color = colors.glassRow,
                                shape = CircleShape,
                                border = BorderStroke(0.8.dp, colors.borderSubtle),
                                modifier = Modifier
                                    .size(30.dp)
                                    .tactilePressScale()
                                    .clickable { onDismiss() }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Close Saved Places",
                                        tint = colors.inkSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }

                        // 1-Tap Save This Spot
                        Surface(
                            color = colors.glassRow,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.42f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = spotTitle,
                                    onValueChange = { spotTitle = it },
                                    placeholder = {
                                        Text(
                                            text = "Home, Work, Trader Joe's...",
                                            color = colors.inkMuted,
                                            fontSize = 13.sp
                                        )
                                    },
                                    singleLine = true,
                                    textStyle = LocalTextStyle.current.copy(color = colors.inkPrimary, fontSize = 13.5.sp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = { requestSaveThisSpot() }),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = colors.accentEmerald,
                                        unfocusedBorderColor = colors.borderSubtle,
                                        focusedContainerColor = colors.glassInput,
                                        unfocusedContainerColor = colors.glassInput,
                                        cursorColor = colors.accentEmerald
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                // Quick title suggestions
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf("Home", "Work", "Gym", "Trader Joe's").forEach { suggestion ->
                                        val selected = spotTitle.equals(suggestion, ignoreCase = true)
                                        Surface(
                                            color = if (selected) colors.accentEmerald.copy(alpha = 0.2f) else colors.glassInput,
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(
                                                0.9.dp,
                                                if (selected) colors.accentEmerald else colors.borderSubtle
                                            ),
                                            modifier = Modifier.clickable { spotTitle = suggestion }
                                        ) {
                                            Text(
                                                text = suggestion,
                                                color = if (selected) colors.inkPrimary else colors.inkSecondary,
                                                fontSize = 11.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }

                                // Radius presets
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    PlaceRadiusPreset.entries.forEach { preset ->
                                        val chosen = selectedPreset == preset
                                        Surface(
                                            color = if (chosen) colors.accentEmerald.copy(alpha = 0.18f) else Color.Transparent,
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(
                                                0.9.dp,
                                                if (chosen) colors.accentEmerald else colors.borderSubtle
                                            ),
                                            modifier = Modifier.clickable { selectedPreset = preset }
                                        ) {
                                            Text(
                                                text = "${preset.label} ${preset.meters}m",
                                                color = if (chosen) colors.accentEmerald else colors.inkMuted,
                                                fontSize = 10.5.sp,
                                                fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }

                                MarkTactileButton(
                                    onClick = { requestSaveThisSpot() },
                                    enabled = !isPinning,
                                    variant = MarkTactileButtonVariant.PRIMARY,
                                    contentPadding = PaddingValues(vertical = 10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (isPinning) {
                                            CircularProgressIndicator(
                                                strokeWidth = 2.dp,
                                                color = Color.White,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.Place,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                        Text(
                                            text = if (isPinning) "Saving Spot..." else "Save This Spot",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                }
                            }
                        }

                        // Saved Places list
                        if (places.isEmpty()) {
                            Text(
                                text = "No places saved yet. Pin where you are now, share a place from Google Maps, or search an address below.",
                                color = colors.inkMuted,
                                fontSize = 12.sp,
                                lineHeight = 16.sp
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 175.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(places, key = { it.id }) { place ->
                                    val isHere = currentPlace?.id == place.id
                                    Surface(
                                        color = if (isHere) colors.accentEmerald.copy(alpha = 0.12f) else colors.glassRow,
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (isHere) colors.accentEmerald else colors.borderSubtle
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
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(end = 8.dp),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Place,
                                                        contentDescription = null,
                                                        tint = if (isHere) colors.accentEmerald else colors.inkSecondary,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Text(
                                                        text = place.name,
                                                        color = colors.inkPrimary,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "${place.radiusMeters}m",
                                                        color = colors.inkMuted,
                                                        fontSize = 10.5.sp
                                                    )
                                                }
                                                val subtitle = place.addressHint.ifBlank {
                                                    if (place.hasValidCoordinates()) {
                                                        String.format(Locale.US, "%.4f, %.4f", place.latitude, place.longitude)
                                                    } else {
                                                        "No GPS pin yet"
                                                    }
                                                }
                                                Text(
                                                    text = subtitle,
                                                    color = colors.inkSecondary,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                val firstList = place.linkedListPaths.firstOrNull()
                                                if (firstList != null) {
                                                    Text(
                                                        text = "Open linked list →",
                                                        color = colors.accentEmerald,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier
                                                            .clickable {
                                                                onDismiss()
                                                                onOpenListPath(firstList)
                                                            }
                                                            .padding(top = 2.dp)
                                                    )
                                                }
                                            }
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Remove ${place.name}",
                                                tint = colors.inkMuted,
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clickable {
                                                        scope.launch {
                                                            val updated = withContext(Dispatchers.IO) {
                                                                SavedPlacesManager.deletePlace(place.id, repository)
                                                                SavedPlacesManager.loadPlaces()
                                                            }
                                                            onPlacesChanged(updated)
                                                        }
                                                    }
                                                    .padding(6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Optional One-Shot Address / Place Search (Geocoder, explicit submit only)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAddressSearch = !showAddressSearch }
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (showAddressSearch) "Hide address search" else "Search an address or place once",
                                color = colors.accentCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (showAddressSearch) "▴" else "▾",
                                color = colors.accentCyan,
                                fontSize = 12.sp
                            )
                        }

                        AnimatedVisibility(visible = showAddressSearch) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Mark stays offline by default and only knows places you save.",
                                    color = colors.inkMuted,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = addressQuery,
                                        onValueChange = { addressQuery = it },
                                        placeholder = { Text("Address or store name...", color = colors.inkMuted, fontSize = 12.sp) },
                                        singleLine = true,
                                        textStyle = LocalTextStyle.current.copy(color = colors.inkPrimary, fontSize = 13.sp),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = { submitAddressSearch() }),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = colors.accentCyan,
                                            unfocusedBorderColor = colors.borderSubtle,
                                            focusedContainerColor = colors.glassInput,
                                            unfocusedContainerColor = colors.glassInput,
                                            cursorColor = colors.accentCyan
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )
                                    MarkTactileButton(
                                        onClick = { submitAddressSearch() },
                                        enabled = addressQuery.isNotBlank() && !isSearchingAddress,
                                        variant = MarkTactileButtonVariant.SECONDARY,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                                    ) {
                                        Text(
                                            text = if (isSearchingAddress) "..." else "Search",
                                            color = colors.inkPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                if (addressResults.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        addressResults.take(3).forEach { cand ->
                                            Surface(
                                                color = colors.glassInput,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(0.9.dp, colors.accentEmerald.copy(alpha = 0.45f)),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        scope.launch {
                                                            val (saved, updated) = withContext(Dispatchers.IO) {
                                                                val title = spotTitle.trim().ifBlank { cand.displayName }
                                                                val s = SavedPlacesManager.savePlace(
                                                                    place = SavedPlace(
                                                                        name = SavedPlacesManager.formatPlaceTitle(title),
                                                                        latitude = cand.latitude,
                                                                        longitude = cand.longitude,
                                                                        radiusMeters = selectedPreset.meters,
                                                                        addressHint = cand.addressLine
                                                                    ),
                                                                    repository = repository
                                                                )
                                                                s to SavedPlacesManager.loadPlaces()
                                                            }
                                                            onPlacesChanged(updated)
                                                            addressResults = emptyList()
                                                            addressQuery = ""
                                                            addressSearchRan = false
                                                            showAddressSearch = false
                                                            Toast.makeText(context, "Saved ${saved.name} (${saved.radiusMeters}m)", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                        Text(cand.displayName, color = colors.inkPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                        Text(cand.addressLine, color = colors.inkSecondary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                    Text("Save", color = colors.accentEmerald, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                                }
                                            }
                                        }
                                    }
                                } else if (addressSearchRan && !isSearchingAddress) {
                                    Text(
                                        text = "No matching place found. Try a fuller address.",
                                        color = colors.inkMuted,
                                        fontSize = 11.sp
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

package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.ui.platform.testTag
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.SettingsManager
import android.content.SharedPreferences
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@Composable
fun CustomIconsScreen(prefs: SharedPreferences, onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val hapticEngine = remember(context) { com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context) }

    var activeIconPack by rememberSetting(SettingsManager.ACTIVE_ICON_PACK)
    var neverShowWarning by rememberSetting(SettingsManager.NEVER_SHOW_ICON_PACK_WARNING) {}
    var storedPillString by rememberSetting(SettingsManager.CUSTOM_ICON_PILLS)
    val effectivePillString = storedPillString

    var installedPacks by remember { mutableStateOf<List<com.pixel.intelligentsearch.core.util.IconPackInfo>>(emptyList()) }
    var allPackMap by remember { mutableStateOf<Map<String, Pair<String, ImageBitmap?>>>(mapOf("system_default" to Pair("System Default", null))) }
    var isPacksLoading by remember { mutableStateOf(true) }
    var resumeTick by remember { mutableIntStateOf(0) }

    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        resumeTick++
    }

    LaunchedEffect(resumeTick) {
        val (packs, map) = withContext(Dispatchers.IO) {
            val p = com.pixel.intelligentsearch.core.util.IconPackManager.getInstalledIconPacks(context)
            val m = mutableMapOf<String, Pair<String, ImageBitmap?>>()
            m["system_default"] = Pair("System Default", null)
            p.forEach { pack ->
                val bmp = try { pack.icon?.toBitmap()?.asImageBitmap() } catch (_: Exception) { null }
                m[pack.packageName] = Pair(pack.label, bmp)
            }
            p to m
        }
        installedPacks = packs
        allPackMap = map
        isPacksLoading = false
    }

    val validPackSet = remember(installedPacks) {
        (listOf("system_default") + installedPacks.map { it.packageName }).toSet()
    }
    // A chosen pack that was uninstalled (or restored onto a phone without it) leaves the system's icons showing, so
    // System Default is the one selected.
    val shownIconPack = if (activeIconPack in validPackSet) activeIconPack else "system_default"

    var localPillList by remember(effectivePillString, validPackSet) {
        val storedList = effectivePillString.split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() && validPackSet.contains(it) }
        val merged = (storedList + listOf("system_default") + installedPacks.map { it.packageName })
            .distinct()
            .filter { validPackSet.contains(it) }
        mutableStateOf(merged)
    }

    var draggingPackage by remember { mutableStateOf<String?>(null) }
    var orderBeforeDrag by remember { mutableStateOf<List<String>?>(null) }
    var itemDragOffset by remember { mutableFloatStateOf(0f) }
    var autoScrollVelocity by remember { mutableFloatStateOf(0f) }
    val listState = rememberLazyListState()

    fun trySwapDragged(currentDraggingPackage: String) {
        val draggingItem = listState.layoutInfo.visibleItemsInfo.find { it.key == currentDraggingPackage } ?: return
        val spacing = listState.layoutInfo.mainAxisItemSpacing.toFloat()
        val itemHeight = draggingItem.size.toFloat() + spacing
        if (itemHeight <= 0f) return
        var from = localPillList.indexOf(currentDraggingPackage)
        if (from == -1) return
        while (itemDragOffset > itemHeight / 2f && from < localPillList.size - 1) {
            hapticEngine.performPredictiveBackHaptic(view)
            val currentList = localPillList.toMutableList()
            java.util.Collections.swap(currentList, from, from + 1)
            localPillList = currentList
            itemDragOffset -= itemHeight
            from++
        }
        while (itemDragOffset < -itemHeight / 2f && from > 0) {
            hapticEngine.performPredictiveBackHaptic(view)
            val currentList = localPillList.toMutableList()
            java.util.Collections.swap(currentList, from, from - 1)
            localPillList = currentList
            itemDragOffset += itemHeight
            from--
        }
    }

    LaunchedEffect(draggingPackage, autoScrollVelocity) {
        if (draggingPackage != null && autoScrollVelocity != 0f) {
            while (isActive && draggingPackage != null && autoScrollVelocity != 0f) {
                val canScroll = if (autoScrollVelocity < 0f) listState.canScrollBackward else listState.canScrollForward
                if (!canScroll) break
                // Keep the dragged card under the finger while the list scrolls beneath it.
                itemDragOffset += listState.scrollBy(autoScrollVelocity)
                draggingPackage?.let(::trySwapDragged)
                kotlinx.coroutines.delay(16)
            }
        }
    }

    var pendingIconPack by remember { mutableStateOf<String?>(null) }

    // Saving activeIconPack writes the setting; it is the only write.
    fun applyPack(pkg: String) {
        activeIconPack = pkg
        com.pixel.intelligentsearch.core.util.IconPackManager.clearCache()
    }

    fun activatePack(pkg: String) {
        if (pkg == shownIconPack) return
        if (shownIconPack != "system_default" && !neverShowWarning) {
            pendingIconPack = pkg
        } else {
            applyPack(pkg)
        }
    }

    // Swaps a pack with its neighbour, as dragging past it does, and saves the new order.
    fun movePack(pkg: String, by: Int) {
        val from = localPillList.indexOf(pkg)
        val to = from + by
        if (from == -1 || to !in localPillList.indices) return
        val reordered = localPillList.toMutableList()
        java.util.Collections.swap(reordered, from, to)
        localPillList = reordered
        storedPillString = reordered.joinToString(",")
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar("Custom Icons", onBack)
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            pendingIconPack?.let { pack ->
                WarningCard(
                    title = "Change Icon Pack?",
                    message = "App icons in search use this pack from now on.",
                    acceptLabel = "Change",
                    dismissLabel = "Cancel",
                    dismissIsDestructive = false,
                    onAccept = {
                        applyPack(pack)
                        pendingIconPack = null
                    },
                    onDiscard = { pendingIconPack = null },
                    onDontShowAgain = {
                        neverShowWarning = true
                        applyPack(pack)
                        pendingIconPack = null
                    },
                    onDismissRequest = { pendingIconPack = null }
                )
            }

            if (isPacksLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    ExpressiveLoadingIndicator(modifier = Modifier.testTag(com.pixel.intelligentsearch.core.ui.LOADING_INDICATOR_TAG))
                }
            } else {
                val cardShape = remember { RoundedCornerShape(24.dp) }
                androidx.compose.foundation.lazy.LazyColumn(
                    state = listState,
                    userScrollEnabled = draggingPackage == null,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        // 20dp: the page's 16dp plus the 4dp every settings card sits in, so these cards line up
                        // with the Appearance cards this page opens from.
                        .padding(horizontal = 20.dp)
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
                ) {
                    itemsIndexed(localPillList, key = { _, pkg -> pkg }, contentType = { _, _ -> "icon_pack" }) { position, packageName ->
                        val isDragging = draggingPackage == packageName
                        val pinnableRow = androidx.compose.ui.layout.LocalPinnableContainer.current
                        DisposableEffect(isDragging, pinnableRow) {
                            val pin = if (isDragging) pinnableRow?.pin() else null
                            onDispose { pin?.release() }
                        }

                        val elevationState = animateDpAsState(
                            targetValue = if (isDragging) 8.dp else 0.dp,
                            label = "elevation"
                        )
                        val scaleState = animateFloatAsState(
                            targetValue = if (isDragging) 1.03f else 1f,
                            label = "scale"
                        )

                        val draggingModifier = if (isDragging) {
                            Modifier.zIndex(10f).graphicsLayer {
                                val s = scaleState.value
                                translationY = itemDragOffset
                                scaleX = s
                                scaleY = s
                            }
                        } else {
                            Modifier.animateItem().zIndex(0f).graphicsLayer {
                                val s = scaleState.value
                                translationY = 0f
                                scaleX = s
                                scaleY = s
                            }
                        }

                        val packInfo = allPackMap[packageName] ?: Pair(packageName, null)
                        val packLabel = packInfo.first
                        val packIcon = packInfo.second
                        val isSelected = shownIconPack == packageName

                        Box(modifier = draggingModifier) {
                            val containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            }
                            val borderColor = if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f)
                            }

                            // The card's own colour, outline and drag shadow, with the matte grain on its surface.
                            com.pixel.intelligentsearch.core.ui.expressive.MatteShell(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        shadowElevation = elevationState.value.toPx()
                                        shape = cardShape
                                        clip = false
                                    },
                                shape = cardShape,
                                containerColor = containerColor,
                                border = androidx.compose.foundation.BorderStroke(1.dp, borderColor)
                            ) {
                                // Only one pack is in use at a time (System Default is none), so each row is a radio
                                // option: tapping anywhere on it picks the pack. Dragging the handle is touch-only, so
                                // the row also offers Move up and Move down to TalkBack and switch access.
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .semantics(mergeDescendants = true) {
                                            selected = isSelected
                                            customActions = buildList {
                                                if (position > 0) {
                                                    add(CustomAccessibilityAction("Move up") { movePack(packageName, -1); true })
                                                }
                                                if (position in 0 until localPillList.lastIndex) {
                                                    add(CustomAccessibilityAction("Move down") { movePack(packageName, 1); true })
                                                }
                                            }
                                        }
                                        .reorderKeys(
                                            up = if (position > 0) ({ movePack(packageName, -1) }) else null,
                                            down = if (position in 0 until localPillList.lastIndex) ({ movePack(packageName, 1) }) else null
                                        )
                                        .bouncyClickable(role = Role.RadioButton) { activatePack(packageName) }
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        if (packageName == "system_default") {
                                            Icon(
                                                imageVector = Symbols.Outlined.Palette,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(36.dp)
                                            )
                                        } else if (packIcon != null) {
                                            Image(
                                                bitmap = packIcon,
                                                contentDescription = null,
                                                modifier = Modifier.size(36.dp)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Symbols.Outlined.AppShortcut,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(36.dp)
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(16.dp))
                                        Column {
                                            Text(
                                                text = packLabel,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = if (packageName == "system_default") "Use your device's default icons" else packageName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        // The row handles the tap and announces the selection.
                                        RadioButton(selected = isSelected, onClick = null)
                                        val currentPkg by rememberUpdatedState(packageName)
                                        Icon(
                                            imageVector = Symbols.Outlined.DragHandle,
                                            contentDescription = "Drag to reorder",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                            // A 48dp touch target around the 24dp handle; its padding stands in for the gap after
                                            // the radio button.
                                            modifier = Modifier.size(48.dp).pointerInput(currentPkg) {
                                                try {
                                                    detectVerticalDragGestures(
                                                        onDragStart = {
                                                            hapticEngine.performPredictiveBackHaptic(view)
                                                            orderBeforeDrag = localPillList
                                                            draggingPackage = currentPkg
                                                            itemDragOffset = 0f
                                                            autoScrollVelocity = 0f
                                                        },
                                                        onDragEnd = {
                                                            autoScrollVelocity = 0f
                                                            draggingPackage = null
                                                            itemDragOffset = 0f
                                                            orderBeforeDrag = null
                                                            storedPillString = localPillList.joinToString(",")
                                                        },
                                                        onDragCancel = {
                                                            autoScrollVelocity = 0f
                                                            draggingPackage = null
                                                            itemDragOffset = 0f
                                                            orderBeforeDrag?.let { localPillList = it }
                                                            orderBeforeDrag = null
                                                        },
                                                        onVerticalDrag = { change, dragAmount ->
                                                            change.consume()
                                                            itemDragOffset += dragAmount

                                                            val currentDraggingPackage = draggingPackage ?: return@detectVerticalDragGestures
                                                            val draggingItem = listState.layoutInfo.visibleItemsInfo.find {
                                                                it.key == currentDraggingPackage
                                                            }
                                                            if (draggingItem != null) {
                                                                val visualTop = draggingItem.offset + itemDragOffset
                                                                val visualBottom = visualTop + draggingItem.size
                                                                val distanceFromBottom = listState.layoutInfo.viewportSize.height - visualBottom
                                                                val hotZonePx = 160f

                                                                if (itemDragOffset < 0f && visualTop < hotZonePx && listState.canScrollBackward) {
                                                                    val proximity = (1f - (visualTop / hotZonePx).coerceIn(0f, 1f)).coerceIn(0.2f, 1f)
                                                                    autoScrollVelocity = -22f * proximity
                                                                } else if (itemDragOffset > 0f && distanceFromBottom < hotZonePx && listState.canScrollForward) {
                                                                    val proximity = (1f - (distanceFromBottom / hotZonePx).coerceIn(0f, 1f)).coerceIn(0.2f, 1f)
                                                                    autoScrollVelocity = 22f * proximity
                                                                } else {
                                                                    autoScrollVelocity = 0f
                                                                }

                                                                trySwapDragged(currentDraggingPackage)
                                                            }
                                                        }
                                                    )
                                                } finally {
                                                    if (draggingPackage == currentPkg) {
                                                        autoScrollVelocity = 0f
                                                        draggingPackage = null
                                                        itemDragOffset = 0f
                                                        orderBeforeDrag?.let { localPillList = it }
                                                        orderBeforeDrag = null
                                                    }
                                                }
                                            }.padding(12.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // With no icon pack installed the page is one card: say where the others come from, so it doesn't
                    // read as a list that failed to load.
                    if (installedPacks.isEmpty()) {
                        item(key = "no_icon_packs_hint", contentType = "hint") {
                            Text(
                                text = "Install an icon pack from Google Play to select it here.",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

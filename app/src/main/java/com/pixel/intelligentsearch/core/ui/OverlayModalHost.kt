package com.pixel.intelligentsearch.core.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/*
 * In-window modal host for non-Activity Compose windows (such as DiscoverOverlayService's TYPE_APPLICATION_PANEL
 * sub-window). Material 3 ModalBottomSheet and AlertDialog create ComponentDialog windows with TYPE_APPLICATION and a
 * null Activity token, which throws WindowManager.BadTokenException when hosted inside a Service context.
 *
 * When [LocalOverlayModalHost] is provided at the root of an overlay window, [AdaptiveModalBottomSheet] and
 * [OverlayModalDialog] render their sibling scrim, animated sheet/dialog surface, and BackHandler directly inside the
 * host window. In normal Activity hosts ([LocalOverlayModalHost.current] == null), standard Material 3 dialogs and
 * sheets are used.
 *
 * NG Designs
 */

@Stable
internal class OverlayModalHostState {
    @Stable
    internal class Entry(
        val id: Any,
        val isSheet: Boolean,
        onDismiss: () -> Unit,
        content: @Composable () -> Unit
    ) {
        var onDismiss by mutableStateOf(onDismiss)
        var content by mutableStateOf(content)
    }

    internal val entries = mutableStateListOf<Entry>()

    fun upsert(id: Any, isSheet: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
        val existing = entries.firstOrNull { it.id == id }
        if (existing != null) {
            existing.onDismiss = onDismiss
            existing.content = content
        } else {
            entries.add(Entry(id, isSheet, onDismiss, content))
        }
    }

    fun remove(id: Any) {
        val index = entries.indexOfFirst { it.id == id }
        if (index >= 0) entries.removeAt(index)
    }

    /** Dismisses every hosted modal cleanly by invoking each entry's `onDismiss` callback so caller flags reset. */
    fun dismissAll() {
        if (entries.isEmpty()) return
        val snapshot = entries.toList()
        entries.clear()
        for (entry in snapshot) {
            runCatching { entry.onDismiss() }
        }
    }

    fun clear() {
        entries.clear()
    }
}

internal val LocalOverlayModalHost = compositionLocalOf<OverlayModalHostState?> { null }

/** Renders any active in-window sheets or dialogs registered with [state] above the overlay content. */
@Composable
internal fun OverlayModalHost(state: OverlayModalHostState, modifier: Modifier = Modifier) {
    val active = state.entries.lastOrNull()
    var displayed by remember { mutableStateOf<OverlayModalHostState.Entry?>(null) }
    if (active != null) displayed = active

    if (active != null) {
        BackHandler(enabled = true) {
            active.onDismiss()
        }
    }

    AnimatedVisibility(
        visible = active != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier.fillMaxSize()
    ) {
        val entry = displayed ?: return@AnimatedVisibility
        DisposableEffect(Unit) {
            onDispose {
                if (state.entries.isEmpty()) displayed = null
            }
        }
        val maxHeight = with(LocalDensity.current) {
            (LocalWindowInfo.current.containerSize.height * 0.9f).toDp().coerceAtLeast(320.dp)
        }
        val scrim = MaterialTheme.colorScheme.scrim.copy(alpha = 0.42f)
        Box(Modifier.fillMaxSize()) {
            // Sibling scrim behind the modal surface so tapping non-interactive areas inside the sheet/dialog never dismisses it.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { active?.onDismiss?.invoke() }
                    )
                    .semantics { contentDescription = "Dismiss" }
            )
            if (entry.isSheet) {
                Surface(
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 2.dp,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .animateEnterExit(
                            enter = slideInVertically { it / 2 },
                            exit = slideOutVertically { it / 2 }
                        )
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .imePadding()
                        .heightIn(max = maxHeight)
                        .semantics {
                            paneTitle = "Bottom sheet"
                            isTraversalGroup = true
                        }
                ) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp, bottom = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Spacer(
                                modifier = Modifier
                                    .size(width = 32.dp, height = 4.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                            )
                        }
                        entry.content()
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 24.dp)
                        .widthIn(min = 280.dp, max = 420.dp)
                        .heightIn(max = maxHeight)
                        .semantics {
                            paneTitle = "Dialog"
                            isTraversalGroup = true
                        }
                ) {
                    entry.content()
                }
            }
        }
    }
}

/**
 * Material 3 [ModalBottomSheet] in Activity hosts, or an in-window bottom sheet inside [LocalOverlayModalHost] when
 * rendered inside a Service-backed overlay window (preventing `WindowManager.BadTokenException`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AdaptiveModalBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    content: @Composable ColumnScope.() -> Unit
) {
    val overlayHost = LocalOverlayModalHost.current
    if (overlayHost == null) {
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = sheetState,
            containerColor = containerColor,
            dragHandle = dragHandle,
            content = content
        )
        return
    }
    val token = remember { Any() }
    val sheetContent: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(), content = content)
    }
    SideEffect {
        overlayHost.upsert(token, isSheet = true, onDismiss = onDismissRequest, content = sheetContent)
    }
    DisposableEffect(overlayHost, token) {
        onDispose { overlayHost.remove(token) }
    }
}

/**
 * Renders an in-window dialog card inside [overlayHost] matching Material 3 AlertDialog geometry when running inside a
 * Service-backed overlay window.
 */
@Composable
internal fun OverlayModalDialog(
    overlayHost: OverlayModalHostState,
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit
) {
    val token = remember { Any() }
    val dialogContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp)
        ) {
            title()
            Spacer(Modifier.height(16.dp))
            Box(Modifier.weight(1f, fill = false)) {
                text()
            }
            Spacer(Modifier.height(24.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                dismissButton()
                confirmButton()
            }
        }
    }
    SideEffect {
        overlayHost.upsert(token, isSheet = false, onDismiss = onDismissRequest, content = dialogContent)
    }
    DisposableEffect(overlayHost, token) {
        onDispose { overlayHost.remove(token) }
    }
}

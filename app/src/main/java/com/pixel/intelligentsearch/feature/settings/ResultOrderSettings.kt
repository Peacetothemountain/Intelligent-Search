package com.pixel.intelligentsearch.feature.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.IntSetting
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.haptics.rememberTactileSonicEngine
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.theme.pageContainer
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.symbols.Symbols

/** A kind of result the user can place, listed in the order results take when nothing was moved. */
internal enum class ResultKind(val title: String, val weight: IntSetting, val icon: ImageVector) {
    APPS("Apps", SettingsManager.SEARCH_WEIGHT_APPS, Symbols.Outlined.Apps),
    WEB("Web", SettingsManager.SEARCH_WEIGHT_WEB, Symbols.Outlined.Language),
    CONTACTS("Contacts", SettingsManager.SEARCH_WEIGHT_CONTACTS, Symbols.Outlined.Contacts),
    FILES("Files", SettingsManager.SEARCH_WEIGHT_FILES, Symbols.Outlined.Folder)
}

/** The kinds as results list them for these [weights]: heaviest first, ties in the usual order. */
internal fun resultOrder(weights: Map<ResultKind, Int>): List<ResultKind> =
    ResultKind.entries.sortedByDescending { weights.getValue(it) }

/**
 * Weights that list the results in [order]. Kinds still in their usual order beside each other share a weight, so the
 * usual order is every kind at the default, and only a kind that was moved outranks the ones it was moved over.
 */
internal fun weightsFor(order: List<ResultKind>): Map<ResultKind, Int> {
    var step = 0
    val steps = order.mapIndexed { i, kind ->
        if (i > 0 && kind.ordinal < order[i - 1].ordinal) step++
        kind to step
    }
    val top = if (step == 0) SettingsManager.SEARCH_WEIGHT_APPS.default else 100
    return steps.associate { (kind, at) -> kind to top - at * 25 }
}

private val ROW_HEIGHT = 56.dp
private val ROW_GAP = 2.dp

/** The Results page's Order section: the kinds of result in a list to drag into the order they should show. */
@Composable
internal fun ResultOrderSettings() {
    var apps by rememberSetting(ResultKind.APPS.weight)
    var web by rememberSetting(ResultKind.WEB.weight)
    var contacts by rememberSetting(ResultKind.CONTACTS.weight)
    var files by rememberSetting(ResultKind.FILES.weight)
    val order = resultOrder(mapOf(ResultKind.APPS to apps, ResultKind.WEB to web, ResultKind.CONTACTS to contacts, ResultKind.FILES to files))
    fun save(new: List<ResultKind>) {
        val weights = weightsFor(new)
        apps = weights.getValue(ResultKind.APPS)
        web = weights.getValue(ResultKind.WEB)
        contacts = weights.getValue(ResultKind.CONTACTS)
        files = weights.getValue(ResultKind.FILES)
    }
    val currentOrder by rememberUpdatedState(order)
    fun move(kind: ResultKind, to: Int) = save((currentOrder - kind).toMutableList().apply { add(to.coerceIn(0, size), kind) })

    val scheme = MaterialTheme.colorScheme
    val animate by rememberAnimationsEnabled()
    val haptics = rememberTactileSonicEngine()
    val view = androidx.compose.ui.platform.LocalView.current
    val stepPx = with(LocalDensity.current) { (ROW_HEIGHT + ROW_GAP).toPx() }
    var dragged by remember { mutableStateOf<ResultKind?>(null) }
    // How far the finger is from where the dragged row now belongs.
    var offset by remember { mutableFloatStateOf(0f) }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SettingsSectionHeader("Order", Modifier.weight(1f))
        if (order != ResultKind.entries.toList()) {
            ResetSettingIconButton(contentDescription = "Reset order", onClick = { save(ResultKind.entries) })
        }
    }
    Column(Modifier.padding(horizontal = 4.dp).settingHighlightPulse("Order"), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        order.forEachIndexed { index, kind ->
            key(kind) {
                val isDragged = dragged == kind
                // A row that changed places glides there: it starts from where it was, a row away.
                val place = animateFloatAsState(index * stepPx, if (animate && dragged != null && !isDragged) spring(stiffness = 700f) else snap(), label = "result_order")
                val lift = animateFloatAsState(if (isDragged) 1f else 0f, if (animate) spring(stiffness = 700f) else snap(), label = "result_order_lift")
                val outer = 24.dp
                val inner = 4.dp
                val shape = when {
                    isDragged -> RoundedCornerShape(outer)
                    index == 0 -> RoundedCornerShape(outer, outer, inner, inner)
                    index == order.lastIndex -> RoundedCornerShape(inner, inner, outer, outer)
                    else -> RoundedCornerShape(inner)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(ROW_HEIGHT)
                        .zIndex(if (isDragged) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (isDragged) offset else place.value - index * stepPx
                            scaleX = 1f + 0.02f * lift.value
                            scaleY = scaleX
                        }
                        .background(if (isDragged) scheme.surfaceContainerHighest else scheme.pageContainer, shape)
                        .reorderKeys(
                            up = if (index > 0) ({ move(kind, index - 1) }) else null,
                            down = if (index < order.lastIndex) ({ move(kind, index + 1) }) else null,
                            ownFocus = shape
                        )
                        .semantics(mergeDescendants = true) {
                            stateDescription = "${index + 1} of ${order.size}"
                            customActions = listOfNotNull(
                                if (index > 0) CustomAccessibilityAction("Move up") { move(kind, index - 1); true } else null,
                                if (index < order.lastIndex) CustomAccessibilityAction("Move down") { move(kind, index + 1); true } else null
                            )
                        }
                        .padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(kind.icon, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(
                        kind.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = GoogleSansFlex,
                        fontWeight = FontWeight.Medium,
                        color = scheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        Modifier
                            .size(ROW_HEIGHT)
                            .pointerInput(kind, stepPx) {
                                detectVerticalDragGestures(
                                    onDragStart = { dragged = kind; offset = 0f },
                                    onDragEnd = { dragged = null; offset = 0f },
                                    onDragCancel = { dragged = null; offset = 0f }
                                ) { change, amount ->
                                    change.consume()
                                    offset += amount
                                    val at = currentOrder.indexOf(kind)
                                    val to = (at + Math.round(offset / stepPx)).coerceIn(0, currentOrder.lastIndex)
                                    if (to != at) {
                                        offset -= (to - at) * stepPx
                                        move(kind, to)
                                        haptics.tick(view)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Symbols.Outlined.DragHandle, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
    }
}

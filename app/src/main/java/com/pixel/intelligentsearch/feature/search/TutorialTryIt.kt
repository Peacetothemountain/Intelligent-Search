package com.pixel.intelligentsearch.feature.search

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.answers.LiveAnswer
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.search.SearchMiniInstrument
import com.pixel.intelligentsearch.core.ui.AppIconImage
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.rememberAppIcon
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val PHOTOS_PACKAGE = "com.google.android.apps.photos"

/** A letter every this long, as the examples type themselves into the search bar. */
private const val TYPE_LETTER_MS = 62L

/** How long the typing must rest before what it found shows, so a result doesn't change with every letter. */
private const val TYPING_RESTS_MS = 350L

/** What a search typed on the tour's Try It step found: [query] as typed and, in [outcome], what search does with it. */
internal data class TryItResult(val query: String, val outcome: String, val icon: ImageVector, val app: AppItem? = null)

/** The searches the step offers: an app (Photos, or one this phone has), a tip and a timer. */
internal fun tryItExamples(apps: List<AppItem>, ownPackage: String): List<String> {
    val others = apps.filter { it.packageName != ownPackage }
    val app = if (others.isEmpty() || others.any { it.packageName == PHOTOS_PACKAGE }) "photos" else others.first().name.lowercase()
    return listOf("$app app", "15% tip on 48", "timer 10 min")
}

/** What [state] found for its query, in one line, taking the same thing first that the results do. */
internal fun tryItResult(state: SearchUiState, bestMatch: Any?, provider: String): TryItResult? {
    val query = state.query.trim()
    if (query.isEmpty()) return null
    fun result(outcome: String, icon: ImageVector, app: AppItem? = null) = TryItResult(query, outcome, icon, app)

    (state.enterAction ?: state.guessedAction ?: state.directActions.firstOrNull())?.let {
        return result(it.title, directActionIcon(it.iconType))
    }
    (state.miniInstrument as? SearchMiniInstrument.TipSplit)?.let {
        val tip = it.billAmount * it.initialTipPercent / 100.0
        val ways = it.initialSplitWays
        val total = it.billAmount + tip
        val money = { value: Double -> formatMoney(it.currencySymbol, value) }
        val first = if (ways > 1) "${money(total / ways)} per person" else money(tip)
        return result("$first · Total ${money(total)}", Symbols.Filled.Calculate)
    }
    state.mathResult?.let { return result("= $it", Symbols.Filled.Calculate) }
    when (val live = state.liveAnswer?.takeIf { it.query == state.query }) {
        is LiveAnswer.Definition -> live.entry.senses.firstOrNull()?.let { return result(it.definition, Symbols.Filled.Search) }
        is LiveAnswer.Weather -> return result("${live.report.temperature.roundToInt()}° in ${live.report.placeName}", Symbols.Filled.Search)
        is LiveAnswer.Wikipedia -> return result(live.summary.extract, Symbols.Filled.Search)
        else -> Unit
    }
    when (bestMatch) {
        is AppItem -> return result("Opens ${bestMatch.name}", Symbols.Filled.Search, bestMatch)
        is ContactItem -> return result("${bestMatch.name}, in your contacts", Symbols.Filled.Call)
        is FileItem -> return result("${bestMatch.name}, in your files", Symbols.Filled.Search)
    }
    state.instantAnswer?.let { return result(it.title, Symbols.Filled.Search) }
    state.androidSettings.firstOrNull()?.let { return result("Opens ${it.title} in Settings", Symbols.Filled.Search) }
    return result("Search $provider for “$query”", Symbols.Filled.Search)
}

/**
 * The tour's Try It step at work: tapping an example types it into the real search bar, and what search really found
 * for it shows here. Typing something else in the bar works the same way.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TutorialTryIt(
    state: SearchUiState,
    bestMatch: Any?,
    provider: String,
    iconPack: String?,
    awaitResults: suspend () -> Unit,
    onType: (TextFieldValue) -> Unit
) {
    val animate by rememberAnimationsEnabled()
    val scope = rememberCoroutineScope()
    val ownPackage = LocalContext.current.packageName
    val examples = remember(state.allApps) { tryItExamples(state.allApps, ownPackage) }
    var typing by remember { mutableStateOf<Job?>(null) }
    // The query whose results are in and whose typing has rested; its line then follows the results as they fill in.
    var settled by remember { mutableStateOf("") }
    val latestAwait by rememberUpdatedState(awaitResults)
    LaunchedEffect(state.query) {
        if (state.query.isBlank()) {
            settled = ""
            return@LaunchedEffect
        }
        delay(TYPING_RESTS_MS)
        latestAwait()
        settled = state.query
    }
    val found = if (settled == state.query) tryItResult(state, bestMatch, provider) else null
    val shown = remember { Animatable(0f) }
    LaunchedEffect(found?.query) {
        if (found == null) shown.snapTo(0f)
        else if (animate) shown.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = 380f))
        else shown.snapTo(1f)
    }

    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = 104.dp)) {
            if (found != null) {
                Column(
                    Modifier.graphicsLayer {
                        val p = shown.value
                        alpha = p.coerceIn(0f, 1f)
                        scaleX = 0.9f + 0.1f * p
                        scaleY = scaleX
                    }
                ) {
                    TryItRow(found, iconPack)
                    Text(
                        "That's it. Try another, or tap Next.",
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (example in examples) {
                Text(
                    example,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .bouncyClickable(shape = CircleShape) {
                            typing?.cancel()
                            typing = scope.launch {
                                if (animate) {
                                    for (n in 1 until example.length) {
                                        onType(TextFieldValue(example.take(n), TextRange(n)))
                                        delay(TYPE_LETTER_MS)
                                    }
                                }
                                onType(TextFieldValue(example, TextRange(example.length)))
                            }
                        }
                        .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }
}

/** The found result as one row, on the app's own surface. */
@Composable
private fun TryItRow(result: TryItResult, iconPack: String?) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainer)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val app = result.app
        if (app != null) {
            val icon = rememberAppIcon(app.packageName, iconPack, fallback = app.icon, userHandle = app.userHandle, activityName = app.activityName)
            AppIconImage(icon, Modifier.size(40.dp).clip(CircleShape))
        } else {
            Box(Modifier.size(40.dp).clip(CircleShape).background(scheme.primary), contentAlignment = Alignment.Center) {
                Icon(result.icon, contentDescription = null, tint = scheme.onPrimary, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(result.query, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(1.dp))
            Text(result.outcome, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

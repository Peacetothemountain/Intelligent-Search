package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.settings.SettingKey
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

// -----------------------------------------------------------------------------------------
// PRIORITY WEIGHT HELPER
// -----------------------------------------------------------------------------------------
object PriorityWeightHelper {
    data class PriorityLevel(val label: String, val weight: Int)

    val LEVELS = listOf(
        PriorityLevel("Low", 25),
        PriorityLevel("Medium", 50),
        PriorityLevel("High", 75),
        PriorityLevel("Very High", 100)
    )

    const val DEFAULT_WEIGHT = 50

    fun weightToLevelIndex(weight: Int): Int {
        var closestIdx = 1 // default to Medium
        var minDiff = Int.MAX_VALUE
        for (i in LEVELS.indices) {
            val diff = kotlin.math.abs(LEVELS[i].weight - weight)
            if (diff < minDiff) {
                minDiff = diff
                closestIdx = i
            }
        }
        return closestIdx
    }

    fun levelIndexToWeight(index: Int): Int {
        return LEVELS.getOrElse(index.coerceIn(0, LEVELS.size - 1)) { LEVELS[1] }.weight
    }

    fun levelLabel(index: Int): String {
        return LEVELS.getOrElse(index.coerceIn(0, LEVELS.size - 1)) { LEVELS[1] }.label
    }
}

/**
 * The "<label> Priority Weight" block shared by the App, Contact, File and Web search screens: title with the
 * current level and a reset button at its end (as [SettingsSliderRow] shows its value), a one-line explanation, and
 * a four-step slider. The title uses the settings row title style; the level and reset move under it when they
 * don't fit beside it, rather than being pushed out of the row.
 */
@Composable
fun PrioritySetting(key: SettingKey<Int>, label: String) {
    var weight by rememberSetting(key)
    val levelIndex = remember(weight) { PriorityWeightHelper.weightToLevelIndex(weight) }
    val levelLabel = PriorityWeightHelper.levelLabel(levelIndex)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .settingHighlightPulse("$label Priority Weight")
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // A leading icon like every other row in the card, so the title, explanation and slider start on the same
        // line as their neighbors' titles (as SettingsSliderRow lays out).
        SliderLeadingIcon(Symbols.AutoMirrored.Outlined.TrendingUp)
        Column(modifier = Modifier.weight(1f)) {
            TitleWithTrailing {
                Text(
                    text = "$label Priority Weight",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = levelLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    ResetSettingIconButton(
                        contentDescription = "Reset $label Priority Weight",
                        onClick = { weight = PriorityWeightHelper.DEFAULT_WEIGHT }
                    )
                }
            }
            Text(
                text = "Adjust how high ${label.lowercase()} results rank relative to other sources",
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Android17Slider(
                label = "$label priority weight",
                valueDescription = levelLabel,
                value = levelIndex.toFloat(),
                onValueChange = { newValue ->
                    val idx = Math.round(newValue).coerceIn(0, PriorityWeightHelper.LEVELS.size - 1)
                    weight = PriorityWeightHelper.levelIndexToWeight(idx)
                },
                valueRange = 0f..(PriorityWeightHelper.LEVELS.size - 1).toFloat(),
                steps = PriorityWeightHelper.LEVELS.size - 2,
                isSquiggly = false,
                modifier = Modifier.padding(top = 16.dp, bottom = 16.dp)
            )
        }
    }
}

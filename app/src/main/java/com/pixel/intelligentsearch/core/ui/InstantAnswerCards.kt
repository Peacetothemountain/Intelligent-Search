package com.pixel.intelligentsearch.core.ui

import androidx.compose.runtime.setValue
import com.pixel.intelligentsearch.core.theme.raisedContainer
import androidx.compose.runtime.getValue
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import com.pixel.intelligentsearch.core.answers.HighLow
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.isSpecified
import com.pixel.intelligentsearch.core.answers.DictionaryEntry
import com.pixel.intelligentsearch.core.answers.ForecastDay
import com.pixel.intelligentsearch.core.answers.LiveAnswer
import com.pixel.intelligentsearch.core.answers.ScreenTimeCalculator
import com.pixel.intelligentsearch.core.answers.ScreenTimeReport
import com.pixel.intelligentsearch.core.answers.TranslationLanguages
import com.pixel.intelligentsearch.core.answers.WeatherCodes
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.answers.WikipediaSummary
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.core.util.initialOf
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/*
 * The overlay's live instant answers (definitions, forecasts, translations, screen time), in the same OneBox card as
 * the calculator and conversion answers: the same container, corner, header and chips. Their actions are chips, as on
 * those cards; the cards themselves don't press.
 */

/** Senses shown before the card is expanded. */
private const val COLLAPSED_SENSES = 3

/** Which of the theme's accent pairs a card's header uses, as the other OneBox cards do. */
internal enum class AnswerTone { Primary, Secondary, Tertiary }

/** The header every answer card starts with: an icon (or optional live [badge]) in its accent container, the kind of answer, and its title. */
@Composable
internal fun AnswerHeader(
    icon: ImageVector,
    label: String,
    title: String,
    subtitle: String? = null,
    tone: AnswerTone,
    badge: (@Composable () -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val container = when (tone) {
        AnswerTone.Primary -> scheme.primaryContainer
        AnswerTone.Secondary -> scheme.secondaryContainer
        AnswerTone.Tertiary -> scheme.tertiaryContainer
    }
    val onContainer = when (tone) {
        AnswerTone.Primary -> scheme.onPrimaryContainer
        AnswerTone.Secondary -> scheme.onSecondaryContainer
        AnswerTone.Tertiary -> scheme.onTertiaryContainer
    }
    val accent = when (tone) {
        AnswerTone.Primary -> scheme.primary
        AnswerTone.Secondary -> scheme.secondary
        AnswerTone.Tertiary -> scheme.tertiary
    }
    val animationsEnabled by rememberAnimationsEnabled()
    val currentIcon by rememberUpdatedState(icon)
    val currentOnContainer by rememberUpdatedState(onContainer)
    val lastBadgeState = remember { mutableStateOf(badge) }.apply {
        if (badge != null && value !== badge) value = badge
    }
    val showCrossfade = badge != null || lastBadgeState.value != null
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(container, ExpressiveCornerTokens.ShapeMedium),
                contentAlignment = Alignment.Center
            ) {
                if (showCrossfade) {
                    Crossfade(
                        targetState = badge != null,
                        animationSpec = tween(if (animationsEnabled) 220 else 0),
                        label = "answer_header_badge"
                    ) { hasBadge ->
                        if (hasBadge) {
                            lastBadgeState.value?.invoke()
                        } else {
                            Icon(
                                imageVector = currentIcon,
                                contentDescription = null,
                                tint = currentOnContainer,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                } else {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = onContainer,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            // Titles wrap rather than being cut off; nothing in them is worth losing.
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                WholeWordText(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, color = scheme.onSurface),
                    modifier = Modifier.semantics { heading() }
                )
                if (subtitle != null) {
                    Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
            }
        }
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val iconPlaceable = measurables[0].measure(loose)
        val maxWidthDp = if (constraints.hasBoundedWidth) constraints.maxWidth.toDp() else Dp.Infinity
        // On a narrow screen or at large text sizes the icon goes above the text, which then gets the full width.
        val roomy = maxWidthDp / fontScale >= HEADER_SIDE_BY_SIDE_MIN_WIDTH
        if (roomy) {
            val gapPx = 16.dp.roundToPx()
            val textConstraints = if (constraints.hasBoundedWidth) {
                val textWidth = (constraints.maxWidth - iconPlaceable.width - gapPx).coerceAtLeast(0)
                loose.copy(minWidth = textWidth, maxWidth = textWidth)
            } else {
                loose
            }
            val textPlaceable = measurables[1].measure(textConstraints)
            val width = if (constraints.hasBoundedWidth) {
                constraints.maxWidth
            } else {
                (iconPlaceable.width + gapPx + textPlaceable.width).coerceIn(constraints.minWidth, constraints.maxWidth)
            }
            val height = maxOf(iconPlaceable.height, textPlaceable.height).coerceIn(constraints.minHeight, constraints.maxHeight)
            val iconY = Alignment.CenterVertically.align(iconPlaceable.height, height)
            val textY = Alignment.CenterVertically.align(textPlaceable.height, height)
            layout(width, height) {
                iconPlaceable.placeRelative(0, iconY)
                textPlaceable.placeRelative(iconPlaceable.width + gapPx, textY)
            }
        } else {
            val gapPx = 12.dp.roundToPx()
            val textConstraints = if (constraints.hasBoundedWidth) {
                loose.copy(minWidth = constraints.maxWidth, maxWidth = constraints.maxWidth)
            } else {
                loose
            }
            val textPlaceable = measurables[1].measure(textConstraints)
            val width = if (constraints.hasBoundedWidth) {
                constraints.maxWidth
            } else {
                maxOf(iconPlaceable.width, textPlaceable.width).coerceIn(constraints.minWidth, constraints.maxWidth)
            }
            val height = (iconPlaceable.height + gapPx + textPlaceable.height).coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(width, height) {
                iconPlaceable.placeRelative(0, 0)
                textPlaceable.placeRelative(0, iconPlaceable.height + gapPx)
            }
        }
    }
}

/** The width (in text-scaled dp) under which an answer card's header stacks its icon above its text. */
private val HEADER_SIDE_BY_SIDE_MIN_WIDTH = 160.dp

/** An action on an answer card, styled like the calculator card's Open Calculator chip; [emphasized] for the main one. */
@Composable
internal fun AnswerChip(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val sensoryEngine = remember(context) { runCatching { TactileSonicEngine.get(context) }.getOrNull() }
    val scheme = MaterialTheme.colorScheme
    val chipBorder = remember(scheme.outlineVariant) { BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f)) }
    AssistChip(
        onClick = {
            sensoryEngine?.click(view)
            onClick()
        },
        modifier = modifier.minimumInteractiveComponentSize(),
        // The padding keeps a label that wraps (large text, narrow screen) off the chip's edges; one line stays 32dp.
        label = {
            WholeWordText(label, style = LocalTextStyle.current.copy(fontWeight = FontWeight.Medium), modifier = Modifier.padding(vertical = 6.dp))
        },
        leadingIcon = { Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
        // The same pill as the other cards' chips at one line; a chip grown taller keeps rounded corners rather
        // than becoming a circle that cuts its label off.
        shape = ExpressiveCornerTokens.ShapeLarge,
        colors = AssistChipDefaults.assistChipColors(
            containerColor = if (emphasized) scheme.primaryContainer else scheme.surfaceContainerHighest,
            labelColor = if (emphasized) scheme.onPrimaryContainer else scheme.onSurface,
            leadingIconContentColor = if (emphasized) scheme.onPrimaryContainer else scheme.primary
        ),
        border = chipBorder
    )
}

/**
 * [this] breaking lines only between words, with no hyphen and no rebalancing, so a short label ("Open Digital
 * Wellbeing", an app's name) doesn't come out as "Wellbe-ing" at large text sizes, where the theme hyphenates.
 */
internal fun TextStyle.wholeWords(): TextStyle = copy(hyphens = Hyphens.None, lineBreak = LineBreak.Simple)

/** The smallest share of its size [WholeWordText] shrinks to before it lets a word break after all. */
private const val WHOLE_WORD_MIN_SCALE = 0.6f

/**
 * [text] in [style] wrapping only between words ([wholeWords]); a single word too wide for its room even on a line
 * of its own ("Definitions" in a chip at the largest text size on a narrow phone) shrinks the text step by step
 * until it fits, rather than splitting mid-word. The size is chosen while measuring, for the room actually given
 * ([WholeWordAutoSize]), so it follows every width it's laid out at (a rotation, a resized window).
 */
@Composable
internal fun WholeWordText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    onTextLayout: ((androidx.compose.ui.text.TextLayoutResult) -> Unit)? = null
) {
    val base = style.wholeWords()
    Text(
        text = text,
        style = base,
        modifier = modifier,
        onTextLayout = onTextLayout,
        autoSize = if (base.fontSize.isSpecified) remember(base.fontSize) { WholeWordAutoSize(base.fontSize) } else null
    )
}

/**
 * [full] size, or 10% steps smaller (down to [WHOLE_WORD_MIN_SCALE] of it) until no line breaks inside a word.
 */
private class WholeWordAutoSize(private val full: androidx.compose.ui.unit.TextUnit) : androidx.compose.foundation.text.TextAutoSize {
    override fun androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope.getFontSize(
        constraints: Constraints,
        text: androidx.compose.ui.text.AnnotatedString
    ): androidx.compose.ui.unit.TextUnit {
        var scale = 1f
        while (scale > WHOLE_WORD_MIN_SCALE) {
            if (!splitsAWord(text.text, performLayout(constraints, text, full * scale))) return full * scale
            scale = (scale * 0.9f).coerceAtLeast(WHOLE_WORD_MIN_SCALE)
        }
        return full * WHOLE_WORD_MIN_SCALE
    }

    override fun equals(other: Any?): Boolean = other is WholeWordAutoSize && other.full == full

    override fun hashCode(): Int = full.hashCode()
}

/** Whether [layout] breaks a line inside a word of [text] rather than at a space. */
internal fun splitsAWord(text: String, layout: androidx.compose.ui.text.TextLayoutResult): Boolean =
    (0 until layout.lineCount - 1).any { line ->
        val end = layout.getLineEnd(line)
        end in 1 until text.length && !text[end - 1].isWhitespace() && !text[end].isWhitespace()
    }

/** A row of chips that flows onto a second line on narrow screens and at large text sizes. */
@Composable
internal fun AnswerChips(content: @Composable () -> Unit) {
    Spacer(modifier = Modifier.height(14.dp))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        // A chip's touch area is already 48dp around its 32dp pill, so wrapped rows need no gap of their own: they
        // sit 16dp apart, as far as the chips are from the text above.
        verticalArrangement = Arrangement.Top,
        itemVerticalAlignment = Alignment.CenterVertically
    ) { content() }
}

@Composable
internal fun AnswerCard(modifier: Modifier, content: @Composable () -> Unit) {
    val sizeSpec = remember { ExpressiveMotionTokens.Spatial.ExpressiveDefault<androidx.compose.ui.unit.IntSize>() }
    ExpressiveOneBoxCard(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        cornerRadius = ExpressiveCornerTokens.ExtraLarge,
        containerColor = MaterialTheme.colorScheme.raisedContainer,
        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f),
        idleElevation = 2.dp,
        contentPadding = DefaultOneBoxPadding
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(sizeSpec)
        ) { content() }
    }
}

// -------------------------------------------------------------------------------------------------
// DICTIONARY
// -------------------------------------------------------------------------------------------------

/**
 * A word's definition: the word, how it's said, and its top senses with an example each. More Definitions shows the
 * rest; Full Definition searches the web for it.
 */
@Composable
fun DefinitionOneBox(
    entry: DictionaryEntry,
    modifier: Modifier = Modifier,
    onOpenFullDefinition: () -> Unit
) {
    var expanded by rememberSaveable(entry.word) { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val shown = if (expanded) entry.senses else entry.senses.take(COLLAPSED_SENSES)
    AnswerCard(modifier) {
        AnswerHeader(
            icon = Symbols.AutoMirrored.Filled.MenuBook,
            label = "DICTIONARY",
            title = entry.word.replaceFirstChar { it.titlecase(locale) },
            subtitle = entry.phonetic,
            tone = AnswerTone.Tertiary
        )
        var lastPart: String? = null
        shown.forEachIndexed { index, sense ->
            Spacer(modifier = Modifier.height(if (index == 0) 14.dp else 10.dp))
            if (sense.partOfSpeech.isNotEmpty() && sense.partOfSpeech != lastPart) {
                Text(
                    text = sense.partOfSpeech,
                    style = MaterialTheme.typography.labelLarge,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.tertiary
                )
                Spacer(modifier = Modifier.height(2.dp))
            }
            lastPart = sense.partOfSpeech
            Text(
                text = "${index + 1}. ${sense.definition}",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            sense.example?.let { example ->
                Text(
                    text = "“$example”",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        // The definitions are Wiktionary's, shared under CC BY-SA, which asks for this credit.
        Text(
            text = "From Wiktionary via Free Dictionary API",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        AnswerChips {
            if (entry.senses.size > COLLAPSED_SENSES) {
                AnswerChip(
                    label = if (expanded) "Fewer Definitions" else "More Definitions",
                    icon = if (expanded) Symbols.Filled.ExpandLess else Symbols.Filled.ExpandMore,
                    onClick = { expanded = !expanded }
                )
            }
            AnswerChip(label = "Full Definition", icon = Symbols.AutoMirrored.Filled.OpenInNew, onClick = onOpenFullDefinition)
        }
    }
}

// -------------------------------------------------------------------------------------------------
// WEATHER
// -------------------------------------------------------------------------------------------------

/** The icon for a WMO weather [code], with a moon for clear nights. */
internal fun weatherIcon(code: Int, isDay: Boolean): ImageVector = when (WeatherCodes.kind(code)) {
    WeatherCodes.Kind.CLEAR -> if (isDay) Symbols.Filled.WbSunny else Symbols.Filled.NightsStay
    WeatherCodes.Kind.PARTLY_CLOUDY -> if (isDay) Symbols.Filled.WbCloudy else Symbols.Filled.NightsStay
    WeatherCodes.Kind.CLOUDY -> Symbols.Filled.Cloud
    WeatherCodes.Kind.FOG -> Symbols.Filled.Dehaze
    WeatherCodes.Kind.DRIZZLE -> Symbols.Filled.Grain
    WeatherCodes.Kind.RAIN, WeatherCodes.Kind.FREEZING_RAIN -> Symbols.Filled.WaterDrop
    WeatherCodes.Kind.SHOWERS -> Symbols.Filled.Umbrella
    WeatherCodes.Kind.SNOW -> Symbols.Filled.AcUnit
    WeatherCodes.Kind.THUNDERSTORM -> Symbols.Filled.Thunderstorm
}

private fun degrees(value: Double): String = "${value.roundToInt()}°"

@Composable
private fun rememberIs24HourFormat(): Boolean = rememberShared24HourFormat()

/**
 * The weather for a place: conditions now (or tomorrow's), the high and low, and the next hours. [is24Hour] follows
 * the phone's clock setting for the hour labels. Open Weather opens the weather app, or the web without one.
 */
@Composable
fun WeatherOneBox(
    report: WeatherReport,
    modifier: Modifier = Modifier,
    is24Hour: Boolean = rememberIs24HourFormat(),
    /** Shown for a forecast of "here": choose another location for it. */
    onChangeLocation: (() -> Unit)? = null,
    onOpenWeather: () -> Unit
) {
    val locale = LocalConfiguration.current.locales[0]
    val hourFormat = remember(is24Hour, locale) { DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h a", locale) }
    val description = WeatherCodes.describe(report.code)
    AnswerCard(modifier) {
        AnswerHeader(
            icon = weatherIcon(report.code, report.isDay),
            label = if (report.day == ForecastDay.TODAY) "WEATHER · NOW" else "WEATHER · TOMORROW",
            title = report.placeName,
            tone = AnswerTone.Tertiary
        )
        Spacer(modifier = Modifier.height(12.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = degrees(report.temperature) + report.unit.symbol.removePrefix("°"),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Column {
                Text(
                    text = description,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val feelsLike = report.feelsLike?.let { "Feels like ${degrees(it)}" }
                val details = listOfNotNull(feelsLike, HighLow.drawn(report.high, report.low)).joinToString(" · ")
                val spoken = listOfNotNull(feelsLike, HighLow.spoken(report.high, report.low)).joinToString(", ")
                Text(
                    text = details,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(spoken) }
                )
            }
        }
        if (report.hours.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            // Six hours in a row, each 56dp wide where there's room; when they don't fit even at their own width
            // (large text) they wrap into even rows of three or two, so every hour shows whole rather than cut off at
            // the card's edge.
            EvenRows(modifier = Modifier.fillMaxWidth(), minSlot = 56.dp, rowGap = 8.dp) {
                report.hours.forEach { hour ->
                    val time = hour.time.format(hourFormat)
                    Column(
                        modifier = Modifier
                            .padding(horizontal = 2.dp)
                            .semantics(mergeDescendants = true) {
                                contentDescription = "$time, ${degrees(hour.temperature)}, ${WeatherCodes.describe(hour.code)}"
                            },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(text = time, style = MaterialTheme.typography.labelMedium.wholeWords(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        Spacer(modifier = Modifier.height(4.dp))
                        Icon(
                            imageVector = weatherIcon(hour.code, hour.isDay),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = degrees(hour.temperature), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(text = "Weather data by Open-Meteo.com", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AnswerChips {
            AnswerChip(label = "Open Weather", icon = Symbols.AutoMirrored.Filled.OpenInNew, onClick = onOpenWeather)
            onChangeLocation?.let { AnswerChip(label = "Change Location", icon = Symbols.Filled.EditLocationAlt, onClick = it) }
        }
    }
}

/** Weather for "here" with no location set: offers setting a location or using the phone's approximate one. */
@Composable
fun WeatherLocationOneBox(
    modifier: Modifier = Modifier,
    onUseApproximateLocation: () -> Unit,
    onSetLocation: () -> Unit
) {
    AnswerCard(modifier) {
        AnswerHeader(icon = Symbols.Filled.WbSunny, label = "WEATHER", title = "Where Are You?", tone = AnswerTone.Tertiary)
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Set a location for the weather, or use your phone's approximate location.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        AnswerChips {
            AnswerChip(label = "Set Location", icon = Symbols.Filled.EditLocationAlt, emphasized = true, onClick = onSetLocation)
            AnswerChip(label = "Use Approximate Location", icon = Symbols.Filled.MyLocation, onClick = onUseApproximateLocation)
        }
    }
}

// -------------------------------------------------------------------------------------------------
// TRANSLATION
// -------------------------------------------------------------------------------------------------

/**
 * Text to translate, handed to Google Translate: the languages, the text, and the chip that opens it there (the app
 * when the phone has it, else the web page).
 */
@Composable
fun TranslationOneBox(
    answer: LiveAnswer.Translation,
    modifier: Modifier = Modifier,
    onOpenGoogleTranslate: () -> Unit
) {
    val locale = LocalConfiguration.current.locales[0]
    val sourceName = answer.source?.let { TranslationLanguages.displayName(it, locale) }
    val targetName = TranslationLanguages.displayName(answer.target, locale)
    AnswerCard(modifier) {
        AnswerHeader(
            icon = Symbols.Filled.Translate,
            label = "TRANSLATION",
            title = if (sourceName != null) "$sourceName → $targetName" else "To $targetName",
            tone = AnswerTone.Primary
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = answer.text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
        AnswerChips {
            AnswerChip(label = "Open in Google Translate", icon = Symbols.AutoMirrored.Filled.OpenInNew, emphasized = true, onClick = onOpenGoogleTranslate)
        }
    }
}

// -------------------------------------------------------------------------------------------------
// WIKIPEDIA
// -------------------------------------------------------------------------------------------------

/** A concise Wikipedia article summary with a chip to open the canonical Wikipedia article. */
@Composable
fun WikipediaOneBox(
    summary: WikipediaSummary,
    modifier: Modifier = Modifier,
    onOpenWikipedia: () -> Unit
) {
    AnswerCard(modifier) {
        AnswerHeader(
            icon = Symbols.AutoMirrored.Filled.Article,
            label = "WIKIPEDIA",
            title = summary.title,
            subtitle = summary.description,
            tone = AnswerTone.Primary
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = summary.extract,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis
        )
        AnswerChips {
            AnimatedCopyChip(textToCopy = summary.extract, clipLabel = summary.title)
            AnswerChip(
                label = "Open Wikipedia",
                icon = Symbols.AutoMirrored.Filled.OpenInNew,
                emphasized = true,
                onClick = onOpenWikipedia
            )
        }
    }
}

// -------------------------------------------------------------------------------------------------
// SCREEN TIME
// -------------------------------------------------------------------------------------------------

/**
 * Today's screen time and the five apps that took most of it, each with a bar against the busiest; without Usage
 * Access, what it needs and a way to allow it.
 */
@Composable
fun ScreenTimeOneBox(
    report: ScreenTimeReport?,
    modifier: Modifier = Modifier,
    onAllowUsageAccess: () -> Unit,
    onOpenDetails: (() -> Unit)?
) {
    AnswerCard(modifier) {
        if (report == null) {
            AnswerHeader(icon = Symbols.Filled.HourglassBottom, label = "SCREEN TIME", title = "See Your Screen Time", tone = AnswerTone.Secondary)
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Allow Usage Access to see today's screen time here. It's read on your phone and never leaves it.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            AnswerChips {
                AnswerChip(label = "Allow Usage Access", icon = Symbols.Filled.HourglassBottom, emphasized = true, onClick = onAllowUsageAccess)
            }
            return@AnswerCard
        }
        AnswerHeader(
            icon = Symbols.Filled.HourglassBottom,
            label = "SCREEN TIME · TODAY",
            title = ScreenTimeCalculator.formatDuration(report.totalMs),
            tone = AnswerTone.Secondary
        )
        val busiest = report.topApps.maxOfOrNull { it.durationMs }?.coerceAtLeast(1L) ?: 1L
        report.topApps.forEach { app ->
            Spacer(modifier = Modifier.height(12.dp))
            val duration = ScreenTimeCalculator.formatDuration(app.durationMs)
            Row(
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "${app.label}, $duration" },
                verticalAlignment = Alignment.CenterVertically
            ) {
                ScreenTimeAppIcon(app.packageName, app.label)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    // The time goes under the name when both don't fit on one line, so neither is cut off.
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        WholeWordText(
                            text = app.label,
                            style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text(text = duration, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, ExpressiveCornerTokens.ShapeFull)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((app.durationMs.toFloat() / busiest).coerceIn(0.02f, 1f))
                                .height(6.dp)
                                .background(MaterialTheme.colorScheme.secondary, ExpressiveCornerTokens.ShapeFull)
                        )
                    }
                }
            }
        }
        if (onOpenDetails != null) {
            AnswerChips {
                AnswerChip(label = "Open Wellbeing", icon = Symbols.AutoMirrored.Filled.OpenInNew, onClick = onOpenDetails)
            }
        }
    }
}

/** An app's themed icon in a circle, or its initial while there is none (or the app is gone). */
@Composable
private fun ScreenTimeAppIcon(packageName: String, label: String) {
    val locale = LocalConfiguration.current.locales[0]
    val icon = rememberAppIcon(packageName, iconPack = null, appLabel = label).themed
    val iconTint = MaterialTheme.colorScheme.onSurfaceVariant
    val colorFilter = remember(iconTint, icon?.isMonochrome) {
        if (icon?.isMonochrome == true) ColorFilter.tint(iconTint) else null
    }
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(ExpressiveCornerTokens.ShapeFull)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        val loaded = icon
        if (loaded != null) {
            Image(
                bitmap = loaded.bitmap,
                contentDescription = null,
                modifier = Modifier.size(if (loaded.isMonochrome) 24.dp else 36.dp),
                colorFilter = colorFilter
            )
        } else {
            Text(
                text = initialOf(label, locale),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = iconTint
            )
        }
    }
}

/**
 * [content]'s items side by side in slots as wide as the widest (and [minSlot] while all of them fit at that), spread
 * across the width like [Arrangement.SpaceBetween]. When they don't all fit they wrap into rows of an even count (six
 * as three and three, or as pairs), so the columns line up and no row is left with one stray item. Rows are [rowGap]
 * apart.
 */
@Composable
private fun EvenRows(modifier: Modifier = Modifier, minSlot: Dp, rowGap: Dp, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        if (measurables.isEmpty()) return@Layout layout(constraints.minWidth, 0) {}
        val widths = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val total = if (constraints.hasBoundedWidth) constraints.maxWidth else widths.sum()
        val roomy = minOf(minSlot.roundToPx(), total / measurables.size)
        val slot = maxOf(widths.max(), roomy).coerceIn(1, total.coerceAtLeast(1))
        val fits = (total / slot).coerceIn(1, measurables.size)
        val rows = (measurables.size + fits - 1) / fits
        val perRow = (measurables.size + rows - 1) / rows
        val placeables = measurables.map { it.measure(Constraints.fixedWidth(slot)) }.chunked(perRow)
        val gap = if (perRow > 1) (total - perRow * slot) / (perRow - 1) else 0
        val rowHeights = placeables.map { row -> row.maxOf { it.height } }
        val gapPx = rowGap.roundToPx()
        layout(total, rowHeights.sum() + gapPx * (rowHeights.size - 1)) {
            var y = 0
            placeables.forEachIndexed { r, row ->
                row.forEachIndexed { i, placeable -> placeable.placeRelative(i * (slot + gap), y) }
                y += rowHeights[r] + gapPx
            }
        }
    }
}

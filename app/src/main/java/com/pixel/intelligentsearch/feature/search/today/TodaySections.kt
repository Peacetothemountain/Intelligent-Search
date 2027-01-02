package com.pixel.intelligentsearch.feature.search.today

import android.app.Notification
import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Density
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.answers.HighLow
import com.pixel.intelligentsearch.core.answers.RainAhead
import com.pixel.intelligentsearch.core.answers.ScreenTimeReport
import com.pixel.intelligentsearch.core.answers.WeatherCodes
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.system.GoogleApps
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.system.openPendingOrApp
import com.pixel.intelligentsearch.feature.settings.Button
import com.pixel.intelligentsearch.feature.search.today.cards.grid.PartStatus
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.util.Durations
import com.pixel.intelligentsearch.core.util.initialOf
import com.pixel.intelligentsearch.feature.search.ownWellbeingIntent
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.runtime.mutableIntStateOf
import com.pixel.intelligentsearch.feature.search.today.cards.grid.EditIcons
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import kotlin.math.ceil
import kotlinx.coroutines.launch

/** A package on its way, read from a shipping notification: how far along it is (1 on the way, 2 out for delivery, 3 delivered) and what it said. */
@Immutable
internal data class TodayDelivery(val step: Int, val headline: String, val detail: String, val entry: IndexedNotification)

/** "Delivered" said of the past only: "will be delivered" and "could not be delivered" are taken out first. */
private val DELIVERED = Regex("\\bdelivered\\b", RegexOption.IGNORE_CASE)
/** A delivery that didn't happen, in the carriers' words: not delivered, attempted, unable to deliver, an exception, sent back. */
private val NOT_DELIVERED = Regex(
    "(?:\\bnot|n['’]t)\\s+(?:yet\\s+)?(?:been\\s+|be\\s+)?delivered\\b" +
        "|\\b(?:could\\s*not|couldn['’]t|unable\\s+to|cannot|can['’]t)\\s+(?:be\\s+)?deliver" +
        "|\\bdelivery\\s+(?:was\\s+)?(?:attempted|failed|unsuccessful|exception)\\b|\\battempted\\s+(?:to\\s+)?deliver" +
        "|\\b(?:failed|missed|unsuccessful)\\s+delivery\\b|\\bundeliverable\\b|\\breturn(?:ed|ing)?\\s+to\\s+(?:the\\s+)?sender\\b",
    RegexOption.IGNORE_CASE
)
private val TO_BE_DELIVERED = Regex("\\b(?:will|to|should)\\s+be\\s+delivered\\b", RegexOption.IGNORE_CASE)
private val OUT_FOR_DELIVERY = Regex("out for delivery|arriving today|arrives today|will arrive today|delivery today|be delivered today", RegexOption.IGNORE_CASE)
/** A package held up: still coming, but not when it said. Read after [OUT_FOR_DELIVERY], so "delayed, now arriving today" stays today. */
private val DELAYED = Regex("\\bdelayed\\b|\\brunning\\s+late\\b|\\bbehind\\s+schedule\\b|\\brescheduled\\b", RegexOption.IGNORE_CASE)
private val ON_THE_WAY = Regex("\\bshipped\\b|on (its|the) way|in transit|arriving (tomorrow|on)|has left|departed|be delivered", RegexOption.IGNORE_CASE)
/** Whole words only: "border" and "recorder" are not about an order. */
private val PACKAGE = Regex("\\b(?:packages?|parcels?|orders?|ordered|shipments?|delivery|deliveries)\\b", RegexOption.IGNORE_CASE)
/** A call is never package news. */
private val CALL_CATEGORIES = setOf(Notification.CATEGORY_CALL, Notification.CATEGORY_MISSED_CALL)
/**
 * What a text message has to say to be package news, since carriers and shops send theirs as texts too: it names the
 * parcel itself, gives a carrier's own step, or has an order's number. Someone writing "on the way home, I'll order
 * pizza" does none of them.
 */
private val PARCEL_IN_A_MESSAGE = Regex(
    "\\b(?:packages?|parcels?|shipments?|delivery|deliveries|shipped|delivered)\\b|in transit" +
        // A shop's own text names the order by its number.
        "|\\border\\s*(?:#|no\\.?|number)\\s*[a-z]*\\d",
    RegexOption.IGNORE_CASE
)
/** A shop's offer: "Free delivery today on orders over $15", "20% off", a deal, a coupon or promo code, a sale, "save". */
private val OFFER = Regex(
    "\\bfree\\s+(?:delivery|shipping)\\b|\\d\\s?%\\s*off\\b|[$€£]\\s?\\d+(?:[.,]\\d+)?\\s+off\\b" +
        "|\\b(?:deals?|coupons?|promo(?:tion)?s?|promo\\s+codes?|vouchers?|sales?|save|savings)\\b",
    RegexOption.IGNORE_CASE
)
/**
 * The reader's own parcel: "your order", "your Amazon.com package", "your delivery" (not the "next order" an offer is
 * for), or an order by its number.
 */
private val YOUR_PARCEL = Regex(
    "\\byour\\s+(?:(?!next\\b|first\\b)[\\w.]+\\s+){0,2}?(?:orders?|packages?|parcels?|shipments?|deliver(?:y|ies))\\b" +
        "|\\border\\s*(?:#|no\\b\\.?|number\\b)\\s*[a-z]*\\d",
    RegexOption.IGNORE_CASE
)
/** A step a carrier reports, done or coming: shipped, in transit, arriving, out for delivery, delivered, delayed. */
private val CARRIER_STEP = Regex(
    "\\bshipped\\b|\\bout for delivery\\b|\\bin transit\\b|\\bon (?:its|the) way\\b|\\barriv(?:ing|es)\\b|\\bdelivered\\b" +
        "|\\bdelayed\\b|\\brunning\\s+late\\b|\\brescheduled\\b|\\bhas left\\b|\\bdeparted\\b",
    RegexOption.IGNORE_CASE
)
/** A parcel named as a thing, not "order" as in "Order now". */
private val PARCEL_NOUN = Regex(
    "\\b(?:packages?|parcels?|shipments?|orders)\\b|\\b(?:the|this|an?)\\s+order\\b" +
        "|\\border\\s*(?:#|(?:no|number|update|status|details|confirmed|has|have|is|was|will)\\b)",
    RegexOption.IGNORE_CASE
)
/** A shop's headline that starts with the step, the item after it: "Shipped: Garage Sale Signs", "Arriving today: ...". */
private val STEP_HEADLINE = Regex(
    "^\\s*(?:(?:shipped|delivered|out for delivery|in transit|delayed|delivery attempted)|arriv(?:ing|es)(?:\\s+[\\w,]+){1,3})\\s*[:–—]",
    RegexOption.IGNORE_CASE
)

/**
 * Whether [entry] is news of a parcel rather than a shop's offer. A headline that starts with a carrier's step is. An
 * offer, in its words or posted as a promotion, must name the reader's own parcel and a step ("Your order has shipped!
 * 10% off your next one"); a text message must name the parcel or a carrier's step ([PARCEL_IN_A_MESSAGE]); anything
 * else must name the reader's parcel, or a carrier's step for a parcel ("Dinner, delivered. Order now" names neither).
 */
private fun isParcelNews(entry: IndexedNotification, text: String): Boolean {
    if (STEP_HEADLINE.containsMatchIn(entry.title) || STEP_HEADLINE.containsMatchIn(entry.newest)) return true
    val yours = YOUR_PARCEL.containsMatchIn(text)
    val step = CARRIER_STEP.containsMatchIn(text) || NOT_DELIVERED.containsMatchIn(text)
    return when {
        entry.category == Notification.CATEGORY_PROMO || OFFER.containsMatchIn(text) -> yours && step
        entry.category == Notification.CATEGORY_MESSAGE -> PARCEL_IN_A_MESSAGE.containsMatchIn(text)
        // A carrier's own words need nothing more: "Delivery attempted today", "Out for delivery today". (Not the
        // looser "delivery today", which an offer says too.)
        else -> yours || NOT_DELIVERED.containsMatchIn(text) || CARRIER_OUT_FOR_DELIVERY.containsMatchIn(text) ||
            step && PARCEL_NOUN.containsMatchIn(text)
    }
}

private val CARRIER_OUT_FOR_DELIVERY = Regex("\\bout for delivery\\b", RegexOption.IGNORE_CASE)

/**
 * The newest package news among the notifications from the last two days, if any: delivered, out for delivery,
 * delayed, or on its way. Only notifications that speak of a package, order or delivery count, none from a call, and
 * only news of a parcel, not a shop's offer ([isParcelNews]); one that isn't is passed over for the older ones. When
 * the newest says it couldn't be delivered (in any of [NOT_DELIVERED]'s words), no step says that, so there is no tile
 * rather than an older, happier one.
 * Its "today" is the day it was posted in [zone]: out for delivery on an earlier day, with no news since, says nothing
 * true about today, so there is no tile either. A conversation is read by its newest message alone: an older one in the
 * same thread (yesterday's attempt, last week's delivery, a chat's earlier words) is not news about this package.
 */
internal fun deliveryFrom(entries: List<IndexedNotification>, now: Long, zone: ZoneId): TodayDelivery? {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    for (entry in entries.filter { now - it.postedAt in 0..DELIVERY_WINDOW_MS && it.category !in CALL_CATEGORIES }.sortedByDescending { it.postedAt }) {
        val text = "${entry.title} ${entry.newest}"
        if (!PACKAGE.containsMatchIn(text)) continue
        if (!isParcelNews(entry, text)) continue
        if (NOT_DELIVERED.containsMatchIn(text)) return null
        return when {
            DELIVERED.containsMatchIn(TO_BE_DELIVERED.replace(text, "")) -> TodayDelivery(3, "Delivered", entry.appLabel, entry)
            OUT_FOR_DELIVERY.containsMatchIn(text) ->
                if (Instant.ofEpochMilli(entry.postedAt).atZone(zone).toLocalDate() == today) {
                    TodayDelivery(2, "Arriving today", "Out for delivery", entry)
                } else null
            DELAYED.containsMatchIn(text) -> TodayDelivery(1, "Delayed", entry.appLabel, entry)
            ON_THE_WAY.containsMatchIn(text) -> TodayDelivery(1, "On the way", entry.appLabel, entry)
            else -> continue
        }
    }
    return null
}

private const val DELIVERY_WINDOW_MS = 48 * 3_600_000L

/** A package's tile: where it is, and its steps from shipped to here with the current one pulsing. Tap opens its notification. */
@Composable
internal fun DeliveryTile(delivery: TodayDelivery, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val animate by rememberAnimationsEnabled()
    val wantsPulse = animate && delivery.step < 3
    var onScreen by remember { mutableStateOf(false) }
    val containerSize = LocalWindowInfo.current.containerSize
    // Read only where the dot is drawn, so the pulse redraws the dots and never rebuilds the tile.
    val pulse: LoopReader? = if (wantsPulse && onScreen) rememberLoop(1_800) else null
    Column(
        modifier
            .then(
                if (wantsPulse) {
                    Modifier.onGloballyPositioned {
                        val visible = it.isInViewport(containerSize)
                        if (onScreen != visible) onScreen = visible
                    }
                } else Modifier
            )
            .heightIn(min = 108.dp)
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .bouncyClickable(shape = CardShape) { openPendingOrApp(context, delivery.entry.contentIntent, delivery.entry.packageName, userHandle = delivery.entry.userHandle) }
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        TileLabel(Symbols.Filled.LocalShipping, "Package")
        Text(delivery.headline, style = MaterialTheme.typography.titleLarge, color = scheme.onSurface, modifier = Modifier.padding(top = 4.dp))
        Text(delivery.detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.weight(1f, fill = false).height(10.dp))
        val on = scheme.primary
        val off = scheme.surfaceContainerHighest
        // One dot per label below it: Shipped (step 1), Today (2), Here (3).
        val current = delivery.step - 1
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(14.dp)
                .drawWithCache {
                    val r = 5.dp.toPx()
                    val y = size.height / 2f
                    val span = (size.width - 2f * r) / 2f
                    val p0 = Offset(r, y)
                    val p1 = Offset(r + span, y)
                    val p2 = Offset(r + 2f * span, y)
                    val lineWidth = 3.dp.toPx()
                    val pulseSpan = 9.dp.toPx()
                    val line0Color = if (0 < current) on else off
                    val line1Color = if (1 < current) on else off
                    val dot0Color = if (0 <= current) on else off
                    val dot1Color = if (1 <= current) on else off
                    val dot2Color = if (2 <= current) on else off
                    val activeCenter = when (current) {
                        0 -> p0
                        1 -> p1
                        2 -> p2
                        else -> null
                    }
                    onDrawBehind {
                        val beat = if (pulse != null) pulse() else 0f
                        drawLine(line0Color, p0, p1, strokeWidth = lineWidth)
                        drawLine(line1Color, p1, p2, strokeWidth = lineWidth)
                        if (activeCenter != null && beat > 0f) {
                            drawCircle(
                                color = on,
                                radius = r + pulseSpan * beat,
                                center = activeCenter,
                                alpha = 0.5f * (1f - beat)
                            )
                        }
                        drawCircle(dot0Color, r, p0)
                        drawCircle(dot1Color, r, p1)
                        drawCircle(dot2Color, r, p2)
                    }
                }
        )
        // The headline already names the step; read here, the three names would sound like three steps done.
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).clearAndSetSemantics {}) {
            Text("Shipped", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterStart))
            Text("Today", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, modifier = Modifier.align(Alignment.Center))
            Text("Here", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterEnd))
        }
    }
}

/**
 * The notifications worth catching up on: missed calls, messages and emails from the last 12 hours, newest first. All
 * of them, so the count is the real one; the card shows the first [CATCH_UP_ROWS].
 */
internal fun catchUpFrom(entries: List<IndexedNotification>, now: Long): List<IndexedNotification> = entries
    .filter { it.category in CATCH_UP_CATEGORIES && now - it.postedAt in 0..CATCH_UP_WINDOW_MS && it.title.isNotBlank() }
    .sortedByDescending { it.postedAt }
    .distinctBy { it.packageName to it.title }

/**
 * The one line of [entry] a Catch Up row has room for: the first line of a conversation's newest message, or of an
 * email or call, its subject. All of it on one line would show only the first.
 */
private fun previewLine(entry: IndexedNotification): String? =
    entry.newest.lineSequence().firstOrNull { it.isNotBlank() }?.trim()

/**
 * [title]'s initial when it starts with a name, a letter or an emoji, else null: an unsaved number ("(650) 555-1234",
 * "+1 650...") has no initial, and its circle shows a person as the phone's own apps do.
 */
private fun nameInitial(title: String, locale: java.util.Locale): String? {
    val initial = initialOf(title, locale).ifEmpty { return null }
    val first = initial.codePointAt(0)
    return initial.takeIf { Character.isLetter(first) || Character.getType(first) == Character.OTHER_SYMBOL.toInt() }
}

private val CATCH_UP_CATEGORIES = setOf(Notification.CATEGORY_MISSED_CALL, Notification.CATEGORY_MESSAGE, Notification.CATEGORY_EMAIL)
private const val CATCH_UP_WINDOW_MS = 12 * 3_600_000L
private const val CATCH_UP_ROWS = 3

private val ZERO_LOOP = LoopReader { 0f }

/** A slow full turn every 14 seconds while [on] and animations are on, read as a rotation in degrees. */
@Composable
internal fun rememberSlowTurn(on: Boolean): LoopReader {
    val animate by rememberAnimationsEnabled()
    if (!on || !animate) return ZERO_LOOP
    val turn = rememberLoop(14_000, LinearEasing)
    return remember(turn) { LoopReader { 360f * turn() } }
}

/** The weather's icon for a WMO [code], by day or night. */
internal fun weatherIcon(code: Int, isDay: Boolean): ImageVector = when (WeatherCodes.kind(code)) {
    WeatherCodes.Kind.CLEAR -> if (isDay) Symbols.Filled.WbSunny else Symbols.Filled.NightsStay
    WeatherCodes.Kind.PARTLY_CLOUDY -> if (isDay) Symbols.Filled.WbCloudy else Symbols.Filled.NightsStay
    WeatherCodes.Kind.CLOUDY, WeatherCodes.Kind.FOG -> Symbols.Filled.Cloud
    WeatherCodes.Kind.DRIZZLE, WeatherCodes.Kind.RAIN, WeatherCodes.Kind.SHOWERS, WeatherCodes.Kind.FREEZING_RAIN -> Symbols.Filled.Umbrella
    WeatherCodes.Kind.SNOW -> Symbols.Filled.AcUnit
    WeatherCodes.Kind.THUNDERSTORM -> Symbols.Filled.Thunderstorm
}

/** The weather app, else a web search for the weather. */
internal fun openWeather(context: Context) {
    val app = GoogleApps.weatherIntent(context)
    if (app == null || !launchSafeIntent(context, app)) {
        launchSafeIntent(context, Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, "weather"))
    }
}

/** A plain card on the container color. */
@Composable
private fun Card(modifier: Modifier = Modifier, padding: Int = 14, content: @Composable () -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(padding.dp)
    ) { content() }
}

/**
 * Grows from 0 to 1 once [start] is true, after [delayMs] (at once with animations off). Read as the part is drawn or
 * laid out, so drawing in redraws it and never rebuilds the card around it.
 */
@Composable
private fun rememberDrawIn(
    delayMs: Int = 200,
    durationMs: Int = 1000,
    start: Boolean = true,
    easing: Easing = CubicBezierEasing(0.3f, 0f, 0.1f, 1f)
): () -> Float {
    val animate by rememberAnimationsEnabled()
    val shown = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(start, animate) {
        when {
            !animate -> shown.snapTo(1f)
            start -> shown.animateTo(1f, tween(durationMs, delayMillis = delayMs, easing = easing))
        }
    }
    return remember(shown) { { shown.value } }
}

/** [fillMaxWidth] at a [fraction] read as the layout is measured, so a bar drawing in measures itself again and nothing else. */
internal fun Modifier.fillWidth(fraction: () -> Float): Modifier = layout { measurable, constraints ->
    val inner = if (constraints.hasBoundedWidth) {
        val width = (constraints.maxWidth * fraction()).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        constraints.copy(minWidth = width, maxWidth = width)
    } else constraints
    val placeable = measurable.measure(inner)
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** How many hours each rain bar in [WeatherAhead] starts behind its hour's dot. */
private const val RAIN_LAG = 1.5f

/** An overshooting ease for things that pop in: past full size a little, then back. */
private fun popIn(t: Float): Float {
    if (t <= 0f) return 0f
    if (t >= 1f) return 1f
    val c = 1.9f
    val u = t - 1f
    return 1f + (c + 1f) * u * u * u + c * u * u
}

/**
 * Computes the adaptive label stride so forecast hour and temperature labels never collide on narrow cards or dense
 * multi-hour forecasts.
 */
internal fun weatherLabelStride(hourCount: Int, availableWidthPx: Float, minLabelSpacingPx: Float): Int {
    if (hourCount <= 1 || availableWidthPx <= 0f || minLabelSpacingPx <= 0f) return 1
    val maxLabels = ((availableWidthPx / minLabelSpacingPx).toInt() + 1).coerceAtLeast(2)
    if (hourCount <= maxLabels) return 1
    return ceil((hourCount - 1).toFloat() / (maxLabels - 1)).toInt().coerceAtLeast(1)
}

/** Finds the closest hour index along [WeatherAhead]'s horizontal chart span ([left]..[right]) for [touchX]. */
internal fun nearestWeatherHourIndex(touchX: Float, left: Float, right: Float, hourCount: Int): Int {
    if (hourCount <= 0) return -1
    if (hourCount == 1) return 0
    val span = (right - left).coerceAtLeast(1f)
    val frac = ((touchX - left) / span).coerceIn(0f, 1f)
    return (frac * (hourCount - 1)).roundToInt().coerceIn(0, hourCount - 1)
}

/** Explicit offline/error fallback card for Weather with a direct Retry action. */
@Composable
internal fun WeatherRetryCard(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(14.dp)
    ) {
        CardLabel(Symbols.Outlined.ErrorOutline, "Weather ahead", detail = "Unavailable")
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Couldn't load the forecast. Check your connection or location.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = onRetry) {
                Icon(Symbols.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Retry")
            }
        }
    }
}

/**
 * The next hours' temperatures as an interactive smooth curve: adapts label spacing so labels never collide,
 * supports touch-scrubbing to inspect any forecast hour, and opens Weather on tap.
 */
@Composable
internal fun WeatherAhead(report: WeatherReport) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val is24 = rememberIs24HourFormat()
    val overlayLock = LocalOverlayGestureLock.current
    var seen by remember { mutableStateOf(false) }
    var onScreen by remember { mutableStateOf(false) }
    val drawIn = rememberDrawIn(delayMs = 250, durationMs = 1300, start = seen)
    val fillIn = rememberDrawIn(delayMs = 700, durationMs = 800, start = seen, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f))
    val drawn by remember(drawIn) { derivedStateOf { drawIn() >= 1f } }
    val animate by rememberAnimationsEnabled()
    val containerSize = LocalWindowInfo.current.containerSize
    val wave: LoopReader? = if (animate && drawn && onScreen) rememberLoop(5_000, LinearEasing) else null
    val waveIn = rememberDrawIn(delayMs = 0, durationMs = 1200, start = drawn)
    val measurer = rememberTextMeasurer()
    val dark = scheme.surface.luminance() < 0.5f
    val warm = if (dark) Color(0xFFF2B872) else Color(0xFFB5651D)
    val rain = if (dark) Color(0xFF7FB0F0) else Color(0xFF3A6FB8)
    val labelStyle = MaterialTheme.typography.labelMedium.copy(color = scheme.onSurface)
    val hourStyle = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurfaceVariant)
    val hours = report.hours
    var scrubbedIndex by remember(hours) { mutableIntStateOf(-1) }
    val zone = java.time.ZoneId.systemDefault()
    val firstHourFmt = remember(is24, locale) { DateTimeFormatter.ofPattern(if (is24) "HH" else "h a", locale) }
    val nextHourFmt = remember(is24, locale) { if (is24) firstHourFmt else DateTimeFormatter.ofPattern("h", locale) }
    val spokenHourFmt = remember(is24, locale) { DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h a", locale) }
    val temps = remember(hours) { hours.map { it.temperature } }
    val lo = (temps.minOrNull() ?: 0.0) - 2
    val hi = (temps.maxOrNull() ?: 0.0) + 2
    val labels = remember(hours, zone, firstHourFmt, nextHourFmt) {
        hours.mapIndexed { i, h ->
            h.time.withZoneSameInstant(zone).format(if (i == 0) firstHourFmt else nextHourFmt)
        }
    }
    val tempTexts = remember(temps, labelStyle, measurer) { temps.map { measurer.measure("${it.roundToInt()}°", labelStyle) } }
    val hourTexts = remember(labels, hourStyle, measurer) { labels.map { measurer.measure(it, hourStyle) } }
    val maxLabelWidthPx = remember(tempTexts, hourTexts) {
        maxOf(
            tempTexts.maxOfOrNull { it.size.width } ?: 0,
            hourTexts.maxOfOrNull { it.size.width } ?: 0
        ).toFloat()
    }
    val scrubbedHour = hours.getOrNull(scrubbedIndex)

    StretchColumn(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .bouncyClickable(shape = CardShape) { openWeather(context) }
            .onFirstSeen { seen = true }
            .then(
                if (animate) {
                    Modifier.onGloballyPositioned {
                        val visible = it.isInViewport(containerSize)
                        if (onScreen != visible) onScreen = visible
                    }
                } else Modifier
            )
            .padding(14.dp)
    ) {
        val wet = RainAhead.hour(hours)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (scrubbedHour != null) {
                val atTime = scrubbedHour.time.withZoneSameInstant(zone).format(spokenHourFmt)
                val desc = WeatherCodes.describe(scrubbedHour.code)
                val precip = scrubbedHour.precipitation?.takeIf { it > 0 }?.let { pct ->
                    val kind = if (WeatherCodes.kind(scrubbedHour.code) == WeatherCodes.Kind.SNOW) "snow" else "rain"
                    " · $pct% $kind"
                }.orEmpty()
                CardLabel(
                    weatherIcon(scrubbedHour.code, scrubbedHour.isDay),
                    "$atTime · ${scrubbedHour.temperature.roundToInt()}°",
                    detail = "$desc$precip"
                )
            } else if (wet != null) {
                CardLabel(
                    weatherIcon(report.code, report.isDay),
                    "Weather ahead",
                    detail = RainAhead.words(RainAhead.isSnow(wet), wet.time.withZoneSameInstant(zone), is24, locale)
                )
            } else {
                CardLabel(
                    weatherIcon(report.code, report.isDay),
                    "Weather ahead",
                    detail = HighLow.drawn(report.high, report.low),
                    spokenDetail = HighLow.spoken(report.high, report.low)
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 118.dp)
                .padding(top = 6.dp)
                .pointerInput(overlayLock) {
                    if (overlayLock == null) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        overlayLock.acquireScrubber()
                        try {
                            do {
                                val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            } while (ev.changes.any { it.pressed })
                        } finally {
                            overlayLock.releaseScrubber()
                        }
                    }
                }
                .pointerInput(hours) {
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            val pad = 16.dp.toPx()
                            scrubbedIndex = nearestWeatherHourIndex(start.x, pad, (size.width - pad).coerceAtLeast(pad + 1f), hours.size)
                        },
                        onDragEnd = { scrubbedIndex = -1 },
                        onDragCancel = { scrubbedIndex = -1 },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val pad = 16.dp.toPx()
                            scrubbedIndex = nearestWeatherHourIndex(change.position.x, pad, (size.width - pad).coerceAtLeast(pad + 1f), hours.size)
                        }
                    )
                }
                .semantics {
                    val place = report.placeName.takeIf { it.isNotBlank() }?.let { "$it. " }.orEmpty()
                    contentDescription = place + hours.joinToString { hour ->
                        val time = hour.time.withZoneSameInstant(zone).format(spokenHourFmt)
                        val chance = hour.precipitation?.takeIf { it > 0 }?.let { percent ->
                            val kind = if (WeatherCodes.kind(hour.code) == WeatherCodes.Kind.SNOW) "snow" else "rain"
                            ", $percent% chance of $kind"
                        }.orEmpty()
                        "$time ${hour.temperature.roundToInt()}°$chance"
                    }
                }
                .drawWithCache {
                    val left = 16.dp.toPx()
                    val right = size.width - 16.dp.toPx()
                    val top = 26.dp.toPx()
                    val bottom = size.height - 52.dp.toPx()
                    val step = if (hours.size > 1) (right - left) / (hours.size - 1) else 0f
                    val lift = 3.dp.toPx()
                    val minSpacingPx = maxOf(maxLabelWidthPx + 10.dp.toPx(), 36.dp.toPx())
                    val stride = weatherLabelStride(hours.size, (right - left).coerceAtLeast(0f), minSpacingPx)
                    val xs = FloatArray(temps.size) { left + it * step }
                    val ys = FloatArray(temps.size)
                    val line = Path()
                    val area = Path()
                    val fill = Brush.verticalGradient(listOf(warm.copy(alpha = 0.32f), Color.Transparent), startY = top, endY = bottom + 12.dp.toPx())
                    val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
                    val guideColor = scheme.primary.copy(alpha = 0.35f)
                    val rainFill = rain.copy(alpha = 0.75f)
                    val warmHalo = warm.copy(alpha = 0.25f)
                    val rainHalfWidth = 5.dp.toPx()
                    val rainBarWidth = 10.dp.toPx()
                    val rainCorner = CornerRadius(3.dp.toPx())
                    val rainTop = bottom + 10.dp.toPx()
                    val rainBottom = size.height - 18.dp.toPx()
                    val guideStroke = 1.5.dp.toPx()
                    val guideTop = top - 6.dp.toPx()
                    val activeHaloR = 10.dp.toPx()
                    val activeOuterR = 5.2.dp.toPx()
                    val activeInnerR = 2.5.dp.toPx()
                    val dotOuterR = 3.6.dp.toPx()
                    val dotInnerR = 2.dp.toPx()
                    val tempGap = 8.dp.toPx()
                    val areaBottom = bottom + 12.dp.toPx()
                    onDrawBehind {
                        val shown = drawIn()
                        val filled = fillIn()
                        val activeIdx = scrubbedIndex
                        val phase = if (wave != null && activeIdx < 0) wave() * (2 * Math.PI).toFloat() else 0f
                        val swell = if (wave != null && activeIdx < 0) waveIn() else 0f
                        for (i in temps.indices) {
                            val float = if (wave != null && activeIdx < 0) kotlin.math.sin(phase + i * 0.8f) * lift * swell else 0f
                            ys[i] = bottom - ((temps[i] - lo) / (hi - lo)).toFloat() * (bottom - top) + float
                        }
                        val last = xs.size - 1
                        if (last >= 0) {
                            line.rewind()
                            line.moveTo(xs[0], ys[0])
                            for (i in 0 until last) {
                                val i0 = maxOf(0, i - 1)
                                val i3 = minOf(last, i + 2)
                                line.cubicTo(
                                    xs[i] + (xs[i + 1] - xs[i0]) / 6f, ys[i] + (ys[i + 1] - ys[i0]) / 6f,
                                    xs[i + 1] - (xs[i3] - xs[i]) / 6f, ys[i + 1] - (ys[i3] - ys[i]) / 6f,
                                    xs[i + 1], ys[i + 1]
                                )
                            }
                            area.rewind()
                            area.addPath(line)
                            area.lineTo(xs[last], areaBottom)
                            area.lineTo(xs[0], areaBottom)
                            area.close()
                            drawPath(area, fill, alpha = filled)
                            clipRect(right = size.width * shown) {
                                drawPath(line, warm, style = stroke)
                            }
                        }
                        for (i in hours.indices) {
                            val chance = hours[i].precipitation ?: continue
                            if (chance <= 0) continue
                            val grow = popIn((shown * (xs.size + RAIN_LAG) - i - RAIN_LAG).coerceIn(0f, 1f))
                            val h = (rainBottom - rainTop) * chance / 100f * grow
                            drawRoundRect(
                                rainFill,
                                topLeft = Offset(xs[i] - rainHalfWidth, rainBottom - h),
                                size = Size(rainBarWidth, h),
                                cornerRadius = rainCorner
                            )
                        }
                        if (activeIdx in xs.indices) {
                            val sx = xs[activeIdx]
                            drawLine(guideColor, Offset(sx, guideTop), Offset(sx, rainBottom), strokeWidth = guideStroke)
                        }
                        var lastDrawnLabelX = Float.NEGATIVE_INFINITY
                        for (i in xs.indices) {
                            val visible = ((shown * xs.size) - i).coerceIn(0f, 1f)
                            if (visible <= 0f) continue
                            val p = Offset(xs[i], ys[i])
                            val pop = popIn(visible)
                            val isActive = i == activeIdx
                            if (isActive) {
                                drawCircle(warmHalo, activeHaloR, p)
                                drawCircle(warm, activeOuterR, p)
                                drawCircle(scheme.surfaceContainer, activeInnerR, p)
                            } else {
                                drawCircle(warm, dotOuterR * pop, p)
                                drawCircle(scheme.surfaceContainer, dotInnerR * pop, p)
                            }
                            val wantsLabel = isActive || (i % stride == 0 && (i == 0 || xs[i] - lastDrawnLabelX >= minSpacingPx))
                            val fitsNearActive = activeIdx < 0 || isActive || kotlin.math.abs(xs[i] - xs[activeIdx]) >= minSpacingPx
                            if (wantsLabel && fitsNearActive) {
                                lastDrawnLabelX = xs[i]
                                val temp = tempTexts[i]
                                val tx = (p.x - temp.size.width / 2f).coerceIn(0f, (size.width - temp.size.width).coerceAtLeast(0f))
                                drawText(temp, topLeft = Offset(tx, (p.y - tempGap - temp.size.height).coerceAtLeast(0f)), alpha = visible)
                                val hour = hourTexts[i]
                                val hx = (p.x - hour.size.width / 2f).coerceIn(0f, (size.width - hour.size.width).coerceAtLeast(0f))
                                drawText(hour, topLeft = Offset(hx, size.height - hour.size.height), alpha = visible)
                            }
                        }
                    }
                }
        )
    }
}


/**
 * A card's parts one under another, the last one taking any height the card was given beyond its content's own, so a
 * card made taller shows a taller picture rather than an empty band under it.
 */
@Composable
private fun StretchColumn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val loose = Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)
        val heads = measurables.dropLast(1).map { it.measure(loose) }
        val used = heads.sumOf { it.height }
        val last = measurables.lastOrNull()?.measure(loose.copy(minHeight = (constraints.minHeight - used).coerceAtLeast(0)))
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else maxOf(heads.maxOfOrNull { it.width } ?: 0, last?.width ?: 0, constraints.minWidth)
        layout(width, (used + (last?.height ?: 0)).coerceIn(constraints.minHeight, constraints.maxHeight)) {
            var y = 0
            for (head in heads) {
                head.place(0, y)
                y += head.height
            }
            last?.place(0, y)
        }
    }
}

/** Missed calls, unread messages and emails, each opening where it came from, with inline Show all / Show less expansion. */
@Composable
internal fun CatchUp(entries: List<IndexedNotification>, now: Long) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    var expanded by rememberSaveable { mutableStateOf(false) }
    val canExpand = entries.size > CATCH_UP_ROWS
    val rows = if (expanded || !canExpand) entries else entries.take(CATCH_UP_ROWS)
    Column {
        Card(modifier = Modifier.animateContentSize(), padding = 6) {
            CardLabel(Symbols.Filled.Forum, "Catch up", detail = "${entries.size} new", modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp))
            rows.forEachIndexed { i, entry ->
                androidx.compose.runtime.key(entry.key) {
                val icon = when (entry.category) {
                    Notification.CATEGORY_MISSED_CALL -> Symbols.Filled.Call
                    Notification.CATEGORY_EMAIL -> Symbols.Filled.Email
                    else -> Symbols.AutoMirrored.Filled.Message
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .bouncyClickable(shape = RoundedCornerShape(18.dp)) { openPendingOrApp(context, entry.contentIntent, entry.packageName, userHandle = entry.userHandle) }
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(40.dp).background(scheme.secondaryContainer, CircleShape).clearAndSetSemantics {},
                        contentAlignment = Alignment.Center
                    ) {
                        val initial = nameInitial(entry.title, locale)
                        if (initial != null) {
                            Text(initial, style = MaterialTheme.typography.titleMedium, color = scheme.onSecondaryContainer)
                        } else {
                            Icon(Symbols.Filled.Person, null, tint = scheme.onSecondaryContainer, modifier = Modifier.size(22.dp))
                        }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(entry.title, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        DetailLine(previewLine(entry), Durations.ago(now - entry.postedAt))
                    }
                    Box(
                        Modifier.size(40.dp).background(scheme.primaryContainer, CircleShape).clearAndSetSemantics {},
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
                    }
                }
                if (!entry.isDismissed && (entry.replyAction != null || entry.triageActions.isNotEmpty())) {
                    com.pixel.intelligentsearch.feature.search.NotificationInlineTriageRow(
                        entry = entry,
                        allowDismiss = false,
                        modifier = Modifier.padding(start = 60.dp, end = 8.dp, bottom = 8.dp)
                    )
                }
                if (i < rows.lastIndex) {
                    Box(Modifier.fillMaxWidth().padding(start = 60.dp, end = 8.dp).height(1.dp).background(scheme.outlineVariant.copy(alpha = 0.5f)))
                }
                }
            }
            if (canExpand) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .bouncyClickable(shape = RoundedCornerShape(14.dp)) { expanded = !expanded }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        if (expanded) "Show less" else "Show all ${entries.size}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = scheme.primary
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        if (expanded) Symbols.Filled.ExpandLess else Symbols.Filled.ExpandMore,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * A quick control's shape: an oval, 1.8 times as wide as it is tall (Android 17's Quick Settings tile's proportions,
 * measured on a Pixel 11 at 130 by 72 dp), its ends fully round when off and tightened to [CONTROL_ACTIVE_CORNER]
 * when on (Android 17/18 Quick Settings shape morph).
 */
internal val ControlShape = RoundedCornerShape(percent = 50)
internal const val CONTROL_ASPECT = 1.8f
private val CONTROL_ACTIVE_CORNER = 13.dp
private val CONTROL_COLOR_SPRING = spring<Color>(dampingRatio = 1f, stiffness = 1200f)
private val CONTROL_CORNER_SPRING = spring<Float>(dampingRatio = 0.72f, stiffness = 520f)

private data class QuickControlCornerSize(val pillFraction: Float) : CornerSize {
    override fun toPx(shapeSize: Size, density: Density): Float {
        val halfMin = minOf(shapeSize.width, shapeSize.height) / 2f
        val activePx = with(density) { CONTROL_ACTIVE_CORNER.toPx() }.coerceAtMost(halfMin)
        val raw = if (pillFraction >= 0f) {
            activePx + (halfMin - activePx) * pillFraction
        } else {
            activePx * (1f + pillFraction)
        }
        return raw.coerceIn(0f, halfMin)
    }
}

/**
 * A quick control, shaped as Android's own Quick Settings tiles are, on or off; [state] is null for one the app can't
 * read, which then claims neither on nor off. A single tap toggles or opens its quick panel; when [onLongClick] is
 * supplied, holding the tile claims the press from [com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverGrid]
 * and opens that control's settings menu instead of entering card edit mode.
 */
@Composable
internal fun ControlTile(
    label: String,
    icon: ImageVector,
    state: Boolean?,
    opens: Boolean,
    modifier: Modifier,
    animatedIcon: AnimatedQsIcon? = null,
    stateLoaded: Boolean = true,
    bounceState: QuickControlBounceState? = null,
    previousBounce: QuickControlBounceState? = null,
    nextBounce: QuickControlBounceState? = null,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val on = state == true
    val scheme = MaterialTheme.colorScheme
    val animate = rememberAnimationsEnabled().value && !com.pixel.intelligentsearch.core.util.isRobolectricTest
    var wasStateLoaded by remember { mutableStateOf(stateLoaded) }
    SideEffect {
        if (stateLoaded && !wasStateLoaded) wasStateLoaded = true
    }
    val allowStateAnim = animate && wasStateLoaded
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scope = rememberCoroutineScope()
    var replayTick by remember { mutableIntStateOf(0) }

    val targetBg = if (on) scheme.primary else scheme.surfaceContainerHigh
    val targetInk = if (on) scheme.onPrimary else scheme.onSurface
    val animatedBg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = if (allowStateAnim) CONTROL_COLOR_SPRING else snap(),
        label = "quickControlBg"
    )
    val animatedInk by animateColorAsState(
        targetValue = targetInk,
        animationSpec = if (allowStateAnim) CONTROL_COLOR_SPRING else snap(),
        label = "quickControlInk"
    )
    val targetPillFraction = when {
        on && pressed -> -0.24f
        on -> 0f
        pressed -> 0.40f
        else -> 1f
    }
    val pillFraction by animateFloatAsState(
        targetValue = targetPillFraction,
        animationSpec = if (animate && (wasStateLoaded || pressed)) CONTROL_CORNER_SPRING else snap(),
        label = "quickControlCorner"
    )
    val tileShape = RoundedCornerShape(QuickControlCornerSize(pillFraction))
    val suppressor = com.pixel.intelligentsearch.feature.search.today.cards.grid.LocalCardLongPressSuppressor.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // The button TalkBack lands on says its name and what a tap does: a switch the app flips says it is a switch
        // and whether it is on; one that [opens] Android's panel or page for it is a button that says so, with whether
        // it is on where the app can read it. The label under it is the same name, so it isn't a second stop.
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(CONTROL_ASPECT)
                .then(
                    if (bounceState != null) {
                        Modifier.quickControlBounceable(
                            current = bounceState,
                            previous = previousBounce,
                            next = nextBounce,
                            interactionSource = interactionSource
                        )
                    } else Modifier
                )
                .clip(tileShape)
                .background(animatedBg)
                .then(
                    if (onLongClick != null && suppressor != null) {
                        Modifier.pointerInput(suppressor) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                suppressor.acquire()
                                try {
                                    do {
                                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    } while (event.changes.any { it.pressed })
                                } finally {
                                    suppressor.release()
                                }
                            }
                        }
                    } else Modifier
                )
                .bouncyClickable(
                    shape = tileShape,
                    interactionSource = interactionSource,
                    role = if (state != null && !opens) Role.Switch else Role.Button,
                    onClickLabel = if (opens) "Open $label" else null,
                    onLongClickLabel = onLongClickLabel,
                    onLongClick = onLongClick,
                    onClick = {
                        if (animate) {
                            bounceState?.let { scope.launch { it.animateIconBounce() } }
                            if (animatedIcon?.defaultToOnGlyph == true) replayTick++
                        }
                        onClick()
                    }
                )
                .semantics {
                    contentDescription = label
                    if (state != null) {
                        if (opens) stateDescription = if (on) "On" else "Off" else toggleableState = ToggleableState(on)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (animatedIcon != null) {
                AnimatedQsControlIcon(
                    icon = animatedIcon,
                    isOn = on,
                    stateLoaded = stateLoaded,
                    tint = animatedInk,
                    animate = animate,
                    replayTick = replayTick,
                    scale = { bounceState?.iconScale ?: 1f }
                )
            } else {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = animatedInk,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer {
                            val s = bounceState?.iconScale ?: 1f
                            scaleX = s
                            scaleY = s
                        }
                )
            }
            // A control that opens a page shows it as Quick Settings does: a chevron at its end.
            if (opens) {
                Icon(
                    Symbols.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = animatedInk.copy(alpha = 0.7f),
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 6.dp).size(16.dp)
                )
            }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onPage,
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp).clearAndSetSemantics {}
        )
    }
}

private data class UsageLoadState(
    val loading: Boolean,
    val allowed: Boolean,
    val report: ScreenTimeReport?
)

/**
 * The battery, as a ring that fills to its level, and today's screen time with the apps that took most of it, side by
 * side at the taller one's height. Reserves the split row with a shimmer skeleton while screen time loads so
 * [BatteryTile] never jumps width across two stages.
 */
@Composable
internal fun PhoneToday(
    sources: TodaySources,
    active: Boolean,
    refreshToken: Int = 0,
    preloadedBattery: TodayBattery? = null,
    usePreloadedBattery: Boolean = false,
    narrow: Boolean = false
) {
    val context = LocalContext.current
    val phoneSeen = remember { mutableStateOf(false) }
    val battery = if (usePreloadedBattery) {
        preloadedBattery
    } else {
        remember(sources, active) { if (active) sources.battery() else kotlinx.coroutines.flow.emptyFlow() }
            .collectAsStateWithLifecycle(initialValue = null).value
    }
    val usage by produceState(UsageLoadState(loading = true, allowed = false, report = null), sources, active, refreshToken) {
        if (!active) return@produceState
        value = value.copy(loading = true)
        val allowed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { sources.screenTimeAllowed() }
        if (!allowed) {
            value = UsageLoadState(loading = false, allowed = false, report = null)
            return@produceState
        }
        value = UsageLoadState(loading = true, allowed = true, report = value.report)
        val report = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { sources.screenTime() }
        value = UsageLoadState(loading = false, allowed = true, report = report)
    }
    val wellbeing = remember(context) { ownWellbeingIntent(context) }
    val screenTime = usage.report
    val showSplitSkeleton = usage.loading && usage.allowed && screenTime == null
    if (battery == null && screenTime == null && !showSplitSkeleton) return
    // At the height the page gives it, when it shares a row.
    Box(Modifier.onFirstSeen { phoneSeen.value = true }, propagateMinConstraints = true) {
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (battery != null) {
                BatteryTile(
                    battery = battery,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    seen = phoneSeen.value,
                    compact = !narrow && !usage.allowed && !usage.loading
                )
            }
            if (screenTime != null) {
                ScreenTimeTile(screenTime, Modifier.weight(1f).fillMaxHeight(), phoneSeen.value) { launchSafeIntent(context, wellbeing) }
            } else if (showSplitSkeleton) {
                ScreenTimeShimmerTile(Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

/** Placeholder reserving [ScreenTimeTile]'s column while usage stats load so [PhoneToday] has zero layout jump. */
@Composable
private fun ScreenTimeShimmerTile(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val animate by rememberAnimationsEnabled()
    val pulse: LoopReader? = if (animate) rememberLoop(1_400, reverse = true) else null
    val base = scheme.surfaceContainerHighest
    Column(
        modifier
            .heightIn(min = 108.dp)
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(horizontal = 14.dp, vertical = 13.dp)
            .clearAndSetSemantics { contentDescription = "Loading screen time" }
    ) {
        TileLabel(Symbols.Filled.HourglassBottom, "Screen time")
        Spacer(Modifier.height(8.dp))
        Canvas(Modifier.fillMaxWidth().height(56.dp)) {
            val alpha = 0.45f + 0.35f * (pulse?.invoke() ?: 0.5f)
            val tint = base.copy(alpha = alpha)
            val radius = CornerRadius(4.dp.toPx())
            drawRoundRect(tint, topLeft = Offset.Zero, size = Size(size.width * 0.52f, 16.dp.toPx()), cornerRadius = radius)
            drawRoundRect(tint, topLeft = Offset(0f, 24.dp.toPx()), size = Size(size.width * 0.88f, 8.dp.toPx()), cornerRadius = radius)
            drawRoundRect(tint, topLeft = Offset(0f, 38.dp.toPx()), size = Size(size.width * 0.68f, 8.dp.toPx()), cornerRadius = radius)
        }
    }
}

@Composable
private fun TileLabel(icon: ImageVector, label: String) = CardLabel(icon, label)

/**
 * Every Discover card's label, at its top inside it: a small icon in the accent color and the card's name in small
 * capitals, with an optional [detail] at the far end ([spokenDetail] is what TalkBack hears for it, when the drawn form
 * would read badly).
 */
@Composable
internal fun CardLabel(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    spokenDetail: String? = detail,
    onPage: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    val configuration = LocalConfiguration.current
    // Whether the name was cut on its one line beside the detail ("Pick up ..." at the largest text on a narrow card).
    // Only then does the layout change: the name gets the card's width and a second line, the detail goes under it.
    // Wherever the name fits, the label is drawn exactly as it always was.
    val windowWidth = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
    var cut by remember(label, detail, windowWidth, configuration.fontScale) { mutableStateOf(false) }
    val labelColor = if (onPage) scheme.onPage else scheme.onSurfaceVariant
    val iconColor = if (onPage) scheme.accentOnPage else scheme.primary
    val name: @Composable (Modifier) -> Unit = { nameModifier ->
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = labelColor,
            maxLines = if (cut) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!cut && it.hasVisualOverflow) cut = true },
            modifier = nameModifier.semantics { heading() }
        )
    }
    val detailText: @Composable (Modifier) -> Unit = { detailModifier ->
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.labelMedium,
                color = iconColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = detailModifier.clearAndSetSemantics { text = AnnotatedString(spokenDetail ?: detail) }
            )
        }
    }
    if (cut && detail != null) {
        Column(modifier) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = iconColor, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                name(Modifier.weight(1f, fill = false))
            }
            // Under the name, clear of the icon.
            detailText(Modifier.padding(start = 23.dp))
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = iconColor, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            name(Modifier.weight(1f, fill = false))
            if (detail != null) {
                Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
                detailText(Modifier)
            }
        }
    }
}

@Composable
private fun BatteryTile(battery: TodayBattery, modifier: Modifier, seen: Boolean, compact: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val shown = rememberDrawIn(300, 1100, seen)
    val status = when {
        battery.full -> "Charged"
        battery.charging && battery.minutesToFull != null -> "Full in ${Durations.minutes(battery.minutesToFull * 60_000L)}"
        battery.charging -> "Charging"
        // Android's own words for each, so a phone held on its charger doesn't read as one off it.
        battery.pluggedNotCharging -> "Plugged in, not charging"
        battery.saver -> "Battery Saver on"
        else -> "Not charging"
    }
    val box = modifier
        .clip(CardShape)
        .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
        .bouncyClickable(shape = CardShape) { launchSafeIntent(context, Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }
    if (compact) {
        val track = scheme.surfaceContainerHighest
        val fill = scheme.primary
        Column(box.padding(horizontal = 14.dp, vertical = 13.dp)) {
            CardLabel(Symbols.Outlined.BatteryStd, "Battery", detail = "${battery.level}% · $status", spokenDetail = "${battery.level} percent, $status")
            Canvas(Modifier.padding(top = 10.dp).fillMaxWidth().height(6.dp)) {
                val r = CornerRadius(size.height / 2f)
                drawRoundRect(track, cornerRadius = r)
                val w = size.width * battery.level / 100f * shown()
                // From the start edge: the right in a right-to-left language.
                val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - w else 0f
                drawRoundRect(fill, topLeft = Offset(x, 0f), size = Size(w, size.height), cornerRadius = r)
            }
        }
        return
    }
    Column(
        box
            .heightIn(min = 108.dp)
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        TileLabel(Symbols.Outlined.BatteryStd, "Battery")
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val track = scheme.surfaceContainerHighest
            val fill = scheme.primary
            val density = androidx.compose.ui.platform.LocalDensity.current
            val strokePx = with(density) { 6.dp.toPx() }
            val trackStroke = remember(strokePx) { Stroke(strokePx) }
            val fillStroke = remember(strokePx) { Stroke(strokePx, cap = StrokeCap.Round) }
            // The ring grows a little with the text, so "100%" stays inside it.
            val ring = 56.dp * density.fontScale.coerceIn(1f, 1.3f)
            Box(Modifier.size(ring), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(ring)) {
                    val inset = strokePx / 2
                    val arc = Size(size.width - strokePx, size.height - strokePx)
                    drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = trackStroke)
                    drawArc(fill, -90f, 360f * battery.level / 100f * shown(), false, Offset(inset, inset), arc, style = fillStroke)
                }
                Text("${battery.level}%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
            }
            Text(status, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun ScreenTimeTile(report: ScreenTimeReport, modifier: Modifier, seen: Boolean, onClick: (() -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val shown = rememberDrawIn(300, 900, seen)
    val top = report.topApps.take(3)
    val longest = top.maxOfOrNull { it.durationMs }?.coerceAtLeast(1L) ?: 1L
    Column(
        modifier
            .heightIn(min = 108.dp)
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            // Without a page to open it is still one stop for TalkBack, as the Battery tile beside it is.
            .then(if (onClick != null) Modifier.bouncyClickable(shape = CardShape, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        TileLabel(Symbols.Filled.HourglassBottom, "Screen time")
        Text(Durations.minutes(report.totalMs), style = MaterialTheme.typography.titleLarge, color = scheme.onSurface, modifier = Modifier.padding(top = 4.dp))
        // The names share one column, as wide as the longest needs (at least 62 dp, at most two thirds of the row, so
        // the bars keep a third), so "Intelligent Search" reads whole and the bars still start together.
        val labelStyle = MaterialTheme.typography.labelSmall
        val measurer = rememberTextMeasurer()
        val widestName = remember(top, labelStyle) {
            top.maxOfOrNull { measurer.measure(it.label, labelStyle, maxLines = 1).size.width } ?: 0
        }
        val nameColumn = Modifier.layout { measurable, constraints ->
            val least = 62.dp.roundToPx()
            val most = maxOf(least, (constraints.maxWidth * 0.65f).toInt())
            val width = (widestName + 6.dp.roundToPx()).coerceIn(least, most)
            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(width, placeable.height) { placeable.place(0, 0) }
        }
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (app in top) {
                // The bar is drawn only, so TalkBack hears each app's time beside its name.
                val heard = "${app.label}, ${Durations.minutes(app.durationMs)}"
                Row(Modifier.clearAndSetSemantics { contentDescription = heard }, verticalAlignment = Alignment.CenterVertically) {
                    Text(app.label, style = labelStyle, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = nameColumn)
                    Box(Modifier.weight(1f).height(8.dp)) {
                        Box(
                            Modifier
                                .fillWidth { app.durationMs.toFloat() / longest * shown() }
                                .height(8.dp)
                                .clip(CircleShape)
                                .background(scheme.primary)
                        )
                    }
                }
            }
        }
    }
}

/** The last searches, side by side; a tap searches again. Registers with [LocalOverlayGestureLock] so `-1` never steals horizontal drags. */
@Composable
internal fun LeftOff(searches: List<String>, onSearch: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val scrollState = rememberScrollState()
    val overlayLock = LocalOverlayGestureLock.current
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(overlayLock, scrollState) {
        if (overlayLock == null) return@DisposableEffect onDispose {}
        val region = OverlayGestureLock.HorizontalScrollRegion(
            boundsInWindow = { coordsRef[0]?.takeIf { it.isAttached }?.boundsInWindow() },
            canScrollTowardHome = { scrollState.canScrollForward }
        )
        overlayLock.registerHorizontalRegion(region)
        onDispose { overlayLock.unregisterHorizontalRegion(region) }
    }
    // Straight on the page: the searches are cards of their own.
    Column(Modifier.fillMaxWidth()) {
        CardLabel(
            Symbols.Filled.History,
            "Pick up where you left off",
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            onPage = true
        )
        Row(
            Modifier
                .onGloballyPositioned { coordsRef[0] = it }
                .horizontalScroll(scrollState)
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            for (query in searches) {
                Column(
                    Modifier
                        .width(128.dp)
                        .height(96.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(scheme.surfaceContainerHigh)
                        .bouncyClickable(shape = RoundedCornerShape(18.dp)) { onSearch(query) }
                        .padding(11.dp)
                ) {
                    Box(Modifier.size(30.dp).background(scheme.secondaryContainer, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Icon(Symbols.Filled.History, null, tint = scheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    Text(query, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Search again", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * Owns one [android.speech.tts.TextToSpeech] instance for [WordOfTheDay] under a lock with explicit ready/disposed
 * state, so the utterance listener is always registered before the engine is ready and concurrent init, failure, or
 * disposal never leaks an engine or a stuck speaking state.
 */
private class WordSpeaker(
    private val appContext: Context,
    private val onSpeakingChange: (Boolean) -> Unit
) {
    private val lock = Any()
    private var engine: android.speech.tts.TextToSpeech? = null
    private var initializing = false
    private var ready = false
    private var disposed = false
    private var pendingWord: String? = null
    private var utteranceId: String? = null
    private var seq = 0L

    fun speak(text: String) {
        val toSpeak: android.speech.tts.TextToSpeech?
        var shouldInit = false
        synchronized(lock) {
            if (disposed) return
            pendingWord = text
            if (ready && engine != null) {
                toSpeak = engine
            } else {
                toSpeak = null
                if (engine == null && !initializing) {
                    initializing = true
                    shouldInit = true
                }
            }
        }
        if (toSpeak != null) {
            say(toSpeak, text)
            return
        }
        if (!shouldInit) return
        // Construct outside the lock: Android may invoke onInit synchronously inside the constructor.
        var created: android.speech.tts.TextToSpeech? = null
        var earlyStatus: Int? = null
        val tts = try {
            android.speech.tts.TextToSpeech(appContext) { status ->
                val target = synchronized(lock) {
                    val current = created
                    if (current == null) earlyStatus = status
                    current
                }
                if (target != null) onInit(target, status)
            }
        } catch (_: Throwable) {
            synchronized(lock) {
                initializing = false
                pendingWord = null
                onSpeakingChange(false)
            }
            return
        }
        val (shutdownNow, deferredStatus) = synchronized(lock) {
            created = tts
            if (disposed) {
                initializing = false
                true to null
            } else {
                engine = tts
                false to earlyStatus
            }
        }
        if (shutdownNow) {
            runCatching { tts.shutdown() }
            return
        }
        if (deferredStatus != null) onInit(tts, deferredStatus)
    }

    private fun onInit(tts: android.speech.tts.TextToSpeech, status: Int) {
        val wordToSpeak: String?
        var shouldShutdown = false
        synchronized(lock) {
            if (disposed || engine !== tts) {
                initializing = false
                shouldShutdown = true
                wordToSpeak = null
            } else if (status != android.speech.tts.TextToSpeech.SUCCESS) {
                engine = null
                initializing = false
                ready = false
                pendingWord = null
                utteranceId = null
                onSpeakingChange(false)
                shouldShutdown = true
                wordToSpeak = null
            } else {
                tts.language = java.util.Locale.US
                tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) = finish(id)
                    override fun onError(id: String?, errorCode: Int) = finish(id)
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) = finish(id)
                    override fun onStop(id: String?, interrupted: Boolean) = finish(id)
                })
                initializing = false
                ready = true
                wordToSpeak = pendingWord
            }
        }
        if (shouldShutdown) {
            runCatching { tts.shutdown() }
            return
        }
        if (wordToSpeak != null) say(tts, wordToSpeak)
    }

    private fun say(tts: android.speech.tts.TextToSpeech, text: String) {
        val id = synchronized(lock) {
            if (disposed || !ready || engine !== tts) return
            "word-${++seq}".also {
                utteranceId = it
                onSpeakingChange(true)
            }
        }
        val result = runCatching {
            tts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, id)
        }.getOrDefault(android.speech.tts.TextToSpeech.ERROR)
        if (result != android.speech.tts.TextToSpeech.SUCCESS) finish(id)
    }

    private fun finish(id: String?) {
        synchronized(lock) {
            if (id != null && id == utteranceId) {
                utteranceId = null
                onSpeakingChange(false)
            }
        }
    }

    fun dispose() {
        val toShutdown = synchronized(lock) {
            disposed = true
            initializing = false
            ready = false
            pendingWord = null
            utteranceId = null
            onSpeakingChange(false)
            engine.also { engine = null }
        }
        toShutdown?.let { runCatching { it.shutdown() } }
    }
}

/**
 * Today's word with phonetic pronunciation, plain meaning, example sentence, TTS playback, Look it up search, and a
 * Next word explore button.
 */
@Composable
internal fun WordOfTheDay(
    word: TodayWord,
    onSearch: (String) -> Unit,
    onNextWord: (() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val animate by rememberAnimationsEnabled()
    var speaking by remember { mutableStateOf(false) }
    var hops by remember { mutableIntStateOf(0) }
    var localOffset by remember(word) { mutableIntStateOf(0) }
    val activeWord = remember(word, localOffset) {
        if (localOffset == 0) {
            word
        } else {
            val baseIndex = TODAY_WORDS.indexOfFirst { it.word == word.word }.takeIf { it >= 0 } ?: 0
            TODAY_WORDS[Math.floorMod(baseIndex + localOffset, TODAY_WORDS.size)]
        }
    }
    val speaker = remember(context) { WordSpeaker(context.applicationContext) { speaking = it } }
    DisposableEffect(speaker) { onDispose { speaker.dispose() } }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .bouncyClickable(shape = CardShape) { hops++ }
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Symbols.AutoMirrored.Filled.MenuBook, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Word of the day",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurfaceVariant
                    )
                }
                HopText(activeWord.word, hops, MaterialTheme.typography.headlineMedium, scheme.primary, Modifier.padding(top = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(activeWord.kind, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                    if (activeWord.phonetic.isNotBlank()) {
                        Text(
                            activeWord.phonetic,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
            }
            val ripple: LoopReader? = if (animate && speaking) rememberLoop(1_000) else null
            val ring = scheme.primary
            val rippleDensity = androidx.compose.ui.platform.LocalDensity.current
            val rippleStroke = remember(rippleDensity) { Stroke(with(rippleDensity) { 2.dp.toPx() }) }
            Box(
                Modifier
                    .size(48.dp)
                    .drawBehind {
                        if (ripple != null) {
                            val r = ripple()
                            drawCircle(ring.copy(alpha = 1f - r), radius = size.minDimension / 2f * (1f + 0.35f * r), style = rippleStroke)
                        }
                    }
                    .bouncyClickable(shape = CircleShape) {
                        speaker.speak(activeWord.word)
                        hops++
                    }
                    .semantics { contentDescription = "Hear it" },
                contentAlignment = Alignment.Center
            ) {
                Icon(SpeakingHead, null, tint = scheme.primary, modifier = Modifier.offset(x = 5.dp).size(38.dp))
            }
        }
        Text(activeWord.meaning, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface, modifier = Modifier.padding(top = 8.dp))
        if (activeWord.example.isNotBlank()) {
            Text(
                "“${activeWord.example}”",
                style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .bouncyClickable(shape = CircleShape) { onSearch("define ${activeWord.word}") }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Look it up",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = scheme.primary
                )
            }
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .bouncyClickable(shape = CircleShape) {
                        if (onNextWord != null) {
                            onNextWord()
                        } else {
                            localOffset++
                        }
                        hops++
                    },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHigh)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text("Next word", style = MaterialTheme.typography.labelLarge, color = scheme.onSurface)
                    Icon(EditIcons.ArrowForward, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/**
 * Word of the Day's Hear It: a solid head in profile facing left, with two sound arcs leaving its mouth. No container,
 * so the head reads at a glance.
 */
private val SpeakingHead: ImageVector by lazy {
    ImageVector.Builder("SpeakingHead", 24.dp, 24.dp, 24f, 24f).apply {
        fun nodes(d: String) = androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toNodes()
        val ink = androidx.compose.ui.graphics.SolidColor(Color.Black)
        addPath(
            nodes(
                "M15.2 2.5C19.2 2.5 22 5.4 22 9.2C22 11.6 21 13.6 19.6 15L19.6 21.5L12.6 21.5L12.6 18.9L11.2 18.9" +
                    "C10.2 18.9 9.6 18.2 9.6 17.3L9.6 16.9L8.8 16.1L10.5 15.3L8.8 14.5L9.7 13.7L7.5 12.7L9.5 9.6" +
                    "C9.5 5.6 11.6 2.5 15.2 2.5Z"
            ),
            fill = ink
        )
        fun arc(d: String) = addPath(nodes(d), stroke = ink, strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round)
        arc("M5.45 13.48A3.8 3.8 0 0 0 5.45 17.72")
        arc("M3.13 11.91A6.6 6.6 0 0 0 3.13 19.29")
    }.build()
}

/**
 * The one place the page asks for access: what the empty cards below would show once allowed, and a button for the
 * first thing to allow ([asks] holds one status for each thing, in the page's order). Allowed, it asks for the next,
 * and goes once nothing is left to allow.
 */
@Composable
internal fun AccessCard(asks: List<PartStatus>) {
    val scheme = MaterialTheme.colorScheme
    val first = asks.first()
    val shows = asks.mapNotNull { it.access?.shows }
    val list = when (shows.size) {
        1 -> shows[0]
        2 -> "${shows[0]} and ${shows[1]}"
        else -> shows.dropLast(1).joinToString(", ") + ", and " + shows.last()
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        CardLabel(
            Symbols.Outlined.AutoAwesome, "Show more here",
            detail = if (asks.size > 1) "${asks.size} to allow" else null
        )
        Text(
            "Discover can show $list.",
            style = MaterialTheme.typography.bodyLarge,
            color = scheme.onSurface,
            modifier = Modifier.padding(top = 8.dp)
        )
        Button(
            onClick = { first.fix?.invoke() },
            modifier = Modifier.align(Alignment.End).padding(top = 10.dp)
        ) {
            // A second line at the largest text on a narrow screen, where one cut "Allow Calendar Access" short.
            Text(first.button ?: "Allow", maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/** Days until the next holiday or day to look forward to, counting up as it comes into view; a tap throws confetti. */
@Composable
internal fun CountdownCard(countdown: TodayCountdown, narrow: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    var seen by remember { mutableStateOf(false) }
    val shown = rememberDrawIn(300, 1100, seen)
    val confetti = LocalConfetti.current
    var center by remember { mutableStateOf(Offset.Zero) }
    val countdownSpoken = if (countdown.days == 1) {
        "Countdown, 1 day until ${countdown.name}"
    } else {
        "Countdown, ${countdown.days} days until ${countdown.name}"
    }
    Column(
        Modifier
            .fillMaxWidth()
            .onFirstSeen { seen = true }
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .onGloballyPositioned { center = it.boundsInWindow().center }
            .bouncyClickable(shape = CardShape) { confetti.burst(center) }
            .semantics(mergeDescendants = true) { contentDescription = countdownSpoken }
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        Column(Modifier.clearAndSetSemantics {}) {
            TileLabel(Symbols.Filled.Event, "Countdown")
            if (narrow) {
                CountUp(countdown.days, shown, Modifier.padding(top = 4.dp))
                Text(
                    if (countdown.days == 1) "day until ${countdown.name}" else "days until ${countdown.name}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            } else Row(Modifier.padding(top = 2.dp)) {
                CountUp(countdown.days, shown, Modifier.alignByBaseline())
                Text(
                    if (countdown.days == 1) "day until ${countdown.name}" else "days until ${countdown.name}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alignByBaseline().padding(start = 10.dp)
                )
            }
        }
    }
}

/**
 * The countdown's number, counting up to [days] as [shown] draws in; only it recomposes as the number changes. It
 * keeps the final number's room from the start, in even-width digits, so the words beside it stay still as it counts.
 */
@Composable
private fun CountUp(days: Int, shown: () -> Float, modifier: Modifier = Modifier) {
    val count by remember(days, shown) { derivedStateOf { (days * shown()).roundToInt() } }
    val style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum")
    Box(modifier, contentAlignment = Alignment.CenterEnd) {
        Text("$days", style = style, color = Color.Transparent)
        Text("$count", style = style, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Tomorrow: the alarm, the forecast and the first event, those it has. */
@Composable
internal fun Tomorrow(date: LocalDate, alarmAt: Long?, weather: WeatherReport?, firstEvent: CalendarEvent?, narrow: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val locale = config.locales[0]
    val is24 = rememberIs24HourFormat()
    val timeFormat = remember(context, config, is24) { android.text.format.DateFormat.getTimeFormat(context) }
    val dateFormatter = remember(locale, narrow) { DateTimeFormatter.ofPattern(if (narrow) "EEEE" else "EEEE, MMMM d", locale) }
    val dateText = remember(date, dateFormatter) { date.format(dateFormatter) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .padding(horizontal = 14.dp, vertical = 13.dp)
    ) {
        CardLabel(Symbols.Outlined.CalendarMonth, "Tomorrow")
        Text(
            dateText,
            style = MaterialTheme.typography.titleLarge,
            color = scheme.onSurface,
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
        )
        // Beside another card there is room for two: the day's first event says more than its alarm.
        if (alarmAt != null && !(narrow && weather != null && firstEvent != null)) TomorrowRow(Symbols.Filled.Alarm, "Alarm", timeFormat.format(java.util.Date(alarmAt)))
        if (weather != null) {
            val kind = WeatherCodes.describe(weather.code).lowercase(locale)
            TomorrowRow(
                weatherIcon(weather.code, true),
                if (narrow) HighLow.drawn(weather.high, weather.low) else "${HighLow.drawn(weather.high, weather.low)}, $kind",
                null,
                // Read aloud, "H 53°  L 43°" would be read as letters.
                spoken = "${HighLow.spoken(weather.high, weather.low)}, $kind"
            )
        }
        if (firstEvent != null) TomorrowRow(Symbols.Filled.Event, firstEvent.title, timeFormat.format(java.util.Date(firstEvent.beginMillis)))
    }
}

@Composable
private fun TomorrowRow(icon: ImageVector, text: String, detail: String?, spoken: String = text) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = scheme.primary, modifier = Modifier.size(20.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 10.dp).clearAndSetSemantics { this.text = AnnotatedString(spoken) }
        )
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
    }
}



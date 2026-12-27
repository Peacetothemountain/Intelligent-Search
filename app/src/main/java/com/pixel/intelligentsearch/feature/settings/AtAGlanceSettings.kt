package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.glance.NotificationAccess
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.pixel.intelligentsearch.feature.search.ClockFaceMotion
import com.pixel.intelligentsearch.feature.search.GlanceClock
import com.pixel.intelligentsearch.feature.search.GlanceClockFace
import com.pixel.intelligentsearch.feature.search.GlanceClockStyle
import com.pixel.intelligentsearch.feature.search.LocalGlanceClock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Test tag of a Clock Style choice: the prefix and the style's stored value. */
internal const val CLOCK_STYLE_TAG_PREFIX = "clock_style_"

/**
 * Whether each At a Glance item can show, given what it reads from: timers and Media Controls need notification
 * access, Calendar Events the calendar, Birthdays contact search and the contacts. A switch shows as on only when its
 * item can actually show.
 */
internal data class GlancePrerequisites(
    val notificationAccess: Boolean,
    val contactsAllowed: Boolean,
    val searchContacts: Boolean,
    val calendarAllowed: Boolean
) {
    val timers: Boolean get() = notificationAccess
    val media: Boolean get() = notificationAccess
    val calendar: Boolean get() = calendarAllowed
    val birthdays: Boolean get() = contactsAllowed && searchContacts
}

/**
 * Search Behavior's At a Glance card: the section's own switch, then one per item in the order they show, then Show
 * Clock and, while the clock shows, its Clock Style. A switch shows as on only when its item can show
 * ([GlancePrerequisites]); Timers, Media Controls and Calendar Events ask for their permissions when turned on,
 * while Birthdays never requests broad Contacts access itself and reuses Contact Search only when already enabled.
 */
@Composable
internal fun AtAGlanceSettingsCard(part: SettingsPart = SettingsPart.ALL) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val searchContacts by rememberSetting(SettingsManager.SEARCH_CONTACTS)
    // Granted or revoked in Android's settings while away: read again on the way back.
    var notifRefreshToken by remember { mutableIntStateOf(0) }
    var contactsPermission by remember { mutableStateOf(contactsAllowed(context)) }
    var calendarPermission by remember { mutableStateOf(calendarAllowed(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycle = lifecycleOwner.lifecycle
    val notificationAccess = if (isRobolectricTest) {
        var granted by remember(appContext, notifRefreshToken) { mutableStateOf(NotificationAccess.isGranted(appContext)) }
        DisposableEffect(lifecycle, appContext) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    granted = NotificationAccess.isGranted(appContext)
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        granted
    } else {
        produceState(initialValue = NotificationAccess.lastKnownGranted ?: false, appContext, lifecycle, notifRefreshToken) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                value = withContext(Dispatchers.IO) { NotificationAccess.isGranted(appContext) }
            }
        }.value
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                contactsPermission = contactsAllowed(context)
                calendarPermission = calendarAllowed(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val ready = GlancePrerequisites(notificationAccess, contactsPermission, searchContacts, calendarPermission)

    var enabled by rememberSetting(SettingsManager.GLANCE_ENABLED)
    if (part == SettingsPart.MORE && !enabled) return
    SettingsSectionHeader(if (part == SettingsPart.MORE) "At a Glance Cards" else "At a Glance")
    var timers by rememberSetting(SettingsManager.GLANCE_TIMERS)
    var media by rememberSetting(SettingsManager.GLANCE_MEDIA)
    var showClock by rememberSetting(SettingsManager.GLANCE_CLOCK)
    // Timers and media share the one notification access grant.
    val timersAccess = rememberNotificationAccessRequest { granted ->
        notifRefreshToken++
        if (granted) {
            timers = true
            NotificationAccess.start(context)
        }
    }
    NotificationAccessDialog(timersAccess)
    val mediaAccess = rememberNotificationAccessRequest { granted ->
        notifRefreshToken++
        if (granted) {
            media = true
            NotificationAccess.start(context)
        }
    }
    NotificationAccessDialog(mediaAccess)

    SegmentedSettingsCard {
        if (part.everyday) item {
            SettingsRowToggle(
                title = "At a Glance",
                subtitle = "Show Timely Cards Above the Empty Search.",
                icon = Symbols.Outlined.Today,
                isChecked = enabled,
                onCheckedChange = { enabled = it },
                showDivider = false
            )
        }
        val cards: SettingsSegmentScope.() -> Unit = {
            item {
                SettingsRowToggle(
                    title = "Timers and Stopwatches",
                    subtitle = "Show Running Timers and Stopwatches. Uses Notification Access.",
                    icon = Symbols.Outlined.Timer,
                    isChecked = timers && ready.timers,
                    onCheckedChange = { on ->
                        when {
                            !on -> timers = false
                            ready.timers -> timers = true
                            else -> timersAccess.request()
                        }
                    },
                    showDivider = false
                )
            }
            item {
                var alarm by rememberSetting(SettingsManager.GLANCE_ALARM)
                SettingsRowToggle(
                    title = "Next Alarm",
                    subtitle = "Show Your Next Alarm Within 12 Hours.",
                    icon = Symbols.Outlined.Alarm,
                    isChecked = alarm,
                    onCheckedChange = { alarm = it },
                    showDivider = false
                )
            }
            item {
                SettingsRowToggle(
                    title = "Media Controls",
                    subtitle = "Play, Pause and Skip What's Playing. Uses Notification Access.",
                    icon = Symbols.Outlined.LibraryMusic,
                    isChecked = media && ready.media,
                    onCheckedChange = { on ->
                        when {
                            !on -> media = false
                            ready.media -> media = true
                            else -> mediaAccess.request()
                        }
                    },
                    showDivider = false
                )
            }
            item {
                var calendar by rememberSetting(SettingsManager.GLANCE_CALENDAR)
                // Setup no longer asks for the calendar; this switch is where it is asked for, and it turns on only
                // once allowed (here, or on App info after a decline for good).
                val calendarRequest = rememberCalendarRequest {
                    calendarPermission = calendarAllowed(context)
                    calendar = true
                }
                SettingsRowToggle(
                    title = "Calendar Events",
                    subtitle = "Show Your Calendar Events for the Next 24 Hours.",
                    icon = Symbols.Outlined.CalendarMonth,
                    isChecked = calendar && ready.calendar,
                    onCheckedChange = { on ->
                        when {
                            !on -> calendar = false
                            ready.calendar -> calendar = true
                            else -> calendarRequest.request()
                        }
                    },
                    showDivider = false
                )
            }
            item {
                var birthdays by rememberSetting(SettingsManager.GLANCE_BIRTHDAYS)
                var showContactsNeeded by remember { mutableStateOf(false) }
                if (showContactsNeeded) {
                    AlertDialog(
                        onDismissRequest = { showContactsNeeded = false },
                        title = { Text("Turn On Contact Search First") },
                        text = {
                            Text(
                                "Birthdays uses your contacts from Contact Search. Turn on Contacts in Settings \u2192 Search Sources first to show birthdays in At a Glance."
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { showContactsNeeded = false }) { Text("Got It") }
                        }
                    )
                }
                SettingsRowToggle(
                    title = "Birthdays",
                    subtitle = "Show Contacts' Birthdays This Week. Uses Contact Search.",
                    icon = Symbols.Outlined.Cake,
                    isChecked = birthdays && ready.birthdays,
                    onCheckedChange = { on ->
                        when {
                            !on -> birthdays = false
                            ready.birthdays -> birthdays = true
                            else -> showContactsNeeded = true
                        }
                    },
                    showDivider = false
                )
            }
            item {
                SettingsRowToggle(
                    title = "Show Clock",
                    subtitle = "Show a Clock in the Corner of At a Glance.",
                    icon = Symbols.Outlined.Schedule,
                    isChecked = showClock,
                    onCheckedChange = { showClock = it },
                    showDivider = false
                )
            }
            attached(visible = showClock) {
                item {
                    var style by rememberSetting(SettingsManager.GLANCE_CLOCK_STYLE)
                    ClockStylePicker(
                        selected = GlanceClockStyle.from(style),
                        onSelect = { style = it.storedValue }
                    )
                }
            }
        }
        // Under More Options there is no switch above them to come out of.
        if (part == SettingsPart.MORE) cards() else if (part.more) attached(visible = enabled, cards)
    }
}

/** The time every Clock Style choice shows, 10:10, the hands framing the face as clock makers set them. */
private val PreviewClock: GlanceClock by lazy {
    val at = LocalDate.of(2026, 1, 1).atTime(LocalTime.of(10, 10, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    GlanceClock(now = { at }, ticks = false)
}

/**
 * Clock Style: the clock faces side by side, each a still 10:10 on its own tile with its name under it, the chosen
 * one on the secondary container with a primary ring. One tap picks; TalkBack hears each as a radio button. Every
 * tap, the chosen face's included, plays that face's [ClockFaceMotion].
 */
@Composable
internal fun ClockStylePicker(selected: GlanceClockStyle, onSelect: (GlanceClockStyle) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val taps = remember { mutableStateMapOf<GlanceClockStyle, Int>() }
    Column(modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
        Text(
            text = "Clock Style",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = scheme.onSurfaceVariant,
            modifier = Modifier
                .padding(start = 40.dp, bottom = 10.dp)
                .semantics { heading() }
        )
        Row(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
        ) {
            CompositionLocalProvider(LocalGlanceClock provides PreviewClock) {
                for (style in GlanceClockStyle.entries) {
                    val isSelected = style == selected
                    val tileShape = RoundedCornerShape(if (isSelected) 22.dp else 18.dp)
                    val motion = rememberSelectionMotion(isSelected, ClockFaceMotion.DURATION_MILLIS, taps[style] ?: 0)
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .widthIn(max = 96.dp)
                            .testTag(CLOCK_STYLE_TAG_PREFIX + style.storedValue)
                            .bouncyClickable(shape = tileShape, role = Role.RadioButton) {
                                taps[style] = (taps[style] ?: 0) + 1
                                if (!isSelected) onSelect(style)
                            }
                            // After the clickable, so its click action stays.
                            .clearAndSetSemantics {
                                contentDescription = "${style.label} clock"
                                role = Role.RadioButton
                                this.selected = isSelected
                            },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .background(if (isSelected) scheme.secondaryContainer else scheme.surfaceContainerHigh, tileShape)
                                .border(2.dp, if (isSelected) scheme.primary else Color.Transparent, tileShape),
                            contentAlignment = Alignment.Center
                        ) {
                            GlanceClockFace(size = 44.dp, style = style, motion = motion)
                        }
                        Text(
                            text = style.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            autoSize = oneLineAutoSize(MaterialTheme.typography.labelMedium),
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

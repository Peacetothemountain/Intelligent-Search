/*
 * Copyright 2026 NG Designs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.security.InternalLaunchToken
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.theme.ThemeMode
import java.time.Instant

/**
 * One-time seasonal discovery prompt for the Christmas themes ([ThemeMode.FESTIVE] and
 * [ThemeMode.TIS_THE_SEASON]). Shown once per holiday season (day after US Thanksgiving until
 * Jan 2 EST) in At a Glance and at the top of Settings, routing directly to Appearance -> App Theme
 * so users know where to pick or switch back anytime. Stays hidden until the next holiday season
 * once opened, dismissed, or after selecting a Christmas theme manually.
 */
internal object HolidayThemePrompt {

    /** Exact setting row title highlighted on [Route.Appearance]. */
    internal const val APP_THEME_TITLE = "App Theme"

    /** Whether the seasonal discovery card should show right now. */
    fun isDue(
        seasonYear: Int?,
        tutorialDone: Boolean,
        currentTheme: ThemeMode,
        dismissedSeasonYear: Int
    ): Boolean = seasonYear != null && tutorialDone && !currentTheme.isFestive && dismissedSeasonYear < seasonYear

    /** Authenticated intent opening Appearance with App Theme highlighted and expanded. */
    internal fun themeSettingsIntent(context: Context): Intent =
        InternalLaunchToken.stamp(
            Intent(context, SettingsActivity::class.java)
                .putExtra("extra_screen", Route.Appearance.key)
                .putExtra(SettingsActivity.EXTRA_HIGHLIGHT, APP_THEME_TITLE)
                .putExtra(SettingsActivity.EXTRA_AUTO_OPEN, APP_THEME_TITLE)
                .putExtra("FROM_SEARCH_OVERLAY", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )

    /** Marks this season's prompt done and navigates straight to Appearance -> App Theme. */
    fun openThemeSettings(context: Context, now: Instant = ThemeMode.holidayNow()) {
        dismiss(context, now)
        launchSafeIntent(context, themeSettingsIntent(context))
    }

    /** Hides the seasonal discovery card for the remainder of the active holiday season. */
    fun dismiss(context: Context, now: Instant = ThemeMode.holidayNow()) {
        val seasonYear = ThemeMode.holidaySeasonYear(now) ?: return
        SettingsManager.storedPrefs(context).edit {
            put(SettingsManager.HOLIDAY_THEME_PROMPT_DISMISSED_YEAR, seasonYear)
        }
    }
}

/**
 * Whether to show the one-time seasonal Christmas theme card right now.
 * Short-circuits immediately outside the holiday season so off-season launches register zero listeners.
 */
@Composable
internal fun rememberHolidayThemePromptDue(): Boolean {
    val seasonYear = ThemeMode.holidaySeasonYear() ?: return false
    val tutorialDone by rememberSetting(SettingsManager.TUTORIAL_COMPLETED)
    if (!tutorialDone) return false
    val dismissedSeasonYear by rememberSetting(SettingsManager.HOLIDAY_THEME_PROMPT_DISMISSED_YEAR)
    if (dismissedSeasonYear >= seasonYear) return false
    val rawTheme by rememberSetting(SettingsManager.THEME)
    return HolidayThemePrompt.isDue(
        seasonYear = seasonYear,
        tutorialDone = tutorialDone,
        currentTheme = ThemeMode.from(rawTheme),
        dismissedSeasonYear = dismissedSeasonYear
    )
}

/**
 * Round 40dp festive evergreen badge shared by the At a Glance card and the Settings discovery card.
 * All tree geometry is cached in [drawWithCache] for zero per-frame allocations.
 */
@Composable
internal fun HolidayThemeBadge(modifier: Modifier = Modifier) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val containerColor = if (isDark) Color(0xFF163625) else Color(0xFFDFF0E5)
    val rimColor = if (isDark) Color(0x5CE5C26B) else Color(0x3B245B3A)
    val treeLight = if (isDark) Color(0xFF33AB65) else Color(0xFF1E6E40)
    val treeShade = if (isDark) Color(0xFF1F7C46) else Color(0xFF144E2D)
    val trunkColor = if (isDark) Color(0xFF94613F) else Color(0xFF6E472B)
    val goldDot = if (isDark) Color(0xFFFFDA6E) else Color(0xFFD69516)
    val crimsonDot = if (isDark) Color(0xFFED4A52) else Color(0xFFC41E2B)
    val pearlDot = if (isDark) Color(0xFFFFF3CF) else Color(0xFFFFF8E3)

    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(containerColor, CircleShape)
            .border(1.dp, rimColor, CircleShape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center
    ) {
        Spacer(
            modifier = Modifier
                .size(24.dp)
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    val cx = w * 0.5f

                    val treePath = Path().apply {
                        // Top tier
                        moveTo(cx, h * 0.12f)
                        lineTo(cx + w * 0.21f, h * 0.37f)
                        lineTo(cx + w * 0.10f, h * 0.36f)
                        // Middle tier
                        lineTo(cx + w * 0.29f, h * 0.58f)
                        lineTo(cx + w * 0.15f, h * 0.57f)
                        // Lower tier
                        lineTo(cx + w * 0.36f, h * 0.78f)
                        lineTo(cx - w * 0.36f, h * 0.78f)
                        lineTo(cx - w * 0.15f, h * 0.57f)
                        lineTo(cx - w * 0.29f, h * 0.58f)
                        lineTo(cx - w * 0.10f, h * 0.36f)
                        lineTo(cx - w * 0.21f, h * 0.37f)
                        close()
                    }
                    val rightShadePath = Path().apply {
                        moveTo(cx, h * 0.12f)
                        lineTo(cx + w * 0.21f, h * 0.37f)
                        lineTo(cx + w * 0.10f, h * 0.36f)
                        lineTo(cx + w * 0.29f, h * 0.58f)
                        lineTo(cx + w * 0.15f, h * 0.57f)
                        lineTo(cx + w * 0.36f, h * 0.78f)
                        lineTo(cx, h * 0.78f)
                        close()
                    }
                    val trunkTopLeft = Offset(cx - w * 0.08f, h * 0.77f)
                    val trunkSize = Size(w * 0.16f, h * 0.14f)
                    val trunkRadius = CornerRadius(w * 0.03f, w * 0.03f)

                    val dotR = w * 0.056f
                    val dot1 = Offset(cx - w * 0.06f, h * 0.44f)
                    val dot2 = Offset(cx + w * 0.11f, h * 0.53f)
                    val dot3 = Offset(cx - w * 0.11f, h * 0.68f)

                    onDrawBehind {
                        drawRoundRect(
                            color = trunkColor,
                            topLeft = trunkTopLeft,
                            size = trunkSize,
                            cornerRadius = trunkRadius
                        )
                        drawPath(treePath, color = treeLight)
                        drawPath(rightShadePath, color = treeShade)
                        drawCircle(color = crimsonDot, radius = dotR, center = dot1)
                        drawCircle(color = goldDot, radius = dotR, center = dot2)
                        drawCircle(color = pearlDot, radius = dotR * 0.88f, center = dot3)
                    }
                }
        )
    }
}

/**
 * One-time seasonal Settings card introducing the Christmas themes and navigating directly to
 * Appearance -> App Theme so users see where to change or revert themes anytime.
 */
@Composable
internal fun HolidayThemeSettingsCard(
    onOpenThemeSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val openSettings = {
        HolidayThemePrompt.dismiss(context)
        onOpenThemeSettings()
    }
    SettingsCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 2.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .bouncyClickable(shape = RoundedCornerShape(16.dp), onClick = openSettings)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HolidayThemeBadge()
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Christmas Themes Are Here",
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = GoogleSansFlex,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Try Festive or Tis the Season in Appearance until Jan 2.",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = GoogleSansFlex,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = openSettings) {
                    Text("Open App Theme")
                }
                TextButton(
                    onClick = { HolidayThemePrompt.dismiss(context) }
                ) {
                    Text("Not Now")
                }
            }
        }
    }
}

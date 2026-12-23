package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.theme.pageTrack
import com.pixel.intelligentsearch.core.data.settings.get
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.di.appEntryPoint
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText

internal val StringSetSaver: Saver<Set<String>, ArrayList<String>> = Saver(
    save = { ArrayList(it) },
    restore = { it.toSet() }
)

/** [loadApps] lists the installed apps; tests pass their own. */
@Composable
fun ManageHiddenAppsScreen(
    prefs: SharedPreferences,
    onBack: () -> Unit,
    loadApps: suspend (Context) -> List<AppItem> = { SystemDataProvider.getAllApps(it) }
) {
    val context = LocalContext.current
    // Switches edit a draft persisted across process death: Save writes it, Reset puts back the apps last saved.
    var savedHiddenApps by remember { mutableStateOf(prefs[SettingsManager.HIDDEN_APPS]) }
    var hiddenApps by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(savedHiddenApps) }
    val hasUnsavedChanges = hiddenApps != savedHiddenApps
    var showUnsavedChangesCard by remember { mutableStateOf(false) }
    var installedApps by remember { mutableStateOf<List<AppItem>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    val searchField = remember { TextFieldState() }
    val searchQuery = searchField.text.toString()
    val iconPx = with(LocalDensity.current) { 24.dp.roundToPx() }
    val iconCache = remember(iconPx) { android.util.LruCache<String, ImageBitmap>(96) }

    val isAuthenticated = rememberProtectedPageUnlock(
        title = "Unlock Hidden Apps",
        subtitle = "Confirm It's You to See Your Hidden Apps.",
        onBack = onBack
    )

    fun save() {
        prefs.edit { put(SettingsManager.HIDDEN_APPS, hiddenApps) }
        savedHiddenApps = hiddenApps
        if (hiddenApps.isNotEmpty()) {
            val toPurge = hiddenApps.toSet()
            runCatching {
                val ep = context.appEntryPoint
                ep.nativeAppPredictionProvider().purgePackages(toPurge)
                ep.applicationScope().launch(Dispatchers.IO) {
                    ep.selectionMemory().purgePackages(toPurge)
                }
            }
        }
    }

    val filteredApps = remember(installedApps, searchQuery) {
        if (searchQuery.isBlank()) {
            installedApps
        } else {
            installedApps.filter {
                it.name.contains(searchQuery, ignoreCase = true) ||
                    it.packageName.contains(searchQuery, ignoreCase = true)
            }
        }
    }
    val shownPackages = remember(filteredApps) { filteredApps.map { it.packageName } }
    val shownPackageSet = remember(shownPackages) { shownPackages.toSet() }
    val allShownHidden = remember(shownPackages, hiddenApps) {
        shownPackages.isNotEmpty() && hiddenApps.containsAll(shownPackages)
    }

    // Leaving with unsaved changes asks first, as Widget Customization does, unless the user said not to.
    val asksBeforeLeaving = isAuthenticated && hasUnsavedChanges && !prefs[SettingsManager.HIDDEN_APPS_UNSAVED_WARNING_DISMISSED]
    val handleBack = { if (asksBeforeLeaving) showUnsavedChangesCard = true else onBack() }
    BackHandler(enabled = asksBeforeLeaving) { showUnsavedChangesCard = true }

    if (isAuthenticated && showUnsavedChangesCard) {
        WarningCard(
            title = "Discard Unsaved Changes?",
            message = "You changed which apps are hidden. If you leave now, none of your changes will be applied.",
            acceptLabel = "Save",
            onAccept = {
                showUnsavedChangesCard = false
                save()
                onBack()
            },
            onDiscard = {
                showUnsavedChangesCard = false
                onBack()
            },
            onDontShowAgain = {
                prefs.edit { put(SettingsManager.HIDDEN_APPS_UNSAVED_WARNING_DISMISSED, true) }
                showUnsavedChangesCard = false
                onBack()
            },
            onDismissRequest = { showUnsavedChangesCard = false }
        )
    }

    LaunchedEffect(isAuthenticated) {
        if (!isAuthenticated || installedApps.isNotEmpty()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            // Hiding works per package, and work/private-profile copies share it; duplicate LazyColumn keys crash. A
            // package with two icons (Phone and Contacts) is shown by the one it opens to.
            val apps = SystemDataProvider.onePerPackage(context, loadApps(context)).sortedBy { it.name.lowercase() }
            withContext(Dispatchers.Main) {
                installedApps = apps
            }
        }
    }

    // Back closes search before it leaves the page (or asks about unsaved changes).
    BackHandler(enabled = isSearching && isAuthenticated) {
        isSearching = false
        searchField.clearText()
    }

    Scaffold(containerColor = Color.Transparent, topBar = {
        Column {
            SettingsTopBar(
                title = null,
                onBack = handleBack,
                actions = {
                    // Nothing to search or save until the page is unlocked.
                    if (isAuthenticated) {
                        SearchToggleButton(open = isSearching, onToggle = {
                            if (isSearching) searchField.clearText()
                            isSearching = !isSearching
                        })
                        // As on Application Search: switches edit a draft, Reset puts back the apps last saved and Save
                        // applies the draft.
                        SavedStateActions(
                            onReset = { hiddenApps = savedHiddenApps },
                            onSave = ::save,
                            resetMessage = "Hidden apps reset to their saved state.",
                            saveMessage = "Hidden apps saved.",
                            saveDescription = "Save Hidden Apps"
                        )
                    }
                }
            )
            // The title on its own line, flush left under Back, with Enable All just after it: beside the bar's
            // buttons there's no room for both at a readable size. Search opens at the bottom, so it stays put.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp)
            ) {
                Text(
                    "Manage Hidden Apps",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    // Under the bar it no longer takes the bar's content color.
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    autoSize = oneLineAutoSize(MaterialTheme.typography.headlineSmall),
                    // The page's heading and pane title, as SettingsPageTitle makes the other pages'.
                    modifier = Modifier.weight(1f, fill = false).semantics {
                        heading()
                        paneTitle = "Manage Hidden Apps"
                    }
                )
                // Enable All hides every app in the list; checked again, it shows them all.
                if (isAuthenticated && shownPackages.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(6.dp))
                    EnableAllToggle(
                        checked = allShownHidden,
                        onCheckedChange = { hide ->
                            hiddenApps = if (hide) hiddenApps + shownPackages else hiddenApps - shownPackageSet
                        }
                    )
                }
            }
        }
    }) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        com.pixel.intelligentsearch.core.ui.expressive.MatteShell(
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.pageTrack(0.5f),
            border = null,
            modifier = Modifier.fillMaxWidth().weight(1f)
        ) {
            if (!isAuthenticated) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Symbols.Outlined.Lock,
                        contentDescription = "Locked",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        "Unlock to See Hidden Apps",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Use Fingerprint, Face Unlock or Your Screen Lock to See and Change Which Apps Are Hidden.",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(vertical = 8.dp).underBottomSearch(isSearching),
                    contentPadding = PaddingValues(bottom = if (isSearching) PILL_CLEARANCE else 0.dp),
                    // Rows (and their icons) are made a little ahead of a scroll and kept a little behind it.
                    cacheWindow = remember { androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow(ahead = AppListAhead, behind = AppListBehind) }
                ) {
                    items(
                        count = filteredApps.size,
                        key = { index -> filteredApps[index].packageName },
                        contentType = { "app" }
                    ) { index ->
                        val app = filteredApps[index]
                        val isHidden = hiddenApps.contains(app.packageName)
                        // Rasterize icons lazily per visible row off the main thread, backed by a bounded LRU cache.
                        val appIcon by produceState(iconCache.get(app.packageName), app.packageName, app.icon, app.userHandle, iconPx) {
                            value = iconCache.get(app.packageName)
                            if (value == null) {
                                val bmp = withContext(Dispatchers.IO) {
                                    app.icon?.let { runCatching { it.toBitmap(iconPx, iconPx).asImageBitmap() }.getOrNull() }
                                        ?: com.pixel.intelligentsearch.core.ui.getProfileBadgedIcon(
                                            context = context,
                                            packageName = app.packageName,
                                            activityName = app.activityName,
                                            userHandle = app.userHandle,
                                            otherProfile = (app.userHandle != null && app.userHandle != android.os.Process.myUserHandle()) ||
                                                app.profileType != com.pixel.intelligentsearch.core.data.ProfileType.PERSONAL ||
                                                app.isPrivateProfile
                                        )?.bitmap
                                }
                                if (bmp != null) {
                                    iconCache.put(app.packageName, bmp)
                                    value = bmp
                                }
                            }
                        }

                        SettingsRowToggle(
                            title = app.name,
                            // Breakable after each dot, so a long package name wraps there instead of mid-word.
                            subtitle = app.packageName.breakableAtDots(),
                            icon = appIcon,
                            customIcon = if (appIcon == null) ({ Spacer(modifier = Modifier.size(24.dp)) }) else null,
                            isChecked = isHidden,
                            onCheckedChange = { hide ->
                                hiddenApps = if (hide) hiddenApps + app.packageName else hiddenApps - app.packageName
                            },
                            showDivider = index < filteredApps.size - 1
                        )
                    }
                    if (installedApps.isEmpty()) {
                        item(key = "loading", contentType = "loading") { AppsLoading() }
                    } else if (filteredApps.isEmpty()) {
                        item(key = "no_match", contentType = "empty") { NoAppsMatch(searchQuery) }
                    }
                }
            }
        }
        }
        BottomSearchPill(
            open = isSearching && isAuthenticated,
            query = searchField,
            placeholder = "Search Apps",
            modifier = Modifier.align(Alignment.BottomCenter)
        )
        }
    }
}

/**
 * The check and "Enable All" beside the title: one pill-shaped tap target, the check filling in and both turning the
 * accent color while every app is hidden.
 */
@Composable
private fun EnableAllToggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(CircleShape)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { next ->
                com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.playButtonTap(context, view)
                onCheckedChange(next)
            })
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp)
    ) {
        Icon(
            if (checked) Symbols.Filled.CheckCircle else Symbols.Outlined.Check,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text("Hide All", style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
    }
}

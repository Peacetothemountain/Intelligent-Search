package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.UserGrantedFiles
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.glance.NotificationAccess
import com.pixel.intelligentsearch.core.system.openSettingsPage
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.system.SearchRoleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One thing a new user sets up: what it gives them, and whether it is done. The calendar isn't one: it is asked for
 * only when the user turns on At a Glance's Calendar Events, the one thing that reads it.
 */
enum class SetupStep { WIDGET, CONTACTS, NOTIFICATIONS, FILES, SEARCH_BAR }

/** Which setup steps apply on this phone and which are done; read fresh every time the page is shown. */
object SetupChecklist {
    private val STEPS_WITHOUT_SEARCH_BAR: List<SetupStep> =
        SetupStep.entries.filter { it != SetupStep.SEARCH_BAR }

    @Volatile private var lastProgressCache: Pair<Int, Int>? = null
    @Volatile private var lastSnapshotCache: Pair<List<SetupStep>, Map<SetupStep, Boolean>>? = null

    private fun stepsForRole(searchRole: String?): List<SetupStep> =
        if (searchRole != null) SetupStep.entries else STEPS_WITHOUT_SEARCH_BAR

    fun steps(context: Context): List<SetupStep> =
        stepsForRole(SearchRoleManager.getAvailableSearchRole(context))

    private fun isDone(context: Context, prefs: SharedPreferences, step: SetupStep, searchRole: String?): Boolean = when (step) {
        // The search bar on the home screen, the app's own widget: done once one is placed.
        SetupStep.WIDGET -> com.pixel.intelligentsearch.WidgetPaletteWatch.anyPlaced(context)
        SetupStep.CONTACTS -> granted(context, Manifest.permission.READ_CONTACTS) && prefs[SettingsManager.SEARCH_CONTACTS]
        SetupStep.NOTIFICATIONS -> NotificationAccess.isGranted(context)
        SetupStep.FILES -> prefs[SettingsManager.SEARCH_FILES] &&
            (UserGrantedFiles.folderUris(prefs).isNotEmpty() || UserGrantedFiles.mediaUris(prefs).isNotEmpty())
        SetupStep.SEARCH_BAR -> searchRole != null &&
            context.getSystemService(RoleManager::class.java)?.isRoleHeld(searchRole) == true
    }

    fun isDone(context: Context, prefs: SharedPreferences, step: SetupStep): Boolean =
        if (step == SetupStep.SEARCH_BAR) SearchRoleManager.isSearchRoleHeld(context)
        else isDone(context, prefs, step, searchRole = null)

    fun doneCount(context: Context, prefs: SharedPreferences): Int {
        val searchRole = SearchRoleManager.getAvailableSearchRole(context)
        return stepsForRole(searchRole).count { isDone(context, prefs, it, searchRole) }
    }

    /** Whether Settings still offers "Finish Setting Up": until every step is done or the user says they're done. */
    fun shouldOffer(context: Context, prefs: SharedPreferences): Boolean = progressIfOffered(context, prefs) != null

    /**
     * Last `(done, total)` returned by [progressIfOffered], or null when dismissed or not yet resolved.
     * Keeps the checklist card stable across sub-page returns while [progressIfOffered] refreshes off-thread.
     */
    internal fun lastProgress(prefs: SharedPreferences): Pair<Int, Int>? =
        if (prefs[SettingsManager.SETUP_CHECKLIST_DISMISSED]) null else lastProgressCache

    /** Last snapshot returned by [snapshot], or the baseline step list while resolving off-thread. */
    internal fun lastSnapshot(): Pair<List<SetupStep>, Map<SetupStep, Boolean>> =
        lastSnapshotCache ?: (STEPS_WITHOUT_SEARCH_BAR to emptyMap())

    /** `(done, total)` while "Finish Setting Up" should be offered, computed in a single pass, or null once done/dismissed. */
    internal fun progressIfOffered(context: Context, prefs: SharedPreferences): Pair<Int, Int>? {
        if (prefs[SettingsManager.SETUP_CHECKLIST_DISMISSED]) {
            lastProgressCache = null
            return null
        }
        val searchRole = SearchRoleManager.getAvailableSearchRole(context)
        val list = stepsForRole(searchRole)
        val done = list.count { isDone(context, prefs, it, searchRole) }
        val result = if (done < list.size) done to list.size else null
        lastProgressCache = result
        return result
    }

    /** Steps and completion flags computed in a single pass without repeating RoleManager availability lookups. */
    internal fun snapshot(context: Context, prefs: SharedPreferences): Pair<List<SetupStep>, Map<SetupStep, Boolean>> {
        val searchRole = SearchRoleManager.getAvailableSearchRole(context)
        val list = stepsForRole(searchRole)
        return (list to list.associateWith { isDone(context, prefs, it, searchRole) }).also {
            lastSnapshotCache = it
        }
    }

    fun dismiss(prefs: SharedPreferences) {
        lastProgressCache = null
        prefs.edit { put(SettingsManager.SETUP_CHECKLIST_DISMISSED, true) }
    }

    private fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}

/**
 * "Finish Setting Up": each kind of access Intelligent Search can use, why it helps, and one tap to grant it.
 * Everything here stays on the phone; the page says so where it matters.
 */
@Composable
fun SetupChecklistScreen(prefs: SharedPreferences, onNavigate: (Route) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val viewModel = LocalSettingsViewModel.current
    val isRobolectric = android.os.Build.FINGERPRINT == "robolectric"
    val ioDispatcher = if (isRobolectric) Dispatchers.Unconfined else Dispatchers.IO
    // Bumped whenever the user may have changed something (a permission dialog, or back from system settings).
    var revision by remember { mutableIntStateOf(0) }
    var showSearchBarHelp by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) revision++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Reuse the shared Contacts rationale + App info return-grant flow used across Search Sources & At a Glance.
    val contactsRequest = rememberContactsRequest { granted ->
        if (granted) {
            prefs.edit { put(SettingsManager.SEARCH_CONTACTS, true) }
            viewModel?.reindexContacts()
        }
        revision++
    }
    // Notification access is granted on Android's own screen, after the app's shared rationale.
    val notificationAccess = rememberNotificationAccessRequest { granted ->
        if (granted) NotificationAccess.start(context)
        revision++
    }
    NotificationAccessDialog(notificationAccess)

    val snapshotState by produceState(
        initialValue = if (isRobolectric) SetupChecklist.snapshot(appContext, prefs) else SetupChecklist.lastSnapshot(),
        appContext, prefs, revision
    ) {
        value = withContext(ioDispatcher) { SetupChecklist.snapshot(appContext, prefs) }
    }
    val (steps, done) = snapshotState

    if (showSearchBarHelp) {
        AlertDialog(
            onDismissRequest = { showSearchBarHelp = false },
            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
            title = { Text("Home Screen Search Bar", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Choosing Intelligent Search takes a few steps on a computer:\n\n" +
                        "1. Turn on USB debugging in Developer options.\n" +
                        "2. Connect your phone to a computer.\n" +
                        "3. In a terminal on the computer, type adb shell and press Enter.\n" +
                        "4. Paste the commands you copy below and press Enter.\n\n" +
                        "Then come back here and choose Intelligent Search.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("ADB Commands", SearchRoleManager.ADB_ACTIVATION_COMMANDS))
                    Toast.makeText(context, "ADB commands copied to clipboard.", Toast.LENGTH_SHORT).show()
                    showSearchBarHelp = false
                }) { Text("Copy Commands") }
            },
            dismissButton = { TextButton(onClick = { showSearchBarHelp = false }) { Text("Close") } }
        )
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar("Finish Setting Up", onBack)
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                "${done.values.count { it }} of ${steps.size} Done. Each One Is Optional, and Everything Intelligent Search Reads Stays on This Phone.",
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            SegmentedSettingsCard {
                steps.forEach { step ->
                    val isDone = done[step] == true
                    val (title, why, icon) = when (step) {
                        SetupStep.WIDGET -> Triple("Search Bar Widget", "Add the Search Bar to Your Home Screen.", Symbols.Outlined.Widgets)
                        SetupStep.CONTACTS -> Triple("Contacts", "Find People as You Type, Then Call or Message Them.", Symbols.Outlined.Contacts)
                        SetupStep.NOTIFICATIONS -> Triple("Notifications", "Search Your Notifications. Then Turn On Timers and Media Controls in At a Glance.", Symbols.Outlined.Notifications)
                        SetupStep.FILES -> Triple("Files", "Choose the Folders to Search. Nothing Else Is Read.", Symbols.Outlined.Folder)
                        SetupStep.SEARCH_BAR -> Triple("Home Screen Search Bar", "Use Intelligent Search in Your Home Screen's Search Bar.", Symbols.Outlined.Search)
                    }
                    item {
                        SettingsRow(
                            title = title,
                            subtitle = if (isDone) "Done." else why,
                            icon = if (isDone) Symbols.Outlined.CheckCircle else icon,
                            onClick = {
                                when (step) {
                                    // The launcher's own add-widget dialog, with the design saved in Widget Customization.
                                    SetupStep.WIDGET -> if (isDone) onNavigate(Route.WidgetCustomization) else scope.launch {
                                        val isMaterial = prefs[SettingsManager.WIDGET_THEME_STYLE] != "System Default"
                                        val asked = com.pixel.intelligentsearch.feature.widget.PinWidgetReceiver
                                            .requestPinWidget(context, isMaterial = isMaterial)
                                        if (!asked) Toast.makeText(
                                            context,
                                            "Touch and hold your home screen, tap Widgets, then Intelligent Search.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    SetupStep.CONTACTS ->
                                        if (isDone) {
                                            onNavigate(Route.ContactSearch)
                                        } else {
                                            contactsRequest.request()
                                        }
                                    SetupStep.NOTIFICATIONS ->
                                        if (isDone) openSettingsPage(context, *NotificationAccess.settingsIntents(context).toTypedArray()) else notificationAccess.request()
                                    SetupStep.FILES -> onNavigate(Route.FileSearch)
                                    SetupStep.SEARCH_BAR -> scope.launch {
                                        val listed = isDone || withContext(ioDispatcher) { SearchRoleManager.isListedAsSearchEngine(context) }
                                        if (listed) {
                                            SearchRoleManager.openDefaultSearchEngineSettings(context)
                                        } else {
                                            showSearchBarHelp = true
                                        }
                                    }
                                }
                            },
                            showDivider = false
                        )
                    }
                }
            }
            SegmentedSettingsCard {
                item {
                    SettingsRow(
                        title = "Replay App Tour",
                        subtitle = "Walk Through Search, Gallery and Wellbeing Again.",
                        icon = Symbols.Outlined.Refresh,
                        onClick = {
                            if (viewModel != null) {
                                viewModel.updateSetting(SettingsManager.TUTORIAL_STEP, 0)
                                viewModel.updateSetting(SettingsManager.TUTORIAL_COMPLETED, false)
                            } else {
                                prefs.edit {
                                    put(SettingsManager.TUTORIAL_STEP, 0)
                                    put(SettingsManager.TUTORIAL_COMPLETED, false)
                                }
                            }
                            Toast.makeText(context, "App tour reset. It will start next time you open Search.", Toast.LENGTH_SHORT).show()
                        },
                        showDivider = false,
                        showChevron = false
                    )
                }
            }
            TextButton(
                onClick = {
                    SetupChecklist.dismiss(prefs)
                    onBack()
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("I'm Done for Now") }
        }
    }
}

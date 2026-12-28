package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.ui.MenuStyle
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.search.AndroidSettingResult
import com.pixel.intelligentsearch.core.search.AndroidSettingsSearch
import com.pixel.intelligentsearch.core.search.ResultKeys
import com.pixel.intelligentsearch.core.search.ResultShortcuts
import com.pixel.intelligentsearch.core.search.ScopedQuery
import com.pixel.intelligentsearch.core.search.SearchScope
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore
import com.pixel.intelligentsearch.feature.search.today.hasSavedSearch
import com.pixel.intelligentsearch.feature.search.today.setSearchSaved
import com.pixel.intelligentsearch.feature.settings.expressiveRowClickable

/** The TalkBack action that opens a result's long-press menu. */
internal const val MORE_OPTIONS_LABEL = "More options"

/** Marks the long-press menu's panel, for tests. */
internal const val RESULT_MENU_TAG = "result_action_menu"

/** What a long-press menu is for: a result, or a past search. */
internal sealed interface ResultMenuTarget {
    /** The [ResultKeys] name pins are stored under; null when it can't be pinned. */
    val key: String?
    val title: String

    data class App(val app: AppItem) : ResultMenuTarget {
        // A pin is kept with the settings and goes into every backup, so a Private Space app can't be pinned.
        override val key: String? = if (app.inPrivateSpace) null else ResultKeys.app(app)
        override val title: String = app.name
    }

    data class Contact(val contact: ContactItem) : ResultMenuTarget {
        override val key: String? = ResultKeys.contact(contact)
        override val title: String = contact.name.ifBlank { contact.phoneNumber }
    }

    data class File(val file: FileItem) : ResultMenuTarget {
        override val key: String = ResultKeys.file(file)
        override val title: String = file.name
    }

    data class Setting(val setting: AndroidSettingResult) : ResultMenuTarget {
        override val key: String? = ResultKeys.setting(setting)
        override val title: String = setting.title
    }

    data class History(val query: String) : ResultMenuTarget {
        override val key: String? = null
        override val title: String = query
    }
}

/**
 * The search a menu can pin to Discover: the past search it is for, or the one ([query]) that found its file. Not one
 * limited to something else ("@jo"), as the card lists files.
 */
private fun ResultMenuTarget.search(query: String): String? = when (this) {
    is ResultMenuTarget.History -> this.query
    is ResultMenuTarget.File -> query
    else -> null
}?.takeIf { it.isNotBlank() && (ScopedQuery.parse(it, shortcutTrigger = null)?.scope ?: SearchScope.FILES) == SearchScope.FILES }

/** One thing a long-press menu can do, with its Title Case label and outlined icon. */
internal enum class ResultCommand(val label: String, val icon: ImageVector) {
    PIN("Pin to top", Symbols.Outlined.PushPin),
    UNPIN("Unpin", Symbols.Filled.PushPin),
    SPLIT_SCREEN("Open in split screen", Symbols.Outlined.VerticalSplit),
    APP_INFO("App info", Symbols.Outlined.Info),
    HIDE("Hide from results", Symbols.Outlined.VisibilityOff),
    UNINSTALL("Uninstall", Symbols.Outlined.Delete),
    SAVE_SEARCH("Pin search to Discover", Symbols.Outlined.SavedSearch),
    UNSAVE_SEARCH("Unpin search from Discover", Symbols.Outlined.SavedSearch),
    REMOVE_FROM_HISTORY("Remove from history", Symbols.Outlined.HistoryToggleOff)
}

/**
 * The menu's commands for [target], in groups shown with a divider between them: what the user can set on the result
 * (pin), then how to open it, then what to do with the app. Contacts add their Call, Message,
 * Email and chat actions after these ([ResultMenuBox]). [splitScreen] and [canUninstall] say whether the device and
 * the app allow those. [searchSaved] is whether the search the menu belongs to is a card on Discover, null when it has none.
 */
internal fun resultMenuCommands(
    target: ResultMenuTarget,
    shortcuts: ResultShortcuts,
    splitScreen: Boolean = false,
    canUninstall: Boolean = false,
    searchSaved: Boolean? = null
): List<List<ResultCommand>> {
    val search = searchSaved?.let { if (it) ResultCommand.UNSAVE_SEARCH else ResultCommand.SAVE_SEARCH }
    if (target is ResultMenuTarget.History) return listOf(listOfNotNull(search, ResultCommand.REMOVE_FROM_HISTORY))
    val key = target.key
    val personal = if (key == null) emptyList() else buildList {
        add(if (shortcuts.isPinned(key)) ResultCommand.UNPIN else ResultCommand.PIN)
        if (search != null) add(search)
    }
    if (target !is ResultMenuTarget.App) return listOf(personal).filter { it.isNotEmpty() }
    val open = if (splitScreen) listOf(ResultCommand.SPLIT_SCREEN) else emptyList()
    val manage = buildList {
        add(ResultCommand.APP_INFO)
        // Hiding keeps the package's name with the settings, and in every backup: not for a Private Space app.
        if (!target.app.inPrivateSpace) add(ResultCommand.HIDE)
        if (canUninstall) add(ResultCommand.UNINSTALL)
    }
    return listOf(personal, open, manage).filter { it.isNotEmpty() }
}

/**
 * Whether Open in Split Screen is offered: the overlay already shares the screen, or the screen is large enough
 * (600dp on its shorter side) for Android to split it on request. Only for apps in this profile: another profile's
 * app opens through LauncherApps, which can't ask for the adjacent window.
 */
internal fun splitScreenOffered(inMultiWindow: Boolean, smallestWidthDp: Int, otherProfile: Boolean): Boolean =
    !otherProfile && (inMultiWindow || smallestWidthDp >= 600)

/** [app]'s launcher activity, asked to open beside this window ([Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT]). */
internal fun splitScreenIntent(context: Context, app: AppItem): Intent? {
    val intent = app.activityName?.let {
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(ComponentName(app.packageName, it))
    } ?: context.packageManager.getLaunchIntentForPackage(app.packageName) ?: return null
    return intent.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun AppItem.isOtherProfile(): Boolean = userHandle != null && userHandle != android.os.Process.myUserHandle()

/**
 * Whether the user can uninstall [app] from its App Info page: not a system app (an updated one only drops its
 * updates there). Asked through LauncherApps so a work profile's app is looked up in its own profile.
 */
internal fun canUninstall(context: Context, app: AppItem): Boolean = try {
    val user = app.userHandle ?: android.os.Process.myUserHandle()
    val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
    val info = launcherApps?.getApplicationInfo(app.packageName, 0, user)
    info != null && (info.flags and ApplicationInfo.FLAG_SYSTEM) == 0
} catch (e: Exception) {
    false
}

/**
 * Opens [app]'s App Info page, in its own profile. Uninstall goes here too: uninstalling straight from the menu would
 * need the REQUEST_DELETE_PACKAGES permission, while App Info's own Uninstall button needs none.
 */
internal fun openAppInfo(context: Context, app: AppItem) {
    val opened = if (app.isOtherProfile()) {
        try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            val user = app.userHandle
            val component = if (launcherApps != null && user != null) {
                app.activityName?.let { ComponentName(app.packageName, it) }
                    ?: launcherApps.getActivityList(app.packageName, user).firstOrNull()?.componentName
            } else null
            if (launcherApps != null && component != null && user != null) {
                launcherApps.startAppDetailsActivity(component, user, null, null)
                true
            } else false
        } catch (e: RuntimeException) {
            false
        }
    } else {
        launchSafeIntent(context, AndroidSettingsSearch.appDetailsIntent(app.packageName))
    }
    if (!opened) Toast.makeText(context, "Couldn't open app info for ${app.name}.", Toast.LENGTH_SHORT).show()
}

/** Exposes [onOpen] (a result's long-press menu) to TalkBack as "More options"; nothing when there is no menu. */
internal fun Modifier.moreOptions(onOpen: (() -> Unit)?): Modifier =
    if (onOpen == null) this else semantics {
        customActions = listOf(CustomAccessibilityAction(MORE_OPTIONS_LABEL) { onOpen(); true })
    }

/**
 * The menu's contents: the result's name as a heading, then [groups] of commands and the contact's [contactActions]
 * (Call, Message, Email, chat apps), a hairline between groups. Rows press like the overlay's result rows.
 */
@Composable
internal fun ResultActionMenuItems(
    title: String,
    groups: List<List<ResultCommand>>,
    contactActions: List<ContactAction> = emptyList(),
    activeIconPack: String = "",
    onCommand: (ResultCommand) -> Unit,
    onContactAction: (ContactAction) -> Unit = {}
) {
    Column(modifier = Modifier.widthIn(min = 200.dp, max = 320.dp).testTag(RESULT_MENU_TAG)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                .semantics { heading() }
        )
        groups.forEach { group ->
            MenuDivider()
            group.forEach { command ->
                MenuRow(label = command.label, onClick = { onCommand(command) }) {
                    Icon(command.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                }
            }
        }
        if (contactActions.isNotEmpty()) {
            MenuDivider()
            contactActions.forEach { action ->
                MenuRow(label = action.contentDescription, onClick = { onContactAction(action) }) {
                    ContactActionIcon(action, activeIconPack, MaterialTheme.colorScheme.onSurfaceVariant, 24.dp)
                }
            }
        }
    }
}

@Composable
private fun MenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 4.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )
}

@Composable
private fun MenuRow(label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .expressiveRowClickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon() }
        Spacer(modifier = Modifier.width(16.dp))
        Text(text = label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * A result row with its long-press menu, which opens anchored under the row. [content] gets the menu's opener, null
 * when [target] has none; the row passes it to its `bouncyClickable` / `expressiveRowClickable` as onLongClick (so
 * the press and its one haptic are the row's own) and to [moreOptions] for TalkBack.
 */
@Composable
internal fun ResultMenuBox(
    s: OverlayScope,
    target: ResultMenuTarget?,
    modifier: Modifier = Modifier,
    content: @Composable (openMenu: (() -> Unit)?) -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        content(if (target == null) null else ({ menuOpen = true }))
        if (target != null && menuOpen) {
            ResultActionMenu(s, target, onDismiss = { menuOpen = false })
        }
    }
}

@Composable
private fun ResultActionMenu(s: OverlayScope, target: ResultMenuTarget, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val app = (target as? ResultMenuTarget.App)?.app
    val splitScreen = app != null && splitScreenOffered(
        inMultiWindow = context.findActivity()?.isInMultiWindowMode == true,
        smallestWidthDp = configuration.smallestScreenWidthDp,
        otherProfile = app.isOtherProfile()
    )
    val uninstallable by androidx.compose.runtime.produceState(initialValue = false, key1 = app, key2 = context) {
        value = if (app != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { canUninstall(context, app) } else false
    }
    val search = target.search(s.uiState.query)
    val discover by remember(context) { cardLayoutStore(context) }.layout.collectAsStateWithLifecycle()
    val groups = resultMenuCommands(target, s.uiState.shortcuts, splitScreen, uninstallable, search?.let { discover.hasSavedSearch(it) })
    val contactActions = (target as? ResultMenuTarget.Contact)?.let { ContactActions.forContact(it.contact, s.contactActionTargets) }.orEmpty()
    DropdownMenuPopup(
        expanded = true,
        onDismissRequest = onDismiss,
        modifier = Modifier.verticalScroll(rememberScrollState()),
        properties = com.pixel.intelligentsearch.core.ui.rememberBlurredPopupProperties(),
        popupPositionProvider = MenuDefaults.rememberDropdownMenuPopupPositionProvider(
            dropdownMenuAnchorPosition = MenuAnchorPosition.Below,
            offset = DpOffset(16.dp, 0.dp)
        )
    ) {
        DropdownMenuGroup(
            shapes = MenuDefaults.groupShape(0, 1),
            containerColor = MenuStyle.containerColor(),
            border = MenuStyle.border()
        ) {
            ResultActionMenuItems(
                title = target.title,
                groups = groups,
                contactActions = contactActions,
                activeIconPack = s.settingsState.activeIconPack,
                onCommand = { command ->
                    onDismiss()
                    runCommand(context, s, target, command, focusManager, keyboardController)
                },
                onContactAction = { action ->
                    onDismiss()
                    s.ui.hasStartedTyping = false
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    (target as? ResultMenuTarget.Contact)?.contact?.let(s.viewModel::recordOpened)
                    if (!launchSafeIntent(context, Intent(action.intent))) {
                        Toast.makeText(context, "Couldn't open ${action.contentDescription}.", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }
}

private fun runCommand(
    context: Context,
    s: OverlayScope,
    target: ResultMenuTarget,
    command: ResultCommand,
    focusManager: FocusManager,
    keyboardController: SoftwareKeyboardController?
) {
    val key = target.key
    val app = (target as? ResultMenuTarget.App)?.app
    when (command) {
        ResultCommand.PIN, ResultCommand.UNPIN -> if (key != null) {
            s.ui.takeRowAway { s.viewModel.setPinned(key, target.title, command == ResultCommand.PIN) }
        }
        ResultCommand.APP_INFO, ResultCommand.UNINSTALL -> if (app != null) {
            s.ui.hasStartedTyping = false
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            openAppInfo(context, app)
        }
        ResultCommand.HIDE -> if (app != null) {
            s.ui.takeRowAway { s.viewModel.hideApp(app.packageName) }
        }
        ResultCommand.SPLIT_SCREEN -> if (app != null) {
            val intent = splitScreenIntent(context, app)
            if (intent == null || !launchSafeIntent(context, intent)) {
                Toast.makeText(context, "Couldn't open ${app.name} in split screen.", Toast.LENGTH_SHORT).show()
            } else {
                s.ui.hasStartedTyping = false
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                s.viewModel.recordOpened(app)
            }
        }
        ResultCommand.SAVE_SEARCH, ResultCommand.UNSAVE_SEARCH -> target.search(s.uiState.query)?.let { query ->
            val save = command == ResultCommand.SAVE_SEARCH
            setSearchSaved(context, query, save)
            Toast.makeText(context, if (save) "Pinned to Discover" else "Unpinned from Discover", Toast.LENGTH_SHORT).show()
        }
        ResultCommand.REMOVE_FROM_HISTORY -> (target as? ResultMenuTarget.History)?.let { history ->
            s.ui.takeRowAway { s.viewModel.removeSearchHistory(history.query) }
        }
    }
}

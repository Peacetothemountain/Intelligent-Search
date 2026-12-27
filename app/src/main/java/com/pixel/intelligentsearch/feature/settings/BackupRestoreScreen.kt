package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.theme.pageTrack
import com.pixel.intelligentsearch.core.ui.expressive.MatteShell
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.getValue
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.di.appEntryPoint
import android.content.SharedPreferences
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.backup.AutoBackup
import com.pixel.intelligentsearch.core.backup.EncryptedBackupEnvelope
import com.pixel.intelligentsearch.core.ui.ParticlePresenceMode
import com.pixel.intelligentsearch.core.ui.ParticlePresenceVaultStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.OutlinedSecureTextField
import com.pixel.intelligentsearch.core.ui.secretForAccessibility
import androidx.compose.runtime.derivedStateOf

private class PendingBackupExport(val uri: Uri, val passphrase: String?)

@Immutable
internal data class BackupBannerNotice(
    val message: String,
    val isWarning: Boolean = false
)

/** Cached hardware security metadata per application context so Encrypted Backup avoids main-thread IPC on open. */
@Volatile
private var cachedBackupHardwareInfo: Pair<java.lang.ref.WeakReference<android.content.Context>, com.pixel.intelligentsearch.core.security.SecurityHardwareInfo>? = null

/** Cached BackupPasskey handle and last-known setup state per application context to keep SharedPrefs off Main. */
@Volatile
private var cachedBackupPasskey: Pair<java.lang.ref.WeakReference<android.content.Context>, com.pixel.intelligentsearch.core.backup.BackupPasskey>? = null

@Volatile
private var cachedBackupPasskeySetUp: Pair<java.lang.ref.WeakReference<android.content.Context>, Boolean>? = null

@Composable
fun BackupRestoreScreen(
    prefs: SharedPreferences,
    onBack: () -> Unit
) = BackupRestoreScreen(prefs = prefs, onBack = onBack, onNavigate = {})

@Composable
internal fun BackupRestoreScreen(
    @Suppress("UNUSED_PARAMETER") prefs: SharedPreferences,
    onBack: () -> Unit,
    onNavigate: (Route) -> Unit
) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val viewModel = LocalSettingsViewModel.current

    val passphraseField = remember { TextFieldState() }
    // The passphrase an export in progress will use, kept in memory only while the file picker is open.
    var exportPassphrase by remember { mutableStateOf<String?>(null) }
    // Whether the export in progress was started with a passphrase. The passphrase itself is never put in saved state;
    // if Android recreates the page while the file picker is open, it comes back empty, and the export must not then
    // quietly become a this-phone-only backup.
    var exportWantsPassphrase by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var isPassphraseSavedOnChip by remember { mutableStateOf(false) }
    val appContext = context.applicationContext ?: context
    val hardwareInfo by produceState(
        initialValue = cachedBackupHardwareInfo?.takeIf { it.first.get() === appContext }?.second,
        key1 = appContext
    ) {
        if (value == null) {
            val detected = withContext(Dispatchers.IO) {
                com.pixel.intelligentsearch.core.security.HardwareSecurityDetector.detect(appContext)
            }
            cachedBackupHardwareInfo = java.lang.ref.WeakReference(appContext) to detected
            value = detected
        }
    }
    // Where this page's keys are kept: the security chip on phones with StrongBox, otherwise the processor's secure area.
    val keyHolder = hardwareInfo?.keyHolderShortName ?: "Hardware Keystore"
    var showNoPassphraseWarningDialog by remember { mutableStateOf(false) }
    // The backup passkey: when set up, every backup opens with it (and with the passphrase too, when one is given).
    // Loaded off the main thread so BackupPasskey's SharedPreferences open never blocks composition.
    var backupPasskey by remember(appContext) {
        mutableStateOf(cachedBackupPasskey?.takeIf { it.first.get() === appContext }?.second)
    }
    var passkeySetUp by remember(appContext) {
        mutableStateOf(cachedBackupPasskeySetUp?.takeIf { it.first.get() === appContext }?.second == true)
    }
    LaunchedEffect(appContext) {
        val (loadedPasskey, isSetUp) = withContext(Dispatchers.IO) {
            val pk = cachedBackupPasskey?.takeIf { it.first.get() === appContext }?.second
                ?: com.pixel.intelligentsearch.core.backup.BackupPasskey(appContext).also {
                    cachedBackupPasskey = java.lang.ref.WeakReference(appContext) to it
                }
            pk to pk.isSetUp
        }
        cachedBackupPasskeySetUp = java.lang.ref.WeakReference(appContext) to isSetUp
        backupPasskey = loadedPasskey
        passkeySetUp = isSetUp
    }
    val passkeySupported = com.pixel.intelligentsearch.core.backup.CredentialManagerPasskeyPrf.isSupported
    var showRestorePassphraseDialog by remember { mutableStateOf(false) }
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var pendingEnvelope by remember { mutableStateOf<EncryptedBackupEnvelope?>(null) }
    var dialogErrorMessage by remember { mutableStateOf<String?>(null) }
    // A passphrase restore spends seconds deriving the key; meanwhile it shows progress and can't be started again.
    var restoring by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var inspecting by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<PendingBackupExport?>(null) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var autoBackupRevision by remember { mutableIntStateOf(0) }
    // A backup carries every setting (export reveals them, restore replaces them), so the page always asks for the
    // same unlock as Manage Hidden Apps, even before any app is hidden or a passphrase saved.
    val isScreenUnlocked = rememberProtectedPageUnlock(
        title = "Unlock Encrypted Backup",
        subtitle = "Verify It’s You to Back Up or Restore Your Settings.",
        onBack = onBack,
        faceFirst = true
    )
    val backupPlayer = rememberBugdroidPlayer(BugdroidClip.BACKUP, enabled = isScreenUnlocked)
    // Only whether one is saved: the saved passphrase is never decrypted into the field. Read again after a save that
    // didn't go through, which may have kept the old passphrase or lost it.
    suspend fun refreshSavedOnChip() {
        isPassphraseSavedOnChip = withContext(Dispatchers.IO) { viewModel?.hasSavedPassphraseOnSecurityChip() } == true
    }
    var resolvingPassphrase by remember { mutableStateOf(false) }
    var activeAuthSignal by remember { mutableStateOf<android.os.CancellationSignal?>(null) }
    DisposableEffect(Unit) {
        val appContext = context.applicationContext
        onDispose {
            activeAuthSignal?.cancel()
            activeAuthSignal = null
            resolvingPassphrase = false
            pendingExport?.let { req ->
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    deleteIfNothingWritten(appContext, req.uri)
                }
            }
        }
    }
    LaunchedEffect(isScreenUnlocked) {
        if (!isScreenUnlocked) {
            activeAuthSignal?.cancel()
            activeAuthSignal = null
            resolvingPassphrase = false
            // Keep pendingExport intact across >30s SAF-picker relock so export runs once the user
            // re-unlocks; DisposableEffect.onDispose still removes the 0-byte file if they cancel & leave.
            return@LaunchedEffect
        }
        refreshSavedOnChip()
    }

    var statusNotice by remember { mutableStateOf<BackupBannerNotice?>(null) }
    // Counted, so the same message shown again still brings the page to it.
    var statusCount by remember { mutableIntStateOf(0) }
    val showStatus: (String, Boolean) -> Unit = { message, isWarning ->
        statusNotice = BackupBannerNotice(message = message, isWarning = isWarning)
        statusCount++
    }

    val performRestore: (Uri, String?) -> Unit = { targetUri, targetPass ->
        if (activity != null && viewModel != null && !restoring) {
            restoring = true
            viewModel.importBackup(
                uri = targetUri,
                passphrase = targetPass,
                onSuccess = { restoredCount ->
                    restoring = false
                    showRestorePassphraseDialog = false
                    dialogErrorMessage = null
                    if (restoredCount == 0) {
                        showStatus("Couldn’t save the restored settings. Check your storage and try again.", true)
                    } else {
                        showStatus(viewModel.restoredMessage(), false)
                    }
                },
                onError = { err ->
                    restoring = false
                    if (shouldAskForPassphrase(pendingEnvelope, err)) {
                        pendingRestoreUri = targetUri
                        dialogErrorMessage = err
                        showRestorePassphraseDialog = true
                    } else {
                        showStatus(err, true)
                    }
                }
            )
        }
    }

    val coroutineScope = rememberCoroutineScope()

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val wantsPassphrase = exportWantsPassphrase
        val chosenPassphrase = exportPassphrase
        exportPassphrase = null
        exportWantsPassphrase = false
        android.util.Log.d("BackupRestoreScreen", "exportLauncher callback: uri=$uri, activity=$activity, viewModel=$viewModel")
        if (uri == null) return@rememberLauncherForActivityResult
        // The picker's grant covers this one write; persisting it would use up Android's 512-grant cap,
        // which also holds the folders and photos chosen for file search.
        if (wantsPassphrase && chosenPassphrase.isNullOrBlank()) {
            // The passphrase was lost while the picker was open: remove the empty file and ask again.
            coroutineScope.launch(Dispatchers.IO) { deleteIfNothingWritten(context.applicationContext, uri) }
            showStatus("Type your passphrase again, then export.", true)
            return@rememberLauncherForActivityResult
        }
        if (viewModel == null || activity == null) {
            android.util.Log.e("BackupRestoreScreen", "viewModel or activity is NULL in exportLauncher (activity=$activity, viewModel=$viewModel)!")
            coroutineScope.launch(Dispatchers.IO) { deleteIfNothingWritten(context.applicationContext, uri) }
            showStatus("Couldn't export right now. Try again.", true)
            return@rememberLauncherForActivityResult
        }
        pendingExport = PendingBackupExport(uri, chosenPassphrase)
    }

    LaunchedEffect(isScreenUnlocked, pendingExport) {
        val request = pendingExport ?: return@LaunchedEffect
        if (!isScreenUnlocked) return@LaunchedEffect
        pendingExport = null
        coroutineScope.launch {
            val appContext = context.applicationContext
            if (activity == null || viewModel == null) {
                android.util.Log.e("BackupRestoreScreen", "viewModel or activity is NULL during export!")
                withContext(NonCancellable + Dispatchers.IO) { deleteIfNothingWritten(appContext, request.uri) }
                showStatus("Couldn't export right now. Try again.", true)
                return@launch
            }
            if (exporting) return@launch
            exporting = true
            val usedPassphrase = request.passphrase
            viewModel.exportBackup(
                uri = request.uri,
                passphrase = usedPassphrase,
                onSuccess = { written ->
                    exporting = false
                    android.util.Log.d("BackupRestoreScreen", "exportBackup onSuccess callback")
                    // With a passphrase, a passkey this phone can no longer read is left out of the file: what the
                    // export wrote says so ([BackupManager.exportToFile]).
                    val passkeyLeftOut = passkeySetUp && written.passphrase && !written.passkey
                    val msg = when {
                        passkeyLeftOut -> "Backup exported. It opens with your passphrase only, because your passkey isn't working on this phone. Set up the passkey again."
                        passkeySetUp && !usedPassphrase.isNullOrBlank() -> "Backup exported. It opens with your passkey or passphrase."
                        passkeySetUp -> "Backup exported. It opens with your passkey."
                        !usedPassphrase.isNullOrBlank() -> "Backup exported. It opens with your passphrase."
                        else -> "Backup exported. Without a passphrase it can only be restored on this phone."
                    }
                    showStatus(msg, passkeyLeftOut || (!passkeySetUp && usedPassphrase.isNullOrBlank()))
                },
                // The picker made the file before the export ran: don't leave it behind empty. Run with the export,
                // so it happens even if the screen is gone by then.
                cleanUp = { deleteIfNothingWritten(appContext, request.uri) },
                onError = { err ->
                    exporting = false
                    showStatus(err, true)
                }
            )
        }
    }

    // The passphrase to back up or restore with: what is typed, or else the one saved on the chip. The chip only hands
    // it over shortly after the user has verified themselves, so when that window has passed the system prompt shows
    // once. When the saved one can't be had, [onUnavailable] runs; without it the user is told why.
    // [forBackup] refuses a saved passphrase shorter than a backup allows (one saved before the minimum existed)
    // and says so, since the user can't see what is saved; a typed one goes to [onReady] for the caller to check.
    fun withPassphrase(forBackup: Boolean = false, onUnavailable: (() -> Unit)? = null, onReady: (String?) -> Unit) {
        if (resolvingPassphrase) return
        val typed = passphraseField.text.toString()
        if (typed.isNotBlank() || !isPassphraseSavedOnChip) {
            onReady(typed.ifBlank { null })
            return
        }
        resolvingPassphrase = true
        fun finish(block: () -> Unit) {
            activeAuthSignal = null
            resolvingPassphrase = false
            block()
        }
        fun load(afterPrompt: Boolean) {
            coroutineScope.launch {
                val saved = withContext(Dispatchers.IO) { viewModel?.getSavedPassphraseFromSecurityChip() }
                when {
                    !saved.isNullOrBlank() && forBackup && saved.length < AutoBackup.MIN_PASSPHRASE_LENGTH -> finish {
                        showStatus(
                            "The passphrase saved to $keyHolder is shorter than ${AutoBackup.MIN_PASSPHRASE_LENGTH} characters. Type a longer one and save it.",
                            true
                        )
                    }
                    !saved.isNullOrBlank() -> finish { onReady(saved) }
                    !afterPrompt && activity != null -> {
                        activeAuthSignal?.cancel()
                        activeAuthSignal = context.appEntryPoint.biometricSearchGate().authenticate(
                            activity = activity,
                            title = "Verify It’s You",
                            subtitle = "To Use the Passphrase Saved to $keyHolder.",
                            onSuccess = {
                                activeAuthSignal = null
                                load(afterPrompt = true)
                            },
                            onFailure = {
                                finish {
                                    if (onUnavailable != null) onUnavailable() else showStatus("Verify it’s you to use the saved passphrase.", true)
                                }
                            },
                            faceFirst = true,
                        )
                    }
                    onUnavailable != null -> finish { onUnavailable() }
                    else -> finish { showStatus("Couldn’t read the saved passphrase. Type it instead.", true) }
                }
            }
        }
        load(afterPrompt = false)
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingImportUri = uri
        }
    }

    LaunchedEffect(isScreenUnlocked, pendingImportUri) {
        val uri = pendingImportUri ?: return@LaunchedEffect
        if (!isScreenUnlocked) return@LaunchedEffect
        pendingImportUri = null
        coroutineScope.launch {
            if (activity == null || restoring || inspecting) return@launch
            inspecting = true
            val inspectResult = try {
                withContext(Dispatchers.IO) {
                    viewModel?.inspectBackupEnvelope(uri)
                }
            } finally {
                inspecting = false
            }
            if (inspectResult == null || inspectResult.isFailure) {
                val errorMsg = inspectResult?.exceptionOrNull()?.localizedMessage
                    ?: "That file couldn’t be opened as a backup."
                showStatus(errorMsg, true)
                return@launch
            }

            val envelope = inspectResult.getOrNull()
            pendingEnvelope = envelope
            val needsPass = envelope?.opensWithPassphrase == true
            val askForPassphrase = {
                pendingRestoreUri = uri
                dialogErrorMessage = null
                showRestorePassphraseDialog = true
            }
            val passkeySlot = envelope?.passkeySlot
            if (passkeySlot != null && passkeySupported) {
                // Android's passkey sheet, then the screen lock; the passphrase is the way in when that doesn't work.
                restoring = true
                val pk = backupPasskey ?: withContext(Dispatchers.IO) {
                    com.pixel.intelligentsearch.core.backup.BackupPasskey(appContext).also {
                        cachedBackupPasskey = java.lang.ref.WeakReference(appContext) to it
                    }
                }.also { backupPasskey = it }
                val key = try {
                    pk.unlock(activity, passkeySlot)
                } catch (e: com.pixel.intelligentsearch.core.backup.PasskeyException) {
                    restoring = false
                    if (!e.cancelled) showStatus(e.message ?: "Couldn't use the passkey", true)
                    if (needsPass) askForPassphrase()
                    return@launch
                } catch (e: Throwable) {
                    restoring = false
                    throw e
                }
                viewModel?.importBackupWithPasskeyKey(
                    uri = uri,
                    key = key,
                    onSuccess = { restoredCount ->
                        restoring = false
                        if (restoredCount == 0) {
                            showStatus("Couldn’t save the restored settings. Check your storage and try again.", true)
                        } else {
                            showStatus(viewModel.restoredMessage(), false)
                        }
                    },
                    onError = { err ->
                        restoring = false
                        showStatus(err, true)
                        if (needsPass) askForPassphrase()
                    }
                ) ?: run { restoring = false }
            } else if (passkeySlot != null && !needsPass) {
                showStatus("This backup opens with a passkey, which needs Android 14 or later.", true)
            } else if (needsPass) {
                // The typed or saved passphrase, as for an export; if the saved one can't be had, the user types it.
                withPassphrase(onUnavailable = askForPassphrase) { chosen ->
                    if (chosen != null) performRestore(uri, chosen) else askForPassphrase()
                }
            } else {
                performRestore(uri, null)
            }
        }
    }

    if (!isScreenUnlocked) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                SettingsTopBar("Encrypted Backup", onBack)
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(16.dp)
            ) {
                MatteShell(
                    shape = RoundedCornerShape(24.dp),
                    containerColor = MaterialTheme.colorScheme.pageTrack(0.5f),
                    border = null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("backup_locked_state")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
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
                            text = "Unlock Encrypted Backup",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Use Fingerprint, Face Unlock or Your Screen Lock to Export, Restore or Configure Encrypted Backups.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
        return
    }

    if (showRestorePassphraseDialog) {
        val restoreUri = pendingRestoreUri
        if (restoreUri != null) {
            RestorePassphraseDialog(
                restoreUri = restoreUri,
                envelope = pendingEnvelope,
                restoring = restoring,
                errorMessage = dialogErrorMessage,
                onClearError = { dialogErrorMessage = null },
                onConfirm = { typedPassphrase -> performRestore(restoreUri, typedPassphrase) },
                onDismiss = {
                    if (!restoring) {
                        showRestorePassphraseDialog = false
                        dialogErrorMessage = null
                    }
                }
            )
        }
    }

    if (showNoPassphraseWarningDialog) {
        AlertDialog(
            onDismissRequest = { showNoPassphraseWarningDialog = false },
            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
            icon = {
                Icon(
                    imageVector = Symbols.Outlined.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(28.dp)
                )
            },
            title = {
                ProtectedDialogWindowEffect(alwaysProtect = true)
                Text(
                    "No Passphrase Set",
                    fontWeight = FontWeight.Bold,
                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex
                )
            },
            text = {
                Text(
                    "Without a passphrase, this backup is locked to this phone's $keyHolder. It can't be restored on another phone, or on this one after Intelligent Search is reinstalled or its data is cleared. Do you want to set a passphrase first?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (exporting) return@Button
                        showNoPassphraseWarningDialog = false
                        exportWantsPassphrase = false
                        exportPassphrase = null
                        exportLauncher.launch("intelligent_search_backup_${System.currentTimeMillis()}.json")
                    },
                    enabled = !exporting,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Export Anyway", fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showNoPassphraseWarningDialog = false
                    },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Set Passphrase", fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex)
                }
            }
        )
    }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar(
                title = "Encrypted Backup",
                onBack = onBack,
                actions = {
                    IconButton(
                        onClick = { onNavigate(Route.DeviceHealth(initialTab = DEVICE_HEALTH_TAB_SECURITY)) },
                        modifier = Modifier.size(48.dp).testTag("backup_hardware_security_link")
                    ) {
                        Icon(
                            imageVector = Symbols.Outlined.VerifiedUser,
                            contentDescription = "Hardware Security",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            )
        }
    ) { padding ->
        val scrollState = rememberScrollState()
        // Messages show above the first card, out of sight from further down the page.
        LaunchedEffect(statusCount) { if (statusCount > 0) scrollState.animateScrollTo(0) }
        CardsAboveBugdroid(
            scrollState = scrollState,
            modifier = Modifier.fillMaxSize().padding(padding),
            // Below Android 13 the bugdroid video can't be shown (see isBugdroidVideoSupported), so neither are the
            // room kept for it and the shadows under its feet.
            bugdroid = if (isBugdroidVideoSupported) { { BackupBugdroid(backupPlayer) } } else null
        ) {
            statusNotice?.let { notice ->
                BackupStatusBanner(
                    message = notice.message,
                    isWarning = notice.isWarning,
                    onDismiss = { statusNotice = null }
                )
            }

            val passphraseCardBlock: @Composable () -> Unit = {
                PassphraseCard(
                    passphraseField = passphraseField,
                    backupPasskey = backupPasskey,
                    passkeySetUp = passkeySetUp,
                    passkeySupported = passkeySupported,
                    onPasskeyChanged = {
                        passkeySetUp = it
                        cachedBackupPasskeySetUp = java.lang.ref.WeakReference(appContext) to it
                        autoBackupRevision++
                    },
                    isPassphraseSavedOnChip = isPassphraseSavedOnChip,
                    hardwareInfo = hardwareInfo,
                    keyHolder = keyHolder,
                    viewModel = viewModel,
                    onStatusMessage = showStatus,
                    onPassphraseSavedOnChip = { isPassphraseSavedOnChip = true },
                    onAutoBackupRekeyed = { autoBackupRevision++ },
                    onPassphraseCleared = {
                        coroutineScope.launch {
                            val cleared = viewModel?.clearSavedPassphraseFromSecurityChipResult() == true
                            refreshSavedOnChip()
                            if (cleared) {
                                showStatus("Passphrase removed from $keyHolder.", false)
                            } else {
                                showStatus("Couldn’t completely remove the saved passphrase from $keyHolder.", true)
                            }
                        }
                    },
                    onRefreshSavedOnChip = { refreshSavedOnChip() },
                    exporting = exporting,
                    inspecting = inspecting,
                    restoring = restoring,
                    modalObscured = showRestorePassphraseDialog || showNoPassphraseWarningDialog
                )
            }

            val backupActionsBlock: @Composable () -> Unit = {
                SettingsCard(modifier = Modifier.testTag("backup_card_export")) {
                    BackupCardTitle("Export Configuration")
                    BackupCardDescription("Settings, Widgets, Hidden Apps, Shortcuts and History.")
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = {
                            if (exporting) return@Button
                            withPassphrase(forBackup = true) { chosen ->
                                if (chosen == null && passkeySetUp) {
                                    // The passkey alone opens it on any phone signed in to the password manager.
                                    exportPassphrase = null
                                    exportWantsPassphrase = false
                                    exportLauncher.launch("intelligent_search_backup_${System.currentTimeMillis()}.json")
                                } else if (chosen == null) {
                                    showNoPassphraseWarningDialog = true
                                } else if (chosen.length < AutoBackup.MIN_PASSPHRASE_LENGTH) {
                                    // A portable backup can be attacked offline, so its passphrase needs some length.
                                    showStatus("Use a passphrase of at least ${AutoBackup.MIN_PASSPHRASE_LENGTH} characters.", true)
                                } else {
                                    exportPassphrase = chosen
                                    exportWantsPassphrase = true
                                    exportLauncher.launch("intelligent_search_backup_${System.currentTimeMillis()}.json")
                                }
                            }
                        },
                        enabled = !exporting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(percent = 50)
                    ) {
                        Icon(Symbols.Filled.FileDownload, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (exporting) "Exporting…" else "Export Encrypted Backup", fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex)
                    }
                }

                SettingsCard(modifier = Modifier.testTag("backup_card_restore")) {
                    BackupCardTitle("Restore from Backup")
                    BackupCardDescription("Checked Before Anything Is Restored.")
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = {
                            if (restoring || inspecting) return@OutlinedButton
                            importLauncher.launch(arrayOf("application/json", "*/*"))
                        },
                        enabled = !restoring && !inspecting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(percent = 50)
                    ) {
                        Icon(Symbols.Filled.FileUpload, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (restoring) "Restoring…" else "Select Backup to Restore", fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex)
                    }
                }

                AutoBackupCard(
                    passkeySetUp = passkeySetUp,
                    externalRevision = autoBackupRevision,
                    obtainPassphrase = { onReady -> withPassphrase(forBackup = true, onReady = onReady) },
                    onStatusMessage = showStatus
                )
            }

            val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
            val startInsetDp = padding.calculateLeftPadding(androidx.compose.ui.platform.LocalLayoutDirection.current) + 16.dp
            androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val twoPaneSplit = if (maxWidth >= 680.dp) {
                    posture.verticalSplit(
                        containerWidthDp = maxWidth,
                        containerStartOffsetDp = startInsetDp,
                        minGapDp = if (posture.isBookPosture) 28.dp else 20.dp,
                        minLeftDp = 310.dp,
                        minRightDp = 310.dp,
                        fallbackLeftFraction = 0.50f,
                        allowWithoutHinge = true
                    )
                } else {
                    null
                }
                if (twoPaneSplit != null) {
                    com.pixel.intelligentsearch.core.ui.FoldableTwoPaneRow(
                        split = twoPaneSplit,
                        left = {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                passphraseCardBlock()
                            }
                        },
                        right = {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                backupActionsBlock()
                            }
                        }
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        passphraseCardBlock()
                        backupActionsBlock()
                    }
                }
            }
        }
    }
}

@Composable
private fun PassphraseCard(
    passphraseField: TextFieldState,
    backupPasskey: com.pixel.intelligentsearch.core.backup.BackupPasskey?,
    passkeySetUp: Boolean,
    passkeySupported: Boolean,
    onPasskeyChanged: (Boolean) -> Unit,
    isPassphraseSavedOnChip: Boolean,
    hardwareInfo: com.pixel.intelligentsearch.core.security.SecurityHardwareInfo?,
    keyHolder: String,
    viewModel: SettingsViewModel?,
    onStatusMessage: (String, Boolean) -> Unit,
    onPassphraseSavedOnChip: () -> Unit,
    onAutoBackupRekeyed: () -> Unit,
    onPassphraseCleared: () -> Unit,
    onRefreshSavedOnChip: suspend () -> Unit,
    exporting: Boolean,
    inspecting: Boolean,
    restoring: Boolean,
    modalObscured: Boolean
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val hapticEngine = remember(context) { com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context) }
    val passphrase by remember(passphraseField) { derivedStateOf { passphraseField.text.toString() } }
    var saveAuthSignal by remember { mutableStateOf<android.os.CancellationSignal?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            saveAuthSignal?.cancel()
            saveAuthSignal = null
        }
    }
    var passphraseVisible by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    SettingsCard(modifier = Modifier.testTag("backup_card_passphrase")) {
        EncryptedBackupVaultHeader(
            description = encryptionCardDescription(passkeySupported, passkeySetUp, keyHolder),
            exporting = exporting,
            inspecting = inspecting,
            restoring = restoring,
            keyHolder = keyHolder,
            passkeySetUp = passkeySetUp,
            isPassphraseSavedOnChip = isPassphraseSavedOnChip,
            modalObscured = modalObscured
        )
        // A passkey first, the passphrase as the other way in (or the only one, below Android 14).
        if (backupPasskey != null) {
            PasskeyRow(
                passkey = backupPasskey,
                passkeySetUp = passkeySetUp,
                supported = passkeySupported,
                onChanged = onPasskeyChanged,
                onStatusMessage = onStatusMessage
            )
        } else if (passkeySupported) {
            // Preserve identical button geometry while BackupPasskey initializes off the main thread.
            androidx.compose.foundation.layout.Column(modifier = Modifier.testTag("backup_passkey")) {
                FilledTonalButton(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp),
                    shape = RoundedCornerShape(percent = 50)
                ) {
                    Icon(Symbols.Outlined.Key, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Create Passkey")
                }
            }
        }
        // Autofill's highlight is drawn over the whole field, so clipping the field to its own pill shape makes
        // the highlight a pill; the colour is a light, see-through tint of the theme instead of yellow.
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.text.LocalAutofillHighlightBrush provides androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))) {
            OutlinedSecureTextField(
                state = passphraseField,
                placeholder = {
                    Text(
                        if (isPassphraseSavedOnChip) "Saved to $keyHolder · Type to Replace" else "Enter Passphrase (Optional)",
                        fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                        fontSize = 14.sp
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Symbols.Outlined.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (passphrase.isNotEmpty()) {
                            IconButton(onClick = { passphraseField.clearText() }, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    imageVector = Symbols.Filled.Close,
                                    contentDescription = "Clear",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        IconButton(onClick = { passphraseVisible = !passphraseVisible }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                imageVector = if (passphraseVisible) Symbols.Outlined.Visibility else Symbols.Outlined.VisibilityOff,
                                contentDescription = if (passphraseVisible) "Hide passphrase" else "Show passphrase",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                },
                textObfuscationMode = if (passphraseVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                // Password type keeps the keyboard from learning or suggesting the passphrase, even when shown.
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    // Accessibility services read bullets, not the passphrase, while it is hidden.
                    .secretForAccessibility(passphraseField.text.length, hidden = !passphraseVisible),
                shape = RoundedCornerShape(percent = 50),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )
            )
        }
        // Export and automatic backup refuse a shorter passphrase, so it can't be saved either; this says why
        // the button below stays off.
        val passphraseLongEnough = passphrase.isNotBlank() && passphrase.length >= AutoBackup.MIN_PASSPHRASE_LENGTH
        if (passphrase.isNotEmpty() && !passphraseLongEnough) {
            BackupCardDescription("Use a Passphrase of at Least ${AutoBackup.MIN_PASSPHRASE_LENGTH} Characters.")
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(
                onClick = {
                    if (saving) return@FilledTonalButton
                    if (passphraseLongEnough) {
                        val toSave = passphrase
                        saving = true
                        // The chip's key only works shortly after the user has verified themselves; when that
                        // window has passed (or the page opened without a prompt) the system prompt shows once
                        // and the save is tried again.
                        fun save(afterPrompt: Boolean) {
                            coroutineScope.launch {
                                var waitingForAuth = false
                                try {
                                    // StrongBox key generation and the commit() are slow; keep them off the main thread.
                                    val outcome = withContext(Dispatchers.IO) { viewModel?.savePassphraseToSecurityChip(toSave) }
                                    when {
                                        outcome == com.pixel.intelligentsearch.core.security.StrongBoxSecurityManager.PassphraseSave.SAVED -> {
                                            onPassphraseSavedOnChip()
                                            // Entered once, then gone: the passphrase lives only on the chip now.
                                            passphraseField.clearText()
                                            passphraseVisible = false
                                            hapticEngine.performPredictiveBackHaptic()
                                            onStatusMessage("Passphrase saved to $keyHolder.", false)
                                            // Weekly backups keep the passphrase they were turned on with until told
                                            // otherwise; moved to this one, they open with what the user now knows.
                                            // Deriving the key takes seconds, so it runs off the main thread and
                                            // finishes even if the page is left.
                                            val rekeyed = withContext(NonCancellable + Dispatchers.IO) {
                                                val autoBackup = AutoBackup(context.applicationContext)
                                                val folder = autoBackup.folderUri
                                                if (autoBackup.isEnabled && autoBackup.usesPassphrase && folder != null) {
                                                    autoBackup.enable(folder, toSave.toCharArray(), rekeying = true)
                                                } else null
                                            }
                                            if (rekeyed != null) {
                                                if (rekeyed) onAutoBackupRekeyed()
                                                onStatusMessage(
                                                    if (rekeyed) "Weekly backups now use this passphrase." else "Weekly backups still use your earlier passphrase.",
                                                    !rekeyed
                                                )
                                            }
                                        }
                                        outcome == com.pixel.intelligentsearch.core.security.StrongBoxSecurityManager.PassphraseSave.NEEDS_AUTHENTICATION && !afterPrompt -> {
                                            val currentActivity = context.findActivity()
                                            if (currentActivity == null) {
                                                onStatusMessage("Couldn’t save the passphrase to $keyHolder.", true)
                                                onRefreshSavedOnChip()
                                            } else {
                                                waitingForAuth = true
                                                saveAuthSignal?.cancel()
                                                saveAuthSignal = context.appEntryPoint.biometricSearchGate().authenticate(
                                                    activity = currentActivity,
                                                    title = "Verify It’s You",
                                                    subtitle = "To Save the Passphrase to $keyHolder.",
                                                    onSuccess = {
                                                        saveAuthSignal = null
                                                        save(afterPrompt = true)
                                                    },
                                                    onFailure = {
                                                        saveAuthSignal = null
                                                        onStatusMessage("Verify it’s you to save the passphrase.", true)
                                                        coroutineScope.launch {
                                                            try {
                                                                onRefreshSavedOnChip()
                                                            } finally {
                                                                saving = false
                                                            }
                                                        }
                                                    },
                                                    faceFirst = true,
                                                )
                                            }
                                        }
                                        else -> {
                                            onStatusMessage("Couldn’t save the passphrase to $keyHolder.", true)
                                            onRefreshSavedOnChip()
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    saving = false
                                    throw e
                                } finally {
                                    if (!waitingForAuth) saving = false
                                }
                            }
                        }
                        save(afterPrompt = false)
                    } else {
                        onStatusMessage("Use a passphrase of at least ${AutoBackup.MIN_PASSPHRASE_LENGTH} characters.", true)
                    }
                },
                shape = RoundedCornerShape(percent = 50),
                modifier = Modifier.weight(1f),
                enabled = passphraseLongEnough && !saving
            ) {
                Icon(
                    imageVector = Symbols.Outlined.Security,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    if (saving) "Saving…" else if (isPassphraseSavedOnChip && passphrase.isBlank()) "Saved to $keyHolder" else "Save to $keyHolder",
                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            if (isPassphraseSavedOnChip) {
                OutlinedButton(
                    onClick = onPassphraseCleared,
                    enabled = !saving,
                    shape = RoundedCornerShape(percent = 50)
                ) {
                    Text(
                        "Clear",
                        fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                        fontSize = 13.sp
                    )
                }
            }
        }

        if (isPassphraseSavedOnChip) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Symbols.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                val info = hardwareInfo
                Text(
                    if (info != null) "Secured with ${info.keyHolderName} (${info.deviceDisplayName})"
                    else "Secured with Hardware Security",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun RestorePassphraseDialog(
    restoreUri: Uri,
    envelope: EncryptedBackupEnvelope?,
    restoring: Boolean,
    errorMessage: String?,
    onClearError: () -> Unit,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val dialogPassphraseField = remember(restoreUri) { TextFieldState() }
    var dialogPassphraseVisible by remember(restoreUri) { mutableStateOf(false) }
    val latestOnClearError by rememberUpdatedState(onClearError)
    val clearErrorTransformation = remember { InputTransformation { latestOnClearError() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(
            dismissOnBackPress = !restoring,
            dismissOnClickOutside = !restoring
        ),
        title = {
            ProtectedDialogWindowEffect(alwaysProtect = true)
            Text(
                "Enter Backup Passphrase",
                fontWeight = FontWeight.Bold,
                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "This backup is protected with encryption. Enter the passphrase to restore your settings and customizations.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                envelope?.let { env ->
                    if (!env.hardwareChip.isNullOrBlank() || !env.deviceModel.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                // These come from the file's unencrypted header, so they're shown as claims only.
                                Text(
                                    "Made on:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (!env.hardwareChip.isNullOrBlank()) {
                                    Text(
                                        "Security Chip: ${env.hardwareChip.take(60)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (!env.deviceModel.isNullOrBlank()) {
                                    Text(
                                        "Device: ${env.deviceModel.take(60)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.text.LocalAutofillHighlightBrush provides androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))) {
                    OutlinedSecureTextField(
                        state = dialogPassphraseField,
                        inputTransformation = clearErrorTransformation,
                        placeholder = { Text("Enter Passphrase", fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex, fontSize = 14.sp) },
                        leadingIcon = {
                            Icon(
                                imageVector = Symbols.Outlined.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        trailingIcon = {
                            IconButton(onClick = { dialogPassphraseVisible = !dialogPassphraseVisible }, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    imageVector = if (dialogPassphraseVisible) Symbols.Outlined.Visibility else Symbols.Outlined.VisibilityOff,
                                    contentDescription = if (dialogPassphraseVisible) "Hide passphrase" else "Show passphrase",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        textObfuscationMode = if (dialogPassphraseVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                        // Password type keeps the keyboard from learning or suggesting the passphrase, even when shown.
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        // Accessibility services read bullets, not the passphrase, while it is hidden.
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(percent = 50))
                            .secretForAccessibility(dialogPassphraseField.text.length, hidden = !dialogPassphraseVisible),
                        shape = RoundedCornerShape(percent = 50),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(dialogPassphraseField.text.toString()) },
                enabled = !restoring,
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(if (restoring) "Restoring…" else "Restore", fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !restoring,
                shape = RoundedCornerShape(16.dp)
            ) {
                Text("Cancel", fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex)
            }
        }
    )
}

/** Space around the page's content. The bugdroid, when shown, goes down to the bottom edge instead. */
private val BACKUP_PAGE_PADDING = 16.dp

/** Space between the last card and the bugdroid's view; the video keeps its own margin around the character. */
private val BUGDROID_GAP = 4.dp

/**
 * The bugdroid's height limits. Below [BUGDROID_MIN_HEIGHT] it would be too small to make out, so the page scrolls
 * instead; at [BUGDROID_MAX_HEIGHT] (its full size) any room left stays empty below it.
 */
internal val BUGDROID_MIN_HEIGHT = 120.dp
internal val BUGDROID_MAX_HEIGHT = 340.dp

/**
 * The page's [cards] with [bugdroid] below them. The bugdroid gets the room the cards leave on the visible page,
 * within [BUGDROID_MIN_HEIGHT]..[BUGDROID_MAX_HEIGHT], so where everything fits the page doesn't scroll and shows the
 * whole bugdroid, legs included. Where the cards leave less than the minimum (large text, display zoom, short
 * screens) the page is taller than the screen and scrolls. The video's fitting keeps the whole character (key, head,
 * arms and legs) inside whatever height it gets.
 */
@Composable
private fun CardsAboveBugdroid(
    scrollState: ScrollState,
    modifier: Modifier,
    bugdroid: (@Composable () -> Unit)?,
    cards: @Composable ColumnScope.() -> Unit
) {
    Layout(
        contents = listOf({ Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = cards) }, bugdroid ?: {}),
        modifier = modifier
            .verticalScroll(scrollState)
            // The video keeps its own margin below the character, so the bugdroid needs no padding under it.
            .padding(
                start = BACKUP_PAGE_PADDING,
                top = BACKUP_PAGE_PADDING,
                end = BACKUP_PAGE_PADDING,
                bottom = if (bugdroid == null) BACKUP_PAGE_PADDING else 0.dp
            )
    ) { (cardMeasurables, bugdroidMeasurables), constraints ->
        val width = constraints.maxWidth
        val cardPlaceables = cardMeasurables.map { it.measure(Constraints(maxWidth = width)) }
        val cardsHeight = cardPlaceables.sumOf { it.height }
        val gap = if (bugdroidMeasurables.isEmpty()) 0 else BUGDROID_GAP.roundToPx()
        // verticalScroll lifts only the maximum height, so the minimum is still the visible page, less the padding.
        val bugdroidHeight = (constraints.minHeight - cardsHeight - gap)
            .coerceIn(BUGDROID_MIN_HEIGHT.roundToPx(), BUGDROID_MAX_HEIGHT.roundToPx())
        val bugdroidPlaceables = bugdroidMeasurables.map { it.measure(Constraints.fixed(width, bugdroidHeight)) }
        val height = cardsHeight + gap + bugdroidPlaceables.sumOf { it.height }
        layout(width, height.coerceAtLeast(constraints.minHeight)) {
            cardPlaceables.fold(0) { y, placeable -> placeable.place(0, y); y + placeable.height }
            bugdroidPlaceables.forEach { it.place(0, cardsHeight + gap) }
        }
    }
}

/** The backup bugdroid holding its key, standing on the shadows it casts (see [BugdroidPlayer]). */
@Composable
private fun BackupBugdroid(player: BugdroidVideo?) {
    Box(modifier = Modifier.fillMaxSize().testTag("backup_bugdroid"), contentAlignment = Alignment.Center) {
        BugdroidPlayer(
            player = player,
            clip = BugdroidClip.BACKUP,
            modifier = Modifier.fillMaxSize().testTag("backup_bugdroid_shadow"),
            scaleFactor = 1.0f
        )
    }
}

/**
 * Removes a backup file the picker made when nothing was written to it, so a failed export leaves no empty file behind.
 * A file that holds something is kept: it may be an older backup the user picked to replace, untouched because the
 * export failed before writing.
 */
private fun deleteIfNothingWritten(context: android.content.Context, uri: Uri) {
    runCatching {
        val size = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
        if (size == 0L) android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)
    }
}

/**
 * Whether a failed restore should ask for the passphrase (again). Only a backup made with a passphrase can be
 * opened by typing one; an older file's error also mentions a passphrase, and asking for it there would loop.
 */
internal fun shouldAskForPassphrase(envelope: EncryptedBackupEnvelope?, error: String): Boolean =
    envelope?.opensWithPassphrase == true &&
        (error.contains("passphrase", ignoreCase = true) || error.contains("tag mismatch", ignoreCase = true))

/** What the Encryption card says: how backups made now can be restored. */
internal fun encryptionCardDescription(passkeySupported: Boolean, passkeySetUp: Boolean, keyHolder: String): String = when {
    passkeySetUp -> "Backups Open with Your Passkey on Any Phone Signed In to Your Password Manager. A Passphrase Adds a Second Way In."
    passkeySupported -> "Restore on Any Phone with a Passkey or Passphrase. Without Either, Backups Open Only on This Phone."
    else -> "Set a Passphrase to Restore Your Backup on Any Phone. If Left Blank, the Backup Is Encrypted with a Key in This Phone's $keyHolder and Can Only Be Restored on This Phone."
}

/**
 * The title of a card on this page, in the style every card's own title uses ([SettingsCard]'s title: primary, bold
 * titleMedium), so Encrypted Backup reads as part of the same app as Widget Customization. A heading, so TalkBack can
 * jump from card to card. It sits 2dp above its [BackupCardDescription] (whose own 2dp makes a 4dp pair), which keeps
 * the four cards and the whole bugdroid on one Pixel Pro XL screen with titleMedium's taller line.
 */
@Composable
internal fun BackupCardTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 2.dp)
            .semantics { heading() }
    )
}

/**
 * The explanation under a [BackupCardTitle], in the subtext's font and color. It keeps the smaller bodySmall size: the
 * page is laid out to fit one screen with the bugdroid below its cards.
 */
@Composable
internal fun BackupCardDescription(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
    )
}

/**
 * Sculpted Material 3 Expressive Encryption card header integrating the live 3D particle vault
 * presence (true 3D parametric Möbius strip at rest, gravitational Converging sphere while
 * exporting/sealing, and tilted latitude-band Reading scanner while inspecting or restoring).
 * Docks beside the title/description on standard phones so all four cards and the full Backup
 * Bugdroid fit on one Pixel Pro XL screen without scrolling, and stacks cleanly at large font
 * scales or narrow widths. Clean slop-bounded taps cycle preview modes without misfiring after
 * particle-parting drags, and pauses automatically while the IME or a dialog is visible (NG Designs).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EncryptedBackupVaultHeader(
    description: String,
    exporting: Boolean,
    inspecting: Boolean,
    restoring: Boolean,
    keyHolder: String,
    passkeySetUp: Boolean,
    isPassphraseSavedOnChip: Boolean,
    modalObscured: Boolean
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val view = LocalView.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    val imeVisible = WindowInsets.isImeVisible
    val stagePaused = imeVisible || modalObscured || !windowFocused
    var previewMode by remember { mutableStateOf(ParticlePresenceMode.DraftingMobius) }
    val busy = exporting || inspecting || restoring
    val activeMode = when {
        exporting -> ParticlePresenceMode.Converging
        inspecting || restoring -> ParticlePresenceMode.Reading
        else -> previewMode
    }
    val statusLabel = when {
        exporting -> "Sealing AES-256"
        inspecting -> "Verifying Archive"
        restoring -> "Restoring Vault"
        passkeySetUp -> "Passkey Protected"
        isPassphraseSavedOnChip -> "$keyHolder Protected"
        else -> "AES-256-GCM"
    }
    val modeStateLabel = when (activeMode) {
        ParticlePresenceMode.DraftingMobius -> "Möbius vault stream"
        ParticlePresenceMode.Converging -> "Sealing sphere"
        ParticlePresenceMode.Reading -> "Verifying scanner"
    }
    val cyclePreview = remember(context, view) {
        {
            com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.playButtonTap(context, view)
            previewMode = when (previewMode) {
                ParticlePresenceMode.DraftingMobius -> ParticlePresenceMode.Converging
                ParticlePresenceMode.Converging -> ParticlePresenceMode.Reading
                ParticlePresenceMode.Reading -> ParticlePresenceMode.DraftingMobius
            }
        }
    }

    val stageModifier = Modifier
        .testTag("backup_vault_hero")
        .clip(RoundedCornerShape(18.dp))
        .semantics {
            contentDescription = "Encrypted backup vault graphic, $statusLabel"
            stateDescription = modeStateLabel
            if (!busy) {
                role = Role.Button
                onClick(label = "Preview next vault state") {
                    cyclePreview()
                    true
                }
            }
        }
        .then(
            if (!busy) {
                // Slop-bounded tap detector: dragging to magnetically part particles never fires mode cycle!
                Modifier.pointerInput(cyclePreview) {
                    detectTapGestures(onTap = { cyclePreview() })
                }
            } else {
                Modifier
            }
        )

    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier.fillMaxWidth()
    ) {
        val dockInline = maxWidth >= 328.dp && density.fontScale < 1.35f
        if (dockInline) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Encryption",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = scheme.primary,
                            fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                            modifier = Modifier.semantics { heading() }
                        )
                        Surface(
                            shape = RoundedCornerShape(percent = 50),
                            color = scheme.primaryContainer
                        ) {
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onPrimaryContainer,
                                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                        color = scheme.onSurfaceVariant
                    )
                }
                Box(
                    modifier = stageModifier
                        .width(104.dp)
                        .height(72.dp)
                ) {
                    ParticlePresenceVaultStage(
                        mode = activeMode,
                        paused = stagePaused,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Encryption",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = scheme.primary,
                        fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                        modifier = Modifier.semantics { heading() }
                    )
                    Surface(
                        shape = RoundedCornerShape(percent = 50),
                        color = scheme.primaryContainer
                    ) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onPrimaryContainer,
                            fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                    color = scheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = stageModifier
                        .fillMaxWidth()
                        .height(104.dp)
                ) {
                    ParticlePresenceVaultStage(
                        mode = activeMode,
                        paused = stagePaused,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

/**
 * Persistent, dismissible inline status banner replacing vanishing Toasts for critical backup and security feedback.
 */
@Composable
internal fun BackupStatusBanner(
    message: String,
    isWarning: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val container = if (isWarning) scheme.errorContainer else scheme.secondaryContainer
    val content = if (isWarning) scheme.onErrorContainer else scheme.onSecondaryContainer
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = container,
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("backup_status_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, end = 6.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isWarning) Symbols.Outlined.Warning else Symbols.Filled.CheckCircle,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                color = content,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Symbols.Outlined.Close,
                    contentDescription = "Dismiss status",
                    tint = content,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

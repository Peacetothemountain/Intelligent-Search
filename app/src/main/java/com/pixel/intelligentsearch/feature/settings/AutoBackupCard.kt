package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.pixel.intelligentsearch.core.backup.AutoBackup
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.secretForAccessibility
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.launch

@Immutable
private data class AutoBackupUiState(
    val enabled: Boolean = false,
    val folderName: String? = null,
    val lastSuccessMs: Long = 0L,
    val lastFailure: String? = null
)

/** Cached AutoBackup handle and last-known status per application context so opening Encrypted Backup does no SharedPrefs IPC on Main. */
@Volatile
private var cachedAutoBackup: Pair<java.lang.ref.WeakReference<android.content.Context>, AutoBackup>? = null

@Volatile
private var cachedAutoBackupUiState: Pair<java.lang.ref.WeakReference<android.content.Context>, AutoBackupUiState>? = null

private fun resolveAutoBackup(appContext: android.content.Context): AutoBackup =
    cachedAutoBackup?.takeIf { it.first.get() === appContext }?.second
        ?: AutoBackup(appContext).also { cachedAutoBackup = java.lang.ref.WeakReference(appContext) to it }

/**
 * The Automatic Backup card of the Encrypted Backup page. Turning it on asks for a folder and uses the backup passkey
 * when one is set up ([passkeySetUp]) and the passphrase typed above when there is one, so the weekly backups restore on
 * any phone with either.
 */
@Composable
internal fun AutoBackupCard(
    passkeySetUp: Boolean = false,
    externalRevision: Int = 0,
    obtainPassphrase: (onReady: (String?) -> Unit) -> Unit,
    onStatusMessage: ((String, Boolean) -> Unit)? = null
) {
    val context = LocalContext.current
    val appContext = context.applicationContext ?: context
    val scope = rememberCoroutineScope()
    var cardNotice by remember { mutableStateOf<BackupBannerNotice?>(null) }
    var showInlinePassphrasePrompt by remember { mutableStateOf(false) }
    val inlinePassphraseField = remember { TextFieldState() }
    var inlinePassphraseVisible by remember { mutableStateOf(false) }
    val inlinePassphrase by remember(inlinePassphraseField) { derivedStateOf { inlinePassphraseField.text.toString() } }

    fun publishStatus(message: String, isWarning: Boolean) {
        if (onStatusMessage != null) {
            onStatusMessage(message, isWarning)
        } else {
            cardNotice = BackupBannerNotice(message, isWarning)
        }
    }
    // Bumped after every change so the status below is read again.
    var revision by remember { mutableIntStateOf(0) }
    val stateVersion = revision + externalRevision
    // Work can also finish while the card is away (the weekly job, or a run that outlived the card), so the status
    // is read again whenever the page comes back.
    LifecycleResumeEffect(appContext) {
        revision++
        onPauseOrDispose { }
    }
    var isRunning by remember { mutableStateOf(false) }
    var enabling by remember { mutableStateOf(false) }
    // SharedPreferences + DocumentsProvider queries run off the main thread in one batch.
    val uiState by produceState(
        initialValue = cachedAutoBackupUiState?.takeIf { it.first.get() === appContext }?.second ?: AutoBackupUiState(),
        appContext, stateVersion, passkeySetUp
    ) {
        val loaded = withContext(Dispatchers.IO) {
            val ab = resolveAutoBackup(appContext)
            AutoBackupUiState(
                enabled = ab.isEnabled,
                folderName = ab.folderName(),
                lastSuccessMs = ab.lastSuccessMs,
                lastFailure = ab.lastFailure
            )
        }
        cachedAutoBackupUiState = java.lang.ref.WeakReference(appContext) to loaded
        value = loaded
    }
    val enabled = uiState.enabled
    val folderName = uiState.folderName
    val lastSuccess = uiState.lastSuccessMs
    val lastFailure = uiState.lastFailure

    // The passphrase chosen for turning backups on, in memory only while the folder picker is open.
    var pendingPassphrase by remember { mutableStateOf<String?>(null) }
    // Whether the user started enabling with a passphrase; saved across recreation so a lost passphrase refuses to
    // quietly downgrade to passkey-only automatic backups.
    var pendingWantsPassphrase by rememberSaveable { mutableStateOf(false) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        val passphrase = pendingPassphrase.orEmpty()
        val wantsPassphrase = pendingWantsPassphrase
        pendingPassphrase = null
        pendingWantsPassphrase = false
        if (folder == null) return@rememberLauncherForActivityResult
        // The passphrase isn't kept in saved state, so if Android recreated the page while the picker was open it is
        // empty now; ask again rather than downgrade to passkey-only or turn on backups nobody can restore.
        if (wantsPassphrase && passphrase.length < AutoBackup.MIN_PASSPHRASE_LENGTH) {
            showInlinePassphrasePrompt = true
            publishStatus("Type your passphrase again, then choose the folder.", true)
            return@rememberLauncherForActivityResult
        }
        // With a passkey and no passphrase, the passkey alone protects the backups.
        if (!wantsPassphrase && passphrase.isEmpty() && passkeySetUp) {
            if (enabling) return@rememberLauncherForActivityResult
            enabling = true
            scope.launch {
                val turnedOn = try {
                    withContext(NonCancellable + Dispatchers.IO) { resolveAutoBackup(appContext).enableWithPasskey(folder) }
                } finally {
                    enabling = false
                }
                publishStatus(
                    if (turnedOn) "Automatic backup is on." else "Set up the passkey again first.",
                    !turnedOn
                )
                revision++
            }
            return@rememberLauncherForActivityResult
        }
        if (passphrase.length < AutoBackup.MIN_PASSPHRASE_LENGTH) {
            showInlinePassphrasePrompt = true
            publishStatus("Type your passphrase again, then choose the folder.", true)
            return@rememberLauncherForActivityResult
        }
        // Deriving the key (600k PBKDF2 rounds) and wrapping it in the Keystore takes seconds: never on the main thread.
        // It finishes even if the page is left or relocks meanwhile; the card reads the result when it is back.
        if (enabling) return@rememberLauncherForActivityResult
        enabling = true
        val secret = passphrase.toCharArray()
        scope.launch {
            val turnedOn = try {
                withContext(NonCancellable + Dispatchers.IO) { resolveAutoBackup(appContext).enable(folder, secret) }
            } finally {
                enabling = false
            }
            if (turnedOn) {
                inlinePassphraseField.clearText()
                showInlinePassphrasePrompt = false
            }
            publishStatus(
                if (turnedOn) "Automatic backup is on." else "Couldn't protect the backup key on this phone.",
                !turnedOn
            )
            revision++
        }
    }

    SettingsCard(modifier = Modifier.testTag("backup_card_auto")) {
        BackupCardTitle("Automatic Backup")
        BackupCardDescription(
            if (passkeySetUp) {
                "Weekly to a Folder You Choose, Encrypted with Your Passkey (and Passphrase, If Given). Keeps the Latest ${AutoBackup.KEEP}."
            } else {
                "Weekly to a Folder You Choose, Encrypted with Your Passphrase. Keeps the Latest ${AutoBackup.KEEP}."
            }
        )
        cardNotice?.let { notice ->
            BackupStatusBanner(
                message = notice.message,
                isWarning = notice.isWarning,
                onDismiss = { cardNotice = null },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        if (!enabled) {
            if (showInlinePassphrasePrompt && !passkeySetUp) {
                val inlineLongEnough = inlinePassphrase.length >= AutoBackup.MIN_PASSPHRASE_LENGTH
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .testTag("auto_backup_inline_passphrase_prompt"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Enter a Passphrase (at Least ${AutoBackup.MIN_PASSPHRASE_LENGTH} Characters) to Encrypt Weekly Backups.",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = GoogleSansFlex,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedSecureTextField(
                        state = inlinePassphraseField,
                        placeholder = {
                            Text(
                                "Enter Weekly Backup Passphrase",
                                fontFamily = GoogleSansFlex,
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
                            IconButton(
                                onClick = { inlinePassphraseVisible = !inlinePassphraseVisible },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = if (inlinePassphraseVisible) Symbols.Outlined.Visibility else Symbols.Outlined.VisibilityOff,
                                    contentDescription = if (inlinePassphraseVisible) "Hide passphrase" else "Show passphrase",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        textObfuscationMode = if (inlinePassphraseVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(percent = 50))
                            .secretForAccessibility(inlinePassphraseField.text.length, hidden = !inlinePassphraseVisible)
                            .testTag("auto_backup_inline_passphrase_field"),
                        shape = RoundedCornerShape(percent = 50),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = {
                                if (enabling || !inlineLongEnough) return@FilledTonalButton
                                pendingPassphrase = inlinePassphrase
                                pendingWantsPassphrase = true
                                folderPicker.launch(null)
                            },
                            enabled = inlineLongEnough && !enabling,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(percent = 50)
                        ) {
                            Icon(Symbols.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (enabling) "Turning On…" else "Continue to Folder", fontFamily = GoogleSansFlex)
                        }
                        TextButton(
                            onClick = {
                                inlinePassphraseField.clearText()
                                showInlinePassphrasePrompt = false
                            },
                            enabled = !enabling
                        ) {
                            Text("Cancel", fontFamily = GoogleSansFlex)
                        }
                    }
                }
            } else {
                FilledTonalButton(
                    onClick = {
                        if (enabling) return@FilledTonalButton
                        obtainPassphrase { chosen ->
                            if (chosen == null && passkeySetUp) {
                                pendingPassphrase = ""
                                pendingWantsPassphrase = false
                                folderPicker.launch(null)
                            } else if (chosen != null && chosen.length < AutoBackup.MIN_PASSPHRASE_LENGTH && passkeySetUp) {
                                publishStatus("Use a passphrase of at least ${AutoBackup.MIN_PASSPHRASE_LENGTH} characters, or leave it blank to use your passkey.", true)
                            } else if (chosen == null || chosen.length < AutoBackup.MIN_PASSPHRASE_LENGTH) {
                                showInlinePassphrasePrompt = true
                            } else {
                                pendingPassphrase = chosen
                                pendingWantsPassphrase = true
                                folderPicker.launch(null)
                            }
                        }
                    },
                    enabled = !enabling,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(percent = 50)
                ) {
                    Icon(Symbols.Outlined.FolderOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (enabling) "Turning On…" else "Choose Folder and Turn On", fontFamily = GoogleSansFlex)
                }
            }
        } else {
            val lastText = if (lastSuccess > 0L) {
                "Last backup " + android.text.format.DateUtils.getRelativeTimeSpanString(lastSuccess, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
            } else {
                "No backup yet"
            }
            Text(
                "On · Saving to ${folderName ?: "your folder"} · $lastText",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                fontFamily = GoogleSansFlex,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            if (lastFailure != null) {
                Text(
                    lastFailure,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (isRunning || enabling) return@OutlinedButton
                        isRunning = true
                        // Like turning backups on, a run finishes even if the card goes away meanwhile.
                        scope.launch {
                            val ok = try {
                                withContext(NonCancellable + Dispatchers.IO) {
                                    resolveAutoBackup(appContext).runOnce(appContext.appEntryPoint.backupManager()).isSuccess
                                }
                            } finally {
                                isRunning = false
                            }
                            revision++
                            publishStatus(
                                if (ok) "Backup saved." else "Backup didn't finish.",
                                !ok
                            )
                        }
                    },
                    enabled = !isRunning && !enabling,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(percent = 50)
                ) {
                    Icon(Symbols.Outlined.Backup, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (isRunning) "Backing Up…" else "Back Up Now", fontFamily = GoogleSansFlex)
                }
                TextButton(
                    onClick = {
                        if (isRunning || enabling) return@TextButton
                        enabling = true
                        scope.launch {
                            try {
                                withContext(NonCancellable + Dispatchers.IO) { resolveAutoBackup(appContext).disableAsync() }
                            } finally {
                                enabling = false
                            }
                            revision++
                            publishStatus("Automatic backup is off.", false)
                        }
                    },
                    enabled = !isRunning && !enabling
                ) {
                    Text("Turn Off", fontFamily = GoogleSansFlex)
                }
            }
        }
    }
}

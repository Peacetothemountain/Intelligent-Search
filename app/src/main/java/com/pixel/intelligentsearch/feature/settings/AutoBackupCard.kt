package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.outlined.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.pixel.intelligentsearch.core.backup.AutoBackup
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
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
    obtainPassphrase: (onReady: (String?) -> Unit) -> Unit
) {
    val context = LocalContext.current
    val appContext = context.applicationContext ?: context
    val scope = rememberCoroutineScope()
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
            Toast.makeText(context, "Type your passphrase again, then choose the folder.", Toast.LENGTH_LONG).show()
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
                Toast.makeText(context, if (turnedOn) "Automatic backup is on." else "Set up the passkey again first.", Toast.LENGTH_SHORT).show()
                revision++
            }
            return@rememberLauncherForActivityResult
        }
        if (passphrase.length < AutoBackup.MIN_PASSPHRASE_LENGTH) {
            Toast.makeText(context, "Type your passphrase again, then choose the folder.", Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        // Deriving the key (600k PBKDF2 rounds) and wrapping it in the Keystore takes seconds: never on the main thread.
        // It finishes even if the page is left or relocks meanwhile; the toast then isn't shown, and the card reads the
        // result when it is back.
        if (enabling) return@rememberLauncherForActivityResult
        enabling = true
        val secret = passphrase.toCharArray()
        scope.launch {
            val turnedOn = try {
                withContext(NonCancellable + Dispatchers.IO) { resolveAutoBackup(appContext).enable(folder, secret) }
            } finally {
                enabling = false
            }
            Toast.makeText(
                context,
                if (turnedOn) "Automatic backup is on." else "Couldn't protect the backup key on this phone.",
                Toast.LENGTH_SHORT
            ).show()
            revision++
        }
    }

    SettingsCard(modifier = Modifier.testTag("backup_card_auto")) {
        BackupCardTitle("Automatic Backup")
        BackupCardDescription(
            if (passkeySetUp) {
                "Weekly to a Folder You Choose, Encrypted with Your Passkey (and Passphrase, If Given). Keeps the Latest ${AutoBackup.KEEP}."
            } else {
                "Weekly to a Folder You Choose, Encrypted with Your Passphrase Above. Keeps the Latest ${AutoBackup.KEEP}."
            }
        )
        Spacer(modifier = Modifier.height(4.dp))
        if (!enabled) {
            FilledTonalButton(
                onClick = {
                    if (enabling) return@FilledTonalButton
                    obtainPassphrase { chosen ->
                        if (chosen == null && passkeySetUp) {
                            pendingPassphrase = ""
                            pendingWantsPassphrase = false
                            folderPicker.launch(null)
                        } else if (chosen == null || chosen.length < AutoBackup.MIN_PASSPHRASE_LENGTH) {
                            Toast.makeText(
                                context,
                                "Enter a passphrase of at least ${AutoBackup.MIN_PASSPHRASE_LENGTH} characters above first.",
                                Toast.LENGTH_SHORT
                            ).show()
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
                            Toast.makeText(context, if (ok) "Backup saved." else "Backup didn't finish.", Toast.LENGTH_SHORT).show()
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
                            Toast.makeText(context, "Automatic backup is off.", Toast.LENGTH_SHORT).show()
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

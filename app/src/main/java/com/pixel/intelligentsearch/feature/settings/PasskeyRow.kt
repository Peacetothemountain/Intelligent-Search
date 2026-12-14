package com.pixel.intelligentsearch.feature.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.backup.AutoBackup
import com.pixel.intelligentsearch.core.backup.BackupPasskey
import com.pixel.intelligentsearch.core.backup.PasskeyException
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.findActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The passkey part of the Encrypted Backup page's Encryption card, above the passphrase: backups encrypted with a
 * passkey restore on any phone signed in to the password manager that holds it, unlocked with the screen lock, with no
 * passphrase to remember. [passkeySetUp] is whether one is set up; [onChanged] tells the page when that changes. Below
 * Android 14 ([supported] false) it shows nothing: the passphrase is the way to restore elsewhere there.
 */
@Composable
internal fun PasskeyRow(
    passkey: BackupPasskey,
    passkeySetUp: Boolean,
    supported: Boolean,
    onChanged: (Boolean) -> Unit,
    onStatusMessage: ((String, Boolean) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var linking by remember { mutableStateOf(false) }
    var checkingRemove by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var showRemoveDialog by remember { mutableStateOf(false) }
    var autoBackupDependsOnPasskey by remember { mutableStateOf(false) }
    val busy = creating || linking

    fun notifyStatus(message: String, isWarning: Boolean) {
        if (onStatusMessage != null) {
            onStatusMessage(message, isWarning)
        } else {
            Toast.makeText(context, message, if (isWarning) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        }
    }

    if (!supported) return

    if (passkeySetUp && showRemoveDialog) {
        AlertDialog(
            onDismissRequest = { if (!removing) showRemoveDialog = false },
            properties = rememberBlurredDialogProperties(
                dismissOnBackPress = !removing,
                dismissOnClickOutside = !removing
            ),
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
                    "Remove Passkey from This Phone?",
                    fontWeight = FontWeight.Bold,
                    fontFamily = GoogleSansFlex
                )
            },
            text = {
                Text(
                    if (autoBackupDependsOnPasskey) {
                        "Weekly automatic backups currently rely on this passkey and will be turned off if you remove it. Your passkey stays in your password manager, so backups already made with it still restore."
                    } else {
                        "New backups on this phone will no longer use this passkey. Your passkey stays in your password manager, so backups already made with it still restore."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (removing) return@Button
                        removing = true
                        val appContext = context.applicationContext ?: context
                        scope.launch {
                            try {
                                val disabledAutoBackup = withContext(NonCancellable + Dispatchers.IO) {
                                    val autoBackup = AutoBackup(appContext)
                                    val dependedOnPasskey = autoBackup.isEnabled && !autoBackup.usesPassphrase
                                    if (dependedOnPasskey) {
                                        autoBackup.disable()
                                    }
                                    passkey.forget()
                                    dependedOnPasskey
                                }
                                showRemoveDialog = false
                                onChanged(false)
                                val message = if (disabledAutoBackup) {
                                    "Passkey removed and weekly automatic backups turned off. Existing backups still restore with it."
                                } else {
                                    "Passkey removed from this phone. Backups made with it still restore."
                                }
                                notifyStatus(message, disabledAutoBackup)
                            } finally {
                                removing = false
                            }
                        }
                    },
                    enabled = !removing,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(
                        when {
                            removing -> "Removing…"
                            autoBackupDependsOnPasskey -> "Remove and Turn Off"
                            else -> "Remove Passkey"
                        },
                        fontFamily = GoogleSansFlex
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { if (!removing) showRemoveDialog = false },
                    enabled = !removing,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Cancel", fontFamily = GoogleSansFlex)
                }
            }
        )
    }

    Column(modifier = Modifier.testTag("backup_passkey")) {
        if (!passkeySetUp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalButton(
                    onClick = {
                        val activity = context.findActivity() ?: return@FilledTonalButton
                        creating = true
                        scope.launch {
                            try {
                                passkey.create(activity)
                                onChanged(true)
                                notifyStatus("Passkey created. Your backups now use it.", false)
                            } catch (e: PasskeyException) {
                                if (!e.cancelled) notifyStatus(e.message ?: "Couldn't create a passkey.", true)
                            } finally {
                                creating = false
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1.15f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(percent = 50)
                ) {
                    Icon(Symbols.Outlined.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (creating) "Creating…" else "Create Passkey",
                        fontFamily = GoogleSansFlex,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = {
                        val activity = context.findActivity() ?: return@OutlinedButton
                        linking = true
                        scope.launch {
                            try {
                                passkey.linkExisting(activity)
                                onChanged(true)
                                notifyStatus("Existing passkey linked. Your backups now use it.", false)
                            } catch (e: PasskeyException) {
                                if (!e.cancelled) notifyStatus(e.message ?: "Couldn't link an existing passkey.", true)
                            } finally {
                                linking = false
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(0.85f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(percent = 50)
                ) {
                    Text(
                        if (linking) "Linking…" else "Use Existing",
                        fontFamily = GoogleSansFlex,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Symbols.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    "Passkey On",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                // Only this phone forgets it: the passkey stays in the password manager, so backups made with it
                // still restore. Remove the passkey itself there.
                OutlinedButton(
                    onClick = {
                        if (removing || checkingRemove) return@OutlinedButton
                        checkingRemove = true
                        val appContext = context.applicationContext ?: context
                        scope.launch {
                            try {
                                autoBackupDependsOnPasskey = withContext(Dispatchers.IO) {
                                    val autoBackup = AutoBackup(appContext)
                                    autoBackup.isEnabled && !autoBackup.usesPassphrase
                                }
                                showRemoveDialog = true
                            } finally {
                                checkingRemove = false
                            }
                        }
                    },
                    enabled = !removing && !checkingRemove,
                    shape = RoundedCornerShape(percent = 50)
                ) {
                    Text("Remove")
                }
            }
        }
    }
}

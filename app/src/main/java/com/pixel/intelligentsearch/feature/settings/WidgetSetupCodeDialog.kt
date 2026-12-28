package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.tabMovesFocus
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.data.widget.WidgetProfileDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetSetupCode
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

/**
 * Shares the editor's look as a setup code, or loads one someone sent into [profile]. [code] makes the code for what
 * the editor shows now; [read] gives the look a pasted text holds, or null when it holds none. A loaded look goes
 * into the editor only ([onUse]): the widget changes when the user saves, as with any other change here.
 */
@Composable
internal fun WidgetSetupCodeDialog(
    profile: Int,
    code: () -> String,
    read: (String) -> WidgetProfileDesign?,
    onUse: (WidgetProfileDesign) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val pastedState = rememberTextFieldState()
    val pasted = pastedState.text.toString()
    val incoming = remember(pasted) { if (pasted.isBlank()) null else read(pasted) }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
        title = { Text("Widget Setup Code", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "A setup code shares this profile's colors, outline, corners and buttons. Buttons for your own apps and websites aren't included.",
                    style = MaterialTheme.typography.bodyMedium
                )
                FilledTonalButton(
                    onClick = {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, "My Intelligent Search widget setup:\n${code()}")
                        launchSafeIntent(context, Intent.createChooser(send, "Share Setup").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Share This Setup")
                }
                OutlinedTextField(
                    state = pastedState,
                    // A paste far longer than any code is not kept.
                    inputTransformation = InputTransformation.maxLengthTrim(WidgetSetupCode.MAX_TEXT_LENGTH),
                    label = { Text("Paste a Setup Code") },
                    textStyle = MaterialTheme.typography.bodySmall,
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                    isError = pasted.isNotBlank() && incoming == null,
                    trailingIcon = {
                        IconButton(onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (!text.isNullOrBlank()) pastedState.setTextAndPlaceCursorAtEnd(text.take(WidgetSetupCode.MAX_TEXT_LENGTH))
                        }) {
                            Icon(Symbols.Outlined.ContentPaste, contentDescription = "Paste")
                        }
                    },
                    // Under the field, and read out with it: what a paste will do, or why it can't be loaded.
                    supportingText = {
                        Text(
                            when {
                                pasted.isBlank() -> "A code loads into Profile $profile. Your widget changes only when you save."
                                // A Gallery look code is a code too, for another screen: say which.
                                incoming == null && pasted.contains("IS2.") && !pasted.contains("IS1.") ->
                                    "That's a Gallery look code. Paste it in Gallery."
                                incoming == null -> "That isn't a setup code, or part of it is missing."
                                else -> "Ready to load into Profile $profile."
                            }
                        )
                    },
                    // Tab moves on to Paste, Close and Load rather than type a tab into the code.
                    modifier = Modifier.fillMaxWidth().tabMovesFocus()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = incoming != null,
                onClick = {
                    incoming?.let(onUse)
                    Toast.makeText(context, "Setup loaded into Profile $profile. Save to put it on your widget.", Toast.LENGTH_LONG).show()
                    onDismiss()
                }
            ) {
                Text("Load into Profile $profile")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

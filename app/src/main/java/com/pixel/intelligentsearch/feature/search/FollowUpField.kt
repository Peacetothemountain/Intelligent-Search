package com.pixel.intelligentsearch.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ai.AiAnswers
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.settings.bouncyClickable

/** Where a follow-up to an AI answer is typed, in its card, by NG Designs. The search above it stays as it was. */
@Composable
internal fun FollowUpField(onAsk: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val draft = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    val inView = remember { BringIntoViewRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val composerRegistry = LocalInlineComposerRegistry.current
    val composerToken = remember { Any() }
    DisposableEffect(composerRegistry) {
        composerRegistry?.acquire(composerToken)
        onDispose { composerRegistry?.release(composerToken) }
    }
    fun send() {
        val text = draft.text.toString().trim()
        if (text.isEmpty()) return
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        onAsk(text)
    }
    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        keyboard?.show()
        runCatching { inView.bringIntoView() }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).bringIntoViewRequester(inView),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        BasicTextField(
            state = draft,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 3),
            inputTransformation = InputTransformation.maxLengthTrim(AiAnswers.MAX_QUESTION_LENGTH),
            cursorBrush = SolidColor(scheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            onKeyboardAction = { send() },
            modifier = Modifier
                .weight(1f)
                .focusRequester(focus)
                // Enter on a physical keyboard sends, as it does on the phone's; Shift+Enter starts a new line.
                .onPreviewKeyEvent { event ->
                    val enter = (event.key == Key.Enter || event.key == Key.NumPadEnter) && !event.isShiftPressed
                    if (enter && event.type == KeyEventType.KeyDown) send()
                    enter
                }
                .semantics { contentDescription = "Ask a follow-up" },
            decorator = { field ->
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(scheme.surfaceContainerHighest)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (draft.text.isEmpty()) {
                        Text(
                            text = "Ask a follow-up…",
                            style = MaterialTheme.typography.bodyLarge,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.clearAndSetSemantics {}
                        )
                    }
                    field()
                }
            }
        )
        val canSend = draft.text.isNotBlank()
        Box(
            modifier = Modifier
                .size(48.dp)
                .then(if (canSend) Modifier.bouncyClickable(shape = CircleShape, role = Role.Button) { send() } else Modifier)
                .semantics {
                    role = Role.Button
                    contentDescription = "Ask"
                    if (!canSend) disabled()
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier.size(38.dp).clip(CircleShape).background(if (canSend) scheme.primary else scheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Symbols.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = if (canSend) scheme.onPrimary else scheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

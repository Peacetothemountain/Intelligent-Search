package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.ui.AnswerTone
import com.pixel.intelligentsearch.core.ui.AnswerHeader
import com.pixel.intelligentsearch.core.ui.AnswerChips
import com.pixel.intelligentsearch.core.ui.AnswerChip
import com.pixel.intelligentsearch.core.ui.AnswerCard
import com.pixel.intelligentsearch.core.ui.copyAnswerText
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import com.pixel.intelligentsearch.feature.settings.IconButton
import com.pixel.intelligentsearch.feature.settings.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.intelligentsearch.di.appEntryPoint
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.ai.AiAnswerState
import com.pixel.intelligentsearch.core.ai.AiProvider
import com.pixel.intelligentsearch.core.ai.chosenModel
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.core.ui.AnimatedCopyChip
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

/**
 * A suggested action at the top of the results ("Start 15 min Timer", "Call Mom", "Ask Claude"): its icon on a
 * primary circle, a bold title and one line of detail on the primary container pill, and an arrow, pressing like
 * every result row.
 */
@Composable
internal fun DirectActionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    /** Optional opaque ARGB color rendered as a live bordered circular swatch instead of the primary icon circle. */
    swatchArgb: Int? = null,
    /** True when tapping copies a value inline rather than launching another app. */
    isCopyAction: Boolean = false,
    /** Gestures on the pill itself, under the press (the suggestions' swipe to dismiss). */
    gestures: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = DirectActionRowShape
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f), shape)
            .clip(shape)
            .then(gestures)
            .bouncyClickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (swatchArgb != null) {
            // Dual-ring swatch border (surface halo inside outline ring) ensures >=3:1 edge contrast
            // for near-white, near-black, translucent, and container-matching colors in Light & Dark modes.
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    .padding(1.5.dp)
                    .clip(CircleShape)
                    .background(Color(swatchArgb))
                    .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape)
            )
        } else {
            Box(
                modifier = Modifier.size(36.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = GoogleSansFlex,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                fontSize = 13.sp,
                fontFamily = GoogleSansFlex,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = if (isCopyAction) Symbols.Filled.ContentCopy else Symbols.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(20.dp)
        )
    }
}

/** The suggested actions' pill, which the keyboard's highlight ring follows too. */
internal val DirectActionRowShape = RoundedCornerShape(32.dp)

/**
 * "Ask Claude": the row that sends [question] to [provider], and only when it is tapped (or chosen with the keyboard).
 * [onPhone]: the phone's own AI answers instead, and nothing is sent.
 * [modifier] goes on the pill itself, under the press (the keyboard's highlight ring).
 */
@Composable
internal fun AskAiRow(
    provider: AiProvider,
    question: String,
    modifier: Modifier = Modifier,
    onPhone: Boolean = false,
    onAsk: () -> Unit
) {
    DirectActionRow(
        title = if (onPhone) "Ask on This Phone" else "Ask ${provider.displayName}",
        subtitle = question,
        icon = Symbols.Filled.AutoAwesome,
        gestures = modifier,
        onClick = onAsk
    )
}

/** Whether the phone's own AI answers questions now, rather than a provider. */
@Composable
internal fun rememberAnswersOnPhone(): Boolean {
    val context = LocalContext.current
    val onPhone by com.pixel.intelligentsearch.core.data.settings.rememberSetting(com.pixel.intelligentsearch.core.data.SettingsManager.AI_ON_PHONE)
    val web by com.pixel.intelligentsearch.core.data.settings.rememberSetting(com.pixel.intelligentsearch.core.data.SettingsManager.SEARCH_WEB)
    val engine by com.pixel.intelligentsearch.core.data.settings.rememberSetting(com.pixel.intelligentsearch.core.data.SettingsManager.SEARCH_ENGINE)
    val phoneStatus by remember(context) { context.appEntryPoint.phoneAi().status }.collectAsStateWithLifecycle()
    val ready = !phoneStatus.checked || phoneStatus.readiness == com.pixel.intelligentsearch.core.ai.PhoneAi.Readiness.READY
    return onPhone && ready && com.pixel.intelligentsearch.core.security.NetworkPolicy.aiBlock(web, engine) == null
}

/** The model AI Answers asks for [provider] now (each provider keeps its own), for the answer card to name. */
@Composable
internal fun rememberAiModel(provider: AiProvider): String {
    val picks by com.pixel.intelligentsearch.core.data.settings.rememberSetting(com.pixel.intelligentsearch.core.data.SettingsManager.AI_MODELS)
    val legacy by com.pixel.intelligentsearch.core.data.settings.rememberSetting(com.pixel.intelligentsearch.core.data.SettingsManager.AI_MODEL)
    return provider.chosenModel(picks, legacy)
}

/** Test tag on a fenced code block rendered inside [AiAnswerCard]. */
internal const val AI_CODE_BLOCK_TAG = "ai_code_block"

private const val MAX_CONTINUE_PROMPT_CHARS = 900
private const val MAX_CONTINUE_PROMPT_UTF8_BYTES = 1_100

/**
 * Formats the prompt handed to an external assistant when tapping "Continue in ...": for a single question, passes
 * [AiAnswerState.question] verbatim; for a follow-up conversation, prepends recent turns so the assistant keeps context
 * while staying within safe character and UTF-8 URL length limits.
 */
internal fun aiContinuePrompt(answer: AiAnswerState): String {
    if (answer.earlier.isEmpty()) return answer.question
    val suffix = "Follow-up: ${answer.question}"
    val charBudget = (MAX_CONTINUE_PROMPT_CHARS - suffix.length).coerceAtLeast(0)
    val byteBudget = (MAX_CONTINUE_PROMPT_UTF8_BYTES - suffix.toByteArray(Charsets.UTF_8).size).coerceAtLeast(0)
    if (charBudget < 40 || byteBudget < 40) return answer.question
    val parts = ArrayList<String>(answer.earlier.size)
    var usedChars = 0
    var usedBytes = 0
    for (turn in answer.earlier.asReversed()) {
        val block = "Q: ${turn.question}\nA: ${turn.answer.take(260).trim()}\n"
        val blockBytes = block.toByteArray(Charsets.UTF_8).size
        if (usedChars + block.length > charBudget || usedBytes + blockBytes > byteBudget) break
        parts += block
        usedChars += block.length
        usedBytes += blockBytes
    }
    if (parts.isEmpty()) return answer.question
    return buildString {
        parts.asReversed().forEach { append(it) }
        append(suffix)
    }
}

private const val AI_COLLAPSE_CHAR_THRESHOLD = 420
private const val AI_COLLAPSE_BLOCK_THRESHOLD = 3
private const val AI_COLLAPSE_NEWLINE_THRESHOLD = 7

/**
 * The AI answer in the same card as the other instant answers ([AnswerCard], [AnswerHeader], [AnswerChip]): the
 * provider and model over the question, an expressive thinking shimmer while waiting, selectable block-aware Markdown
 * (fenced code blocks with Copy, monospace inline code, bold, italics, bullet & numbered lists, Tor-safe links) with
 * collapsible height and a Stop chip while streaming, then Copy, "Continue in" the assistant's app or site, and
 * Report (Google Play's AI-Generated Content policy). A failure says what went wrong in plain words, with settings
 * links, Try Again, or a 1-tap alternate provider chip when configured. A follow-up is asked in the card itself, under
 * the conversation so far.
 */
@Composable
internal fun AiAnswerCard(
    state: AiAnswerState,
    model: String,
    modifier: Modifier = Modifier,
    expandedByDefault: Boolean = false,
    fallbackProvider: AiProvider? = null,
    onOpenSettings: (String) -> Unit = {},
    onRetry: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    onTryFallback: ((AiProvider) -> Unit)? = null,
    onOpenUrl: ((String) -> Unit)? = null,
    onFollowUp: ((String) -> Unit)? = null,
    onContinue: () -> Unit
) {
    val context = LocalContext.current
    val displayModel = if (state.onPhone) "Gemini Nano" else model
    // A reported answer is hidden at once; the report itself goes to the developer from the user's email app.
    var reported by rememberSaveable(state.provider, state.onPhone, state.earlier.size, state.question) { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    var isExpanded by rememberSaveable(state.provider, state.onPhone, state.earlier.size, state.question) { mutableStateOf(expandedByDefault) }
    var askingMore by rememberSaveable(state.provider, state.onPhone, state.earlier.size, state.question) { mutableStateOf(false) }
    if (reporting && state is AiAnswerState.Answer) {
        ReportAiAnswerDialog(
            onDismiss = { reporting = false },
            onReport = { reason ->
                reporting = false
                reported = true
                if (!launchSafeIntent(context, aiAnswerReportIntent(state, displayModel, reason))) {
                    android.widget.Toast.makeText(
                        context, "No email app found. Send your report to $AI_REPORT_ADDRESS.", android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
    }
    val blocks = remember(state, reported) {
        if (state is AiAnswerState.Answer && !reported) parseMarkdownBlocks(state.text) else emptyList()
    }
    val isLongAnswer = state is AiAnswerState.Answer && state.done && !reported && (
        state.text.length > AI_COLLAPSE_CHAR_THRESHOLD ||
            blocks.size > AI_COLLAPSE_BLOCK_THRESHOLD ||
            state.text.count { it == '\n' } >= AI_COLLAPSE_NEWLINE_THRESHOLD
        )
    val isStreaming = state is AiAnswerState.Asking || (state is AiAnswerState.Answer && !state.done)
    val animate by rememberAnimationsEnabled()

    val liveMedallionMode = when {
        state is AiAnswerState.Asking -> com.pixel.intelligentsearch.core.ui.ParticlePresenceMode.Converging
        state is AiAnswerState.Answer && !state.done -> com.pixel.intelligentsearch.core.ui.ParticlePresenceMode.DraftingMobius
        else -> null
    }
    val headerBadge = remember(liveMedallionMode) {
        liveMedallionMode?.let { mode ->
            @Composable { com.pixel.intelligentsearch.core.ui.ParticlePresenceMedallion(mode = mode) }
        }
    }

    AnswerCard(modifier) {
        AnswerHeader(
            icon = Symbols.Filled.AutoAwesome,
            label = if (state.onPhone) "THIS PHONE" else state.provider.displayName.uppercase(),
            title = state.earlier.firstOrNull()?.question ?: state.question,
            subtitle = displayModel,
            tone = AnswerTone.Primary,
            badge = headerBadge
        )
        Spacer(modifier = Modifier.height(12.dp))
        if (state.earlier.isNotEmpty()) EarlierTurns(state.earlier, state.question)
        when (state) {
            is AiAnswerState.Asking -> AiThinkingRow(if (state.onPhone) "Thinking on this phone…" else "Asking ${state.provider.displayName}…")
            is AiAnswerState.Answer -> if (reported) {
                Text(
                    text = "You reported this answer, so it's hidden.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            } else {
                val colors = MaterialTheme.colorScheme
                val collapsed = isLongAnswer && !isExpanded
                val sizeSpec = if (state.done) ExpressiveMotionTokens.Spatial.ExpressiveDefault<androidx.compose.ui.unit.IntSize>() else tween(180)
                val bodyModifier = Modifier
                    .fillMaxWidth()
                    .then(if (animate) Modifier.animateContentSize(sizeSpec) else Modifier)
                    .then(if (collapsed) Modifier.heightIn(max = 220.dp).clipToBounds() else Modifier)
                    .semantics { if (state.done) liveRegion = LiveRegionMode.Polite }
                Box(modifier = bodyModifier) {
                    SelectionContainer {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            blocks.forEach { block ->
                                when (block) {
                                    is MarkdownBlock.CodeBlock -> MarkdownCodeBlockCard(
                                        block = block,
                                        onCopy = { copyAnswerText(context, block.code, "Code") }
                                    )
                                    is MarkdownBlock.TextBlock -> {
                                        val styled = remember(block, colors.surfaceContainerHighest, colors.primary, onOpenUrl) {
                                            renderMarkdownTextBlock(
                                                block = block,
                                                codeBackground = colors.surfaceContainerHighest,
                                                linkColor = colors.primary,
                                                onOpenUrl = onOpenUrl
                                            )
                                        }
                                        Text(
                                            text = styled,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = colors.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (collapsed) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(40.dp)
                                .background(Brush.verticalGradient(listOf(Color.Transparent, colors.raisedContainer)))
                        )
                    }
                }
                if (state.truncated) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "The answer was cut short. Continue in ${state.provider.displayName} for more.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            is AiAnswerState.Failed -> Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            ) {
                Icon(Symbols.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = state.problem.message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        AnswerChips {
            if (isStreaming && onCancel != null) {
                AnswerChip("Stop", Symbols.Filled.Close, emphasized = true, onClick = onCancel)
            }
            if (isLongAnswer && !reported) {
                AnswerChip(
                    label = if (isExpanded) "Show Less" else "Show More",
                    icon = if (isExpanded) Symbols.Filled.ExpandLess else Symbols.Filled.ExpandMore
                ) { isExpanded = !isExpanded }
            }
            if (state is AiAnswerState.Answer && state.done && !reported) {
                if (onFollowUp != null) {
                    AnswerChip(
                        label = if (askingMore) "Cancel" else "Follow Up",
                        icon = if (askingMore) Symbols.Filled.Close else Symbols.AutoMirrored.Filled.Message
                    ) { askingMore = !askingMore }
                }
                if (state.onPhone && fallbackProvider != null && onTryFallback != null) {
                    AnswerChip("Ask ${fallbackProvider.displayName}", Symbols.Filled.AutoAwesome) { onTryFallback(fallbackProvider) }
                }
                AnimatedCopyChip(textToCopy = state.text, clipLabel = "${state.provider.displayName} Answer")
            }
            if (state is AiAnswerState.Failed) {
                val page = state.problem.settingsPage
                if (page != null) {
                    AnswerChip(settingsPageName(page), Symbols.Outlined.Settings, emphasized = true) { onOpenSettings(page) }
                } else if (state.problem.retryable && onRetry != null) {
                    AnswerChip("Try Again", Symbols.Filled.Refresh, emphasized = true, onClick = onRetry)
                }
                if (fallbackProvider != null && onTryFallback != null) {
                    AnswerChip(
                        label = "Try ${fallbackProvider.displayName}",
                        icon = Symbols.Filled.AutoAwesome,
                        emphasized = page == null && !(state.problem.retryable && onRetry != null)
                    ) { onTryFallback(fallbackProvider) }
                }
            }
            val failedWithFix = state is AiAnswerState.Failed &&
                (state.problem.settingsPage != null || (state.problem.retryable && onRetry != null) || (fallbackProvider != null && onTryFallback != null))
            AnswerChip(
                "Continue in ${state.provider.displayName}",
                Symbols.AutoMirrored.Filled.OpenInNew,
                emphasized = !failedWithFix && !isStreaming,
                onClick = onContinue
            )
            if (state is AiAnswerState.Answer && state.done && !reported) {
                AnswerChip("Report", Symbols.Outlined.Flag) { reporting = true }
            }
        }
        if (askingMore && onFollowUp != null && state is AiAnswerState.Answer && state.done && !reported) {
            FollowUpField { more ->
                askingMore = false
                onFollowUp(more)
            }
        }
    }
}

/** The answers before this one, shortened, each under its question; the newest question comes last, over its answer. */
@Composable
private fun EarlierTurns(earlier: List<com.pixel.intelligentsearch.core.ai.AiTurn>, question: String) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        earlier.forEachIndexed { index, turn ->
            Text(
                text = remember(turn.answer, scheme.surfaceContainerHighest) {
                    buildAnnotatedString {
                        parseMarkdownBlocks(turn.answer).filterIsInstance<MarkdownBlock.TextBlock>().forEachIndexed { at, block ->
                            if (at > 0) append('\n')
                            append(renderMarkdownTextBlock(block, scheme.surfaceContainerHighest).text)
                        }
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = earlier.getOrNull(index + 1)?.question ?: question,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = scheme.onSurface
            )
        }
    }
}

@Composable
private fun AiThinkingRow(text: String) {
    // The header medallion already carries the live Converging animation; keep the body row calm
    // and readable without a competing second spinner.
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@Composable
private fun MarkdownCodeBlockCard(
    block: MarkdownBlock.CodeBlock,
    onCopy: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(AI_CODE_BLOCK_TAG),
        shape = RoundedCornerShape(14.dp),
        color = scheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(scheme.surfaceContainerHigh.copy(alpha = 0.7f))
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = block.language?.takeIf { it.isNotBlank() } ?: "Code",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )
                IconButton(onClick = onCopy) {
                    Icon(
                        imageVector = Symbols.Outlined.ContentCopy,
                        contentDescription = "Copy Code",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = block.code,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = scheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            )
        }
    }
}

/** Parsed block-level Markdown unit for AI answers. */
@androidx.compose.runtime.Immutable
internal sealed interface MarkdownBlock {
    data class CodeBlock(val language: String?, val code: String) : MarkdownBlock
    data class TextBlock(val lines: List<MarkdownLine>) : MarkdownBlock
}

/** Parsed line inside a [MarkdownBlock.TextBlock]. */
@androidx.compose.runtime.Immutable
internal sealed interface MarkdownLine {
    data class Heading(val level: Int, val text: String) : MarkdownLine
    data class Bullet(val text: String) : MarkdownLine
    data class Numbered(val marker: String, val text: String) : MarkdownLine
    data class Plain(val text: String) : MarkdownLine
}

/** How far a bullet's wrapped lines hang in: the width of "•  " in the answer's text, so they line up under its words. */
private val BULLET_HANG = 0.94.em

/** How far a numbered list item's wrapped lines hang in. */
private val NUMBERED_HANG = 1.4.em

/** ATX Markdown heading prefix: 1 to 6 `#` characters followed by whitespace or end of line. */
private val HEADING_PREFIX = Regex("^(#{1,6})(?:\\s+|$)")

/** Ordered Markdown list prefix such as `1. item` or `12. item`. */
private val NUMBERED_PREFIX = Regex("^(\\d+\\.)\\s+(.*)$")

/** Parses [text] into fenced code blocks and structured text blocks (headings, bullets, numbered lists, plain text). */
internal fun parseMarkdownBlocks(text: String): List<MarkdownBlock> {
    val rawLines = text.replace("\r\n", "\n").split('\n')
    val blocks = mutableListOf<MarkdownBlock>()
    val pendingLines = mutableListOf<MarkdownLine>()
    var inFence = false
    var fenceLang: String? = null
    val fenceBody = mutableListOf<String>()

    fun flushPendingText() {
        if (pendingLines.any { it !is MarkdownLine.Plain || it.text.isNotBlank() }) {
            blocks += MarkdownBlock.TextBlock(pendingLines.toList())
        }
        pendingLines.clear()
    }

    for (rawLine in rawLines) {
        val trimmed = rawLine.trimStart()
        if (trimmed.startsWith("```")) {
            if (!inFence) {
                flushPendingText()
                inFence = true
                fenceLang = trimmed.removePrefix("```").trim().takeIf { it.isNotEmpty() }
                fenceBody.clear()
            } else {
                blocks += MarkdownBlock.CodeBlock(fenceLang, fenceBody.joinToString("\n"))
                inFence = false
                fenceLang = null
                fenceBody.clear()
            }
            continue
        }
        if (inFence) {
            fenceBody += rawLine
            continue
        }
        val headingMatch = HEADING_PREFIX.find(trimmed)
        val numberedMatch = if (headingMatch == null) NUMBERED_PREFIX.find(trimmed) else null
        when {
            headingMatch != null -> {
                val level = headingMatch.groupValues[1].length
                pendingLines += MarkdownLine.Heading(level, trimmed.substring(headingMatch.range.last + 1))
            }
            isBullet(trimmed) -> {
                pendingLines += MarkdownLine.Bullet(trimmed.substring(2))
            }
            numberedMatch != null -> {
                pendingLines += MarkdownLine.Numbered(numberedMatch.groupValues[1], numberedMatch.groupValues[2])
            }
            else -> {
                pendingLines += MarkdownLine.Plain(rawLine)
            }
        }
    }
    if (inFence) {
        // Streaming answer still inside an open code fence: render gracefully as a live code block.
        blocks += MarkdownBlock.CodeBlock(fenceLang, fenceBody.joinToString("\n"))
    }
    flushPendingText()
    return blocks
}

/** Renders a [MarkdownBlock.TextBlock] with inline bold, italics, monospace code, lists, and safe http(s) links. */
internal fun renderMarkdownTextBlock(
    block: MarkdownBlock.TextBlock,
    codeBackground: Color,
    linkColor: Color = Color.Unspecified,
    onOpenUrl: ((String) -> Unit)? = null
): AnnotatedString = buildAnnotatedString {
    val lines = block.lines
    lines.forEachIndexed { index, mdLine ->
        val isParagraphList = mdLine is MarkdownLine.Bullet || mdLine is MarkdownLine.Numbered
        val nextIsParagraphList = index < lines.lastIndex &&
            (lines[index + 1] is MarkdownLine.Bullet || lines[index + 1] is MarkdownLine.Numbered)
        when (mdLine) {
            is MarkdownLine.Heading -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                appendInlineMarkdown(mdLine.text, codeBackground, linkColor, onOpenUrl)
                pop()
            }
            is MarkdownLine.Bullet -> {
                pushStyle(ParagraphStyle(textIndent = TextIndent(restLine = BULLET_HANG)))
                append("•  ")
                appendInlineMarkdown(mdLine.text, codeBackground, linkColor, onOpenUrl)
                pop()
            }
            is MarkdownLine.Numbered -> {
                pushStyle(ParagraphStyle(textIndent = TextIndent(restLine = NUMBERED_HANG)))
                append("${mdLine.marker}  ")
                appendInlineMarkdown(mdLine.text, codeBackground, linkColor, onOpenUrl)
                pop()
            }
            is MarkdownLine.Plain -> {
                appendInlineMarkdown(mdLine.text, codeBackground, linkColor, onOpenUrl)
            }
        }
        if (index < lines.lastIndex && !isParagraphList && !nextIsParagraphList) {
            append('\n')
        }
    }
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    line: String,
    codeBackground: Color,
    linkColor: Color,
    onOpenUrl: ((String) -> Unit)?
) {
    var i = 0
    while (i < line.length) {
        when {
            // Inline code: `code` rendered in monospace with container background.
            line[i] == '`' -> {
                val end = line.indexOf('`', i + 1)
                if (end > i + 1) {
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground))
                    append(line.substring(i + 1, end))
                    pop()
                    i = end + 1
                } else {
                    append(line[i])
                    i++
                }
            }
            // Markdown link: [label](https://...)
            line[i] == '[' -> {
                val closeBracket = line.indexOf(']', i + 1)
                if (closeBracket > i + 1 && closeBracket + 1 < line.length && line[closeBracket + 1] == '(') {
                    val closeParen = line.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val label = line.substring(i + 1, closeBracket)
                        val url = line.substring(closeBracket + 2, closeParen).trim()
                        val safeWebUrl = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
                        if (safeWebUrl) {
                            val linkStyle = TextLinkStyles(
                                style = SpanStyle(
                                    color = linkColor,
                                    textDecoration = TextDecoration.Underline,
                                    fontWeight = FontWeight.Medium
                                )
                            )
                            val annotation = if (onOpenUrl != null) {
                                LinkAnnotation.Clickable(tag = url, styles = linkStyle) { onOpenUrl(url) }
                            } else {
                                LinkAnnotation.Url(url = url, styles = linkStyle)
                            }
                            pushLink(annotation)
                            append(label)
                            pop()
                            i = closeParen + 1
                            continue
                        }
                    }
                }
                append(line[i])
                i++
            }
            // Bold: **text**
            line.startsWith("**", i) -> {
                val end = line.indexOf("**", i + 2)
                if (end > i + 2) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    appendInlineMarkdown(line.substring(i + 2, end), codeBackground, linkColor, onOpenUrl)
                    pop()
                    i = end + 2
                } else {
                    append("**")
                    i += 2
                }
            }
            // Italics: *text* (only when not followed by whitespace or another '*')
            line[i] == '*' && i + 1 < line.length && !line[i + 1].isWhitespace() && line[i + 1] != '*' -> {
                val end = findClosingEmphasis(line, i + 1, '*')
                if (end > i + 1) {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    appendInlineMarkdown(line.substring(i + 1, end), codeBackground, linkColor, onOpenUrl)
                    pop()
                    i = end + 1
                } else {
                    append(line[i])
                    i++
                }
            }
            // Italics: _text_ (respecting word boundaries so snake_case stays literal)
            line[i] == '_' && (i == 0 || !line[i - 1].isLetterOrDigit()) && i + 1 < line.length && !line[i + 1].isWhitespace() -> {
                val end = findClosingEmphasis(line, i + 1, '_')
                val boundaryAfter = end > i + 1 && (end + 1 >= line.length || !line[end + 1].isLetterOrDigit())
                if (boundaryAfter) {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    appendInlineMarkdown(line.substring(i + 1, end), codeBackground, linkColor, onOpenUrl)
                    pop()
                    i = end + 1
                } else {
                    append(line[i])
                    i++
                }
            }
            else -> {
                append(line[i])
                i++
            }
        }
    }
}

private fun findClosingEmphasis(line: String, start: Int, marker: Char): Int {
    var idx = start
    while (idx < line.length) {
        if (line[idx] == marker && !line[idx - 1].isWhitespace()) {
            // Skip "**" when looking for single '*'
            if (marker == '*' && idx + 1 < line.length && line[idx + 1] == '*') {
                idx += 2
                continue
            }
            return idx
        }
        idx++
    }
    return -1
}

private fun isBullet(line: String): Boolean = line.trimStart().let { it.startsWith("- ") || it.startsWith("* ") }

/** The name a fix-it chip gives the settings page [page] (a route key). */
private fun settingsPageName(page: String): String = when (page) {
    "ai_answers" -> "Open AI Answers"
    "search_sources" -> "Open Search Sources"
    "web_search" -> "Open Web Search"
    else -> "Open Settings"
}

/** Where reports of AI answers go: the developer's support address. */
internal const val AI_REPORT_ADDRESS = "support.ngdesigns@gmail.com"

/** Why an AI answer is being reported. */
internal enum class AiReportReason(val label: String) {
    Offensive("Offensive or Harmful"),
    Inaccurate("Inaccurate or Misleading"),
    Other("Something Else")
}

/**
 * The email that reports [answer]: to the developer, naming the provider, [model] and [reason], with the question and
 * the answer, for the user to read over and send from their email app.
 */
internal fun aiAnswerReportIntent(answer: AiAnswerState.Answer, model: String, reason: AiReportReason): Intent {
    val subject = "AI Answer Report: ${reason.label}"
    val body = "Reason: ${reason.label}\n" +
        "Provider: ${answer.provider.displayName} ($model)\n\n" +
        "Question:\n${answer.question}\n\n" +
        "Answer:\n${answer.text.take(4_000)}\n"
    val mailto = "mailto:$AI_REPORT_ADDRESS?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}".toUri()
    return Intent(Intent.ACTION_SENDTO, mailto)
        .putExtra(Intent.EXTRA_EMAIL, arrayOf(AI_REPORT_ADDRESS))
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, body)
}

/** Asks why an AI answer is being reported; [onReport] gets the reason. */
@Composable
internal fun ReportAiAnswerDialog(onDismiss: () -> Unit, onReport: (AiReportReason) -> Unit) {
    var reason by remember { mutableStateOf(AiReportReason.Offensive) }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
        icon = { Icon(Symbols.Outlined.Flag, contentDescription = null) },
        title = { Text("Report This Answer", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                Text(
                    "The answer is hidden right away. Your report opens in your email app with the question and the answer, so you can read it over before sending it to the developer.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                for (option in AiReportReason.entries) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = reason == option, role = Role.RadioButton) { reason = option },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = reason == option, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(option.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onReport(reason) }) { Text("Open in Email") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

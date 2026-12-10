package com.pixel.intelligentsearch.feature.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ai.AiProvider
import com.pixel.intelligentsearch.core.ai.AiReasoning
import com.pixel.intelligentsearch.core.ai.chosenModel
import com.pixel.intelligentsearch.core.ai.fastFrom
import com.pixel.intelligentsearch.core.ai.favoritesFirst
import com.pixel.intelligentsearch.core.ai.reasoningFrom
import com.pixel.intelligentsearch.core.ai.toggled
import com.pixel.intelligentsearch.core.ai.withValue
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.security.AiKeyVault
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.ui.AiProviderLogo
import com.pixel.intelligentsearch.core.ui.aiProviderPillColor
import com.pixel.intelligentsearch.core.ui.icons.outlined.AutoAwesome
import com.pixel.intelligentsearch.core.ui.icons.outlined.PrivacyTip
import com.pixel.intelligentsearch.core.ui.secretForAccessibility
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val AI_ANSWERS_PROVIDER_CARD_TAG = "ai_answers_provider_card"
internal const val AI_ANSWERS_SPEED_ROW_TAG = "ai_answers_speed_row"

/** Cached provider-key presence per vault instance so AI Answers avoids main-thread SharedPreferences IPC on open. */
@Volatile
private var cachedAiKeyPresence: Pair<java.lang.ref.WeakReference<AiKeyVault>, Map<AiProvider, Boolean>>? = null

/**
 * AI Answers, reached from Web Search: the opt-in switch, the provider and model, and the user's own API key, saved
 * encrypted on the phone (never in backups) and shown masked, with Remove. Off while Tor is the search engine or Web
 * is off.
 *
 * Every tile inside `Provider and Key` keeps an invariant height across all providers, models, reasoning levels,
 * speed availability (including Claude models without Fast mode), and saved-vs-unsaved key states so
 * [CardsAboveMorphAnimation]'s [MaterialMorphAnimation] underneath never shifts or resets.
 */
@Composable
fun AiAnswersScreen(onBack: () -> Unit) {
    ProtectedWindowEffect()
    val context = LocalContext.current
    val vault = remember(context) { context.appEntryPoint.aiKeyVault() }
    val morphAnimationEnabled by rememberSetting(SettingsManager.MORPH_ANIMATION_ENABLED)
    var enabled by rememberSetting(SettingsManager.AI_ANSWERS_ENABLED)
    var providerId by rememberSetting(SettingsManager.AI_PROVIDER)
    // Kept per provider and per model, so moving between providers never resets one.
    var picks by rememberSetting(SettingsManager.AI_MODELS)
    val legacyModel by rememberSetting(SettingsManager.AI_MODEL)
    var favorites by rememberSetting(SettingsManager.AI_FAVORITE_MODELS)
    var reasoningChoices by rememberSetting(SettingsManager.AI_REASONING)
    var fastModels by rememberSetting(SettingsManager.AI_FAST_MODELS)
    val engine by rememberSetting(SettingsManager.SEARCH_ENGINE)
    val web by rememberSetting(SettingsManager.SEARCH_WEB)
    val provider = AiProvider.fromId(providerId)
    val spec = provider.spec(provider.chosenModel(picks, legacyModel))
    val reasoning = spec.reasoningFrom(reasoningChoices)
    val block = NetworkPolicy.aiBlock(web, engine)
    // Bumped by Save and Remove, so whether this provider has a key is read again.
    var keyVersion by remember { mutableIntStateOf(0) }
    // Load key presence for every provider off the main thread once per vault/version so provider switches are instant
    // and never block the main thread on first SharedPreferences open.
    val keyPresence by produceState(
        initialValue = if (android.os.Build.FINGERPRINT == "robolectric") {
            AiProvider.entries.associateWith { vault.has(it) }
        } else {
            vault.peekPresence()
                ?: cachedAiKeyPresence?.takeIf { it.first.get() === vault }?.second.orEmpty()
        },
        vault, keyVersion
    ) {
        val loaded = withContext(Dispatchers.IO) {
            AiProvider.entries.associateWith { vault.has(it) }
        }
        cachedAiKeyPresence = java.lang.ref.WeakReference(vault) to loaded
        value = loaded
    }
    val hasKey = keyPresence[provider] == true

    val toggleSubtitles = remember(block) {
        buildList {
            block?.let { add(NetworkPolicy.blockSubtitle(it)) }
            add(DEFAULT_AI_ANSWERS_SUBTITLE)
            AiProvider.entries.forEach { add(missingKeySubtitle(it)) }
        }
    }
    val providerSubtitles = remember { AiProvider.entries.map { "Answers Come from ${it.label}." } }
    val modelSubtitles = remember { AiProvider.entries.flatMap { it.models } }
    val reasoningSubtitles = remember { AiReasoning.entries.map { "${it.label}: ${it.hint}" } }
    val speedSubtitles = remember {
        buildList {
            AiProvider.entries.forEach { p ->
                add(speedSubtitle(p, fast = false))
                add(speedSubtitle(p, fast = true))
                if (p.specs.any { !it.fast }) add(unsupportedSpeedSubtitle(p))
            }
        }
    }
    val keySupportingSubtitles = remember {
        buildList {
            add(SAVED_KEY_SUPPORTING_TEXT)
            AiProvider.entries.forEach { add(keyEntrySupportingText(it)) }
        }
    }
    val privacySubtitles = remember { AiProvider.entries.map { privacySubtitle(it) } }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.ime),
            topBar = {
                SettingsTopBar("AI Answers", onBack)
            }
        ) { padding ->
            CardsAboveMorphAnimation(morphAnimationEnabled = morphAnimationEnabled, modifier = Modifier.fillMaxSize().padding(padding)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SettingsSectionHeader("Answers in Search")
                    SettingsCard {
                        SettingsRowToggle(
                            title = "AI Answers",
                            subtitle = block?.let(NetworkPolicy::blockSubtitle)
                                // On but with nothing to ask with: say so, rather than leave the Ask row missing unexplained.
                                ?: if (enabled && !hasKey) missingKeySubtitle(provider)
                                else DEFAULT_AI_ANSWERS_SUBTITLE,
                            subtitleCandidates = toggleSubtitles,
                            icon = Symbols.Outlined.AutoAwesome,
                            isChecked = enabled && block == null,
                            onCheckedChange = { if (block == null) enabled = it },
                            enabled = block == null,
                            showDivider = false
                        )
                    }

                    SettingsSectionHeader("Provider and Key")
                    val providerPillBase = MaterialTheme.colorScheme.primaryContainer
                    // Taps on each provider, so every tap, the chosen one's included, replays that logo's reveal.
                    val providerTaps = remember { mutableStateMapOf<AiProvider, Int>() }
                    SegmentedSettingsCard(modifier = Modifier.testTag(AI_ANSWERS_PROVIDER_CARD_TAG)) {
                        item {
                            SettingsSelectorRow(
                                title = "Provider",
                                subtitle = "Answers Come from ${provider.label}.",
                                subtitleCandidates = providerSubtitles,
                                icon = Symbols.Outlined.Hub,
                                options = AiProvider.entries.toList(),
                                selected = provider,
                                onSelect = { chosen ->
                                    if (chosen != provider) providerId = chosen.id
                                    providerTaps[chosen] = (providerTaps[chosen] ?: 0) + 1
                                },
                                label = { it.displayName },
                                showDivider = false,
                                leading = { option, isSelected ->
                                    AiProviderLogo(option, size = 20.dp, selected = isSelected, taps = providerTaps[option] ?: 0)
                                },
                                // The chosen provider's pill takes a wash of its brand colour.
                                indicatorColor = { option -> aiProviderPillColor(option, providerPillBase) }
                            )
                        }
                        item {
                            SettingsDropdownRow(
                                title = "Model",
                                subtitle = spec.id,
                                subtitleCandidates = modelSubtitles,
                                icon = Symbols.Outlined.Memory,
                                options = provider.favoritesFirst(favorites),
                                selectedOption = spec.id,
                                onOptionSelected = { picks = picks.withValue(provider.id, it) },
                                showDivider = false,
                                optionTrailingIcon = { option ->
                                    FavoriteStar(option, option in favorites) { favorites = favorites.toggled(option) }
                                }
                            )
                        }
                        item {
                            SettingsDropdownRow(
                                title = "Reasoning",
                                subtitle = "${reasoning.label}: ${reasoning.hint}",
                                subtitleCandidates = reasoningSubtitles,
                                icon = Symbols.Outlined.Psychology,
                                options = spec.reasoning.map { it.label },
                                selectedOption = reasoning.label,
                                onOptionSelected = { label ->
                                    spec.reasoning.firstOrNull { it.label == label }?.let {
                                        reasoningChoices = reasoningChoices.withValue(spec.id, it.id)
                                    }
                                },
                                showDivider = false
                            )
                        }
                        item {
                            // Always render the segmented selector (muted/disabled when the model has no Fast mode)
                            // so switching between Claude and other providers keeps identical container height.
                            val fast = if (spec.fast) spec.fastFrom(fastModels) else false
                            SettingsSelectorRow(
                                title = "Speed",
                                subtitle = if (spec.fast) speedSubtitle(provider, fast) else unsupportedSpeedSubtitle(provider),
                                subtitleCandidates = speedSubtitles,
                                icon = Symbols.Outlined.Speed,
                                options = listOf(false, true),
                                selected = fast,
                                enabled = spec.fast,
                                onSelect = {
                                    if (spec.fast) {
                                        fastModels = if (it) fastModels + spec.id else fastModels - spec.id
                                    }
                                },
                                label = { if (it) "Fast" else "Standard" },
                                showDivider = false,
                                modifier = Modifier.testTag(AI_ANSWERS_SPEED_ROW_TAG)
                            )
                        }
                        item {
                            // Always a single tile for saved and unsaved key states, using the same field geometry
                            // so toggling a key or switching across providers never shifts the morph animation below.
                            ApiKeySlotRow(
                                vault = vault,
                                provider = provider,
                                hasKey = hasKey,
                                keyVersion = keyVersion,
                                supportingCandidates = keySupportingSubtitles,
                                onChanged = { keyVersion++ }
                            )
                        }
                        item {
                            // What is sent, and where: information only, so a row without a chevron.
                            SettingsInfoRow(
                                title = "Privacy",
                                subtitle = privacySubtitle(provider),
                                subtitleCandidates = privacySubtitles,
                                icon = Symbols.Outlined.PrivacyTip,
                                showDivider = false
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * [model]'s star in the Model menu: tap to add it to the favorites, which list first, or take it out. Named with its
 * model, so a screen reader tells the stars apart.
 */
@Composable
private fun FavoriteStar(model: String, isFavorite: Boolean, onToggle: () -> Unit) {
    IconButton(
        onClick = onToggle,
        modifier = Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(isFavorite)
        }
    ) {
        Icon(
            imageVector = if (isFavorite) Symbols.Filled.Star else Symbols.Outlined.Star,
            contentDescription = "Favorite $model",
            tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

private const val DEFAULT_AI_ANSWERS_SUBTITLE =
    "Questions Ending in ? or Starting with Ask Show an Ask Row. Only the Question You Tap Ask on Is Sent."

private const val SAVED_KEY_SUPPORTING_TEXT = "Encrypted on This Phone and Never Backed Up."

private const val MASKED_KEY_PLACEHOLDER = "••••••••••••"

private fun missingKeySubtitle(provider: AiProvider): String =
    "Add Your ${provider.displayName} API Key Below to Ask."

private fun keyEntrySupportingText(provider: AiProvider): String =
    "Create One at ${provider.keyPage}."

private fun privacySubtitle(provider: AiProvider): String =
    "Only the Question You Tap Ask on Is Sent to ${provider.host} over HTTPS. Your Key Goes Only There."

private fun unsupportedSpeedSubtitle(provider: AiProvider): String {
    val fastSpecs = provider.specs.filter { it.fast }
    return if (fastSpecs.isEmpty()) {
        "Standard. Fast Mode Isn't Available on This Model."
    } else {
        "Standard. Fast Mode Is Only on ${fastSpecs.joinToString(" and ") { it.id }}."
    }
}

/** What Standard or Fast gets the user with [provider]: speed against price, and what Fast needs. */
private fun speedSubtitle(provider: AiProvider, fast: Boolean): String = when {
    !fast -> "Answers at the Usual Speed and Price."
    provider == AiProvider.ANTHROPIC -> "Up to 2.5× Faster at 2× Price. Falls Back to Standard if Unavailable."
    provider == AiProvider.OPENAI -> "Faster at 2× Price. Falls Back to Standard if Unavailable."
    else -> "Faster at Up to 2× Price (Tier 2+ Key). Falls Back to Standard."
}

/**
 * Single constant-height API key tile covering both unsaved entry (`Save`) and saved masked key (`Remove`)
 * states with identical Material 3 outlined field geometry and matched action button width.
 */
@Composable
private fun ApiKeySlotRow(
    vault: AiKeyVault,
    provider: AiProvider,
    hasKey: Boolean,
    keyVersion: Int,
    supportingCandidates: List<String>,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val typed = remember(provider) { TextFieldState() }
    var saved by remember(provider) { mutableStateOf<String?>(null) }
    var isBusy by remember(provider) { mutableStateOf(false) }
    LaunchedEffect(provider, hasKey, keyVersion) {
        saved = if (hasKey) withContext(Dispatchers.IO) { vault.masked(provider) } else null
    }

    val measurer = rememberTextMeasurer()
    val buttonTextStyle = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    val stackActionBelow = density.fontScale >= 1.5f
    val actionMinWidth = remember(buttonTextStyle, density) {
        val saveW = measurer.measure("Save", buttonTextStyle).size.width
        val removeW = measurer.measure("Remove", buttonTextStyle).size.width
        with(density) { maxOf(saveW, removeW).toDp() + 24.dp }
    }
    val supportingStyle = MaterialTheme.typography.bodySmall

    val fieldContent: @Composable (Modifier) -> Unit = { fieldModifier ->
        if (hasKey) {
            val maskedText = saved ?: MASKED_KEY_PLACEHOLDER
            val maskedState = remember(provider, maskedText) { TextFieldState(maskedText) }
            OutlinedTextField(
                state = maskedState,
                readOnly = true,
                enabled = false,
                lineLimits = TextFieldLineLimits.SingleLine,
                label = {
                    Text(
                        text = "${provider.displayName} API Key",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                supportingText = {
                    StableSubtitleText(
                        text = SAVED_KEY_SUPPORTING_TEXT,
                        candidates = supportingCandidates,
                        style = supportingStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    disabledTextColor = MaterialTheme.colorScheme.onSurface,
                    disabledBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledSupportingTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = fieldModifier.secretForAccessibility(MASKED_KEY_PLACEHOLDER.length)
            )
        } else {
            OutlinedSecureTextField(
                state = typed,
                // A key has no spaces or control characters, so a line break pasted inside one is dropped too.
                inputTransformation = KeyCharacters,
                label = {
                    Text(
                        text = "${provider.displayName} API Key",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                supportingText = {
                    StableSubtitleText(
                        text = keyEntrySupportingText(provider),
                        candidates = supportingCandidates,
                        style = supportingStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                textObfuscationMode = TextObfuscationMode.Hidden,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                shape = RoundedCornerShape(24.dp),
                // Accessibility services read bullets, not the key.
                modifier = fieldModifier.secretForAccessibility(typed.text.length)
            )
        }
    }

    val actionButton: @Composable () -> Unit = {
        if (hasKey) {
            TextButton(
                modifier = Modifier
                    .defaultMinSize(minWidth = actionMinWidth)
                    .semantics { contentDescription = "Remove ${provider.displayName} API Key" },
                enabled = !isBusy,
                onClick = {
                    if (isBusy) return@TextButton
                    isBusy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { vault.remove(provider) }
                            onChanged()
                        } finally {
                            isBusy = false
                        }
                    }
                }
            ) {
                Text(
                    text = "Remove",
                    style = buttonTextStyle,
                    maxLines = 1,
                    softWrap = false
                )
            }
        } else {
            TextButton(
                modifier = Modifier.defaultMinSize(minWidth = actionMinWidth),
                enabled = !isBusy && typed.text.isNotBlank(),
                onClick = {
                    if (isBusy) return@TextButton
                    isBusy = true
                    val key = typed.text.toString()
                    scope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) { vault.save(provider, key) }
                            if (ok) {
                                typed.clearText()
                                onChanged()
                            } else {
                                Toast.makeText(context, "Couldn't save the key on this phone.", Toast.LENGTH_SHORT).show()
                            }
                        } finally {
                            isBusy = false
                        }
                    }
                }
            ) {
                Text(
                    text = "Save",
                    style = buttonTextStyle,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Symbols.Outlined.Key, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.size(16.dp))
        if (stackActionBelow) {
            Column(modifier = Modifier.weight(1f)) {
                fieldContent(Modifier.fillMaxWidth())
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    actionButton()
                }
            }
        } else {
            fieldContent(Modifier.weight(1f))
            actionButton()
        }
    }
}

/** No provider's key is longer; a longer paste isn't a key. */
private const val MAX_KEY_LENGTH = 512

/** What a key may hold: no spaces or control characters, and no more than [MAX_KEY_LENGTH] of them. */
private val KeyCharacters = InputTransformation {
    val kept = asCharSequence().filterNot { c -> c.isWhitespace() || c.isISOControl() }.take(MAX_KEY_LENGTH)
    if (!kept.contentEquals(asCharSequence())) replace(0, length, kept)
}

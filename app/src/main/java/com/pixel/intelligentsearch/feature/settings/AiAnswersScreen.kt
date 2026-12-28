package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.util.isRobolectricTest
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
import androidx.compose.runtime.mutableLongStateOf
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
import com.pixel.intelligentsearch.core.ai.PhoneAi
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
import com.pixel.intelligentsearch.core.ui.secretForAccessibility
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val AI_ANSWERS_PROVIDER_CARD_TAG = "ai_answers_provider_card"
internal const val AI_ANSWERS_SPEED_ROW_TAG = "ai_answers_speed_row"

/** Cached provider key states per vault instance so AI Answers avoids main-thread IPC on open. */
@Volatile
private var cachedAiKeyStates: Pair<java.lang.ref.WeakReference<AiKeyVault>, Map<AiProvider, AiKeyVault.KeyState>>? = null

/**
 * AI Answers, reached from Web and AI Answers: the opt-in switch, the provider and model, and the user's own API key, saved
 * encrypted on the phone (never in backups) and shown masked, with Remove. Off while Tor is the search engine or Web
 * is off.
 *
 * Every tile inside `Provider and Key` keeps an invariant height across all providers, models, reasoning levels,
 * speed availability (including Claude models without Fast mode), and saved-vs-unsaved key states so
 * [CardsAboveMorphAnimation]'s [MaterialMorphAnimation] underneath never shifts or resets.
 */
@Composable
fun AiAnswersScreen(onBack: () -> Unit) = AiAnswersScreen(onBack = onBack, vaultOverride = null)

@Composable
internal fun AiAnswersScreen(onBack: () -> Unit, vaultOverride: AiKeyVault?) {
    ProtectedWindowEffect()
    val context = LocalContext.current
    val vault = remember(context, vaultOverride) { vaultOverride ?: context.appEntryPoint.aiKeyVault() }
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
    // Bumped by Save, Remove, and Clear Key so each provider's key state is verified again.
    var keyVersion by remember { mutableIntStateOf(0) }
    val isRobolectric = isRobolectricTest
    // Load verified key states for every provider off the main thread once per vault/version so provider switches
    // are instant, never block the main thread on Keystore IPC, and surface KeyState.UNREADABLE explicitly.
    val keyStates by produceState(
        initialValue = if (isRobolectric) {
            AiProvider.entries.associateWith { vault.keyState(it) }
        } else {
            cachedAiKeyStates?.takeIf { it.first.get() === vault }?.second
                ?: vault.peekPresence()?.mapValues { (_, present) ->
                    if (present) AiKeyVault.KeyState.VALID else AiKeyVault.KeyState.ABSENT
                }.orEmpty()
        },
        vault, keyVersion
    ) {
        val loaded = if (isRobolectric) {
            AiProvider.entries.associateWith { vault.keyState(it) }
        } else {
            withContext(Dispatchers.IO) {
                AiProvider.entries.associateWith { vault.keyState(it) }
            }
        }
        cachedAiKeyStates = java.lang.ref.WeakReference(vault) to loaded
        value = loaded
    }
    val keyState = keyStates[provider] ?: AiKeyVault.KeyState.ABSENT
    var onPhone by rememberSetting(SettingsManager.AI_ON_PHONE)
    var webLookup by rememberSetting(SettingsManager.AI_WEB_LOOKUP)
    val phone = rememberPhoneAiState()
    val phoneAnswers = onPhone && phone.readiness == PhoneAi.Readiness.READY

    val toggleSubtitles = remember(block) {
        buildList {
            block?.let { add(NetworkPolicy.blockSubtitle(it)) }
            add(DEFAULT_AI_ANSWERS_SUBTITLE)
            add(ON_PHONE_AI_ANSWERS_SUBTITLE)
            add(UNREADABLE_KEY_TOGGLE_SUBTITLE)
            AiProvider.entries.forEach { add(missingKeySubtitle(it)) }
        }
    }
    val providerSubtitles = remember { AiProvider.entries.map { "Answers come from ${it.label}" } }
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
                    SettingsSectionHeader("Answers in search")
                    SettingsCard {
                        SettingsRowToggle(
                            title = "AI Answers",
                            subtitle = block?.let(NetworkPolicy::blockSubtitle)
                                // On but with nothing usable to ask with: say why, rather than leave Ask broken silently.
                                ?: when {
                                    enabled && phoneAnswers -> ON_PHONE_AI_ANSWERS_SUBTITLE
                                    enabled && keyState == AiKeyVault.KeyState.UNREADABLE -> UNREADABLE_KEY_TOGGLE_SUBTITLE
                                    enabled && keyState == AiKeyVault.KeyState.ABSENT -> missingKeySubtitle(provider)
                                    else -> DEFAULT_AI_ANSWERS_SUBTITLE
                                },
                            subtitleCandidates = toggleSubtitles,
                            icon = Symbols.Outlined.AutoAwesome,
                            isChecked = enabled && block == null,
                            onCheckedChange = {
                                if (block == null) {
                                    enabled = it
                                    // With no key to ask with, the phone's own AI answers from the start where it is ready.
                                    if (it && phone.readiness == PhoneAi.Readiness.READY && keyStates.values.none { key -> key == AiKeyVault.KeyState.VALID }) {
                                        onPhone = true
                                    }
                                }
                            },
                            enabled = block == null,
                            showDivider = false
                        )
                        if (phone.readiness != PhoneAi.Readiness.UNSUPPORTED) {
                            SettingsRowToggle(
                                title = "Use this phone's AI",
                                subtitle = phoneAiSubtitle(phone),
                                subtitleCandidates = PHONE_AI_SUBTITLES,
                                icon = Symbols.Outlined.Memory,
                                isChecked = onPhone && phone.readiness == PhoneAi.Readiness.READY,
                                onCheckedChange = { on ->
                                    if (on && phone.readiness == PhoneAi.Readiness.NEEDS_DOWNLOAD) phone.download { onPhone = true }
                                    else if (phone.readiness == PhoneAi.Readiness.READY) onPhone = on
                                },
                                enabled = enabled && block == null && phone.readiness != PhoneAi.Readiness.DOWNLOADING,
                                showDivider = false
                            )
                        }
                    }

                    SettingsSectionHeader("Provider and key")
                    val providerPillBase = MaterialTheme.colorScheme.primaryContainer
                    // Taps on each provider, so every tap, the chosen one's included, replays that logo's reveal.
                    val providerTaps = remember { mutableStateMapOf<AiProvider, Int>() }
                    SegmentedSettingsCard(modifier = Modifier.testTag(AI_ANSWERS_PROVIDER_CARD_TAG)) {
                        item {
                            SettingsSelectorRow(
                                title = "Provider",
                                subtitle = "Answers come from ${provider.label}",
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
                            // Always a single tile for saved, unreadable, and unsaved key states, keeping saved and
                            // unsaved field geometry invariant so switching providers never shifts the morph animation.
                            ApiKeySlotRow(
                                vault = vault,
                                provider = provider,
                                keyState = keyState,
                                keyVersion = keyVersion,
                                supportingCandidates = keySupportingSubtitles,
                                onChanged = { keyVersion++ }
                            )
                        }
                        item {
                            SettingsRowToggle(
                                title = "Look things up on the web",
                                subtitle = if (provider.looksUpWeb) WEB_LOOKUP_SUBTITLE else WEB_LOOKUP_UNAVAILABLE_SUBTITLE,
                                subtitleCandidates = listOf(WEB_LOOKUP_SUBTITLE, WEB_LOOKUP_UNAVAILABLE_SUBTITLE),
                                icon = Symbols.Outlined.TravelExplore,
                                isChecked = webLookup && provider.looksUpWeb,
                                onCheckedChange = { if (provider.looksUpWeb) webLookup = it },
                                enabled = provider.looksUpWeb,
                                showDivider = false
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
    "Questions ending in ? or starting with Ask show an Ask row. Only the question you tap Ask on is sent."

private const val ON_PHONE_AI_ANSWERS_SUBTITLE =
    "Questions ending in ? or starting with Ask are answered on this phone"

private const val WEB_LOOKUP_SUBTITLE =
    "Checks the web when needed and links sources. Your provider charges about 1¢ a search."

private const val WEB_LOOKUP_UNAVAILABLE_SUBTITLE = "Works with Claude and ChatGPT"

private const val PHONE_AI_READY_SUBTITLE =
    "No key needed. Answers questions and requests in your words on this phone; Google gets usage stats."

private const val PHONE_AI_DOWNLOAD_SUBTITLE = "Turn on to download Google's Gemini Nano. Best on Wi-Fi."

private const val PHONE_AI_FAILED_SUBTITLE = "The download didn't finish. Turn on to try again."

private val PHONE_AI_SUBTITLES = listOf(PHONE_AI_READY_SUBTITLE, PHONE_AI_DOWNLOAD_SUBTITLE, PHONE_AI_FAILED_SUBTITLE)

private fun phoneAiSubtitle(phone: PhoneAiState): String = when (phone.readiness) {
    PhoneAi.Readiness.DOWNLOADING -> if (phone.megabytes > 0) "Downloading… ${phone.megabytes} MB" else "Downloading…"
    PhoneAi.Readiness.NEEDS_DOWNLOAD -> if (phone.failed) PHONE_AI_FAILED_SUBTITLE else PHONE_AI_DOWNLOAD_SUBTITLE
    else -> PHONE_AI_READY_SUBTITLE
}

/** Whether this phone has its own AI, and its download when it needs one. */
private class PhoneAiState(private val ai: PhoneAi, private val scope: CoroutineScope) {
    var readiness by mutableStateOf(PhoneAi.Readiness.UNSUPPORTED)
    var megabytes by mutableLongStateOf(0L)
    var failed by mutableStateOf(false)

    fun download(onReady: () -> Unit) {
        readiness = PhoneAi.Readiness.DOWNLOADING
        failed = false
        scope.launch {
            ai.download().collect { step ->
                when (step) {
                    is PhoneAi.Download.Progress -> megabytes = step.megabytes
                    PhoneAi.Download.Done -> {
                        readiness = PhoneAi.Readiness.READY
                        onReady()
                    }
                    PhoneAi.Download.Failed -> {
                        readiness = PhoneAi.Readiness.NEEDS_DOWNLOAD
                        failed = true
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberPhoneAiState(): PhoneAiState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember(context) { PhoneAiState(context.appEntryPoint.phoneAi(), scope) }
    LaunchedEffect(state) { state.readiness = context.appEntryPoint.phoneAi().readiness() }
    return state
}

private const val SAVED_KEY_SUPPORTING_TEXT = "Encrypted on this phone and never backed up"

private const val UNREADABLE_KEY_TOGGLE_SUBTITLE =
    "Saved API key can't be read. Clear it or enter a new key below."

/**
 * The unreadable key's own warning, one short line beside Clear Key and Save; the AI Answers toggle's subtitle above
 * ([UNREADABLE_KEY_TOGGLE_SUBTITLE]) already says what to do.
 */
internal const val UNREADABLE_KEY_WARNING_TEXT = "Key can't be read"

private const val MASKED_KEY_PLACEHOLDER = "••••••••••••"

private fun missingKeySubtitle(provider: AiProvider): String =
    "Add your ${provider.apiKeyName} API key below to ask"

private fun keyEntrySupportingText(provider: AiProvider): String =
    "Create one at ${provider.keyPage}"

private fun privacySubtitle(provider: AiProvider): String =
    "Only the question you tap Ask on is sent over HTTPS, to ${provider.host} or another provider you saved a key for if it can't answer. Each key goes only to its provider."

private fun unsupportedSpeedSubtitle(provider: AiProvider): String {
    val fastSpecs = provider.specs.filter { it.fast }
    return if (fastSpecs.isEmpty()) {
        "Standard. Fast mode isn't available on this model."
    } else {
        "Standard. Fast mode is only on ${fastSpecs.joinToString(" and ") { it.id }}."
    }
}

/** What Standard or Fast gets the user with [provider]: speed against price, and what Fast needs. */
private fun speedSubtitle(provider: AiProvider, fast: Boolean): String = when {
    !fast -> "Answers at the usual speed and price"
    provider == AiProvider.ANTHROPIC -> "Up to 2.5× faster at 2× price. Falls back to Standard if unavailable."
    provider == AiProvider.OPENAI -> "Faster at 2× price. Falls back to Standard if unavailable."
    else -> "Faster at up to 2× price (tier 2+ key). Falls back to Standard."
}

/**
 * Single API key tile covering unsaved entry (`Save`), saved masked key (`Remove`), and Keystore-unreadable
 * recovery (`Clear Key` / replace and `Save`), while keeping `VALID` and `ABSENT` states at identical height.
 * Unreadable recovery is compact: the field carries only its error outline, and the short warning shares one line with
 * Clear Key and Save, so the recovery actions stay on screen on a Pixel Pro XL instead of falling below the fold.
 */
@Composable
private fun ApiKeySlotRow(
    vault: AiKeyVault,
    provider: AiProvider,
    keyState: AiKeyVault.KeyState,
    keyVersion: Int,
    supportingCandidates: List<String>,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val typed = remember(provider) { TextFieldState() }
    var saved by remember(provider) { mutableStateOf<String?>(null) }
    var isBusy by remember(provider) { mutableStateOf(false) }
    val isRobolectric = isRobolectricTest
    LaunchedEffect(provider, keyState, keyVersion) {
        saved = if (keyState == AiKeyVault.KeyState.VALID) {
            if (isRobolectric) vault.masked(provider) else withContext(Dispatchers.IO) { vault.masked(provider) }
        } else {
            null
        }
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
        when (keyState) {
            AiKeyVault.KeyState.VALID -> {
                val maskedText = saved ?: MASKED_KEY_PLACEHOLDER
                val maskedState = remember(provider, maskedText) { TextFieldState(maskedText) }
                OutlinedTextField(
                    state = maskedState,
                    readOnly = true,
                    enabled = false,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    label = {
                        Text(
                            text = "${provider.apiKeyName} API key",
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
            }
            AiKeyVault.KeyState.UNREADABLE -> {
                OutlinedSecureTextField(
                    state = typed,
                    inputTransformation = KeyCharacters,
                    isError = true,
                    label = {
                        Text(
                            text = "${provider.apiKeyName} API key",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    // The warning sits beside Clear Key and Save (below), not under the field, to keep the row short.
                    textObfuscationMode = TextObfuscationMode.Hidden,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    shape = RoundedCornerShape(24.dp),
                    modifier = fieldModifier.secretForAccessibility(typed.text.length)
                )
            }
            AiKeyVault.KeyState.ABSENT -> {
                OutlinedSecureTextField(
                    state = typed,
                    // A key has no spaces or control characters, so a line break pasted inside one is dropped too.
                    inputTransformation = KeyCharacters,
                    label = {
                        Text(
                            text = "${provider.apiKeyName} API key",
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
    }

    val saveButton: @Composable () -> Unit = {
        TextButton(
            modifier = Modifier.defaultMinSize(minWidth = actionMinWidth),
            enabled = !isBusy && typed.text.isNotBlank(),
            onClick = {
                if (isBusy) return@TextButton
                val key = typed.text.toString()
                val rejected = AiKeyVault.disallowedKeyReason(key, provider)
                if (rejected != null) {
                    Toast.makeText(context, rejected, Toast.LENGTH_LONG).show()
                    return@TextButton
                }
                isBusy = true
                scope.launch {
                    try {
                        val ok = if (isRobolectric) {
                            vault.save(provider, key)
                        } else {
                            withContext(Dispatchers.IO) { vault.save(provider, key) }
                        }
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

    val actionButton: @Composable () -> Unit = {
        when (keyState) {
            AiKeyVault.KeyState.VALID -> {
                TextButton(
                    modifier = Modifier
                        .defaultMinSize(minWidth = actionMinWidth)
                        .semantics { contentDescription = "Remove ${provider.apiKeyName} API key" },
                    enabled = !isBusy,
                    onClick = {
                        if (isBusy) return@TextButton
                        isBusy = true
                        scope.launch {
                            try {
                                val ok = if (isRobolectric) {
                                    vault.remove(provider)
                                } else {
                                    withContext(Dispatchers.IO) { vault.remove(provider) }
                                }
                                if (ok) {
                                    onChanged()
                                } else {
                                    Toast.makeText(context, "Couldn't remove the key on this phone.", Toast.LENGTH_SHORT).show()
                                }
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
            }
            AiKeyVault.KeyState.UNREADABLE -> {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        modifier = Modifier
                            .defaultMinSize(minWidth = actionMinWidth)
                            .semantics { contentDescription = "Clear unreadable ${provider.apiKeyName} API key" },
                        enabled = !isBusy,
                        onClick = {
                            if (isBusy) return@TextButton
                            isBusy = true
                            scope.launch {
                                try {
                                    val ok = if (isRobolectric) {
                                        vault.clearUnreadable(provider)
                                    } else {
                                        withContext(Dispatchers.IO) { vault.clearUnreadable(provider) }
                                    }
                                    if (ok) {
                                        typed.clearText()
                                        onChanged()
                                    } else {
                                        Toast.makeText(context, "Couldn't clear the unreadable key on this phone.", Toast.LENGTH_SHORT).show()
                                    }
                                } finally {
                                    isBusy = false
                                }
                            }
                        }
                    ) {
                        Text(
                            text = "Clear key",
                            style = buttonTextStyle,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    saveButton()
                }
            }
            AiKeyVault.KeyState.ABSENT -> saveButton()
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Symbols.Outlined.Key,
            contentDescription = null,
            tint = if (keyState == AiKeyVault.KeyState.UNREADABLE) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.size(16.dp))
        if (stackActionBelow || keyState == AiKeyVault.KeyState.UNREADABLE) {
            Column(modifier = Modifier.weight(1f)) {
                fieldContent(Modifier.fillMaxWidth())
                val unreadableWarning: @Composable (Modifier) -> Unit = { warningModifier ->
                    Text(
                        text = UNREADABLE_KEY_WARNING_TEXT,
                        style = supportingStyle,
                        color = MaterialTheme.colorScheme.error,
                        modifier = warningModifier
                    )
                }
                if (keyState == AiKeyVault.KeyState.UNREADABLE && !stackActionBelow) {
                    // Inset 16dp like a field's supporting text, on the same line as Clear Key and Save.
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        unreadableWarning(Modifier.weight(1f).padding(start = 16.dp, end = 8.dp))
                        actionButton()
                    }
                } else {
                    // Large text: the warning takes its own line so the two buttons never squeeze it.
                    if (keyState == AiKeyVault.KeyState.UNREADABLE) {
                        unreadableWarning(Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp))
                    }
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        actionButton()
                    }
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

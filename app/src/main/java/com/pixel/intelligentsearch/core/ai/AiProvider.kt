package com.pixel.intelligentsearch.core.ai

import com.pixel.intelligentsearch.core.ai.AiReasoning.HIGH
import com.pixel.intelligentsearch.core.ai.AiReasoning.LOW
import com.pixel.intelligentsearch.core.ai.AiReasoning.MAX
import com.pixel.intelligentsearch.core.ai.AiReasoning.MEDIUM
import com.pixel.intelligentsearch.core.ai.AiReasoning.MINIMAL
import com.pixel.intelligentsearch.core.ai.AiReasoning.OFF
import com.pixel.intelligentsearch.core.ai.AiReasoning.XHIGH
import com.pixel.intelligentsearch.core.bangs.AiAssistants

/**
 * How long a model thinks before it answers. [id] is what is stored, and what each provider is sent for it (Off is
 * sent as each provider's own way of not thinking); [label] and [hint] are what AI Answers shows.
 */
enum class AiReasoning(val id: String, val label: String, val hint: String) {
    OFF("off", "Off", "Answers Right Away, Without Thinking First."),
    MINIMAL("minimal", "Minimal", "Thinks for a Moment Before Answering."),
    LOW("low", "Low", "Thinks Briefly Before Answering."),
    MEDIUM("medium", "Medium", "Thinks a While for a More Careful Answer."),
    HIGH("high", "High", "Thinks Longer for Harder Questions. Slower, and Costs More."),
    XHIGH("xhigh", "Extra High", "Thinks Much Longer. Slower, and Costs More."),
    MAX("max", "Max", "Thinks as Long as It Needs. Slowest, and Costs the Most.")
}

/**
 * One model AI Answers offers: the [reasoning] levels it accepts (its provider refuses the others), the one it uses
 * until the user picks another ([defaultReasoning], the least each model allows, so answers come quickly), and
 * whether it has a [fast] mode.
 */
@androidx.compose.runtime.Immutable
class AiModel(val id: String, val reasoning: List<AiReasoning>, val defaultReasoning: AiReasoning, val fast: Boolean) {
    init {
        require(defaultReasoning in reasoning) { "$id's default reasoning must be one it accepts" }
    }
}

/** Thinking levels accepted by each provider's models on the endpoints AI Answers calls. */
private val THINKING = listOf(LOW, MEDIUM, HIGH, XHIGH, MAX)
private val OPENAI_CHAT_THINKING = listOf(LOW, MEDIUM, HIGH, XHIGH)
private val GEMINI_THINKING = listOf(LOW, MEDIUM, HIGH)
private val GEMINI_EXTENDED = listOf(LOW, MEDIUM, HIGH, XHIGH)

/**
 * The providers AI Answers can ask, with the user's own API key: the endpoint's host (named in the settings and the
 * privacy policy), the models offered (the first is the default, the provider's current recommendation for short
 * answers), and the assistant an answer continues in.
 */
enum class AiProvider(
    /** Stored in [com.pixel.intelligentsearch.core.data.SettingsManager.AI_PROVIDER]; never changes. */
    val id: String,
    /** The company and product, for the provider choice: "Anthropic Claude". */
    val label: String,
    /** The product, for "Ask Claude" and the answer card. */
    val displayName: String,
    /** The API platform name for key labels ("OpenAI" rather than "ChatGPT", matching OpenAI brand guidelines). */
    val apiKeyName: String,
    val host: String,
    /** The models offered and what each accepts; the first is the default. */
    val specs: List<AiModel>,
    val assistant: AiAssistants.Assistant,
    /** Where the user makes a key, shown under the key field. */
    val keyPage: String
) {
    ANTHROPIC(
        "anthropic", "Anthropic Claude", "Claude", "Claude", "api.anthropic.com",
        listOf(
            // Only Haiku can turn thinking off ("disabled"); Sonnet 5.6, Fable 5.2, and Opus 5.6 always think
            // adaptively. Direct API fast mode is available on Fable 5.2.
            AiModel("claude-sonnet-5-6", THINKING, LOW, fast = false),
            AiModel("claude-fable-5-2", THINKING, LOW, fast = true),
            AiModel("claude-opus-5-6", THINKING, LOW, fast = false),
            AiModel("claude-haiku-5-5", listOf(OFF) + THINKING, OFF, fast = false)
        ),
        AiAssistants.CLAUDE, "platform.claude.com"
    ),
    OPENAI(
        "openai", "OpenAI", "ChatGPT", "OpenAI", "api.openai.com",
        // The GPT-6 family; Terra is its fast one for clear writing. Astra 6.3 and Sol 6.2 can't turn reasoning off
        // and cap at xhigh on Chat Completions (max is Responses API only).
        listOf(
            AiModel("gpt-6.1-terra", listOf(OFF) + THINKING, OFF, fast = true),
            AiModel("gpt-6.3-astra", OPENAI_CHAT_THINKING, LOW, fast = true),
            AiModel("gpt-6.2-sol", OPENAI_CHAT_THINKING, LOW, fast = true),
            AiModel("gpt-6-luna", listOf(OFF) + THINKING, OFF, fast = true)
        ),
        AiAssistants.CHATGPT, "platform.openai.com"
    ),
    GEMINI(
        "gemini", "Google Gemini", "Gemini", "Gemini", "generativelanguage.googleapis.com",
        // Helium is Google's fast everyday model (and accepts minimal thinking); Hydrogen, Neon, and Carbon are Gemini 4.
        listOf(
            AiModel("gemini-helium", listOf(MINIMAL) + GEMINI_EXTENDED, LOW, fast = true),
            AiModel("gemini-4-hydrogen", GEMINI_EXTENDED, LOW, fast = true),
            AiModel("gemini-4-neon", GEMINI_EXTENDED, LOW, fast = true),
            AiModel("gemini-4-carbon", GEMINI_THINKING, LOW, fast = true)
        ),
        AiAssistants.GEMINI, "aistudio.google.com"
    );

    val models: List<String> = specs.map { it.id }

    val defaultModel: String = models.first()

    /** [stored] if it is one of this provider's models, otherwise the default (a blank or stale choice). */
    fun model(stored: String): String = stored.takeIf { it in models } ?: defaultModel

    /** What [model] accepts; the default model's rules for one this provider doesn't offer. */
    fun spec(model: String): AiModel = specs.firstOrNull { it.id == model } ?: specs.first()

    companion object {
        fun fromId(id: String): AiProvider = entries.firstOrNull { it.id == id } ?: ANTHROPIC
    }
}

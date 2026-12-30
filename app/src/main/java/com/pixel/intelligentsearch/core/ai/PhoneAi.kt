package com.pixel.intelligentsearch.core.ai

import android.content.Context
import androidx.core.content.edit
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Candidate
import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.util.MlKitStart
import com.pixel.intelligentsearch.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The phone's own AI (Gemini Nano, which Android keeps and runs), by NG Designs. The app carries no model: phones
 * without one report [Readiness.UNSUPPORTED] and never see its switch. Words given to it stay on the phone.
 *
 * Nothing here runs until AI Answers is on, or its settings page asks whether this phone has one (never while Tor is
 * the search engine). Readiness, system-prompt capability, and model downloads live on this singleton so leaving
 * Settings never aborts a download or loses progress.
 */
@Singleton
class PhoneAi @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:ApplicationScope private val appScope: CoroutineScope
) {

    enum class Readiness { UNSUPPORTED, NEEDS_DOWNLOAD, DOWNLOADING, READY }

    /** Live capability and download state of this phone's AI, shared by Settings and Search. */
    data class Status(
        val readiness: Readiness = Readiness.UNSUPPORTED,
        val megabytes: Long = 0L,
        val failed: Boolean = false,
        val supportsSystemPrompt: Boolean = false,
        val checked: Boolean = false
    )

    /** One step of [download]: the megabytes in so far, or how it ended. */
    sealed interface Download {
        data class Progress(val megabytes: Long) : Download
        data object Done : Download
        data object Failed : Download
    }

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    /** Fast non-blocking check for whether the phone's AI is ready (after [refreshStatus] or a live call). */
    val isReady: Boolean get() = _status.value.readiness == Readiness.READY

    private val downloadLock = Any()
    private var downloadJob: Job? = null
    private var autoEnableRequested = false
    private var statusEpoch = 0L

    private val model: GenerativeModel by lazy {
        MlKitStart.ensure(context)
        Generation.getClient()
    }

    private fun isTorActive(): Boolean =
        NetworkPolicy.torSelected(SettingsManager.storedPrefs(context))

    private fun isBlockedByNetworkPolicy(): Boolean =
        NetworkPolicy.aiBlock(SettingsManager.storedPrefs(context)) != null

    private fun clearOnPhonePreferenceIfSet() {
        val prefs = SettingsManager.storedPrefs(context)
        if (prefs[SettingsManager.AI_ON_PHONE]) {
            prefs.edit { put(SettingsManager.AI_ON_PHONE, false) }
        }
    }

    /**
     * Checks this phone's Gemini Nano status off the main thread and updates [status]. Skips ML Kit completely while
     * Tor is selected. Re-attaches progress tracking if Android is already downloading the model.
     */
    suspend fun refreshStatus(attachIfDownloading: Boolean = true): Readiness = withContext(Dispatchers.IO) {
        if (isTorActive()) {
            return@withContext _status.value.readiness
        }
        val epochBefore = synchronized(downloadLock) { statusEpoch }
        val rawStatus: Int? = try {
            model.checkStatus()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Transient IPC / Play Services error: do not mark UNSUPPORTED or clear AI_ON_PHONE.
            null
        }
        if (rawStatus == null) {
            return@withContext _status.value.readiness
        }
        val detected = when (rawStatus) {
            FeatureStatus.AVAILABLE -> Readiness.READY
            FeatureStatus.DOWNLOADING -> Readiness.DOWNLOADING
            FeatureStatus.DOWNLOADABLE -> Readiness.NEEDS_DOWNLOAD
            else -> Readiness.UNSUPPORTED
        }
        val systemPrompt = if (detected == Readiness.READY) {
            guarded(false) { Feature.SYSTEM_PROMPT in model.getAvailableFeatures() }
        } else {
            false
        }
        val shouldAttach: Boolean
        val effective: Readiness
        synchronized(downloadLock) {
            // A download started or finished while checkStatus() was suspended: keep the newer authoritative state.
            if (statusEpoch != epochBefore) {
                return@withContext _status.value.readiness
            }
            if (rawStatus == FeatureStatus.UNAVAILABLE) {
                clearOnPhonePreferenceIfSet()
            }
            val downloadActive = downloadJob?.isActive == true
            effective = if (downloadActive && detected == Readiness.NEEDS_DOWNLOAD) Readiness.DOWNLOADING else detected
            _status.update { current ->
                current.copy(
                    readiness = effective,
                    megabytes = if (effective == Readiness.DOWNLOADING) current.megabytes else 0L,
                    failed = if (effective == Readiness.READY || effective == Readiness.DOWNLOADING) false else current.failed,
                    supportsSystemPrompt = systemPrompt,
                    checked = true
                )
            }
            shouldAttach = attachIfDownloading && effective == Readiness.DOWNLOADING && !downloadActive
        }
        if (shouldAttach) {
            startDownload(autoEnableOnComplete = false)
        }
        effective
    }

    suspend fun readiness(): Readiness = refreshStatus()

    /**
     * Starts or attaches to the model download on [appScope] so leaving Settings never cancels it. When
     * [autoEnableOnComplete] is true and AI Answers is still enabled (and unblocked), turns on [SettingsManager.AI_ON_PHONE].
     */
    fun startDownload(autoEnableOnComplete: Boolean = true) {
        if (isBlockedByNetworkPolicy()) return
        synchronized(downloadLock) {
            if (autoEnableOnComplete) autoEnableRequested = true
            if (downloadJob?.isActive == true) {
                _status.update { it.copy(readiness = Readiness.DOWNLOADING, failed = false, checked = true) }
                return
            }
            statusEpoch++
            _status.update { it.copy(readiness = Readiness.DOWNLOADING, failed = false, checked = true) }
            downloadJob = appScope.launch(Dispatchers.IO) {
                var completed = false
                var failed = false
                try {
                    download().collect { step ->
                        when (step) {
                            is Download.Progress -> _status.update {
                                it.copy(readiness = Readiness.DOWNLOADING, megabytes = step.megabytes, failed = false, checked = true)
                            }
                            Download.Done -> {
                                completed = true
                                val systemPrompt = guarded(false) { Feature.SYSTEM_PROMPT in model.getAvailableFeatures() }
                                val shouldEnable = synchronized(downloadLock) {
                                    statusEpoch++
                                    _status.update {
                                        it.copy(
                                            readiness = Readiness.READY,
                                            megabytes = 0L,
                                            failed = false,
                                            supportsSystemPrompt = systemPrompt,
                                            checked = true
                                        )
                                    }
                                    autoEnableRequested.also { autoEnableRequested = false }
                                }
                                if (shouldEnable) enableOnPhoneIfAllowed()
                            }
                            Download.Failed -> {
                                failed = true
                                synchronized(downloadLock) {
                                    statusEpoch++
                                    autoEnableRequested = false
                                    _status.update {
                                        it.copy(readiness = Readiness.NEEDS_DOWNLOAD, megabytes = 0L, failed = true, checked = true)
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    synchronized(downloadLock) { downloadJob = null }
                }
                if (!completed && !failed) {
                    // Never re-attach inside this completion path (avoids tight spin loops if AICore closes early).
                    val after = refreshStatus(attachIfDownloading = false)
                    val shouldEnable = synchronized(downloadLock) {
                        when (after) {
                            Readiness.READY -> autoEnableRequested.also { autoEnableRequested = false }
                            Readiness.DOWNLOADING -> false
                            else -> {
                                autoEnableRequested = false
                                false
                            }
                        }
                    }
                    if (shouldEnable) enableOnPhoneIfAllowed()
                }
            }
        }
    }

    private fun enableOnPhoneIfAllowed() {
        val prefs = SettingsManager.storedPrefs(context)
        if (prefs[SettingsManager.AI_ANSWERS_ENABLED] && NetworkPolicy.aiBlock(prefs) == null) {
            prefs.edit { put(SettingsManager.AI_ON_PHONE, true) }
        }
    }

    fun download(): Flow<Download> = flow {
        model.download().collect { status ->
            when (status) {
                is DownloadStatus.DownloadProgress -> emit(Download.Progress(status.totalBytesDownloaded / BYTES_IN_MB))
                is DownloadStatus.DownloadCompleted -> emit(Download.Done)
                is DownloadStatus.DownloadFailed -> emit(Download.Failed)
                else -> Unit
            }
        }
    }.catch { emit(Download.Failed) }.flowOn(Dispatchers.IO)

    private suspend fun ensureReadyAndSystemPrompt(): Boolean {
        val current = _status.value
        if (current.checked) {
            if (current.readiness == Readiness.READY) return current.supportsSystemPrompt
            if (current.readiness == Readiness.UNSUPPORTED) throw Unavailable(IllegalStateException("Phone AI unsupported"))
        }
        val detected = refreshStatus()
        if (detected != Readiness.READY) throw Unavailable(IllegalStateException("Phone AI not ready: $detected"))
        return _status.value.supportsSystemPrompt
    }

    private fun buildRequest(
        instructions: String,
        body: String,
        supportsSystemPrompt: Boolean,
        temp: Float,
        maxTokens: Int
    ): GenerateContentRequest = if (supportsSystemPrompt) {
        generateContentRequest(SystemInstruction(instructions), TextPart(body)) {
            temperature = temp
            maxOutputTokens = maxTokens
        }
    } else {
        // Gemini Nano v2 / older AICore doesn't support role=SystemInstruction; fold instructions into TextPart.
        generateContentRequest(TextPart("$instructions\n\n$body")) {
            temperature = temp
            maxOutputTokens = maxTokens
        }
    }

    /** The answer to [question] after the turns in [earlier], as it is written; throws [Unavailable] when it can't be. */
    fun answer(question: String, earlier: List<AiTurn>): Flow<AiEvent> = flow {
        if (isBlockedByNetworkPolicy()) throw Unavailable(IllegalStateException("Blocked by network policy"))
        val supportsSystemPrompt = try {
            ensureReadyAndSystemPrompt()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Unavailable) {
            throw e
        } catch (e: Exception) {
            throw Unavailable(e)
        }
        val request = buildRequest(
            instructions = ANSWER_INSTRUCTIONS,
            body = conversation(question, earlier),
            supportsSystemPrompt = supportsSystemPrompt,
            temp = 0.2f,
            maxTokens = ANSWER_TOKENS
        )
        var finish: Int? = null
        try {
            withTimeout(ANSWER_TIMEOUT_MS) {
                model.generateContentStream(request).collect { chunk ->
                    val candidate = chunk.candidates.firstOrNull() ?: return@collect
                    if (candidate.text.isNotEmpty()) emit(AiEvent.Text(candidate.text))
                    candidate.finishReason?.let { finish = it }
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw Unavailable(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never let unexpected ML Kit / Play Services exceptions escape uncaught to cloud fallback.
            throw Unavailable(e)
        }
        emit(if (finish == Candidate.FinishReason.MAX_TOKENS) AiEvent.Truncated else AiEvent.Finished)
    }.flowOn(Dispatchers.IO)

    /**
     * [request] put into the words the app's own reader knows ([PhrasedRequest]), or null when it asks for nothing
     * the app can do or the model isn't ready. What comes back is only a suggestion: [PhrasedRequest.checked] drops
     * one that says more than the user did.
     */
    suspend fun rephrase(request: String): String? = withContext(Dispatchers.IO) {
        if (isBlockedByNetworkPolicy()) return@withContext null
        withTimeoutOrNull(REPHRASE_TIMEOUT_MS) {
            guarded(null) {
                val supportsSystemPrompt = try {
                    ensureReadyAndSystemPrompt()
                } catch (_: Unavailable) {
                    return@guarded null
                }
                val prompt = buildRequest(
                    instructions = PhrasedRequest.INSTRUCTIONS,
                    body = "Request: $request\nCommand:",
                    supportsSystemPrompt = supportsSystemPrompt,
                    temp = 0f,
                    maxTokens = REPHRASE_TOKENS
                )
                val said = model.generateContent(prompt).candidates.firstOrNull()?.text ?: return@guarded null
                PhrasedRequest.checked(request, said)
            }
        }
    }

    /** The phone's AI couldn't answer: busy, over its battery allowance, or not ready. */
    class Unavailable(cause: Throwable) : Exception(cause)

    private suspend inline fun <T> guarded(otherwise: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Not logged: a message can quote the request.
        otherwise
    }

    private companion object {
        const val BYTES_IN_MB = 1_000_000L
        const val ANSWER_TOKENS = 400
        const val REPHRASE_TOKENS = 60
        const val ANSWER_TIMEOUT_MS = 45_000L
        const val REPHRASE_TIMEOUT_MS = 6_000L

        /** Kept under the phone's window of about 4,000 tokens, newest turns first. */
        const val MAX_HISTORY_CHARS = 5_000

        const val ANSWER_INSTRUCTIONS = "You answer a question typed into a phone's search bar. Reply in under 120 words: " +
            "the answer first, then at most a few short '-' bullet points. No tables. You can't look anything up, so " +
            "if the answer may have changed recently or you aren't sure, say so plainly instead of guessing."

        fun conversation(question: String, earlier: List<AiTurn>): String {
            var room = MAX_HISTORY_CHARS
            val kept = earlier.asReversed().takeWhile { turn ->
                room -= turn.question.length + turn.answer.length
                room >= 0
            }.asReversed()
            if (kept.isEmpty()) return question
            return buildString {
                append("The conversation so far:\n")
                kept.forEach { append("User: ").append(it.question).append("\nYou: ").append(it.answer).append('\n') }
                append("\nThe user now asks: ").append(question)
            }
        }
    }
}

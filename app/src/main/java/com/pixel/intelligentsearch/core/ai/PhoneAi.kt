package com.pixel.intelligentsearch.core.ai

import android.content.Context
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Candidate
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.SystemInstruction
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.pixel.intelligentsearch.core.util.MlKitStart
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The phone's own AI (Gemini Nano, which Android keeps and runs), by NG Designs. The app carries no model: phones
 * without one report [Readiness.UNSUPPORTED] and never see its switch. Words given to it stay on the phone.
 *
 * Nothing here runs until AI Answers is on, or its settings page asks whether this phone has one.
 */
@Singleton
class PhoneAi @Inject constructor(@param:ApplicationContext private val context: Context) {

    enum class Readiness { UNSUPPORTED, NEEDS_DOWNLOAD, DOWNLOADING, READY }

    /** One step of [download]: the megabytes in so far, or how it ended. */
    sealed interface Download {
        data class Progress(val megabytes: Long) : Download
        data object Done : Download
        data object Failed : Download
    }

    private val model: GenerativeModel by lazy {
        MlKitStart.ensure(context)
        Generation.getClient()
    }

    suspend fun readiness(): Readiness = withContext(Dispatchers.IO) {
        guarded(Readiness.UNSUPPORTED) {
            when (model.checkStatus()) {
                FeatureStatus.AVAILABLE -> Readiness.READY
                FeatureStatus.DOWNLOADING -> Readiness.DOWNLOADING
                FeatureStatus.DOWNLOADABLE -> Readiness.NEEDS_DOWNLOAD
                else -> Readiness.UNSUPPORTED
            }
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

    /** The answer to [question] after the turns in [earlier], as it is written; throws [Unavailable] when it can't be. */
    fun answer(question: String, earlier: List<AiTurn>): Flow<AiEvent> = flow {
        val request = generateContentRequest(SystemInstruction(ANSWER_INSTRUCTIONS), TextPart(conversation(question, earlier))) {
            temperature = 0.2f
            maxOutputTokens = ANSWER_TOKENS
        }
        var finish: Int? = null
        try {
            model.generateContentStream(request).collect { chunk ->
                val candidate = chunk.candidates.firstOrNull() ?: return@collect
                if (candidate.text.isNotEmpty()) emit(AiEvent.Text(candidate.text))
                candidate.finishReason?.let { finish = it }
            }
        } catch (e: GenAiException) {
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
        guarded(null) {
            if (model.checkStatus() != FeatureStatus.AVAILABLE) return@guarded null
            val today = Calendar.getInstance().getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, Locale.US)
            val prompt = generateContentRequest(
                SystemInstruction(PhrasedRequest.INSTRUCTIONS),
                TextPart("Today is $today.\nRequest: $request\nCommand:")
            ) {
                temperature = 0f
                maxOutputTokens = REPHRASE_TOKENS
            }
            val said = model.generateContent(prompt).candidates.firstOrNull()?.text ?: return@guarded null
            PhrasedRequest.checked(request, said)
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

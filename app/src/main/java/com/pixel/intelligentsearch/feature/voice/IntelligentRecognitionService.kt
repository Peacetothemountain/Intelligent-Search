package com.pixel.intelligentsearch.feature.voice

import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.ContextParams
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "IntelligentRecognition"
private const val SUPPORT_CHECK_TIMEOUT_MS = 10_000L
private const val MODEL_DOWNLOAD_TIMEOUT_MS = 30_000L
private const val AUDIO_SOURCE_SESSION_TIMEOUT_MS = 60_000L
private const val MAX_CONCURRENT_SUPPORT_CHECKS = 4

/**
 * The speech recognizer named in voice_interaction.xml.
 *
 * When Intelligent Search becomes the default assistant, Android may make the assistant's declared
 * recognitionService the device's default speech recognizer, so that component has to be a real
 * [RecognitionService]. This one does no recognition itself: it forwards each request to the device's
 * on-device recognizer, or else to another installed recognition service, and relays the callbacks.
 * It never forwards to the default recognizer, which may be this service.
 */
class IntelligentRecognitionService : RecognitionService() {

    private data class CreatedDelegate(val recognizer: SpeechRecognizer, val onDevice: Boolean)

    private val mainHandler = Handler(Looper.getMainLooper())
    private var delegate: SpeechRecognizer? = null
    private var sessionTimeoutCleanup: Runnable? = null
    /** The caller whose recognition session currently owns [delegate]; notified with ERROR_CLIENT if preempted. */
    private var activeCallback: Callback? = null
    /** Set once the caller has said it is done speaking, so a session it ended isn't started again elsewhere. */
    private var stopped = false
    /** The recognizer a model download was asked of; released on completion callback, timeout, or [onDestroy]. */
    private var downloadDelegate: SpeechRecognizer? = null
    private var downloadCleanup: Runnable? = null
    /** In-flight recognizers serving [onCheckRecognitionSupport]; cleaned up on callback, timeout, or [onDestroy]. */
    private val supportDelegates = Collections.synchronizedSet(mutableSetOf<SpeechRecognizer>())

    @VisibleForTesting
    internal var contextCreator: (ContextParams) -> Context = { params -> createContext(params) }

    @VisibleForTesting
    internal val isStoppedForTest: Boolean get() = stopped

    @VisibleForTesting
    internal fun dispatchStartListeningForTest(recognizerIntent: Intent, listener: Callback) =
        onStartListening(recognizerIntent, listener)

    @VisibleForTesting
    internal fun dispatchStopListeningForTest(listener: Callback) =
        onStopListening(listener)

    @VisibleForTesting
    internal fun dispatchCancelForTest(listener: Callback) =
        onCancel(listener)

    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        val current = activeCallback
        if (current != null && current !== listener && current.callingUid != listener.callingUid) {
            safeError(listener, SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
            return
        }
        val preempted = current?.takeIf { it !== listener }
        activeCallback = null
        destroyDelegate()
        if (preempted != null) {
            safeError(preempted, SpeechRecognizer.ERROR_CLIENT)
        }
        stopped = false
        val context = attributedContext(listener.callingAttributionSource)
        if (context == null) {
            safeError(listener, SpeechRecognizer.ERROR_CLIENT)
            return
        }
        val created = createDelegate(context)
        if (created == null) {
            safeError(listener, SpeechRecognizer.ERROR_CLIENT)
            return
        }
        val recognizer = created.recognizer
        val onDevice = created.onDevice
        delegate = recognizer
        activeCallback = listener
        // The on-device engine has only the languages downloaded to it; the phone's other engine, which was the
        // default recognizer before Intelligent Search, gets one try at the rest.
        recognizer.setRecognitionListener(
            RecognitionRelay(
                sink = CallbackSink(listener),
                retryElsewhere = {
                    onDevice && !stopped && delegate === recognizer && listenElsewhere(context, recognizerIntent, listener)
                },
                onTerminal = {
                    if (delegate === recognizer) {
                        if (activeCallback === listener) activeCallback = null
                        destroyDelegate()
                    }
                }
            )
        )
        try {
            recognizer.startListening(recognizerIntent)
            armAudioSourceWatchdogIfNeeded(recognizerIntent, listener, recognizer)
        } catch (e: Exception) {
            Log.w(TAG, "Delegate recognizer failed to start", e)
            activeCallback = null
            safeError(listener, SpeechRecognizer.ERROR_CLIENT)
            destroyDelegate()
        }
    }

    override fun onStopListening(listener: Callback) {
        if (activeCallback !== listener) return
        stopped = true
        try {
            delegate?.stopListening()
        } catch (_: Exception) {}
    }

    override fun onCancel(listener: Callback) {
        if (activeCallback !== listener) return
        activeCallback = null
        try {
            delegate?.cancel()
        } catch (_: Exception) {}
        destroyDelegate()
    }

    /** Lets apps ask whether a language is supported, answered by the same delegate recognizer. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onCheckRecognitionSupport(recognizerIntent: Intent, supportCallback: SupportCallback) {
        handleCheckRecognitionSupport(recognizerIntent, attributionSource = null, supportCallback = supportCallback)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onCheckRecognitionSupport(
        recognizerIntent: Intent,
        attributionSource: AttributionSource,
        supportCallback: SupportCallback
    ) {
        handleCheckRecognitionSupport(recognizerIntent, attributionSource = attributionSource, supportCallback = supportCallback)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun handleCheckRecognitionSupport(
        recognizerIntent: Intent,
        attributionSource: AttributionSource?,
        supportCallback: SupportCallback
    ) {
        val atCapacity = synchronized(supportDelegates) { supportDelegates.size >= MAX_CONCURRENT_SUPPORT_CHECKS }
        if (atCapacity) {
            relay { supportCallback.onError(SpeechRecognizer.ERROR_TOO_MANY_REQUESTS) }
            return
        }
        val context = attributedContext(attributionSource)
        if (context == null) {
            relay { supportCallback.onError(SpeechRecognizer.ERROR_CLIENT) }
            return
        }
        val recognizer = createDelegate(context)?.recognizer
        if (recognizer == null) {
            relay { supportCallback.onError(SpeechRecognizer.ERROR_CLIENT) }
            return
        }
        val added = synchronized(supportDelegates) {
            if (supportDelegates.size >= MAX_CONCURRENT_SUPPORT_CHECKS) {
                false
            } else {
                supportDelegates.add(recognizer)
                true
            }
        }
        if (!added) {
            runCatching { recognizer.destroy() }
            relay { supportCallback.onError(SpeechRecognizer.ERROR_TOO_MANY_REQUESTS) }
            return
        }
        var timeout: Runnable? = null
        fun releaseSupport() {
            timeout?.let(mainHandler::removeCallbacks)
            if (supportDelegates.remove(recognizer)) {
                runCatching { recognizer.destroy() }
            }
        }
        val cleanup = Runnable { releaseSupport() }
        timeout = cleanup
        mainHandler.postDelayed(cleanup, SUPPORT_CHECK_TIMEOUT_MS)
        try {
            recognizer.checkRecognitionSupport(recognizerIntent, mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                    relay { supportCallback.onSupportResult(recognitionSupport) }
                    releaseSupport()
                }

                override fun onError(error: Int) {
                    relay { supportCallback.onError(error) }
                    releaseSupport()
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "Recognition support check failed", e)
            releaseSupport()
            relay { supportCallback.onError(SpeechRecognizer.ERROR_CLIENT) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onTriggerModelDownload(recognizerIntent: Intent) {
        handleTriggerModelDownload(
            recognizerIntent = recognizerIntent,
            attributionSource = null,
            onCallerError = null
        ) { recognizer, finished ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                triggerModelDownloadWithListener(recognizer, recognizerIntent, null, finished)
            } else {
                recognizer.triggerModelDownload(recognizerIntent)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onTriggerModelDownload(recognizerIntent: Intent, attributionSource: AttributionSource) {
        handleTriggerModelDownload(
            recognizerIntent = recognizerIntent,
            attributionSource = attributionSource,
            onCallerError = null
        ) { recognizer, finished ->
            triggerModelDownloadWithListener(recognizer, recognizerIntent, null, finished)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onTriggerModelDownload(
        recognizerIntent: Intent,
        attributionSource: AttributionSource,
        listener: ModelDownloadListener
    ) {
        handleTriggerModelDownload(
            recognizerIntent = recognizerIntent,
            attributionSource = attributionSource,
            onCallerError = { err -> relay { listener.onError(err) } }
        ) { recognizer, finished ->
            triggerModelDownloadWithListener(recognizer, recognizerIntent, listener, finished)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun handleTriggerModelDownload(
        recognizerIntent: Intent,
        attributionSource: AttributionSource?,
        onCallerError: ((Int) -> Unit)?,
        startDownload: (SpeechRecognizer, AtomicBoolean) -> Unit
    ) {
        if (torActive()) {
            onCallerError?.invoke(SpeechRecognizer.ERROR_NETWORK)
            return
        }
        if (downloadDelegate != null) {
            onCallerError?.invoke(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
            return
        }
        val context = attributedContext(attributionSource)
        if (context == null) {
            onCallerError?.invoke(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        val recognizer = createDelegate(context)?.recognizer
        if (recognizer == null) {
            onCallerError?.invoke(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        downloadDelegate = recognizer
        val finished = AtomicBoolean(false)
        val cleanup = Runnable {
            if (finished.compareAndSet(false, true)) {
                onCallerError?.invoke(SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
            }
            destroyDownloadDelegate(expected = recognizer)
        }
        downloadCleanup = cleanup
        mainHandler.postDelayed(cleanup, MODEL_DOWNLOAD_TIMEOUT_MS)
        try {
            startDownload(recognizer, finished)
        } catch (e: Exception) {
            Log.w(TAG, "Model download request failed", e)
            if (finished.compareAndSet(false, true)) {
                onCallerError?.invoke(SpeechRecognizer.ERROR_CLIENT)
            }
            destroyDownloadDelegate(expected = recognizer)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun triggerModelDownloadWithListener(
        recognizer: SpeechRecognizer,
        recognizerIntent: Intent,
        callerListener: ModelDownloadListener?,
        finished: AtomicBoolean
    ) {
        val listener = object : ModelDownloadListener {
            override fun onProgress(completedPercent: Int) {
                downloadCleanup?.let {
                    mainHandler.removeCallbacks(it)
                    mainHandler.postDelayed(it, MODEL_DOWNLOAD_TIMEOUT_MS)
                }
                if (!finished.get()) {
                    callerListener?.let { l -> relay { l.onProgress(completedPercent) } }
                }
            }

            override fun onSuccess() {
                if (finished.compareAndSet(false, true)) {
                    callerListener?.let { l -> relay { l.onSuccess() } }
                }
                destroyDownloadDelegate(expected = recognizer)
            }

            override fun onScheduled() {
                if (finished.compareAndSet(false, true)) {
                    callerListener?.let { l -> relay { l.onScheduled() } }
                }
                destroyDownloadDelegate(expected = recognizer)
            }

            override fun onError(error: Int) {
                if (finished.compareAndSet(false, true)) {
                    callerListener?.let { l -> relay { l.onError(error) } }
                }
                destroyDownloadDelegate(expected = recognizer)
            }
        }
        recognizer.triggerModelDownload(recognizerIntent, mainExecutor, listener)
    }

    private fun destroyDownloadDelegate(expected: SpeechRecognizer? = null) {
        val current = downloadDelegate ?: return
        if (expected != null && current !== expected) return
        downloadCleanup?.let(mainHandler::removeCallbacks)
        downloadCleanup = null
        downloadDelegate = null
        runCatching { current.destroy() }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        val pendingSupport = synchronized(supportDelegates) {
            supportDelegates.toList().also { supportDelegates.clear() }
        }
        for (r in pendingSupport) runCatching { r.destroy() }
        destroyDownloadDelegate()
        val stranded = activeCallback
        activeCallback = null
        destroyDelegate()
        if (stranded != null) {
            safeError(stranded, SpeechRecognizer.ERROR_CLIENT)
        }
        super.onDestroy()
    }

    /**
     * A context that names the calling app as the next attribution source, so microphone access and the
     * privacy indicator are attributed to the app that asked for speech, not only to Intelligent Search.
     * Fails closed (returns null) when attributing a non-null caller fails, rather than silently
     * attributing another app's microphone usage to Intelligent Search.
     */
    internal fun attributedContext(caller: AttributionSource?): Context? {
        if (caller == null) return this
        return try {
            contextCreator(ContextParams.Builder().setNextAttributionSource(caller).build())
        } catch (e: Exception) {
            Log.w(TAG, "Could not attribute recognition to the caller", e)
            null
        }
    }

    // Third-party apps dictating through our system recognition service stay gated on Tor only,
    // not Intelligent Search's own Web Search switch.
    private fun torActive(): Boolean = NetworkPolicy.torSelected(SettingsManager.storedPrefs(this))

    /** The on-device recognizer, else another app's recognition service (when Tor isn't active); never the default one. */
    private fun createDelegate(context: Context): CreatedDelegate? {
        try {
            if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                return CreatedDelegate(SpeechRecognizer.createOnDeviceSpeechRecognizer(context), onDevice = true)
            }
        } catch (e: Exception) {
            Log.w(TAG, "On-device recognizer unavailable", e)
        }
        // While Tor is the search engine, never fall back to a cloud/third-party recognition service.
        if (torActive()) return null
        val other = otherRecognitionService(this) ?: return null
        return try {
            CreatedDelegate(SpeechRecognizer.createSpeechRecognizer(context, other), onDevice = false)
        } catch (e: Exception) {
            invalidateOtherRecognitionServiceCache()
            Log.w(TAG, "Could not bind recognition service $other", e)
            null
        }
    }

    /**
     * Starts [intent] again on another app's recognition service, attributed as the first try was; false (and the
     * caller gets the first engine's error) when Tor is active, there is none, or it fails to start. Its own errors are passed on.
     */
    private fun listenElsewhere(context: Context, intent: Intent, listener: Callback): Boolean {
        if (torActive()) return false
        val other = otherRecognitionService(this) ?: return false
        destroyDelegate()
        return try {
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context, other)
            delegate = recognizer
            activeCallback = listener
            recognizer.setRecognitionListener(
                RecognitionRelay(
                    sink = CallbackSink(listener),
                    onTerminal = {
                        if (activeCallback === listener) activeCallback = null
                        if (delegate === recognizer) destroyDelegate()
                    }
                )
            )
            recognizer.startListening(intent)
            armAudioSourceWatchdogIfNeeded(intent, listener, recognizer)
            true
        } catch (e: Exception) {
            invalidateOtherRecognitionServiceCache()
            Log.w(TAG, "Could not retry with recognition service $other", e)
            if (activeCallback === listener) activeCallback = null
            destroyDelegate()
            false
        }
    }

    private fun armAudioSourceWatchdogIfNeeded(
        recognizerIntent: Intent,
        listener: Callback,
        recognizer: SpeechRecognizer
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            recognizerIntent.hasExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE)
        ) {
            sessionTimeoutCleanup?.let(mainHandler::removeCallbacks)
            val watchdog = Runnable {
                if (activeCallback === listener && delegate === recognizer) {
                    activeCallback = null
                    runCatching { recognizer.cancel() }
                    destroyDelegate()
                    safeError(listener, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                }
            }
            sessionTimeoutCleanup = watchdog
            mainHandler.postDelayed(watchdog, AUDIO_SOURCE_SESSION_TIMEOUT_MS)
        }
    }

    private fun safeError(listener: Callback, error: Int) = relay { listener.error(error) }

    private fun destroyDelegate() {
        sessionTimeoutCleanup?.let(mainHandler::removeCallbacks)
        sessionTimeoutCleanup = null
        try {
            delegate?.destroy()
        } catch (_: Exception) {}
        delegate = null
    }
}

private class RecognitionDelegateCacheEntry(
    val appContextRef: java.lang.ref.WeakReference<Context>,
    val component: ComponentName?,
    val timestampMs: Long
)

private const val RECOGNITION_DELEGATE_CACHE_TTL_MS = 60_000L

@Volatile
private var cachedRecognitionDelegate: RecognitionDelegateCacheEntry? = null

internal fun invalidateOtherRecognitionServiceCache() {
    cachedRecognitionDelegate = null
}

/**
 * The phone's own recognition service other than Intelligent Search's (Google's, on most phones), chosen by
 * [chooseRecognitionDelegate]; null when there is none. Dictation falls back to it rather than to the default
 * recognizer, which may be Intelligent Search's own service forwarding to the very engine that just failed.
 */
internal fun otherRecognitionService(context: Context): ComponentName? {
    val appCtx = context.applicationContext ?: context
    val now = android.os.SystemClock.elapsedRealtime()
    cachedRecognitionDelegate?.let { entry ->
        if (entry.appContextRef.get() === appCtx && (now - entry.timestampMs) in 0..RECOGNITION_DELEGATE_CACHE_TTL_MS) {
            return entry.component
        }
    }
    val intent = Intent(RecognitionService.SERVICE_INTERFACE)
    val pm = context.packageManager
    val services = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(intent, 0)
        }
    }.getOrDefault(emptyList())
    val resolved = chooseRecognitionDelegate(services.mapNotNull { it.serviceInfo }, context.packageName)
    cachedRecognitionDelegate = RecognitionDelegateCacheEntry(
        appContextRef = java.lang.ref.WeakReference(appCtx),
        component = resolved,
        timestampMs = android.os.SystemClock.elapsedRealtime()
    )
    return resolved
}

/** Google's recognizers, most preferred first. They count only when they came with the phone (see [isSystem]). */
private val GOOGLE_RECOGNIZERS = listOf(
    "com.google.android.googlequicksearchbox",
    "com.google.android.tts",
    "com.google.android.as",
)

/**
 * The recognition service to hand the microphone to, out of [services] (every one installed), never [ownPackage]'s.
 *
 * Any app can declare a recognition service, under any package name, including one starting with "com.google.", so
 * the choice rests on what came with the phone: Google's own recognizer if it is part of the system, then any other
 * system recognizer. An app the user installed is used only when the phone has no system recognizer at all, which
 * keeps voice working on phones without Google apps and matches how Android picks its own default recognizer.
 */
internal fun chooseRecognitionDelegate(services: List<ServiceInfo>, ownPackage: String): ComponentName? {
    val candidates = services.filter { it.packageName != ownPackage }
    val system = candidates.filter { it.isSystem() }
    val chosen = GOOGLE_RECOGNIZERS.firstNotNullOfOrNull { google -> system.firstOrNull { it.packageName == google } }
        ?: system.firstOrNull()
        ?: candidates.firstOrNull()
    return chosen?.let { ComponentName(it.packageName, it.name) }
}

/** Part of the system image, including a system app updated from the Play Store. */
private fun ServiceInfo.isSystem(): Boolean =
    ((applicationInfo?.flags ?: 0) and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0

/**
 * Where a [RecognitionRelay] delivers what the delegate recognizer reports. In the service this is the calling app's
 * [RecognitionService.Callback] (see [CallbackSink]), which can't be created outside the framework.
 */
internal interface RecognitionSink {
    fun readyForSpeech(params: Bundle)
    fun beginningOfSpeech()
    fun rmsChanged(rmsdB: Float)
    fun bufferReceived(buffer: ByteArray)
    fun endOfSpeech()
    fun error(error: Int)
    fun results(results: Bundle)
    fun partialResults(partialResults: Bundle)
    fun segmentResults(segmentResults: Bundle)
    fun endOfSegmentedSession()
    fun languageDetection(results: Bundle)
}

/**
 * Hands each callback of the delegate recognizer on to the app that asked for speech. A segmented session (dictation
 * that keeps listening through pauses, Android 13+) reports every phrase through onSegmentResults and ends with
 * onEndOfSegmentedSession instead of onResults, so those are passed on too: without them the caller lost everything
 * said before the last pause.
 *
 * When the delegate lacks the language before it has heard anything, [retryElsewhere] may hand the request to
 * another engine (it says whether it did); the caller then hears nothing of the error.
 */
internal class RecognitionRelay(
    private val sink: RecognitionSink,
    private val retryElsewhere: (() -> Boolean)? = null,
    private val onTerminal: (() -> Unit)? = null
) : RecognitionListener {
    /** Whether any words have reached the caller; after that an error is always passed on. */
    private var heard = false

    override fun onReadyForSpeech(params: Bundle?) = relay { sink.readyForSpeech(params ?: Bundle()) }
    override fun onBeginningOfSpeech() = relay { sink.beginningOfSpeech() }
    override fun onRmsChanged(rmsdB: Float) = relay { sink.rmsChanged(rmsdB) }
    override fun onBufferReceived(buffer: ByteArray?) = relay { buffer?.let { sink.bufferReceived(it) } }
    override fun onEndOfSpeech() = relay { sink.endOfSpeech() }
    override fun onError(error: Int) {
        val noLanguage = error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
        if (noLanguage && !heard && retryElsewhere?.invoke() == true) return
        relay { sink.error(error) }
        onTerminal?.invoke()
    }
    override fun onResults(results: Bundle?) {
        heard = true
        relay { sink.results(results ?: Bundle()) }
        onTerminal?.invoke()
    }
    override fun onPartialResults(partialResults: Bundle?) { heard = true; relay { partialResults?.let { sink.partialResults(it) } } }
    override fun onSegmentResults(segmentResults: Bundle) { heard = true; relay { sink.segmentResults(segmentResults) } }
    override fun onEndOfSegmentedSession() {
        relay { sink.endOfSegmentedSession() }
        onTerminal?.invoke()
    }
    override fun onLanguageDetection(results: Bundle) = relay { sink.languageDetection(results) }
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}

/**
 * The calling app's callback. The delegate only reports segments and languages on Android versions that have them,
 * where the callback has the matching methods; the version checks just say so.
 */
private class CallbackSink(private val callback: RecognitionService.Callback) : RecognitionSink {
    override fun readyForSpeech(params: Bundle) = callback.readyForSpeech(params)
    override fun beginningOfSpeech() = callback.beginningOfSpeech()
    override fun rmsChanged(rmsdB: Float) = callback.rmsChanged(rmsdB)
    override fun bufferReceived(buffer: ByteArray) = callback.bufferReceived(buffer)
    override fun endOfSpeech() = callback.endOfSpeech()
    override fun error(error: Int) = callback.error(error)
    override fun results(results: Bundle) = callback.results(results)
    override fun partialResults(partialResults: Bundle) = callback.partialResults(partialResults)

    override fun segmentResults(segmentResults: Bundle) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) callback.segmentResults(segmentResults)
    }

    override fun endOfSegmentedSession() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) callback.endOfSegmentedSession()
    }

    override fun languageDetection(results: Bundle) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) callback.languageDetection(results)
    }
}

/** Delivers one callback to the calling app. */
private inline fun relay(block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        // The client went away (RemoteException); nothing left to deliver to.
        Log.d(TAG, "Recognition callback dropped: ${e.message}")
    }
}

package com.pixel.intelligentsearch.feature.search

import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-scoped, in-memory-only Smart Clipboard cache & dismissal state (NG Designs).
 *
 * Survives [com.pixel.intelligentsearch.MainActivity] finish/reopen cycles so Android 12–18 does not
 * re-read `primaryClip` on every overlay open within the 3-minute TTL window, dismissed or
 * auto-dismissed clipboard offers stay dismissed, and self-copied color/math/text answers never
 * ping-pong back into suggestions. Never written to disk; Hilt creates a fresh instance per test.
 */
@Singleton
class ClipboardSuggestionCache @Inject constructor() {

    internal data class ClipboardSuggestion(
        val action: DirectAction,
        val dismissKey: String
    )

    internal data class CachedClipSnapshot(
        val timestamp: Long = Long.MIN_VALUE,
        val isImage: Boolean = false,
        val imageKey: String = "",
        val trimmedText: String = "",
        val truncated: Boolean = false,
        val remoteDevice: String? = null,
        val flightConfidence: Float = 0f,
        val addressConfidence: Float = 0f
    )

    internal data class State(
        val timestamp: Long = Long.MIN_VALUE,
        val seq: Long = -1L,
        val snapshot: CachedClipSnapshot? = null,
        val engine: String? = null,
        val customUrl: String? = null,
        val webEnabled: Boolean? = null,
        val suggestions: List<ClipboardSuggestion> = emptyList()
    )

    val mutex: Mutex = Mutex()
    val changeSeq: AtomicLong = AtomicLong(0L)

    @Volatile
    internal var state: State = State()

    @Volatile
    var dismissedClipKey: String? = null

    fun markChanged() {
        changeSeq.incrementAndGet()
    }

    fun clearAll() {
        state = State()
        dismissedClipKey = null
        changeSeq.incrementAndGet()
    }
}

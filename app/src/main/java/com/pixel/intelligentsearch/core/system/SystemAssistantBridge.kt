package com.pixel.intelligentsearch.core.system

import android.app.SearchManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared cached reflection + RoleManager / Settings.Secure bridge for Android's system assistant handoff,
 * eliminating duplicate reflection probes and redundant Binder IPCs across widget and Gemini handoff paths (NG Designs).
 */
internal object SystemAssistantBridge {
    private const val STATE_TTL_MS = 10_000L

    private class CachedLaunchAssist(val ownerClass: Class<*>, val method: Method?)

    internal data class AssistantRoleState(
        val holdsAssistantRole: Boolean,
        val noAssistantChosen: Boolean,
        val activeAssistantPackage: String? = null,
        val activeVoiceInteractionPackage: String? = null
    )

    private class CachedState(
        val appContextRef: WeakReference<Context>,
        val generation: Long,
        val state: AssistantRoleState,
        val timestampMs: Long
    )

    @Volatile
    private var cachedLaunchAssist: CachedLaunchAssist? = null

    @Volatile
    private var cachedState: CachedState? = null

    private val generation = AtomicLong(0L)

    fun invalidateCache() {
        generation.incrementAndGet()
        cachedState = null
    }

    /** SearchManager's hidden `launchAssist(Bundle)`, or null where Android doesn't offer it. */
    fun launchAssistMethod(searchManager: SearchManager?): Method? {
        if (searchManager == null) return null
        val cls = searchManager.javaClass
        cachedLaunchAssist?.let { if (it.ownerClass === cls) return it.method }
        val resolved = runCatching {
            cls.methods.find {
                it.name == "launchAssist" &&
                    it.parameterTypes.size == 1 &&
                    it.parameterTypes[0] == Bundle::class.java
            }
        }.getOrNull()
        cachedLaunchAssist = CachedLaunchAssist(cls, resolved)
        return resolved
    }

    fun assistantRoleState(context: Context, bypassCache: Boolean = false): AssistantRoleState {
        val appCtx = context.applicationContext ?: context
        val useCache = !isRobolectricTest && !bypassCache
        val gen = generation.get()
        val now = SystemClock.elapsedRealtime()
        if (useCache) {
            cachedState?.let { entry ->
                if (entry.appContextRef.get() === appCtx && entry.generation == gen && (now - entry.timestampMs) in 0..STATE_TTL_MS) {
                    return entry.state
                }
            }
        }
        val holds = holdsAssistantRole(context)
        val rawAssistant = readSecureSetting(context, "assistant")
        val rawVoiceInteraction = readSecureSetting(context, "voice_interaction_service")
        val none = !holds && isAssistantUnset(rawAssistant)
        val state = AssistantRoleState(
            holdsAssistantRole = holds,
            noAssistantChosen = none,
            activeAssistantPackage = parsePackage(rawAssistant),
            activeVoiceInteractionPackage = parsePackage(rawVoiceInteraction)
        )
        if (useCache && generation.get() == gen) {
            cachedState = CachedState(WeakReference(appCtx), gen, state, now)
        }
        return state
    }

    fun holdsAssistantRole(context: Context): Boolean = runCatching {
        context.getSystemService(RoleManager::class.java)
            ?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
    }.getOrDefault(false)

    /**
     * Whether the phone has no assistant (Settings -> Default apps -> Digital assistant app: None),
     * recorded by Android as an empty (or null on real devices when unset/disabled) "assistant" setting.
     */
    fun noAssistantChosen(context: Context): Boolean =
        isAssistantUnset(readSecureSetting(context, "assistant"))

    private fun isAssistantUnset(rawAssistant: String?): Boolean =
        if (isRobolectricTest) rawAssistant == "" else rawAssistant.isNullOrBlank()

    private fun readSecureSetting(context: Context, key: String): String? = runCatching {
        Settings.Secure.getString(context.contentResolver, key)
    }.getOrNull()

    private fun parsePackage(flattened: String?): String? =
        flattened?.takeIf { it.isNotBlank() }?.let { ComponentName.unflattenFromString(it)?.packageName }
}

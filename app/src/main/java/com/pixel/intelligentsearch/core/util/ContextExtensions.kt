package com.pixel.intelligentsearch.core.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

/** The [Activity] this context belongs to, unwrapping [ContextWrapper]s, or null for non-UI contexts. */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> {
        val base = baseContext
        if (base == null || base === this) null else base.findActivity()
    }
    else -> null
}

@Volatile
private var unlockedAppContext: Context? = null

/**
 * Where app files can be read right now: normal (credential-protected) storage once the user has unlocked
 * since boot, device-protected storage before that. Data that must never sit in device-protected storage
 * (secrets, private lists) should use the normal context and fail while locked instead.
 *
 * Once a user unlocks after boot on Android, credential-encrypted storage remains unlocked for the lifetime of
 * the process; latching by [Context.getApplicationContext] identity avoids repeated `UserManager.isUserUnlocked`
 * Binder IPCs on hot settings/search paths while still isolating separate test Application instances.
 */
fun Context.storageContext(): Context {
    if (isDeviceProtectedStorage) return this
    val app = applicationContext ?: this
    if (unlockedAppContext === app) return this
    val unlocked = getSystemService(android.os.UserManager::class.java)?.isUserUnlocked ?: true
    if (unlocked) {
        unlockedAppContext = app
        return this
    }
    return createDeviceProtectedStorageContext()
}

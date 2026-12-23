package com.pixel.intelligentsearch.core.data

import android.app.Activity
import com.pixel.intelligentsearch.core.profile.MultiProfileManager

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PrivateSpaceManager @Inject constructor(
    private val multiProfileManager: MultiProfileManager
) {

    /** Attempts to unlock Private Space and reports whether a system prompt was shown. */
    fun requestUnlockPrivateSpace(activity: Activity): MultiProfileManager.ProfileUnlockOutcome {
        val privateProfile = multiProfileManager.profilesState.value.firstOrNull { it.profileType == ProfileType.PRIVATE }
            ?: return MultiProfileManager.ProfileUnlockOutcome.UNAVAILABLE
        return multiProfileManager.requestUnlockProfile(privateProfile.userHandle)
    }
}

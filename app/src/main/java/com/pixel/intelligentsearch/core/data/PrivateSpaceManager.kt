package com.pixel.intelligentsearch.core.data

import android.app.Activity
import com.pixel.intelligentsearch.core.profile.MultiProfileManager

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PrivateSpaceManager @Inject constructor(
    private val multiProfileManager: MultiProfileManager
) {

    fun requestUnlockPrivateSpace(activity: Activity) {
        val privateProfile = multiProfileManager.profilesState.value.firstOrNull { it.profileType == ProfileType.PRIVATE }
        if (privateProfile != null) {
            multiProfileManager.requestUnlockProfile(privateProfile.userHandle)
        }
    }
}

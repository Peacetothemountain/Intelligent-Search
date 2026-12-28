package com.pixel.intelligentsearch.feature.settings

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.backup.BackupPasskey
import com.pixel.intelligentsearch.core.backup.PasskeyPrf
import com.pixel.intelligentsearch.core.backup.PasskeyPrfResult
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import com.pixel.intelligentsearch.screenshots.settle
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import javax.crypto.KeyGenerator

/**
 * UI safety tests for [PasskeyRow]: linking an existing synced passkey without creating a duplicate, and
 * confirming passkey removal with an explicit warning when weekly automatic backups rely on it.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class PasskeyRowTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private class FakePrf : PasskeyPrf {
        var created = 0
        var evaluated = 0
        var lastCredentialIds: List<String>? = null

        override suspend fun create(activity: Activity, userId: ByteArray, prfSalt: ByteArray): PasskeyPrfResult {
            created++
            return PasskeyPrfResult("cred-new", ByteArray(32) { 7 })
        }

        override suspend fun evaluate(activity: Activity, credentialIds: List<String>, prfSalt: ByteArray): PasskeyPrfResult {
            evaluated++
            lastCredentialIds = credentialIds
            return PasskeyPrfResult("cred-existing", ByteArray(32) { 9 })
        }
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val wrapKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var prf: FakePrf
    private lateinit var passkey: BackupPasskey

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
        context.getSharedPreferences("backup_passkey_state", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("auto_backup_state", Context.MODE_PRIVATE).edit().clear().commit()
        prf = FakePrf()
        passkey = BackupPasskey(context, { wrapKey }, prf)
    }

    private fun advance(steps: Int = 8) = repeat(steps) {
        Thread.sleep(40)
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(100)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        composeWindows().forEach { it.measureAndLayoutForTest() }
    }

    private fun composeWindows(): List<RootForTest> {
        val windows = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        val views = windows.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(windows) as List<*>
        return buildList {
            fun visit(view: View) {
                if (view is RootForTest) add(view)
                if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
            }
            views.filterIsInstance<View>().forEach(::visit)
        }
    }

    @Test
    fun useExistingLinksSyncedPasskeyWithoutCreatingNewOne() {
        var setUpState by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                PasskeyRow(
                    passkey = passkey,
                    passkeySetUp = setUpState,
                    supported = true,
                    onChanged = { setUpState = it }
                )
            }
        }
        compose.settle(steps = 3)

        compose.onNodeWithText("Create Passkey").assertExists()
        compose.onNodeWithText("Use Existing").assertExists()

        compose.onNodeWithText("Use Existing").performClick()
        advance()

        assertEquals(0, prf.created)
        assertEquals(1, prf.evaluated)
        assertEquals(emptyList<String>(), prf.lastCredentialIds)
        assertTrue(passkey.isSetUp)
        assertTrue(setUpState)
        compose.onNodeWithText("Passkey On").assertExists()
    }

    @Test
    fun removingPasskeyRequiresConfirmationAndCanBeCancelled() {
        // Seed passkey state on disk
        context.getSharedPreferences("backup_passkey_state", Context.MODE_PRIVATE).edit()
            .putString("credential_id", "cred-1")
            .putString("prf_salt", "AAAA")
            .putString("wrapped_key", "BBBB")
            .putString("wrapped_key_iv", "CCCC")
            .commit()

        var setUpState by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                PasskeyRow(
                    passkey = passkey,
                    passkeySetUp = setUpState,
                    supported = true,
                    onChanged = { setUpState = it }
                )
            }
        }
        compose.settle(steps = 3)

        compose.onNodeWithText("Remove").performClick()
        advance()

        // Confirmation dialog appears; passkey has NOT been removed yet.
        compose.onNodeWithText("Remove Passkey from This Phone?").assertExists()
        compose.onNodeWithText("Remove Passkey").assertExists()
        assertTrue(passkey.isSetUp)
        assertTrue(setUpState)

        // Cancelling keeps passkey intact.
        compose.onNodeWithText("Cancel").performClick()
        advance()
        compose.onNodeWithText("Remove Passkey from This Phone?").assertDoesNotExist()
        assertTrue(passkey.isSetUp)
        assertTrue(setUpState)

        // Confirming removes passkey.
        compose.onNodeWithText("Remove").performClick()
        advance()
        compose.onNodeWithText("Remove Passkey").performClick()
        advance()
        assertFalse(passkey.isSetUp)
        assertFalse(setUpState)
    }

    @Test
    fun removingPasskeyWarnsAndDisablesPasskeyOnlyAutoBackupOnConfirm() {
        context.getSharedPreferences("backup_passkey_state", Context.MODE_PRIVATE).edit()
            .putString("credential_id", "cred-1")
            .putString("prf_salt", "AAAA")
            .putString("wrapped_key", "BBBB")
            .putString("wrapped_key_iv", "CCCC")
            .commit()
        // Passkey-only weekly automatic backup enabled (no wrapped passphrase key).
        val autoPrefs = context.getSharedPreferences("auto_backup_state", Context.MODE_PRIVATE)
        autoPrefs.edit()
            .putBoolean("enabled", true)
            .putString("folder_uri", "content://com.android.externalstorage.documents/tree/primary%3ABackups")
            .commit()

        var setUpState by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                PasskeyRow(
                    passkey = passkey,
                    passkeySetUp = setUpState,
                    supported = true,
                    onChanged = { setUpState = it }
                )
            }
        }
        compose.settle(steps = 3)

        compose.onNodeWithText("Remove").performClick()
        advance()

        compose.onNodeWithText("Remove Passkey from This Phone?").assertExists()
        compose.onNodeWithText("Weekly automatic backups currently rely on this passkey", substring = true).assertExists()
        compose.onNodeWithText("Remove and Turn Off").assertExists()
        // AutoBackup is still enabled before confirmation.
        assertTrue(autoPrefs.getBoolean("enabled", false))

        compose.onNodeWithText("Remove and Turn Off").performClick()
        advance()

        assertFalse(passkey.isSetUp)
        assertFalse(setUpState)
        assertFalse(autoPrefs.getBoolean("enabled", false))
    }
}

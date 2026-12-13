package com.pixel.intelligentsearch.core.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.ai.AiProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Verifies [AiKeyVault.keyState], unrecoverable Keystore key recovery in [AiKeyVault.save],
 * [AiKeyVault.clearAllAndResetKey], and [AiKeyVault.clearUnreadable].
 */
@RunWith(RobolectricTestRunner::class)
class AiKeyVaultTest {

    private class FakeKeys : AiKeyVault.Keys {
        var key: SecretKey? = null
        var brokenUntilDeleted: Boolean = false
        var alwaysFail: Boolean = false
        var failExisting: Boolean = false
        var getOrCreateCalls: Int = 0
        var deleteCalls: Int = 0

        fun generateFreshKey(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun getOrCreate(): SecretKey {
            getOrCreateCalls++
            if (alwaysFail || brokenUntilDeleted) {
                throw UnrecoverableKeyException("Simulated invalidated Keystore alias")
            }
            return key ?: generateFreshKey().also { key = it }
        }

        override fun existing(): SecretKey? {
            if (alwaysFail || brokenUntilDeleted || failExisting) {
                throw UnrecoverableKeyException("Simulated unreadable Keystore alias")
            }
            return key
        }

        override fun delete() {
            deleteCalls++
            key = null
            brokenUntilDeleted = false
            failExisting = false
        }
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences(AiKeyVault.PREFS_FILE, Context.MODE_PRIVATE)
    private lateinit var keys: FakeKeys
    private lateinit var vault: AiKeyVault

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
        keys = FakeKeys()
        vault = AiKeyVault(context, keys)
    }

    @Test
    fun keyStateReportsAbsentValidAndUnreadableAcrossFailureModes() {
        assertEquals(AiKeyVault.KeyState.ABSENT, vault.keyState(AiProvider.ANTHROPIC))
        assertEquals(AiKeyVault.KeyState.ABSENT, vault.keyState(AiProvider.OPENAI))

        val apiKey = "sk-ant-api03-SECRET-0123456789abcdef"
        assertTrue(vault.save(AiProvider.ANTHROPIC, apiKey))
        assertEquals(AiKeyVault.KeyState.VALID, vault.keyState(AiProvider.ANTHROPIC))
        assertEquals(AiKeyVault.KeyState.ABSENT, vault.keyState(AiProvider.OPENAI))

        // Missing Keystore key -> UNREADABLE while ciphertext is still present.
        val originalKey = keys.key
        keys.key = null
        assertTrue(vault.has(AiProvider.ANTHROPIC))
        assertEquals(AiKeyVault.KeyState.UNREADABLE, vault.keyState(AiProvider.ANTHROPIC))
        assertNull(vault.get(AiProvider.ANTHROPIC))

        // Different Keystore key -> AEAD decryption fails -> UNREADABLE.
        keys.key = keys.generateFreshKey()
        assertEquals(AiKeyVault.KeyState.UNREADABLE, vault.keyState(AiProvider.ANTHROPIC))

        // Keystore throws UnrecoverableKeyException -> UNREADABLE.
        keys.key = originalKey
        keys.failExisting = true
        assertEquals(AiKeyVault.KeyState.UNREADABLE, vault.keyState(AiProvider.ANTHROPIC))

        // Restore working key -> VALID again.
        keys.failExisting = false
        assertEquals(AiKeyVault.KeyState.VALID, vault.keyState(AiProvider.ANTHROPIC))

        // Corrupt preferences (missing IV while ciphertext remains) -> UNREADABLE.
        prefs.edit().remove("ai_key_${AiProvider.ANTHROPIC.id}_iv").commit()
        assertTrue(vault.has(AiProvider.ANTHROPIC))
        assertEquals(AiKeyVault.KeyState.UNREADABLE, vault.keyState(AiProvider.ANTHROPIC))
    }

    @Test
    fun saveRecoversOnceFromUnrecoverableKeystoreAliasEvenWhenAnotherProviderBitIsSet() {
        assertTrue(vault.save(AiProvider.OPENAI, "sk-openai-old-0123456789abcdef"))
        assertTrue(vault.save(AiProvider.ANTHROPIC, "sk-ant-old-0123456789abcdef"))

        // Simulate the shared Keystore alias becoming permanently invalidated while both providers still have cipher bits.
        keys.brokenUntilDeleted = true
        assertEquals(AiKeyVault.KeyState.UNREADABLE, vault.keyState(AiProvider.OPENAI))
        assertEquals(AiKeyVault.KeyState.UNREADABLE, vault.keyState(AiProvider.ANTHROPIC))

        val deletesBefore = keys.deleteCalls
        val replacement = "sk-ant-new-9876543210fedcba"
        assertTrue("save must reset broken alias and succeed", vault.save(AiProvider.ANTHROPIC, replacement))
        assertEquals(1, keys.deleteCalls - deletesBefore)
        assertEquals(AiKeyVault.KeyState.VALID, vault.keyState(AiProvider.ANTHROPIC))
        assertEquals(replacement, vault.get(AiProvider.ANTHROPIC))
        assertEquals(
            "orphaned unreadable entry on other provider must be cleared on reset",
            AiKeyVault.KeyState.ABSENT,
            vault.keyState(AiProvider.OPENAI)
        )
    }

    @Test
    fun saveDoesNotLoopWhenKeystoreIsPermanentlyBroken() {
        prefs.edit().putString("ai_key_${AiProvider.ANTHROPIC.id}_cipher", "stale_cipher").commit()
        keys.alwaysFail = true

        assertFalse(vault.save(AiProvider.ANTHROPIC, "sk-ant-new-9876543210fedcba"))
        assertEquals("must attempt initial save + at most one recovery save", 2, keys.getOrCreateCalls)
    }

    @Test
    fun clearUnreadablePreservesOtherValidProviderAndResetsAliasWhenNoneAreValid() {
        val openAiKey = "sk-openai-valid-0123456789abcdef"
        assertTrue(vault.save(AiProvider.OPENAI, openAiKey))
        // Seed an unreadable entry for Anthropic without breaking the shared Keystore key.
        prefs.edit().putString("ai_key_${AiProvider.ANTHROPIC.id}_cipher", "corrupt_cipher").commit()
        assertEquals(AiKeyVault.KeyState.UNREADABLE, vault.keyState(AiProvider.ANTHROPIC))
        assertEquals(AiKeyVault.KeyState.VALID, vault.keyState(AiProvider.OPENAI))

        val deletesBefore = keys.deleteCalls
        assertTrue(vault.clearUnreadable(AiProvider.ANTHROPIC))
        assertEquals(AiKeyVault.KeyState.ABSENT, vault.keyState(AiProvider.ANTHROPIC))
        assertEquals(AiKeyVault.KeyState.VALID, vault.keyState(AiProvider.OPENAI))
        assertEquals(openAiKey, vault.get(AiProvider.OPENAI))
        assertEquals(0, keys.deleteCalls - deletesBefore)

        // Now break the shared Keystore alias so no provider is readable.
        keys.brokenUntilDeleted = true
        assertEquals(AiKeyVault.KeyState.UNREADABLE, vault.keyState(AiProvider.OPENAI))
        assertTrue(vault.clearUnreadable(AiProvider.OPENAI))
        assertEquals(1, keys.deleteCalls - deletesBefore)
        assertEquals(AiKeyVault.KeyState.ABSENT, vault.keyState(AiProvider.OPENAI))
        assertNull(keys.existing())
    }

    @Test
    fun clearAllAndResetKeyRemovesEveryProviderAndDeletesKeystoreKey() {
        assertTrue(vault.save(AiProvider.ANTHROPIC, "sk-ant-0123456789abcdef"))
        assertTrue(vault.save(AiProvider.OPENAI, "sk-openai-0123456789abcdef"))

        assertTrue(vault.clearAllAndResetKey())
        for (provider in AiProvider.entries) {
            assertFalse(vault.has(provider))
            assertEquals(AiKeyVault.KeyState.ABSENT, vault.keyState(provider))
        }
        assertNull(keys.existing())
    }
}

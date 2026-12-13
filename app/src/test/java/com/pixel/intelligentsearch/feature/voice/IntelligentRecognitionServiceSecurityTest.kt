package com.pixel.intelligentsearch.feature.voice

import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.feature.settings.SettingsActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSpeechRecognizer
import org.xmlpull.v1.XmlPullParser
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
class IntelligentRecognitionServiceSecurityTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var service: IntelligentRecognitionService

    @Before
    fun setUp() {
        SettingsManager.storedPrefs(context).edit().clear().commit()
        ShadowSpeechRecognizer.reset()
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        service = Robolectric.buildService(IntelligentRecognitionService::class.java).create().get()
    }

    @After
    fun tearDown() {
        service.onDestroy()
        ShadowSpeechRecognizer.reset()
    }

    private fun createCallback(
        uid: Int,
        packageName: String,
        errors: MutableList<Int>
    ): RecognitionService.Callback {
        val listenerInterface = Class.forName("android.speech.IRecognitionListener")
        val token = Binder()
        var proxyRef: Any? = null
        val proxy = Proxy.newProxyInstance(
            listenerInterface.classLoader,
            arrayOf(listenerInterface)
        ) { _, method, args ->
            when (method.name) {
                "asBinder" -> token
                "onError" -> {
                    errors += args?.get(0) as Int
                    null
                }
                "equals" -> args?.get(0) === proxyRef
                "hashCode" -> System.identityHashCode(token)
                "toString" -> "FakeIRecognitionListener($uid)"
                else -> null
            }
        }
        proxyRef = proxy
        val attribution = AttributionSource.Builder(uid).setPackageName(packageName).build()
        val ctor = RecognitionService.Callback::class.java.getDeclaredConstructor(
            RecognitionService::class.java,
            listenerInterface,
            AttributionSource::class.java
        )
        ctor.isAccessible = true
        return ctor.newInstance(service, proxy, attribution)
    }

    private fun shadowRecognizer(recognizer: SpeechRecognizer): ShadowSpeechRecognizer =
        Shadow.extract(recognizer)

    @Test
    fun secondCallerCannotStopOrCancelActiveRecognitionSession() {
        val ownerErrors = mutableListOf<Int>()
        val otherErrors = mutableListOf<Int>()
        val owner = createCallback(10_100, "com.example.owner", ownerErrors)
        val other = createCallback(10_200, "com.example.other", otherErrors)

        service.dispatchStartListeningForTest(Intent(), owner)
        val activeDelegate = requireNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        assertFalse(shadowRecognizer(activeDelegate).isDestroyed)
        assertFalse(service.isStoppedForTest)

        // Another caller's stopListening and cancel must be ignored while owner holds the session.
        service.dispatchStopListeningForTest(other)
        assertFalse(service.isStoppedForTest)
        assertFalse(shadowRecognizer(activeDelegate).isDestroyed)

        service.dispatchCancelForTest(other)
        assertFalse(shadowRecognizer(activeDelegate).isDestroyed)
        assertTrue(ownerErrors.isEmpty())

        // The active owner can stop and cancel its own session.
        service.dispatchStopListeningForTest(owner)
        assertTrue(service.isStoppedForTest)
        service.dispatchCancelForTest(owner)
        assertTrue(shadowRecognizer(activeDelegate).isDestroyed)
    }

    @Test
    fun foreignUidStartListeningFailsWithBusyWithoutPreemptingActiveCaller() {
        val ownerErrors = mutableListOf<Int>()
        val foreignErrors = mutableListOf<Int>()
        val owner = createCallback(10_100, "com.example.owner", ownerErrors)
        val foreign = createCallback(10_200, "com.example.foreign", foreignErrors)

        service.dispatchStartListeningForTest(Intent(), owner)
        val activeDelegate = requireNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

        service.dispatchStartListeningForTest(Intent(), foreign)

        assertEquals(listOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY), foreignErrors)
        assertTrue(ownerErrors.isEmpty())
        assertFalse(shadowRecognizer(activeDelegate).isDestroyed)
        assertSame(activeDelegate, ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    }

    @Test
    fun sameUidStartListeningCanStillPreemptItsOwnSession() {
        val firstErrors = mutableListOf<Int>()
        val secondErrors = mutableListOf<Int>()
        val first = createCallback(10_100, "com.example.owner", firstErrors)
        val second = createCallback(10_100, "com.example.owner", secondErrors)

        service.dispatchStartListeningForTest(Intent(), first)
        val firstDelegate = requireNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

        service.dispatchStartListeningForTest(Intent(), second)
        val secondDelegate = requireNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

        assertEquals(listOf(SpeechRecognizer.ERROR_CLIENT), firstErrors)
        assertTrue(secondErrors.isEmpty())
        assertTrue(shadowRecognizer(firstDelegate).isDestroyed)
        assertNotSame(firstDelegate, secondDelegate)
    }

    @Test
    fun triggerModelDownloadIsBlockedWhileTorIsActive() {
        SettingsManager.storedPrefs(context).edit()
            .putString(SettingsManager.SEARCH_ENGINE.name, "Tor Browser")
            .commit()

        service.onTriggerModelDownload(Intent())

        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    }

    @Test
    fun triggerModelDownloadCreatesDelegateWhenTorIsNotActive() {
        SettingsManager.storedPrefs(context).edit()
            .putString(SettingsManager.SEARCH_ENGINE.name, "Google")
            .commit()

        service.onTriggerModelDownload(Intent())

        assertNotNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    }

    @Test
    fun attributedContextFailsClosedWhenAttributionCreationThrows() {
        service.contextCreator = { throw SecurityException("simulated attribution error") }

        val caller = AttributionSource.Builder(10_100).setPackageName("com.example.caller").build()
        assertNull(service.attributedContext(caller))
        assertSame(service, service.attributedContext(null))

        val errors = mutableListOf<Int>()
        val callback = createCallback(10_100, "com.example.caller", errors)
        service.dispatchStartListeningForTest(Intent(), callback)

        assertEquals(listOf(SpeechRecognizer.ERROR_CLIENT), errors)
        assertNull(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
    }

    @Test
    fun manifestDeclaresRecognitionServiceMetaDataPointingToSettings() {
        val info = context.packageManager.getServiceInfo(
            ComponentName(context, IntelligentRecognitionService::class.java),
            PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA.toLong())
        )
        assertEquals(R.xml.recognition_service, info.metaData?.getInt(RecognitionService.SERVICE_META_DATA))

        val parser = context.resources.getXml(R.xml.recognition_service)
        while (parser.eventType != XmlPullParser.START_TAG) parser.next()
        assertEquals("recognition-service", parser.name)
        assertEquals(
            SettingsActivity::class.java.name,
            parser.getAttributeValue("http://schemas.android.com/apk/res/android", "settingsActivity")
        )
    }
}

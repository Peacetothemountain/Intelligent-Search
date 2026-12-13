package com.pixel.intelligentsearch.feature.search.today

import android.app.Application
import android.app.KeyguardManager
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.os.BadParcelableException
import android.os.Binder
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import android.os.Process
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.feature.search.SearchActivity
import com.pixel.intelligentsearch.installActivityFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowBinder
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class DiscoverOverlayServiceSecurityTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var service: DiscoverOverlayService

    @Before
    fun setUp() {
        service = Robolectric.setupService(DiscoverOverlayService::class.java)
    }

    @After
    fun tearDown() {
        service.onDestroy()
        ShadowBinder.reset()
    }

    private fun setDefaultHomeLauncher(packageName: String, uid: Int) {
        installActivityFor(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            ComponentName(packageName, "$packageName.Home")
        )
        shadowOf(app.packageManager).setPackagesForUid(uid, packageName)
    }

    private fun transactSimple(code: Int, writeArgs: (Parcel) -> Unit = {}): Boolean {
        val binder = service.onBind(Intent(DiscoverOverlayService.ACTION_WINDOW_OVERLAY))
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DiscoverOverlayService.INTERFACE_OVERLAY)
            writeArgs(data)
            data.setDataPosition(0)
            binder.transact(code, data, reply, 0)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun attachAs(uid: Int): Boolean {
        ShadowBinder.setCallingUid(uid)
        val lp = WindowManager.LayoutParams().apply { token = Binder() }
        val ok = transactSimple(DiscoverOverlayService.TX_WINDOW_ATTACHED) { data ->
            data.writeInt(1)
            lp.writeToParcel(data, 0)
            data.writeStrongBinder(Binder())
            data.writeInt(0)
        }
        ShadowLooper.idleMainLooper()
        return ok
    }

    @Test
    fun authorizesOwnUidAndDefaultHomeLauncherOnly() {
        setDefaultHomeLauncher(LAUNCHER_PKG, LAUNCHER_UID)
        shadowOf(app.packageManager).setPackagesForUid(FOREIGN_UID, FOREIGN_PKG)

        assertTrue(service.isAuthorizedCallerUid(Process.myUid()))
        assertTrue(service.isAuthorizedCallerUid(LAUNCHER_UID))
        assertFalse(service.isAuthorizedCallerUid(FOREIGN_UID))
        assertFalse(service.isAuthorizedCallerUid(UNKNOWN_UID))
        assertFalse(service.isAuthorizedCallerUid(-1))
    }

    @Test
    fun rejectsResolverAndroidPackageAsDefaultHome() {
        setDefaultHomeLauncher("android", 1000)
        assertFalse(service.isAuthorizedCallerUid(1000))
    }

    @Test
    fun rejectsTransactionsFromUnauthorizedUid() {
        setDefaultHomeLauncher(LAUNCHER_PKG, LAUNCHER_UID)
        shadowOf(app.packageManager).setPackagesForUid(FOREIGN_UID, FOREIGN_PKG)
        ShadowBinder.setCallingUid(FOREIGN_UID)

        val lp = WindowManager.LayoutParams().apply { token = Binder() }
        assertFalse(
            transactSimple(DiscoverOverlayService.TX_WINDOW_ATTACHED) { data ->
                data.writeInt(1)
                lp.writeToParcel(data, 0)
                data.writeStrongBinder(Binder())
                data.writeInt(0)
            }
        )
        assertFalse(
            transactSimple(DiscoverOverlayService.TX_WINDOW_ATTACHED_2) { data ->
                val bundle = Bundle().apply {
                    putParcelable(DiscoverOverlayService.BUNDLE_LAYOUT_PARAMS, lp)
                }
                data.writeInt(1)
                bundle.writeToParcel(data, 0)
                data.writeStrongBinder(Binder())
            }
        )
        assertFalse(transactSimple(DiscoverOverlayService.TX_START_SCROLL))
        assertFalse(transactSimple(DiscoverOverlayService.TX_ON_SCROLL) { it.writeFloat(0.5f) })
        assertFalse(transactSimple(DiscoverOverlayService.TX_END_SCROLL))
        assertFalse(transactSimple(DiscoverOverlayService.TX_OPEN_OVERLAY) { it.writeInt(0) })
        assertFalse(transactSimple(DiscoverOverlayService.TX_CLOSE_OVERLAY) { it.writeInt(0) })
        assertFalse(transactSimple(DiscoverOverlayService.TX_ON_PAUSE))
        assertFalse(transactSimple(DiscoverOverlayService.TX_ON_RESUME))
        assertFalse(transactSimple(DiscoverOverlayService.TX_SET_ACTIVITY_STATE) { it.writeInt(2) })
        assertFalse(transactSimple(DiscoverOverlayService.TX_WINDOW_DETACHED) { it.writeInt(0) })
        assertFalse(
            transactSimple(DiscoverOverlayService.TX_START_SEARCH) { data ->
                data.writeByteArray(ByteArray(0))
                data.writeInt(0)
            }
        )

        ShadowLooper.idleMainLooper()
        assertFalse(service.hasAttachedSessionForTest())
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun activeSessionIsScopedToItsOwningUid() {
        setDefaultHomeLauncher(LAUNCHER_PKG, LAUNCHER_UID)
        assertTrue(attachAs(LAUNCHER_UID))
        assertTrue(service.hasAttachedSessionForTest())
        assertEquals(LAUNCHER_UID, service.activeSessionOwnerUidForTest())

        // Even another authorized UID (Process.myUid()) must not detach, control, or hijack the launcher's session.
        val otherAuthorizedUid = Process.myUid()
        assertTrue(otherAuthorizedUid != LAUNCHER_UID)
        ShadowBinder.setCallingUid(otherAuthorizedUid)

        assertFalse(transactSimple(DiscoverOverlayService.TX_WINDOW_DETACHED) { it.writeInt(0) })
        assertFalse(transactSimple(DiscoverOverlayService.TX_START_SCROLL))
        assertFalse(transactSimple(DiscoverOverlayService.TX_ON_SCROLL) { it.writeFloat(0.4f) })
        assertFalse(transactSimple(DiscoverOverlayService.TX_END_SCROLL))
        assertFalse(transactSimple(DiscoverOverlayService.TX_OPEN_OVERLAY) { it.writeInt(0) })
        assertFalse(transactSimple(DiscoverOverlayService.TX_CLOSE_OVERLAY) { it.writeInt(0) })
        assertFalse(transactSimple(DiscoverOverlayService.TX_ON_PAUSE))
        assertFalse(transactSimple(DiscoverOverlayService.TX_ON_RESUME))
        assertFalse(transactSimple(DiscoverOverlayService.TX_SET_ACTIVITY_STATE) { it.writeInt(0) })
        assertFalse(
            transactSimple(DiscoverOverlayService.TX_START_SEARCH) { data ->
                data.writeByteArray(ByteArray(0))
                data.writeInt(0)
            }
        )
        assertFalse(attachAs(otherAuthorizedUid))

        ShadowLooper.idleMainLooper()
        assertTrue(service.hasAttachedSessionForTest())
        assertEquals(LAUNCHER_UID, service.activeSessionOwnerUidForTest())
        assertNull(shadowOf(app).nextStartedActivity)

        // The owning launcher UID can detach cleanly.
        ShadowBinder.setCallingUid(LAUNCHER_UID)
        assertTrue(transactSimple(DiscoverOverlayService.TX_WINDOW_DETACHED) { it.writeInt(0) })
        ShadowLooper.idleMainLooper()
        assertFalse(service.hasAttachedSessionForTest())
    }

    @Test
    fun malformedBundleInWindowAttached2DoesNotThrowUncaughtBadParcelableException() {
        setDefaultHomeLauncher(LAUNCHER_PKG, LAUNCHER_UID)
        ShadowBinder.setCallingUid(LAUNCHER_UID)

        // Wrong-type / throwing Parcelable under layout_params must never crash binder or main looper.
        ThrowingParcelable.instantiations = 0
        val poisoned = Bundle().apply {
            putParcelable(DiscoverOverlayService.BUNDLE_LAYOUT_PARAMS, ThrowingParcelable())
        }
        transactSimple(DiscoverOverlayService.TX_WINDOW_ATTACHED_2) { data ->
            data.writeInt(1)
            poisoned.writeToParcel(data, 0)
            data.writeStrongBinder(Binder())
        }
        assertEquals(0, ThrowingParcelable.instantiations)

        // Corrupt Bundle magic fails cleanly inside runCatching on the binder thread.
        assertFalse(
            transactSimple(DiscoverOverlayService.TX_WINDOW_ATTACHED_2) { data ->
                data.writeInt(1)
                writeCorruptMagicBundle(data)
                data.writeStrongBinder(Binder())
            }
        )

        // Valid Bundle header with invalid entry type tag fails during unparcel on the binder thread.
        assertFalse(
            transactSimple(DiscoverOverlayService.TX_WINDOW_ATTACHED_2) { data ->
                data.writeInt(1)
                writeBundleWithInvalidValueTag(data, DiscoverOverlayService.BUNDLE_LAYOUT_PARAMS)
                data.writeStrongBinder(Binder())
            }
        )
        ShadowLooper.idleMainLooper()
        assertFalse(service.hasAttachedSessionForTest())
    }

    @Test
    fun malformedBundleInStartSearchDoesNotThrowAndDoesNotLaunchSearch() {
        setDefaultHomeLauncher(LAUNCHER_PKG, LAUNCHER_UID)
        ShadowBinder.setCallingUid(LAUNCHER_UID)

        val binder = service.onBind(Intent(DiscoverOverlayService.ACTION_WINDOW_OVERLAY))

        for (writer in listOf<(Parcel) -> Unit>(
            { writeCorruptMagicBundle(it) },
            { writeBundleWithInvalidValueTag(it, SearchManager.QUERY) }
        )) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(DiscoverOverlayService.INTERFACE_OVERLAY)
                data.writeByteArray(ByteArray(0))
                data.writeInt(1)
                writer(data)
                data.setDataPosition(0)
                assertTrue(binder.transact(DiscoverOverlayService.TX_START_SEARCH, data, reply, 0))
                reply.setDataPosition(0)
                reply.readException()
                assertEquals(0, reply.readInt())
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        ShadowLooper.idleMainLooper()
        assertNull(shadowOf(app).nextStartedActivity)

        // An unrelated untrusted Parcelable in extras is never instantiated when extracting only the query string.
        ThrowingParcelable.instantiations = 0
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DiscoverOverlayService.INTERFACE_OVERLAY)
            data.writeByteArray(ByteArray(0))
            val extras = Bundle().apply {
                putString(SearchManager.QUERY, "safe query")
                putParcelable("untrusted_extra", ThrowingParcelable())
            }
            data.writeInt(1)
            extras.writeToParcel(data, 0)
            data.setDataPosition(0)
            assertTrue(binder.transact(DiscoverOverlayService.TX_START_SEARCH, data, reply, 0))
            reply.setDataPosition(0)
            reply.readException()
            assertEquals(1, reply.readInt())
        } finally {
            data.recycle()
            reply.recycle()
        }
        assertEquals(0, ThrowingParcelable.instantiations)
        ShadowLooper.idleMainLooper()
        val launched = requireNotNull(shadowOf(app).nextStartedActivity)
        assertEquals("safe query", launched.getStringExtra(SearchManager.QUERY))
    }

    @Test
    fun startSearchIsRejectedWhileKeyguardIsLockedAndAllowedWhenUnlocked() {
        setDefaultHomeLauncher(LAUNCHER_PKG, LAUNCHER_UID)
        ShadowBinder.setCallingUid(LAUNCHER_UID)
        val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)

        val binder = service.onBind(Intent(DiscoverOverlayService.ACTION_WINDOW_OVERLAY))
        val lockedData = Parcel.obtain()
        val lockedReply = Parcel.obtain()
        try {
            lockedData.writeInterfaceToken(DiscoverOverlayService.INTERFACE_OVERLAY)
            lockedData.writeByteArray(ByteArray(0))
            val extras = Bundle().apply { putString(SearchManager.QUERY, "secret") }
            lockedData.writeInt(1)
            extras.writeToParcel(lockedData, 0)
            lockedData.setDataPosition(0)
            assertTrue(binder.transact(DiscoverOverlayService.TX_START_SEARCH, lockedData, lockedReply, 0))
            lockedReply.setDataPosition(0)
            lockedReply.readException()
            assertEquals(0, lockedReply.readInt())
        } finally {
            lockedData.recycle()
            lockedReply.recycle()
        }
        ShadowLooper.idleMainLooper()
        assertNull(shadowOf(app).nextStartedActivity)

        keyguard.setKeyguardLocked(false)
        val unlockedData = Parcel.obtain()
        val unlockedReply = Parcel.obtain()
        try {
            unlockedData.writeInterfaceToken(DiscoverOverlayService.INTERFACE_OVERLAY)
            unlockedData.writeByteArray(ByteArray(0))
            val extras = Bundle().apply { putString(SearchManager.QUERY, "weather") }
            unlockedData.writeInt(1)
            extras.writeToParcel(unlockedData, 0)
            unlockedData.setDataPosition(0)
            assertTrue(binder.transact(DiscoverOverlayService.TX_START_SEARCH, unlockedData, unlockedReply, 0))
            unlockedReply.setDataPosition(0)
            unlockedReply.readException()
            assertEquals(1, unlockedReply.readInt())
        } finally {
            unlockedData.recycle()
            unlockedReply.recycle()
        }
        ShadowLooper.idleMainLooper()
        val launched = requireNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(SearchActivity::class.java.name, launched.component?.className)
        assertEquals("weather", launched.getStringExtra(SearchManager.QUERY))
    }

    private fun writeCorruptMagicBundle(dest: Parcel) {
        dest.writeInt(16)
        dest.writeInt(0xDEADBEEF.toInt())
        dest.writeInt(0)
        dest.writeInt(0)
        dest.writeInt(0)
        dest.writeInt(0)
    }

    private fun writeBundleWithInvalidValueTag(dest: Parcel, key: String) {
        val body = Parcel.obtain()
        try {
            body.writeInt(1)
            body.writeString(key)
            body.writeInt(999) // Invalid Parcel value type tag
            dest.writeInt(body.dataSize())
            dest.writeInt(BUNDLE_MAGIC)
            dest.appendFrom(body, 0, body.dataSize())
        } finally {
            body.recycle()
        }
    }

    private class ThrowingParcelable : Parcelable {
        override fun describeContents(): Int = 0
        override fun writeToParcel(dest: Parcel, flags: Int) {
            dest.writeInt(1)
        }

        companion object {
            var instantiations = 0

            @Suppress("unused")
            @JvmField
            val CREATOR: Parcelable.Creator<ThrowingParcelable> = object : Parcelable.Creator<ThrowingParcelable> {
                override fun createFromParcel(source: Parcel): ThrowingParcelable {
                    instantiations++
                    throw BadParcelableException("Simulated untrusted parcelable")
                }

                override fun newArray(size: Int): Array<ThrowingParcelable?> = arrayOfNulls(size)
            }
        }
    }

    private companion object {
        const val LAUNCHER_PKG = "com.example.launcher"
        const val LAUNCHER_UID = 10_201
        const val FOREIGN_PKG = "com.example.untrusted"
        const val FOREIGN_UID = 10_202
        const val UNKNOWN_UID = 10_299
        const val BUNDLE_MAGIC = 0x4C444E42
    }
}

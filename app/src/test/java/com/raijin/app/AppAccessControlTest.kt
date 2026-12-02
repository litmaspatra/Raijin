package com.raijin.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.raijin.app.prefs.UserPreferencesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppAccessControlTest {

    @org.junit.Before
    fun clearPrefs() {
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("raijin_user_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun freshStore(): UserPreferencesStore =
        UserPreferencesStore(ApplicationProvider.getApplicationContext())

    @Test
    fun blockedAppsDefaultToEmpty() {
        assertTrue(freshStore().blockedApps.isEmpty())
        assertFalse(freshStore().isAppBlocked("com.whatsapp"))
    }

    @Test
    fun blockingAnAppPersistsAcrossStoreInstances() {
        val store = freshStore()
        store.blockedApps = setOf("com.whatsapp", "com.instagram.android")
        assertTrue(store.isAppBlocked("com.whatsapp"))
        assertTrue(store.isAppBlocked("com.instagram.android"))
        assertFalse(store.isAppBlocked("com.slack"))
        // A new store instance (e.g. the service's) sees the same block list.
        assertEquals(setOf("com.whatsapp", "com.instagram.android"), freshStore().blockedApps)
    }

    @Test
    fun unblockingRestoresAccess() {
        val store = freshStore()
        store.blockedApps = setOf("com.whatsapp")
        store.blockedApps = store.blockedApps - "com.whatsapp"
        assertFalse(freshStore().isAppBlocked("com.whatsapp"))
    }
}

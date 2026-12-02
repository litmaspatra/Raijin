package com.raijin.app

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raijin.app.cloud.KeystoreSecretStore
import com.raijin.app.memory.MemoryFactEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeystoreAndDatabaseInstrumentedTest {

    @Test
    fun keystoreRoundTripEncryptsAndDecrypts() {
        val store = KeystoreSecretStore(keyAlias = "raijin_test_key_v1")
        val cipher = store.encrypt("sk-test-12345")
        assertNotNull(cipher)
        assertEquals("sk-test-12345", store.decrypt(cipher))
        assertNull(store.encrypt("   "))
    }

    @Test
    fun roomInMemoryDatabaseInsertsAndReadsFacts() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(context, RaijinDatabase::class.java).build()
        try {
            db.memoryDao().insert(MemoryFactEntity(kind = "FACT", text = "Bike number RJ26"))
            val all = db.memoryDao().getAll()
            assertEquals(1, all.size)
            assertEquals("Bike number RJ26", all.first().text)
        } finally {
            db.close()
        }
    }
}

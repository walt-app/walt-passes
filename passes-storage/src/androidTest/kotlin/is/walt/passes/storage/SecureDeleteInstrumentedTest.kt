package `is`.walt.passes.storage

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.storage.internal.SqlCipherDatabaseFactory
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * SECURITY.md says deleted content is overwritten in the database file. The kernel sets no
 * pragma for it: SQLCipher turns `secure_delete` on for every keyed connection.
 */
@RunWith(AndroidJUnit4::class)
class SecureDeleteInstrumentedTest {

    @Before
    fun resetDatabase() {
        deleteDatabaseFiles()
    }

    @After
    fun cleanupDatabase() {
        deleteDatabaseFiles()
    }

    @Test
    fun keyedConnectionHasSecureDeleteOn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val opened = SqlCipherDatabaseFactory.openOrCreate(context, DatabaseKey(ByteArray(32) { it.toByte() }))
        check(opened is StorageResult.Success) { "Open failed: $opened" }
        val (db, keyHandle) = opened.value
        try {
            val secureDelete = db.rawQuery("PRAGMA secure_delete", arrayOf<String>()).use { c ->
                check(c.moveToNext()) { "PRAGMA secure_delete returned no row" }
                c.getInt(0)
            }
            assertThat(secureDelete).isEqualTo(1)
        } finally {
            db.close()
            keyHandle.close()
        }
    }

    private fun deleteDatabaseFiles() {
        val db = InstrumentationRegistry.getInstrumentation().targetContext.getDatabasePath(Schema.DATABASE_NAME)
        listOf("", "-journal", "-wal", "-shm").forEach { File(db.absolutePath + it).delete() }
    }
}

package `is`.walt.passes.storage

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.storage.internal.WrappedKeyEnvelope
import `is`.walt.passes.storage.internal.WrappedKeyStorage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.SecretKey

/**
 * [AndroidKeystorePassKeyProvider] without Keystore: a fake envelope store, a plain AES master
 * key and injected key setup. These pin the error mapping; the device suite pins real Keystore.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AndroidKeystorePassKeyProviderTest {

    @Test
    fun missingEnvelopeWithExistingDatabaseFileSurfacesKeyUnavailable() {
        val storage = FakeWrappedKeyStorage(initial = null)
        val result = provider(storage, databaseFileExists = true).provideDatabaseKey()
        check(result is StorageResult.Failure)
        assertThat(result.error).isEqualTo(StorageError.KeyUnavailable)
        // No fresh envelope was written; the existing-but-unrecoverable DB is left
        // untouched for the wallet's "secure storage was reset" remediation flow.
        assertThat(storage.writeCount).isEqualTo(0)
    }

    @Test
    fun keyGenerationProviderExceptionSurfacesKeyUnavailable() {
        val attempts = mutableListOf<Boolean>()
        val result = AndroidKeystorePassKeyProvider.createInternal(
            wrappedKeyStorage = FakeWrappedKeyStorage(initial = null),
            databaseFileExists = { false },
            masterKey = {
                val key = AndroidKeystorePassKeyProvider.generateMasterKey {
                    attempts += it
                    throw ProviderException("keystore")
                }
                key to KeyBacking.Tee
            },
        )
        assertThat(attempts).containsExactly(true, false).inOrder()
        assertThat(result).isEqualTo(StorageResult.Failure(StorageError.KeyUnavailable))
    }

    @Test
    fun strongBoxProviderExceptionFallsBackToANonStrongBoxKey() {
        val attempts = mutableListOf<Boolean>()
        val key = AndroidKeystorePassKeyProvider.generateMasterKey { strongBox ->
            attempts += strongBox
            if (strongBox) throw ProviderException("strongbox") else TestMasterKey
        }
        assertThat(key).isSameInstanceAs(TestMasterKey)
        assertThat(attempts).containsExactly(true, false).inOrder()
    }

    @Test
    fun unexpectedThrowDuringKeySetupSurfacesUnknown() {
        val thrown = IllegalStateException("setup")
        val result = AndroidKeystorePassKeyProvider.createInternal(
            wrappedKeyStorage = FakeWrappedKeyStorage(initial = null),
            databaseFileExists = { false },
            masterKey = { throw thrown },
        )
        assertThat(result).isEqualTo(
            StorageResult.Failure(StorageError.Unknown(UnknownStorageFailureKind.Other, thrown)),
        )
    }

    @Test
    fun aFreshEnvelopeUnwrapsToTheSameKey() {
        val storage = FakeWrappedKeyStorage(initial = null)
        val first = provider(storage, databaseFileExists = false).provideDatabaseKey()
        val second = provider(storage, databaseFileExists = true).provideDatabaseKey()
        check(first is StorageResult.Success && second is StorageResult.Success)
        val firstBytes = first.value.withBytes { it.copyOf() }
        val secondBytes = second.value.withBytes { it.copyOf() }
        assertThat(secondBytes).isEqualTo(firstBytes)
        assertThat(storage.writeCount).isEqualTo(1)
    }

    @Test
    fun tamperedCiphertextSurfacesKeyUnwrapFailed() {
        val envelope = freshEnvelope()
        val tampered = envelope.copy(
            ciphertext = envelope.ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() },
        )
        assertUnwrapFailed(FakeWrappedKeyStorage(initial = tampered))
    }

    @Test
    fun emptyIvSurfacesKeyUnwrapFailed() {
        assertUnwrapFailed(FakeWrappedKeyStorage(initial = freshEnvelope().copy(iv = ByteArray(0))))
    }

    @Test
    fun truncatedCiphertextSurfacesKeyUnwrapFailed() {
        val envelope = freshEnvelope()
        assertUnwrapFailed(FakeWrappedKeyStorage(initial = envelope.copy(ciphertext = envelope.ciphertext.copyOf(8))))
    }

    @Test
    fun envelopeHoldingAShortKeySurfacesKeyUnwrapFailed() {
        val cipher = Cipher.getInstance(AndroidKeystorePassKeyProvider.GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, TestMasterKey)
        val envelope = WrappedKeyEnvelope(
            ciphertext = cipher.doFinal(ByteArray(16)),
            iv = cipher.iv,
            keyAlias = AndroidKeystorePassKeyProvider.MASTER_KEY_ALIAS,
        )
        assertUnwrapFailed(FakeWrappedKeyStorage(initial = envelope))
    }

    @Test
    fun undecodableStoredEnvelopeSurfacesKeyUnwrapFailed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences(WrappedKeyStorage.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("ciphertext", "not base64 %%%")
            .putString("iv", "not base64 %%%")
            .putString("alias", AndroidKeystorePassKeyProvider.MASTER_KEY_ALIAS)
            .commit()
        assertUnwrapFailed(WrappedKeyStorage.sharedPreferences(context))
    }

    @Test
    fun masterKeyTheCipherRefusesSurfacesKeyUnavailable() {
        val envelope = freshEnvelope()
        val result = AndroidKeystorePassKeyProvider(
            masterKey = TestSecretKey(ByteArray(5)),
            keyBacking = KeyBacking.Tee,
            wrappedKeyStorage = FakeWrappedKeyStorage(initial = envelope),
            databaseFileExists = { true },
        ).provideDatabaseKey()
        assertThat(result).isEqualTo(StorageResult.Failure(StorageError.KeyUnavailable))
    }

    @Test
    fun keystoreRefusalsSurfaceKeyUnavailable() {
        // Thrown from the read seam: what is pinned is the mapping, not where Keystore throws it.
        for (refusal in listOf(ProviderException("keystore"), IllegalBlockSizeException("keystore"))) {
            val storage = FakeWrappedKeyStorage(initial = null, readFailure = refusal)
            val result = provider(storage, databaseFileExists = true).provideDatabaseKey()
            assertThat(storage.readCount).isEqualTo(1)
            assertThat(result).isEqualTo(StorageResult.Failure(StorageError.KeyUnavailable))
        }
    }

    @Test
    fun aThrowWhileStoringAFreshKeyIsNotATamperSignal() {
        val thrown = IllegalArgumentException("prefs")
        val storage = FakeWrappedKeyStorage(initial = null, writeFailure = thrown)
        val result = provider(storage, databaseFileExists = false).provideDatabaseKey()
        assertThat(storage.writeCount).isEqualTo(1)
        assertThat(result).isEqualTo(
            StorageResult.Failure(StorageError.Unknown(UnknownStorageFailureKind.Other, thrown)),
        )
    }

    @Test
    fun createReturnsUnknownWhenTheContextThrows() {
        val thrown = IllegalStateException("storage locked")
        val context = object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
            var calls = 0
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String?): File {
                calls++
                throw thrown
            }
        }
        val result = AndroidKeystorePassKeyProvider.create(context)
        assertThat(context.calls).isEqualTo(1)
        assertThat(result).isEqualTo(
            StorageResult.Failure(StorageError.Unknown(UnknownStorageFailureKind.Other, thrown)),
        )
    }

    @Test
    fun unexpectedThrowReadingTheEnvelopeSurfacesUnknown() {
        val thrown = ClassCastException("pref type")
        val storage = FakeWrappedKeyStorage(initial = null, readFailure = thrown)
        val result = provider(storage, databaseFileExists = true).provideDatabaseKey()
        assertThat(storage.readCount).isEqualTo(1)
        assertThat(result).isEqualTo(
            StorageResult.Failure(StorageError.Unknown(UnknownStorageFailureKind.Other, thrown)),
        )
    }

    private fun assertUnwrapFailed(storage: WrappedKeyStorage) {
        val result = provider(storage, databaseFileExists = true).provideDatabaseKey()
        assertThat(result).isEqualTo(StorageResult.Failure(StorageError.KeyUnwrapFailed))
    }

    private fun freshEnvelope(): WrappedKeyEnvelope {
        val storage = FakeWrappedKeyStorage(initial = null)
        check(provider(storage, databaseFileExists = false).provideDatabaseKey() is StorageResult.Success)
        return checkNotNull(storage.envelope)
    }

    private fun provider(storage: WrappedKeyStorage, databaseFileExists: Boolean) =
        AndroidKeystorePassKeyProvider(
            masterKey = TestMasterKey,
            keyBacking = KeyBacking.Tee,
            wrappedKeyStorage = storage,
            databaseFileExists = { databaseFileExists },
        )

    private class FakeWrappedKeyStorage(
        initial: WrappedKeyEnvelope?,
        private val readFailure: Throwable? = null,
        private val writeFailure: Throwable? = null,
    ) : WrappedKeyStorage {
        var envelope: WrappedKeyEnvelope? = initial
            private set
        var writeCount: Int = 0
            private set
        var readCount: Int = 0
            private set

        override fun read(): WrappedKeyEnvelope? {
            readCount++
            readFailure?.let { throw it }
            return envelope
        }

        override fun write(envelope: WrappedKeyEnvelope, backing: KeyBacking): Boolean {
            writeCount++
            writeFailure?.let { throw it }
            this.envelope = envelope
            return true
        }
    }

    private class TestSecretKey(private val encoded: ByteArray) : SecretKey {
        override fun getAlgorithm(): String = "AES"
        override fun getFormat(): String = "RAW"
        override fun getEncoded(): ByteArray = encoded.copyOf()
    }

    private companion object {
        val TestMasterKey: SecretKey = TestSecretKey(ByteArray(32) { it.toByte() })
    }
}

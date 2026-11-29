package `is`.walt.passes.storage

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import `is`.walt.passes.storage.internal.WrappedKeyEnvelope
import `is`.walt.passes.storage.internal.WrappedKeyStorage
import java.security.GeneralSecurityException
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Android-only `PassKeyProvider`. Owns the master AES-256 key in Android Keystore (StrongBox
 * preferred, TEE fallback, software last) and the AES-GCM-wrapped 32-byte database key it
 * produces.
 *
 * The master key is non-exportable by Keystore design; the wrapping construction is the
 * bridge between "key never leaves hardware" and "SQLCipher needs raw bytes for its page-key
 * derivation." The unwrapped database key is held in process memory only inside the
 * [DatabaseKey] returned here; [DatabaseKey.withBytes] zeros its internal buffer on return.
 *
 * The constructor is internal; the only construction path is [create].
 */
public class AndroidKeystorePassKeyProvider internal constructor(
    private val masterKey: SecretKey,
    override val keyBacking: KeyBacking,
    private val wrappedKeyStorage: WrappedKeyStorage,
    private val databaseFileExists: () -> Boolean,
) : PassKeyProvider {

    override fun provideDatabaseKey(): StorageResult<DatabaseKey> = try {
        readStoredKey() ?: provisionFreshKey()
    } catch (_: InvalidKeyException) {
        StorageResult.Failure(StorageError.KeyUnavailable)
    } catch (_: ProviderException) {
        StorageResult.Failure(StorageError.KeyUnavailable)
    } catch (_: IllegalBlockSizeException) {
        // Keystore's report for an operation it refused; a well-formed but altered envelope fails the tag.
        StorageResult.Failure(StorageError.KeyUnavailable)
    } catch (e: Throwable) {
        StorageResult.Failure(StorageError.Unknown(kind = UnknownStorageFailureKind.Other, cause = e))
    }

    // Null when no envelope is stored. Only this path yields KeyUnwrapFailed, the tamper signal.
    private fun readStoredKey(): StorageResult<DatabaseKey>? = try {
        wrappedKeyStorage.read()?.let(::unwrapStored)
    } catch (_: IllegalArgumentException) {
        StorageResult.Failure(StorageError.KeyUnwrapFailed)
    } catch (_: BadPaddingException) {
        StorageResult.Failure(StorageError.KeyUnwrapFailed)
    } catch (_: InvalidAlgorithmParameterException) {
        StorageResult.Failure(StorageError.KeyUnwrapFailed)
    }

    private fun unwrapStored(envelope: WrappedKeyEnvelope): StorageResult<DatabaseKey> {
        // Keystore reports a mis-sized envelope as a generic error, so check the shape first.
        if (envelope.iv.size != GCM_IV_BYTES || envelope.ciphertext.size != WRAPPED_KEY_BYTES) {
            return StorageResult.Failure(StorageError.KeyUnwrapFailed)
        }
        return StorageResult.Success(DatabaseKey(unwrap(envelope)))
    }

    private fun provisionFreshKey(): StorageResult<DatabaseKey> {
        // With the envelope gone, a database still on disk is unrecoverable; a fresh key would
        // only resurface later as DatabaseCorrupt.
        if (databaseFileExists()) return StorageResult.Failure(StorageError.KeyUnavailable)
        val raw = ByteArray(DATABASE_KEY_BYTES).also { SecureRandom().nextBytes(it) }
        // A key whose envelope never reached disk would brick the database next launch.
        return if (wrappedKeyStorage.write(wrap(raw), keyBacking)) {
            StorageResult.Success(DatabaseKey(raw))
        } else {
            raw.fill(0)
            StorageResult.Failure(StorageError.KeyUnavailable)
        }
    }

    private fun wrap(raw: ByteArray): WrappedKeyEnvelope {
        val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey)
        val ciphertext = cipher.doFinal(raw)
        return WrappedKeyEnvelope(
            ciphertext = ciphertext,
            iv = cipher.iv,
            keyAlias = MASTER_KEY_ALIAS,
        )
    }

    private fun unwrap(envelope: WrappedKeyEnvelope): ByteArray {
        val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
        val spec = GCMParameterSpec(GCM_TAG_BITS, envelope.iv)
        cipher.init(Cipher.DECRYPT_MODE, masterKey, spec)
        return cipher.doFinal(envelope.ciphertext)
    }

    public companion object {
        internal const val MASTER_KEY_ALIAS: String = "is.walt.passes.storage.master_key.v1"
        internal const val GCM_TRANSFORMATION: String = "AES/GCM/NoPadding"
        internal const val GCM_TAG_BITS: Int = 128
        private const val GCM_IV_BYTES: Int = 12
        private const val DATABASE_KEY_BYTES: Int = 32
        private const val WRAPPED_KEY_BYTES: Int = DATABASE_KEY_BYTES + GCM_TAG_BITS / Byte.SIZE_BITS

        /**
         * Provisions the master Keystore alias, creating it on first call. Never throws: a Keystore
         * that refuses to load or create the key is [StorageError.KeyUnavailable], anything else Unknown.
         */
        @JvmStatic
        public fun create(context: Context): StorageResult<AndroidKeystorePassKeyProvider> = try {
            val dbFile = context.applicationContext.getDatabasePath(Schema.DATABASE_NAME)
            createInternal(
                wrappedKeyStorage = WrappedKeyStorage.sharedPreferences(context),
                databaseFileExists = { dbFile.exists() },
            )
        } catch (e: Throwable) {
            StorageResult.Failure(StorageError.Unknown(kind = UnknownStorageFailureKind.Other, cause = e))
        }

        internal fun createInternal(
            wrappedKeyStorage: WrappedKeyStorage,
            databaseFileExists: () -> Boolean,
            masterKey: () -> Pair<SecretKey, KeyBacking> = ::getOrCreateMasterKey,
        ): StorageResult<AndroidKeystorePassKeyProvider> = try {
            val (key, backing) = masterKey()
            StorageResult.Success(
                AndroidKeystorePassKeyProvider(
                    masterKey = key,
                    keyBacking = backing,
                    wrappedKeyStorage = wrappedKeyStorage,
                    databaseFileExists = databaseFileExists,
                ),
            )
        } catch (_: GeneralSecurityException) {
            StorageResult.Failure(StorageError.KeyUnavailable)
        } catch (_: ProviderException) {
            StorageResult.Failure(StorageError.KeyUnavailable)
        } catch (e: Throwable) {
            StorageResult.Failure(StorageError.Unknown(kind = UnknownStorageFailureKind.Other, cause = e))
        }

        private fun getOrCreateMasterKey(): Pair<SecretKey, KeyBacking> {
            val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = keystore.getKey(MASTER_KEY_ALIAS, null) as? SecretKey
            val key: SecretKey = existing ?: generateMasterKey()
            return key to detectBacking(key)
        }

        internal fun generateMasterKey(
            generate: (strongBoxBacked: Boolean) -> SecretKey = ::generateWithSpec,
        ): SecretKey = try {
            generate(true)
        } catch (_: ProviderException) {
            // StrongBox is best-effort: a StrongBox ProviderException retries once, on a fresh generator.
            generate(false)
        }

        private fun generateWithSpec(strongBoxBacked: Boolean): SecretKey {
            val builder = KeyGenParameterSpec.Builder(
                MASTER_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
            if (strongBoxBacked) builder.setIsStrongBoxBacked(true)
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(builder.build())
            return gen.generateKey()
        }

        private fun detectBacking(key: SecretKey): KeyBacking {
            return try {
                val factory = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore")
                val info = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    when (info.securityLevel) {
                        KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeyBacking.StrongBox
                        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> KeyBacking.Tee
                        KeyProperties.SECURITY_LEVEL_SOFTWARE,
                        KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE,
                        KeyProperties.SECURITY_LEVEL_UNKNOWN -> KeyBacking.Software
                        else -> KeyBacking.Software
                    }
                } else {
                    @Suppress("DEPRECATION")
                    if (info.isInsideSecureHardware) KeyBacking.Tee else KeyBacking.Software
                }
            } catch (e: Throwable) {
                KeyBacking.Software
            }
        }
    }
}

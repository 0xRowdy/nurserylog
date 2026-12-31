package dev.nurserylog.app.platform

import android.content.Context
import android.os.Build
import android.security.KeyStoreException
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import dev.nurserylog.core.Credential
import dev.nurserylog.core.CredentialStore
import dev.nurserylog.core.ServerAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the sign-in in a file that is never backed up, sealed with an AES-GCM key that cannot leave
 * the Android Keystore. It stays readable while the phone is locked, so background refresh works.
 * Create one per process.
 *
 * [findKey] returns null for a missing key. That is certain only when [provesAbsence]: before version 12,
 * Android says the same when the Keystore doesn't answer.
 */
class KeystoreCredentialStore internal constructor(
    context: Context, private val findKey: () -> SecretKey?, private val provesAbsence: Boolean,
) : CredentialStore {
    constructor(context: Context) : this(context, { keyStore().getKey(ALIAS, null) as SecretKey? }, Build.VERSION.SDK_INT >= 31)

    private val file = File(context.noBackupFilesDir, "sign-in").toPath()
    private val draft = file.resolveSibling("sign-in.new")

    // One step at a time, key access included. A caller that gives up on a stuck Keystore can leave
    // while its step finishes, and the next one still waits its turn.
    private val steps = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private suspend fun <T> step(work: () -> T): T = steps.async { work() }.await()

    override suspend fun load(): Credential? = step { read() }

    override suspend fun save(credential: Credential) = step { write(credential) }

    override suspend fun replace(expected: Credential?, credential: Credential): Boolean = step {
        (read() == expected).also { if (it) write(credential) }
    }

    override suspend fun clear(credential: Credential) = step {
        // Throws while the file can't be identified, because it may hold a newer sign-in.
        val stored = read()
        if (stored == null || stored == credential) {
            Files.deleteIfExists(draft)
            Files.deleteIfExists(file)
        }
    }

    private fun write(credential: Credential) {
        val sealed = try {
            seal(credential)
        } catch (e: Exception) {
            if ((e !is UnrecoverableKeyException && e !is InvalidKeyException) || e.isPermanent == false) throw e
            // Nothing but the file being replaced depends on this key. Older versions don't say whether it
            // could work again, and keeping a dead one would lose every sign-in from now on.
            keyStore().deleteEntry(ALIAS)
            seal(credential)
        }
        // Unlike AtomicFile, every step here throws when it fails.
        draft.toFile().outputStream().use {
            it.write(sealed)
            it.fd.sync()
        }
        Files.move(draft, file, StandardCopyOption.ATOMIC_MOVE)
        if (!Files.readAllBytes(file).contentEquals(sealed)) throw IOException("The sign-in was not stored")
    }

    /** Null only when there is certainly no sign-in, or none that can ever be opened again. Throws in every other case. */
    private fun read(): Credential? {
        val sealed = try {
            Files.readAllBytes(file)
        } catch (_: NoSuchFileException) {
            return null
        }
        if (sealed.size <= IV_BYTES) return null
        val opened = try {
            val key = findKey() ?: if (provesAbsence) return null else throw IOException("The Keystore has no key or didn’t answer")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
        } catch (_: AEADBadTagException) {
            return null
        } catch (_: KeyPermanentlyInvalidatedException) {
            return null
        } catch (e: UnrecoverableKeyException) {
            if (e.isPermanent != true) throw e
            return null
        }
        val (origin, cookie) = opened.decodeToString().split('\n', limit = 2)
        return ServerAddress.parse(origin)?.let { Credential(it, cookie) }
    }

    private fun seal(credential: Credential): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, findKey() ?: createKey())
        return cipher.iv + cipher.doFinal("${credential.address.origin}\n${credential.cookie}".encodeToByteArray())
    }

    /** Whether the key is lost for good. Null when Android doesn't say, as always before version 13. */
    private val Exception.isPermanent: Boolean?
        get() = if (Build.VERSION.SDK_INT < 33) null else (cause as? KeyStoreException)?.isTransientFailure?.not()

    private fun createKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
        init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "sign-in"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128

        fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
    }
}

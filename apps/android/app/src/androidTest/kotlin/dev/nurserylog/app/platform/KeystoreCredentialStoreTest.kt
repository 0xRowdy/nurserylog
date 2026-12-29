package dev.nurserylog.app.platform

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.nurserylog.core.Credential
import dev.nurserylog.core.ServerAddress
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(AndroidJUnit4::class)
class KeystoreCredentialStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.noBackupFilesDir, "sign-in")
    private val store = KeystoreCredentialStore(context)
    private val credential = credential("a.b-c_d==")

    private fun credential(session: String) =
        Credential(ServerAddress.parse("https://nursery.example:8443")!!, "__Secure-nl=$session")

    @After
    fun cleanUp() {
        file.deleteRecursively()
    }

    @Test
    fun survivesARestartEncrypted() = runBlocking {
        store.save(credential)

        assertEquals(credential, KeystoreCredentialStore(context).load())
        val stored = file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(stored.contains("Secure-nl") || stored.contains("nursery.example"))
    }

    @Test
    fun clearsOnlyTheCredentialItWasAskedTo() = runBlocking {
        store.save(credential)
        store.clear(credential("another"))
        assertEquals(credential, store.load())

        store.clear(credential)
        assertNull(store.load())
        assertFalse(file.exists())
    }

    @Test
    fun replacesOnlyTheCredentialItWasToldToExpect() = runBlocking {
        val newer = credential("newer")
        assertTrue(store.replace(null, credential))
        assertFalse(store.replace(null, newer))
        assertFalse(store.replace(newer, newer))
        assertEquals(credential, store.load())

        assertTrue(store.replace(credential, newer))
        assertEquals(newer, store.load())
    }

    @Test
    fun readsAsSignedOutWhenDamaged() = runBlocking {
        store.save(credential)
        file.writeBytes(file.readBytes().also { it[it.lastIndex]++ })
        assertNull(store.load())
    }

    @Test
    fun replacesAKeyThatNoLongerWorks() = runBlocking {
        // A key that may not encrypt fails for good, like one that Android has invalidated.
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder("sign-in", KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
        store.save(credential)
        assertEquals(credential, store.load())
        KeyStore.getInstance("AndroidKeyStore").run { load(null); assertTrue(containsAlias("sign-in")) }
    }

    @Test
    fun reportsWhatItCouldNotWriteOrDelete() = runBlocking {
        // A folder in the file's place makes both fail, as a full or broken disk would.
        File(file, "blocker").run { parentFile!!.mkdirs(); createNewFile() }
        assertFails { store.save(credential) }
        assertFails { store.clear(credential) }
    }

    @Test
    fun neverTakesAFileItCannotReachForAMissingOne() = runBlocking {
        store.save(credential)
        // Without the right to enter the folder, asking whether the file exists also says no.
        assertTrue(context.noBackupFilesDir.setExecutable(false))
        try {
            assertFalse(file.exists())
            assertFails { store.load() }
            assertFails { store.clear(credential("another")) }
            assertFails { store.replace(null, credential("another")) }
        } finally {
            context.noBackupFilesDir.setExecutable(true)
        }
        assertEquals(credential, store.load())
    }

    @Test
    fun leavesTheFileAloneWhileTheKeystoreDoesNotAnswer() = runBlocking {
        store.save(credential)
        val sealed = file.readBytes()
        val silent = listOf<() -> SecretKey?>(
            { null }, // What Android 8 to 11 say for a missing key and for a Keystore that is away.
            { throw UnrecoverableKeyException() }, // Without a cause, nothing says that it is for good.
        ).map { KeystoreCredentialStore(context, it, provesAbsence = false) }
        for (away in silent) {
            assertFails { away.load() }
            assertFails { away.clear(credential) }
            assertFails { away.replace(null, credential("another")) }
            assertArrayEquals(sealed, file.readBytes())
        }
        assertEquals(credential, store.load())

        // A new pairing is the latest decision, so it still replaces what can't be read.
        val paired = credential("paired")
        silent.first().save(paired)
        assertEquals(paired, store.load())
    }

    @Test
    fun readsAsSignedOutWhenTheKeyIsCertainlyGone() = runBlocking {
        store.save(credential)
        val keyless = KeystoreCredentialStore(context, { null }, provesAbsence = true)
        assertNull(keyless.load())
        keyless.clear(credential)
        assertFalse(file.exists())
    }

    @Test
    fun overlappingCallsLeaveOneWholeCredential() = runBlocking {
        val all = (1..8).map { credential("session-$it") }
        all.map { async { store.save(it); store.load() } }.awaitAll()
        assertTrue(store.load() in all)
    }

    private suspend fun assertFails(work: suspend () -> Unit) {
        val failure = try {
            work()
            null
        } catch (e: IOException) {
            e
        } catch (e: UnrecoverableKeyException) {
            e
        }
        assertTrue("Should report the failure", failure != null)
    }
}

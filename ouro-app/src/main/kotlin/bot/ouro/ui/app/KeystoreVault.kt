package bot.ouro.ui.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals with a key that never leaves the Android Keystore. Each store has its own, made while its lock is held, so two
 * processes never make one over the other's.
 */
internal class KeystoreVault(store: String) : KeyVault {
    private val alias = "bot.ouro.ui.app.$store"

    override fun seal(name: String, bytes: ByteArray): ByteArray = asking {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: makeKey())
        cipher.updateAAD(name.toByteArray())
        val sealed = cipher.doFinal(bytes)
        cipher.iv + sealed
    }

    override fun open(name: String, sealed: ByteArray): ByteArray = asking {
        // A phone restored from another's backup has the bytes and not the key they were sealed with.
        val key = key() ?: throw JobFailed("damaged")
        if (sealed.size < IV_BYTES + TAG_BITS / 8) throw JobFailed("damaged")
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        cipher.updateAAD(name.toByteArray())
        cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private fun key(): SecretKey? = KeyStore.getInstance(STORE).apply { load(null) }.getKey(alias, null) as? SecretKey

    private fun makeKey(): SecretKey = synchronized(Companion) {
        key() ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    private inline fun asking(work: () -> ByteArray): ByteArray = try {
        work()
    } catch (failure: AEADBadTagException) {
        throw JobFailed("damaged", failure)
    } catch (failure: KeyPermanentlyInvalidatedException) {
        throw JobFailed("damaged", failure)
    } catch (failure: GeneralSecurityException) {
        throw JobFailed("locked", failure)
    } catch (failure: ProviderException) {
        throw JobFailed("locked", failure)
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

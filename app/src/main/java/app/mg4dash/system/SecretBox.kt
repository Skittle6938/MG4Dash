package app.mg4dash.system

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A secret kept in the settings without being readable there: encrypted (AES-GCM) with a key that Android's keystore
 * makes and never gives out. Copied anywhere else (a log, a stick, another car), what is kept is of no use.
 */
object SecretBox {
    private const val TAG = "SecretBox"
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "mg4dash_secrets"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val CHECK_BITS = 128

    /** Replaced by the tests: they have no keystore. */
    internal var key: () -> SecretKey = ::fromKeystore

    /** [text] encrypted; null when this car's keystore does not work: the caller then keeps nothing, never the text itself. */
    fun close(text: String): String? = try {
        val c = Cipher.getInstance(CIPHER)
        c.init(Cipher.ENCRYPT_MODE, key())
        Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)
    } catch (e: Exception) {
        Log.w(TAG, "not kept: ${e.javaClass.simpleName}"); null
    }

    /** What [close] encrypted; null when it cannot be read any more (the key gone, a text changed). */
    fun open(box: String): String? = try {
        val b = Base64.decode(box, Base64.NO_WRAP)
        val c = Cipher.getInstance(CIPHER)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(CHECK_BITS, b, 0, IV_BYTES))
        String(c.doFinal(b, IV_BYTES, b.size - IV_BYTES))
    } catch (e: Exception) {
        Log.w(TAG, "not readable: ${e.javaClass.simpleName}"); null
    }

    @Synchronized
    private fun fromKeystore(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }
}

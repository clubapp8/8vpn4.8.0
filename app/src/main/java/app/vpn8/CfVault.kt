package app.vpn8

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Part 3 of v9.8: the Cloudflare API token and the Worker's UUID are stored encrypted.
 *
 * AES-256-GCM with a key that lives in the Android Keystore (the key never leaves the secure hardware / system service).
 * Stored form: "v1:<iv>:<ciphertext>" (both Base64). Anything without that prefix is an old plain value from
 * an earlier build; [CfStore] re-saves it encrypted on the first start.
 */
object CfVault {
    private const val ALIAS = "8vpn_clubflare"
    private const val PREFIX = "v1:"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)

    /** True for a value that is already in the encrypted form. An empty value counts as done. */
    fun isSealed(stored: String) = stored.isEmpty() || stored.startsWith(PREFIX)

    /**
     * Encrypts [plain]. If the Keystore is broken on this phone (a few OEM builds are), the value is kept as is
     * so the person does not lose the account; that is logged.
     */
    fun seal(plain: String): String {
        if (plain.isEmpty()) return ""
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            PREFIX + b64(c.iv) + ":" + b64(c.doFinal(plain.toByteArray(Charsets.UTF_8)))
        } catch (e: Exception) {
            Engine.log("clubflare: could not encrypt a secret (${e.javaClass.simpleName}); it stays unencrypted")
            plain
        }
    }

    /** Decrypts a stored value. An old plain value comes back unchanged; a value that cannot be decrypted (key lost) comes back empty. */
    fun open(stored: String): String {
        if (!stored.startsWith(PREFIX)) return stored
        return try {
            val parts = stored.removePrefix(PREFIX).split(':')
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(c.doFinal(ct), Charsets.UTF_8)
        } catch (e: Exception) {
            Engine.log("clubflare: could not decrypt a secret (${e.javaClass.simpleName}); enter it again")
            ""
        }
    }
}

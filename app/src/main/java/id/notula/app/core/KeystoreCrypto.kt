package id.notula.app.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONException
import org.json.JSONObject
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Enkripsi kunci API pengguna (BYOK) dengan kunci AES-GCM yang tersimpan di
 * Android Keystore. Kunci API tidak lagi tertulis plaintext di
 * SharedPreferences.
 */
object KeystoreCrypto {

    private const val ALIAS = "notula_api_keys_v2"
    private const val ALIAS_DATA = "notula_session_data_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    /** Hasil dekripsi: bedakan kegagalan permanen vs sementara (IPC provider). */
    sealed interface DecryptResult<out T> {
        data class Ok<T>(val value: T) : DecryptResult<T>
        data object PermanentFailure : DecryptResult<Nothing>
        data object TransientFailure : DecryptResult<Nothing>
    }

    private class MissingKeyException : Exception()
    private class InvalidKeyEntryException : Exception()

    @Synchronized
    private fun secretKey(alias: String = ALIAS, createIfMissing: Boolean = true): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (ks.containsAlias(alias)) {
            val entry = ks.getEntry(alias, null)
            if (entry is KeyStore.SecretKeyEntry) return entry.secretKey
            if (!createIfMissing) throw InvalidKeyEntryException()
            // Alias berisi entri bukan SecretKeyEntry (rusak permanen):
            // buang agar bisa membuat kunci baru saat enkripsi.
            ks.deleteEntry(alias)
        } else if (!createIfMissing) {
            throw MissingKeyException()
        }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private fun isUnusableKey(t: Throwable): Boolean =
        t is KeyPermanentlyInvalidatedException ||
            t is UnrecoverableKeyException ||
            t is InvalidKeyEntryException ||
            t is MissingKeyException

    @Synchronized
    private fun deleteAlias(alias: String) {
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        }
    }

    private fun encryptOnce(alias: String, plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(alias, createIfMissing = true))
        require(cipher.iv.size == 12)
        val payload = cipher.iv + cipher.doFinal(plain)
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    @Synchronized
    private fun encryptWith(alias: String, plain: ByteArray): String {
        return try {
            encryptOnce(alias, plain)
        } catch (t: Throwable) {
            if (!isUnusableKey(t)) throw t
            // Kunci lama alias ini tidak bisa dipakai lagi (mis. keystore
            // reset / KeyPermanentlyInvalidated): buat kunci baru sekali dan
            // enkripsi ulang. Ciphertext lama memang sudah tidak terbaca.
            deleteAlias(alias)
            encryptOnce(alias, plain)
        }
    }

    private fun decryptToString(
        encoded: String,
        alias: String,
        createIfMissing: Boolean
    ): String {
        require(encoded.isNotEmpty())
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        require(payload.size >= 28)
        val iv = payload.copyOfRange(0, 12)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(alias, createIfMissing = createIfMissing),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        val plain = cipher.doFinal(payload.copyOfRange(12, payload.size))
        return String(plain, Charsets.UTF_8)
    }

    private fun classifyFailure(t: Throwable): DecryptResult<Nothing> = when (t) {
        is MissingKeyException,
        is InvalidKeyEntryException,
        is KeyPermanentlyInvalidatedException,
        is AEADBadTagException,
        is BadPaddingException,
        is IllegalBlockSizeException,
        is UnrecoverableKeyException,
        is InvalidKeyException,
        is IllegalArgumentException,
        is JSONException -> DecryptResult.PermanentFailure
        is KeyStoreException,
        is ProviderException -> DecryptResult.TransientFailure
        else -> DecryptResult.TransientFailure
    }

    /** Enkripsi teks umum (riwayat sesi) dengan kunci AES-GCM terpisah. */
    fun encryptText(plain: String): String? = try {
        encryptWith(ALIAS_DATA, plain.toByteArray(Charsets.UTF_8))
    } catch (e: Exception) {
        null
    }

    fun decryptTextResult(encoded: String?): DecryptResult<String> {
        if (encoded.isNullOrEmpty()) return DecryptResult.PermanentFailure
        return try {
            DecryptResult.Ok(
                decryptToString(encoded, ALIAS_DATA, createIfMissing = false)
            )
        } catch (t: Exception) {
            classifyFailure(t)
        }
    }

    fun decryptText(encoded: String?): String? =
        when (val r = decryptTextResult(encoded)) {
            is DecryptResult.Ok -> r.value
            else -> null
        }

    fun encryptKeys(keys: Map<String, String>): String? = try {
        val json = JSONObject()
        keys.forEach { (k, v) -> if (v.isNotBlank()) json.put(k, v) }
        encryptWith(ALIAS, json.toString().toByteArray(Charsets.UTF_8))
    } catch (e: Exception) {
        null
    }

    fun decryptKeysResult(encoded: String?): DecryptResult<Map<String, String>> {
        if (encoded.isNullOrEmpty()) return DecryptResult.PermanentFailure
        return try {
            val plain = decryptToString(encoded, ALIAS, createIfMissing = false)
            val json = JSONObject(plain)
            val out = HashMap<String, String>()
            json.keys().forEach { k -> out[k] = json.optString(k) }
            DecryptResult.Ok(out)
        } catch (t: Exception) {
            classifyFailure(t)
        }
    }

    fun decryptKeys(encoded: String?): Map<String, String>? =
        when (val r = decryptKeysResult(encoded)) {
            is DecryptResult.Ok -> r.value
            else -> null
        }
}

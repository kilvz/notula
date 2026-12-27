package id.notula.app.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Enkripsi kunci API pengguna (BYOK) dengan kunci AES-GCM yang tersimpan di
 * Android Keystore. Kunci API tidak lagi tertulis plaintext di
 * SharedPreferences. Bila dekripsi gagal (mis. keystore ter-reset), pemanggil
 * memperlakukan kunci sebagai kosong — tidak crash.
 */
object KeystoreCrypto {

    private const val ALIAS = "notula_api_keys_v2"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    @Synchronized
    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    // Distinct purpose prefix avoids confusing encrypted text with legacy plaintext.
    fun seal(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        return "enc:v1:" + Base64.encodeToString(
            cipher.iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    fun unseal(value: String): String {
        require(value.startsWith("enc:v1:"))
        val payload = Base64.decode(value.removePrefix("enc:v1:"), Base64.NO_WRAP)
        require(payload.size > 12)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, payload.copyOfRange(0, 12)))
        return String(cipher.doFinal(payload.copyOfRange(12, payload.size)), Charsets.UTF_8)
    }

    fun encryptKeys(keys: Map<String, String>): String? = runCatching {
        val json = JSONObject()
        keys.forEach { (k, v) -> if (v.isNotBlank()) json.put(k, v) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val payload = cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        Base64.encodeToString(payload, Base64.NO_WRAP)
    }.getOrNull()

    fun decryptKeys(encoded: String?): Map<String, String>? = runCatching {
        if (encoded.isNullOrBlank()) return@runCatching null
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        require(payload.size > 12)
        val iv = payload.copyOfRange(0, 12)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        val plain = cipher.doFinal(payload.copyOfRange(12, payload.size))
        val json = JSONObject(String(plain, Charsets.UTF_8))
        val out = HashMap<String, String>()
        json.keys().forEach { k -> out[k] = json.optString(k) }
        out
    }.getOrNull()
}

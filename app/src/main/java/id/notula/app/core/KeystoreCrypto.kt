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
    private const val ALIAS_DATA = "notula_session_data_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    @Synchronized
    private fun secretKey(alias: String = ALIAS, createIfMissing: Boolean = true): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        // Jangan pernah menghapus alias saat getEntry() gagal sementara:
        // keystore IPC yang sementara error bukan alasan membuang kunci dan
        // membuat ciphertext lama tidak bisa didekripsi.
        if (ks.containsAlias(alias)) {
            val entry = ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry
                ?: throw IllegalStateException("Keystore alias $alias is not a SecretKeyEntry")
            return entry.secretKey
        }
        if (!createIfMissing) throw IllegalStateException("Keystore alias $alias missing")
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

    private fun encryptWith(alias: String, plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey(alias))
        require(cipher.iv.size == 12)
        val payload = cipher.iv + cipher.doFinal(plain)
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    /** Enkripsi teks umum (riwayat sesi) dengan kunci AES-GCM terpisah. */
    fun encryptText(plain: String): String? = runCatching {
        encryptWith(ALIAS_DATA, plain.toByteArray(Charsets.UTF_8))
    }.getOrNull()

    fun decryptText(encoded: String?): String? = runCatching {
        if (encoded.isNullOrBlank()) return@runCatching null
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        require(payload.size >= 28)
        val iv = payload.copyOfRange(0, 12)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(ALIAS_DATA, createIfMissing = false),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        val plain = cipher.doFinal(payload.copyOfRange(12, payload.size))
        String(plain, Charsets.UTF_8)
    }.getOrNull()

    fun encryptKeys(keys: Map<String, String>): String? = runCatching {
        val json = JSONObject()
        keys.forEach { (k, v) -> if (v.isNotBlank()) json.put(k, v) }
        encryptWith(ALIAS, json.toString().toByteArray(Charsets.UTF_8))
    }.getOrNull()

    fun decryptKeys(encoded: String?): Map<String, String>? = runCatching {
        if (encoded.isNullOrBlank()) return@runCatching null
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        require(payload.size >= 28)
        val iv = payload.copyOfRange(0, 12)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(ALIAS, createIfMissing = false),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        val plain = cipher.doFinal(payload.copyOfRange(12, payload.size))
        val json = JSONObject(String(plain, Charsets.UTF_8))
        val out = HashMap<String, String>()
        json.keys().forEach { k -> out[k] = json.optString(k) }
        out
    }.getOrNull()
}

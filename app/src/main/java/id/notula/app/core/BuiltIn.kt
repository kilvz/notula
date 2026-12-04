package id.notula.app.core

/**
 * Kredensial bawaan aplikasi.
 *
 * PERINGATAN: API key yang ditanam di APK bisa diekstrak siapa pun yang memegang
 * file APK. Ini dipakai atas permintaan pemilik proyek untuk kemudahan pemakaian.
 * Jika APK dibagikan luas, rotasi key di console Groq.
 */
object BuiltIn {
    // Key diisi saat build personal: -PgroqKey=... (tidak disimpan di repo)
    const val GROQ_API_KEY = ""
    const val GROQ_MODEL = "whisper-large-v3-turbo"
    const val GROQ_NAME = "Built-in"
    const val GROQ_TAGLINE = "butuh internet"
}

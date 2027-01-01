package id.notula.app.core

import java.util.Locale

/** Pure classification of Android on-device speech RecognitionSupport language lists. */
object AndroidSpeechSupport {
    enum class Status { INSTALLED, NEEDS_DOWNLOAD, UNSUPPORTED, UNKNOWN }

    private fun base(tag: String): String =
        runCatching { Locale.forLanguageTag(tag).language.lowercase(Locale.ROOT) }.getOrDefault("")

    private fun matches(selected: String, candidates: List<String>): Boolean {
        val selectedBase = base(selected)
        return candidates.any { candidate ->
            candidate.equals(selected, ignoreCase = true) ||
                (selectedBase.isNotBlank() && base(candidate) == selectedBase)
        }
    }

    fun classify(
        selectedTag: String,
        installed: List<String>,
        pending: List<String>,
        supported: List<String>
    ): Status {
        if (matches(selectedTag, installed)) return Status.INSTALLED
        val known = installed + pending + supported
        if (known.isEmpty()) return Status.UNKNOWN
        if (matches(selectedTag, pending)) return Status.NEEDS_DOWNLOAD
        if (matches(selectedTag, supported)) return Status.NEEDS_DOWNLOAD
        return Status.UNSUPPORTED
    }
}

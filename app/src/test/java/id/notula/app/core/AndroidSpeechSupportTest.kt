package id.notula.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidSpeechSupportTest {
    @Test fun distinguishesInstalledPendingUnsupportedAndUnknown() {
        val installed = listOf("en-US", "id-ID")
        val pending = listOf("ms-MY")
        val supported = listOf("en-US", "id-ID", "ms-MY", "fr-FR")
        assertEquals(AndroidSpeechSupport.Status.INSTALLED,
            AndroidSpeechSupport.classify("en-GB", installed, pending, supported))
        assertEquals(AndroidSpeechSupport.Status.INSTALLED,
            AndroidSpeechSupport.classify("in-ID", installed, pending, supported))
        assertEquals(AndroidSpeechSupport.Status.NEEDS_DOWNLOAD,
            AndroidSpeechSupport.classify("fr-FR", installed, pending, supported))
        assertEquals(AndroidSpeechSupport.Status.UNSUPPORTED,
            AndroidSpeechSupport.classify("ja-JP", installed, pending, supported))
        assertEquals(AndroidSpeechSupport.Status.UNKNOWN,
            AndroidSpeechSupport.classify("en-US", emptyList(), emptyList(), emptyList()))
    }

    @Test fun pendingDownloadLanguageNeedsDownload() {
        assertEquals(AndroidSpeechSupport.Status.NEEDS_DOWNLOAD,
            AndroidSpeechSupport.classify("ms-MY", emptyList(), listOf("ms"), listOf("ms-MY")))
    }
}

package app.featherlauncher.keyboard

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Voice typing with the phone's own speech recognition (Google's, on most phones). What's heard
 * so far comes in as it's said; the last result when the person stops talking.
 */
class VoiceTyping(private val context: Context, private val listener: Listener) {
    interface Listener {
        /** What's been heard so far, or all of it when [final]. */
        fun onHeard(text: String, final: Boolean)
        /** Voice typing stopped; [error] says why when something went wrong. */
        fun onVoiceStopped(error: String?)
    }

    private var recognizer: SpeechRecognizer? = null
    var listening = false
        private set

    /** Whether the phone has speech recognition. Checked once: it rarely changes. */
    val isAvailable by lazy { SpeechRecognizer.isRecognitionAvailable(context) }
    val hasPermission get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Starts listening in [languageTag] ("en-US", "he-IL"); [languageName] is for saying it isn't on the phone. */
    fun start(languageTag: String, languageName: String) {
        stop()
        val r = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        if (r == null) {
            listener.onVoiceStopped(UNAVAILABLE)
            return
        }
        recognizer = r
        listening = true
        r.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(partial: Bundle) {
                best(partial)?.let { listener.onHeard(it, false) }
            }

            override fun onResults(results: Bundle) {
                val text = best(results)
                close()
                listener.onHeard(text.orEmpty(), true)
                listener.onVoiceStopped(if (text.isNullOrBlank()) NOT_HEARD else null)
            }

            override fun onError(error: Int) {
                close()
                listener.onVoiceStopped(when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> NOT_HEARD
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "Voice typing needs the internet"
                    SpeechRecognizer.ERROR_CLIENT -> null
                    // Language not supported or not downloaded (Android 12 and later).
                    12, 13 -> "Voice typing in $languageName isn't on this phone"
                    else -> "Voice typing didn't work. Try again."
                })
            }

            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        })
    }

    /** Stops listening; what was said so far still comes in as the last result. */
    fun finishSpeaking() {
        recognizer?.stopListening()
    }

    /** Stops at once, without a result. */
    fun stop() {
        close()
    }

    private fun close() {
        listening = false
        recognizer?.let { runCatching { it.cancel(); it.destroy() } }
        recognizer = null
    }

    private fun best(bundle: Bundle) = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    companion object {
        const val NOT_HEARD = "Didn't catch that"
        const val UNAVAILABLE = "Voice typing isn't available on this phone"
    }
}

/**
 * Asks for the microphone for voice typing. A keyboard can't ask itself, so this opens over the
 * app being typed in, asks, and closes; the keyboard starts listening when it's back.
 */
class VoicePermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) FeatherKeyboard.voiceAfterPermission = false
        finish()
    }
}

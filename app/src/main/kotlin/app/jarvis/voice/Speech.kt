package app.jarvis.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Push-to-talk speech recognition. Must be used from the main thread. */
class Listener(
    ctx: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onLevel: (Float) -> Unit = {},
) {
    private val recognizer: SpeechRecognizer? =
        if (SpeechRecognizer.isRecognitionAvailable(ctx)) SpeechRecognizer.createSpeechRecognizer(ctx) else null
    var listening = false
        private set

    init {
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) = onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
            }
            override fun onResults(results: Bundle?) {
                listening = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isBlank()) onError("I didn't catch that.") else onFinal(text)
            }
            override fun onError(error: Int) {
                listening = false
                onError(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't catch that."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Jarvis needs microphone permission."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs a connection."
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                            "This language isn't available for speech recognition. In Google app settings, add it under Voice, Languages."
                        else -> "Speech recognition failed (code $error)."
                    }
                )
            }
        })
    }

    val available get() = recognizer != null

    /** [languageTag] is a BCP-47 tag such as "en-GB" or "ar-SA". */
    fun start(languageTag: String) {
        val r = recognizer ?: return onError("This phone has no speech recognition service. Install Google's speech services.")
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            .putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        if (listening) r.cancel() // starting while a session is still open fails as "busy"
        listening = true
        r.startListening(intent)
    }

    /** Ends the recording but still delivers what was heard. */
    fun stop() {
        recognizer?.stopListening()
    }

    /** Ends the recording and drops what was heard. */
    fun cancel() {
        listening = false
        recognizer?.cancel()
    }

    fun destroy() {
        listening = false
        recognizer?.destroy()
    }
}

/**
 * Reads replies aloud, in Arabic or English depending on the reply's script. [onDone] runs on a background thread
 * when the utterance finishes. [onMissingVoice] reports when the phone has no voice for a language.
 */
class Speaker(ctx: Context, private val onMissingVoice: (String) -> Unit = {}) {
    private var ready = false
    private var queued: Pair<String, () -> Unit>? = null
    private val callbacks = HashMap<String, () -> Unit>()

    private val tts: TextToSpeech = TextToSpeech(ctx.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) queued?.let { (t, d) -> speak(t, d) }
        queued = null
    }

    /** Arabic replies get an Arabic voice; everything else the phone's language, or English. */
    private fun pickLanguage(text: String): Boolean {
        val wanted = if (app.jarvis.agent.Lang.isArabic(text)) Locale("ar")
        else Locale.getDefault().takeIf { it.language == "en" } ?: Locale.US
        val result = tts.setLanguage(wanted)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            onMissingVoice(
                if (wanted.language == "ar") "No Arabic voice installed. Open Settings, Text-to-speech, and add Arabic voice data."
                else "No voice installed for ${wanted.displayLanguage}."
            )
            return false
        }
        return true
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { synchronized(callbacks) { callbacks.remove(utteranceId) }?.invoke() }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { synchronized(callbacks) { callbacks.remove(utteranceId) }?.invoke() }
        })
    }

    fun speak(text: String, onDone: () -> Unit = {}) {
        if (!ready) { queued = text to onDone; return }
        if (!pickLanguage(text)) { onDone(); return }
        val id = System.nanoTime().toString()
        synchronized(callbacks) { callbacks[id] = onDone }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    fun stop() = tts.stop()
    fun shutdown() = tts.shutdown()
}

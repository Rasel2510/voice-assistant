package com.ayesha.voice.engine

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Wraps Android's on-device [SpeechRecognizer]. One instance per session; call [start] to begin
 * listening and [stop] to cancel. Results come through the [Listener] callbacks.
 */
class SpeechEngine(context: Context, private val listener: Listener) {

    interface Listener {
        fun onListening()
        fun onPartial(text: String)
        fun onResult(text: String)
        fun onError(message: String)
    }

    @Volatile private var active = false
    private val recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
    private val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }

    init {
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = listener.onListening()
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onPartialResults(partial: Bundle?) {
                val text = partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.takeIf { it.isNotBlank() }
                if (text != null) listener.onPartial(text)
            }

            override fun onResults(results: Bundle?) {
                active = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.takeIf { it.isNotBlank() }
                if (text != null) listener.onResult(text) else listener.onError("I didn't hear anything")
            }

            override fun onError(error: Int) {
                active = false
                val msg = when (error) {
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "I didn't hear anything"
                    SpeechRecognizer.ERROR_NO_MATCH -> "I didn't hear anything"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't hear anything"
                    SpeechRecognizer.ERROR_AUDIO -> "Microphone error"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Speech recognition needs the offline language pack"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission needed"
                    else -> "Speech error ($error)"
                }
                listener.onError(msg)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
    }

    fun start() {
        if (active) return
        active = true
        recognizer.startListening(intent)
    }
    fun stop() { active = false; recognizer.stopListening() }
    fun destroy() { active = false; recognizer.destroy() }
}

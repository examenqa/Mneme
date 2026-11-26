package com.mneme.android.speech

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.MainThread
import java.util.Locale

@MainThread
internal class AndroidOnDeviceSpeech(private val context: Context) : OnDeviceSpeech {
    override fun isAvailable(): Boolean = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    override fun create(languageTag: String): OnDeviceSpeech.Recognizer = AndroidRecognizer(
        context,
        SpeechRecognizer.createOnDeviceSpeechRecognizer(context),
        languageTag,
    )

    private class AndroidRecognizer(
        private val context: Context,
        private val recognizer: SpeechRecognizer,
        private val languageTag: String,
    ) : OnDeviceSpeech.Recognizer {
        private val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

        override fun checkSupport(onResult: (SpeechOutcome?) -> Unit) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                onResult(null)
                return
            }
            recognizer.checkRecognitionSupport(intent, context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                    val installed = recognitionSupport.installedOnDeviceLanguages
                    onResult(
                        if (installed.any { supportsRequestedLocale(it, languageTag) }) null
                        else SpeechOutcome.LANGUAGE_UNAVAILABLE,
                    )
                }

                override fun onError(error: Int) {
                    // Some on-device services cannot run a preflight. Recognition still uses this instance.
                    if (error == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT) onResult(null)
                    else onResult(error.toOutcome())
                }
            })
        }

        override fun start(listener: OnDeviceSpeech.Listener) {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw SecurityException("Microphone permission is unavailable")
            }
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onEndOfSpeech() = listener.endOfSpeech()
                override fun onError(error: Int) = listener.error(error.toOutcome())
                override fun onResults(results: Bundle?) = readText(results, listener, listener::final)
                override fun onPartialResults(partialResults: Bundle?) =
                    readText(partialResults, listener) { if (it != null) listener.partial(it) }
            })
            recognizer.startListening(intent)
        }

        override fun stop() = recognizer.stopListening()

        override fun cancel() = recognizer.cancel()

        override fun destroy() = recognizer.destroy()
    }
}

private fun readText(bundle: Bundle?, listener: OnDeviceSpeech.Listener, receive: (String?) -> Unit) {
    val result = try {
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull { !it.isNullOrBlank() }
    } catch (_: RuntimeException) {
        listener.error(SpeechOutcome.FAILED)
        return
    }
    receive(result)
}

private fun supportsRequestedLocale(installedTag: String, requestedTag: String): Boolean {
    val installed = Locale.forLanguageTag(installedTag.replace('_', '-'))
    val requested = Locale.forLanguageTag(requestedTag)
    return installed == requested || (
        installed.language.isNotEmpty() && installed.language == requested.language &&
            (installed.country.isEmpty() || installed.country == requested.country) &&
            (installed.script.isEmpty() || installed.script == requested.script) &&
            (installed.variant.isEmpty() || installed.variant == requested.variant)
        )
}

private fun Int.toOutcome(): SpeechOutcome = when (this) {
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechOutcome.PERMISSION_DENIED
    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
        SpeechOutcome.LANGUAGE_UNAVAILABLE
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechOutcome.NO_SPEECH
    else -> SpeechOutcome.FAILED
}

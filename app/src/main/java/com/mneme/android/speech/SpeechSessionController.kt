package com.mneme.android.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import com.mneme.android.data.MAX_LEARNING_TEXT_LENGTH
import com.mneme.android.data.isValidLearningText
import java.util.Locale
import java.util.UUID

internal enum class SpeechPhase { IDLE, AWAITING_PERMISSION, CHECKING, LISTENING, TRANSCRIBING }

internal enum class SpeechOutcome {
    COMPLETED,
    PERMISSION_DENIED,
    UNAVAILABLE,
    LANGUAGE_UNAVAILABLE,
    NO_SPEECH,
    FAILED,
    CANCELLED,
    INTERRUPTED,
    TIMED_OUT,
}

internal data class SpeechState(
    val phase: SpeechPhase = SpeechPhase.IDLE,
    val attemptId: String? = null,
    val outcome: SpeechOutcome? = null,
    val languageTag: String? = null,
)

internal fun interface SpeechTimer {
    fun schedule(delayMillis: Long, action: () -> Unit): () -> Unit
}

internal interface OnDeviceSpeech {
    fun isAvailable(): Boolean
    fun create(languageTag: String): Recognizer

    interface Recognizer {
        fun checkSupport(onResult: (SpeechOutcome?) -> Unit)
        fun start(listener: Listener)
        fun stop()
        fun cancel()
        fun destroy()
    }

    interface Listener {
        fun partial(text: String)
        fun final(text: String?)
        fun endOfSpeech()
        fun error(outcome: SpeechOutcome)
    }
}

@MainThread
internal class SpeechSessionController(
    private val speech: OnDeviceSpeech,
    private val timer: SpeechTimer,
    private val onState: (SpeechState) -> Unit,
    private val onTranscript: (attemptId: String, text: String, final: Boolean) -> Unit,
) {
    constructor(
        context: Context,
        onState: (SpeechState) -> Unit,
        onTranscript: (attemptId: String, text: String, final: Boolean) -> Unit,
    ) : this(AndroidOnDeviceSpeech(context.applicationContext), mainThreadTimer(), onState, onTranscript)

    private class Attempt {
        val id: String = UUID.randomUUID().toString()
        val languageTag: String = Locale.getDefault().toLanguageTag()
        var phase = SpeechPhase.IDLE
        var permissionGranted = false
        var recognizer: OnDeviceSpeech.Recognizer? = null
        var lastPartial: String? = null
        var cancelPhaseTimer: (() -> Unit)? = null
        var cancelListeningLimit: (() -> Unit)? = null
    }

    private var active: Attempt? = null
    private var pendingPermissionId: String? = null
    private var resumed = false
    private var closed = false

    fun resume() {
        if (closed) return
        resumed = true
        val attempt = active
        if (attempt?.phase == SpeechPhase.AWAITING_PERMISSION && attempt.permissionGranted) {
            checkSupport(attempt)
        }
    }

    fun pause() {
        resumed = false
        // A permission prompt can pause the activity. No microphone has been opened yet.
        active?.takeUnless { it.phase == SpeechPhase.AWAITING_PERMISSION }
            ?.let { finish(it, SpeechOutcome.INTERRUPTED) }
    }

    fun background() {
        resumed = false
        active?.let { finish(it, SpeechOutcome.INTERRUPTED) }
    }

    fun start(hasPermission: Boolean, requestPermission: () -> Unit) {
        if (!resumed || closed || active != null || pendingPermissionId != null) return
        val attempt = Attempt()
        active = attempt
        if (!canUseRecognizer()) {
            finish(attempt, SpeechOutcome.UNAVAILABLE)
            return
        }
        if (hasPermission) {
            checkSupport(attempt)
        } else {
            publish(attempt, SpeechPhase.AWAITING_PERMISSION)
            if (active !== attempt) return
            pendingPermissionId = attempt.id
            try {
                requestPermission()
            } catch (_: RuntimeException) {
                pendingPermissionId = null
                finish(attempt, SpeechOutcome.FAILED)
            }
        }
    }

    fun permissionResult(granted: Boolean) {
        val id = pendingPermissionId ?: return
        pendingPermissionId = null
        val attempt = active ?: return
        if (attempt.id != id || attempt.phase != SpeechPhase.AWAITING_PERMISSION) return
        if (granted) {
            attempt.permissionGranted = true
            if (resumed) checkSupport(attempt)
        } else {
            finish(attempt, SpeechOutcome.PERMISSION_DENIED)
        }
    }

    fun stop() {
        val attempt = active?.takeIf { it.phase == SpeechPhase.LISTENING } ?: return
        waitForFinal(attempt)
        if (active === attempt) handleRecognizerCall(attempt) { attempt.recognizer?.stop() }
    }

    fun cancel() {
        active?.let { finish(it, SpeechOutcome.CANCELLED) }
    }

    fun close() {
        closed = true
        background()
        pendingPermissionId = null
    }

    private fun canUseRecognizer(): Boolean = try {
        speech.isAvailable()
    } catch (_: RuntimeException) {
        false
    }

    private fun checkSupport(attempt: Attempt) {
        publish(attempt, SpeechPhase.CHECKING)
        if (active !== attempt) return
        val recognizer = try {
            speech.create(attempt.languageTag)
        } catch (_: SecurityException) {
            finish(attempt, SpeechOutcome.PERMISSION_DENIED)
            return
        } catch (_: RuntimeException) {
            finish(attempt, SpeechOutcome.UNAVAILABLE)
            return
        }
        attempt.recognizer = recognizer
        attempt.cancelPhaseTimer = timer.schedule(SUPPORT_WAIT_MILLIS) { finish(attempt, SpeechOutcome.TIMED_OUT) }
        handleRecognizerCall(attempt) {
            recognizer.checkSupport { outcome ->
                if (active === attempt && attempt.phase == SpeechPhase.CHECKING) {
                    if (outcome == null) listen(attempt, recognizer) else finish(attempt, outcome)
                }
            }
        }
    }

    private fun listen(attempt: Attempt, recognizer: OnDeviceSpeech.Recognizer) {
        attempt.cancelPhaseTimer?.invoke()
        attempt.cancelPhaseTimer = null
        publish(attempt, SpeechPhase.LISTENING)
        if (active !== attempt) return
        attempt.cancelListeningLimit = timer.schedule(LISTEN_LIMIT_MILLIS) {
            finish(attempt, SpeechOutcome.TIMED_OUT)
        }
        handleRecognizerCall(attempt) {
            recognizer.start(object : OnDeviceSpeech.Listener {
                override fun partial(text: String) {
                    if (acceptsResults(attempt) && text.isNotBlank() && attempt.lastPartial != text &&
                        isValidLearningText(text, MAX_LEARNING_TEXT_LENGTH)
                    ) {
                        attempt.lastPartial = text
                        onTranscript(attempt.id, text, false)
                    }
                }

                override fun final(text: String?) {
                    if (!acceptsResults(attempt)) return
                    when {
                        text.isNullOrBlank() -> finish(attempt, SpeechOutcome.NO_SPEECH)
                        !isValidLearningText(text, MAX_LEARNING_TEXT_LENGTH) -> finish(attempt, SpeechOutcome.FAILED)
                        else -> finish(attempt, SpeechOutcome.COMPLETED, finalText = text)
                    }
                }

                override fun endOfSpeech() {
                    if (active === attempt && attempt.phase == SpeechPhase.LISTENING) waitForFinal(attempt)
                }

                override fun error(outcome: SpeechOutcome) {
                    if (acceptsResults(attempt)) finish(attempt, outcome)
                }
            })
        }
    }

    private fun acceptsResults(attempt: Attempt): Boolean = active === attempt &&
        (attempt.phase == SpeechPhase.LISTENING || attempt.phase == SpeechPhase.TRANSCRIBING)

    private fun waitForFinal(attempt: Attempt) {
        publish(attempt, SpeechPhase.TRANSCRIBING)
        if (active === attempt) {
            attempt.cancelPhaseTimer = timer.schedule(FINAL_WAIT_MILLIS) { finish(attempt, SpeechOutcome.TIMED_OUT) }
        }
    }

    private fun publish(attempt: Attempt, phase: SpeechPhase) {
        attempt.phase = phase
        onState(SpeechState(phase, attempt.id, languageTag = attempt.languageTag))
    }

    private fun handleRecognizerCall(attempt: Attempt, action: () -> Unit) {
        try {
            action()
        } catch (_: SecurityException) {
            finish(attempt, SpeechOutcome.PERMISSION_DENIED)
        } catch (_: RuntimeException) {
            finish(attempt, SpeechOutcome.FAILED)
        }
    }

    private fun finish(attempt: Attempt, outcome: SpeechOutcome, finalText: String? = null) {
        if (active !== attempt) return
        active = null
        attempt.cancelPhaseTimer?.invoke()
        attempt.cancelListeningLimit?.invoke()
        attempt.recognizer?.let { recognizer ->
            try {
                if (outcome != SpeechOutcome.COMPLETED) recognizer.cancel()
            } catch (_: RuntimeException) {
                // Destroy below even if the recognition service rejects cancellation.
            } finally {
                try {
                    recognizer.destroy()
                } catch (_: RuntimeException) {
                    // The attempt has been invalidated even if the service has disconnected.
                }
            }
        }
        try {
            if (finalText != null) onTranscript(attempt.id, finalText, true)
        } finally {
            onState(SpeechState(attemptId = attempt.id, outcome = outcome, languageTag = attempt.languageTag))
        }
    }

    private companion object {
        const val SUPPORT_WAIT_MILLIS = 3_000L
        const val LISTEN_LIMIT_MILLIS = 60_000L
        const val FINAL_WAIT_MILLIS = 5_000L
    }
}

private fun mainThreadTimer(): SpeechTimer {
    val handler = Handler(Looper.getMainLooper())
    return SpeechTimer { delayMillis, action ->
        val callback = Runnable { action() }
        handler.postDelayed(callback, delayMillis)
        val cancel = { handler.removeCallbacks(callback) }
        cancel
    }
}

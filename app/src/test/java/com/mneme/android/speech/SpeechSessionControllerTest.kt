package com.mneme.android.speech

import com.mneme.android.data.MAX_LEARNING_TEXT_LENGTH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSessionControllerTest {
    @Test
    fun unavailableRecognitionDoesNotRequestPermissionOrOpenRecognizer() {
        val fixture = Fixture(available = false)
        fixture.controller.start(hasPermission = false, fixture::requestPermission)

        assertEquals(SpeechOutcome.UNAVAILABLE, fixture.state.outcome)
        assertEquals(0, fixture.permissionRequests)
        assertTrue(fixture.recognizers.isEmpty())
    }

    @Test
    fun deniedPermissionEndsTheAttemptWithoutOpeningMicrophone() {
        val fixture = Fixture()
        repeat(2) { fixture.controller.start(hasPermission = false, fixture::requestPermission) }
        assertEquals(SpeechPhase.AWAITING_PERMISSION, fixture.state.phase)
        assertEquals(1, fixture.permissionRequests)

        fixture.controller.permissionResult(false)
        fixture.controller.permissionResult(true)

        assertEquals(SpeechOutcome.PERMISSION_DENIED, fixture.state.outcome)
        assertTrue(fixture.recognizers.isEmpty())
    }

    @Test
    fun permissionResultWhilePausedWaitsForResumeAndBackgroundRejectsAnOldGrant() {
        val fixture = Fixture()
        fixture.controller.start(hasPermission = false, fixture::requestPermission)
        fixture.controller.pause()
        fixture.controller.permissionResult(true)
        assertTrue(fixture.recognizers.isEmpty())

        fixture.controller.resume()
        val first = fixture.recognizers.single()
        first.support(null)
        assertEquals(1, first.starts)
        fixture.controller.cancel()

        fixture.controller.start(hasPermission = false, fixture::requestPermission)
        fixture.controller.background()
        fixture.controller.resume()
        fixture.controller.permissionResult(true)

        assertEquals(SpeechOutcome.INTERRUPTED, fixture.state.outcome)
        assertEquals(1, fixture.recognizers.size)
        assertEquals(1, first.destroys)
    }

    @Test
    fun unsupportedLanguageAndUnansweredPreflightNeverStartListening() {
        val fixture = Fixture()
        fixture.controller.start(hasPermission = true, fixture::requestPermission)
        val unsupported = fixture.recognizers.single()
        unsupported.support(SpeechOutcome.LANGUAGE_UNAVAILABLE)

        assertEquals(SpeechOutcome.LANGUAGE_UNAVAILABLE, fixture.state.outcome)
        assertEquals(0, unsupported.starts)
        assertEquals(1, unsupported.destroys)
        unsupported.support(null)
        assertEquals(0, unsupported.starts)

        fixture.controller.start(hasPermission = true, fixture::requestPermission)
        val delayed = fixture.recognizers.last()
        fixture.timer.advance(3_000)
        delayed.support(null)

        assertEquals(SpeechOutcome.TIMED_OUT, fixture.state.outcome)
        assertEquals(0, delayed.starts)
        assertEquals(1, delayed.destroys)
    }

    @Test
    fun stopIsSentOnceAndFinalWaitIsBounded() {
        val fixture = Fixture()
        val recognizer = fixture.beginListening()
        recognizer.listener.partial("Recover this")
        repeat(2) { fixture.controller.stop() }
        recognizer.listener.endOfSpeech()
        assertEquals(1, recognizer.stops)
        assertEquals(SpeechPhase.TRANSCRIBING, fixture.state.phase)

        fixture.timer.advance(4_999)
        assertEquals(0, recognizer.destroys)
        fixture.timer.advance(1)
        recognizer.listener.final("Too late")

        assertEquals(SpeechOutcome.TIMED_OUT, fixture.state.outcome)
        assertEquals(listOf("Recover this" to false), fixture.transcriptText)
        assertEquals(1, recognizer.cancels)
        assertEquals(1, recognizer.destroys)
    }

    @Test
    fun sixtySecondLimitTearsDownEvenWhileWaitingForResult() {
        val fixture = Fixture()
        val recognizer = fixture.beginListening()
        fixture.timer.advance(59_999)
        assertEquals(SpeechPhase.LISTENING, fixture.state.phase)
        fixture.controller.stop()
        fixture.timer.advance(1)

        assertEquals(SpeechOutcome.TIMED_OUT, fixture.state.outcome)
        assertEquals(1, recognizer.cancels)
        assertEquals(1, recognizer.destroys)
    }

    @Test
    fun endpointerAllowsOneFinalAndNeverRestartsListening() {
        val fixture = Fixture()
        val recognizer = fixture.beginListening()
        val firstAttempt = fixture.state.attemptId
        recognizer.listener.partial("First")
        recognizer.listener.partial("First")
        recognizer.listener.endOfSpeech()
        assertEquals(SpeechPhase.TRANSCRIBING, fixture.state.phase)
        fixture.timer.advance(4_999)
        recognizer.listener.final("First final transcript")
        recognizer.listener.final("Duplicate")
        recognizer.listener.partial("Late")
        fixture.timer.advance(90_000)

        assertEquals(SpeechOutcome.COMPLETED, fixture.state.outcome)
        assertEquals(firstAttempt, fixture.state.attemptId)
        assertEquals(listOf("First" to false, "First final transcript" to true), fixture.transcriptText)
        assertEquals(listOf(false, true), fixture.recognizerDestroyedAtDelivery)
        assertEquals(1, recognizer.starts)
        assertEquals(0, recognizer.stops)
        assertEquals(0, recognizer.cancels)
        assertEquals(1, recognizer.destroys)
        assertEquals(1, fixture.recognizers.size)
    }

    @Test
    fun emptyFinalNeverUpgradesTheLastPartialToAnOriginal() {
        val fixture = Fixture()
        val recognizer = fixture.beginListening()
        recognizer.listener.partial("  ")
        recognizer.listener.partial("Incomplete thought")
        recognizer.listener.final(null)

        assertEquals(SpeechOutcome.NO_SPEECH, fixture.state.outcome)
        assertEquals(listOf("Incomplete thought" to false), fixture.transcriptText)
        assertEquals(1, recognizer.destroys)
    }

    @Test
    fun malformedAndOversizeResultsLeaveRecoverablePartial() {
        val fixture = Fixture()
        val recognizer = fixture.beginListening()
        recognizer.listener.partial("Valid first phrase")
        recognizer.listener.partial("Invalid \u0000")
        recognizer.listener.final("a".repeat(MAX_LEARNING_TEXT_LENGTH + 1))

        assertEquals(SpeechOutcome.FAILED, fixture.state.outcome)
        assertEquals(listOf("Valid first phrase" to false), fixture.transcriptText)
        assertEquals(1, recognizer.destroys)
    }

    @Test
    fun cancelAndInterruptionIgnoreLateCallbacksFromOldSessions() {
        val fixture = Fixture()
        val first = fixture.beginListening()
        val firstId = fixture.state.attemptId
        first.listener.partial("Kept after cancel")
        fixture.controller.cancel()
        assertEquals(SpeechOutcome.CANCELLED, fixture.state.outcome)
        assertEquals(1, first.cancels)
        assertEquals(1, first.destroys)

        val second = fixture.beginListening()
        assertNotEquals(firstId, fixture.state.attemptId)
        first.listener.error(SpeechOutcome.FAILED)
        first.listener.partial("Old partial")
        first.listener.final("Old final")
        second.listener.partial("Kept after interruption")
        fixture.controller.pause()
        second.listener.final("Unwanted final")
        fixture.controller.background()
        fixture.controller.resume()

        assertEquals(SpeechOutcome.INTERRUPTED, fixture.state.outcome)
        assertEquals(1, second.cancels)
        assertEquals(1, second.destroys)
        assertEquals(listOf("Kept after cancel" to false, "Kept after interruption" to false), fixture.transcriptText)
        assertEquals(2, fixture.recognizers.size)
    }

    @Test
    fun providerErrorPreservesPartialAndDestroysWhenCancelFails() {
        val fixture = Fixture()
        val recognizer = fixture.beginListening()
        recognizer.cancelFails = true
        recognizer.listener.partial("Recover before failure")
        recognizer.listener.error(SpeechOutcome.FAILED)

        assertEquals(SpeechOutcome.FAILED, fixture.state.outcome)
        assertEquals(listOf("Recover before failure" to false), fixture.transcriptText)
        assertEquals(1, recognizer.cancels)
        assertEquals(1, recognizer.destroys)
    }

    private class Fixture(available: Boolean = true) {
        val timer = FakeTimer()
        val recognizers = mutableListOf<FakeRecognizer>()
        val transcriptText = mutableListOf<Pair<String, Boolean>>()
        val recognizerDestroyedAtDelivery = mutableListOf<Boolean>()
        var state = SpeechState()
            private set
        var permissionRequests = 0
            private set
        val controller = SpeechSessionController(
            speech = object : OnDeviceSpeech {
                override fun isAvailable() = available
                override fun create(languageTag: String): OnDeviceSpeech.Recognizer =
                    FakeRecognizer().also(recognizers::add)
            },
            timer = timer,
            onState = { state = it },
            onTranscript = { attemptId, text, final ->
                assertEquals(state.attemptId, attemptId)
                transcriptText += text to final
                recognizerDestroyedAtDelivery += recognizers.last().destroys > 0
            },
        ).also { it.resume() }

        fun requestPermission() {
            permissionRequests++
        }

        fun beginListening(): FakeRecognizer {
            controller.start(hasPermission = true, ::requestPermission)
            val recognizer = recognizers.last()
            recognizer.support(null)
            assertEquals(SpeechPhase.LISTENING, state.phase)
            return recognizer
        }
    }

    private class FakeRecognizer : OnDeviceSpeech.Recognizer {
        lateinit var support: (SpeechOutcome?) -> Unit
        lateinit var listener: OnDeviceSpeech.Listener
        var starts = 0
        var stops = 0
        var cancels = 0
        var destroys = 0
        var cancelFails = false

        override fun checkSupport(onResult: (SpeechOutcome?) -> Unit) {
            support = onResult
        }

        override fun start(listener: OnDeviceSpeech.Listener) {
            starts++
            this.listener = listener
        }

        override fun stop() {
            stops++
        }

        override fun cancel() {
            cancels++
            if (cancelFails) error("Disconnected")
        }

        override fun destroy() {
            destroys++
        }
    }

    private class FakeTimer : SpeechTimer {
        private class Deadline(val time: Long, val action: () -> Unit)
        private val queue = mutableListOf<Deadline>()
        private var now = 0L

        override fun schedule(delayMillis: Long, action: () -> Unit): () -> Unit {
            val deadline = Deadline(now + delayMillis, action)
            queue.add(deadline)
            return { queue.remove(deadline) }
        }

        fun advance(deltaMillis: Long) {
            val target = now + deltaMillis
            while (true) {
                val next = queue.filter { it.time <= target }.minByOrNull(Deadline::time) ?: break
                now = next.time
                queue.remove(next)
                next.action()
            }
            now = target
        }
    }
}

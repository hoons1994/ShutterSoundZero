package io.github.hoons1994.shuttersoundzero.pairing

import io.github.hoons1994.shuttersoundzero.service.OperationGeneration
import io.github.hoons1994.shuttersoundzero.core.adb.AdbConnectionFailedException
import io.github.hoons1994.shuttersoundzero.core.adb.AdbServiceNotFoundException
import io.github.hoons1994.shuttersoundzero.core.adb.AdbConnectionResolver
import javax.net.ssl.SSLHandshakeException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PairingWorkflowTest {
    @Test fun cancelledPairingFailureCannotPublishWhileReplacementIsRunning() = runTest {
        for (throws in listOf(false, true)) {
            val oldResult = CompletableDeferred<Unit>()
            val replacementResult = CompletableDeferred<Unit>()
            val events = mutableListOf<Pair<String, PairingEvent>>()
            var oldReturned = false
            val old = launch {
                PairingWorkflow({ 37123 }, { _, _ ->
                    withContext(NonCancellable) { oldResult.await() }
                    oldReturned = true
                    if (throws) throw IOException("late A failure")
                    Result.failure(IOException("late A failure"))
                }, { error("cancelled A must not apply") }).run("123456") { events += "A" to it }
            }
            runCurrent()
            old.cancel()
            val replacement = launch {
                PairingWorkflow({ 37124 }, { _, _ ->
                    replacementResult.await()
                    Result.success(Unit)
                }, { Result.success(Unit) }).run("654321") { events += "B" to it }
            }
            runCurrent()
            assertEquals(listOf("A" to PairingEvent.PairingStarted, "B" to PairingEvent.PairingStarted), events)
            val beforeLateFailure = events.toList()
            oldResult.complete(Unit)
            old.join()
            assertTrue(oldReturned)
            assertTrue(old.isCancelled)
            assertTrue(replacement.isActive)
            assertEquals(beforeLateFailure, events)
            replacementResult.complete(Unit)
            replacement.join()
            assertEquals("B" to PairingEvent.ApplySucceeded, events.last())
        }
    }

    @Test fun cancelledPairingResultsCannotOverwriteCompletedReplacement() = runTest {
        for (resultKind in listOf("success", "failure", "exception")) {
            val oldResult = CompletableDeferred<Unit>()
            val events = mutableListOf<Pair<String, PairingEvent>>()
            var oldReturned = false
            val old = launch {
                PairingWorkflow({ 37123 }, { _, _ ->
                    withContext(NonCancellable) { oldResult.await() }
                    oldReturned = true
                    when (resultKind) {
                        "success" -> Result.success(Unit)
                        "failure" -> Result.failure(IOException("late A failure"))
                        else -> throw IOException("late A exception")
                    }
                }, { error("cancelled A must not apply") }).run("123456") { events += "A" to it }
            }
            runCurrent()
            old.cancel()
            PairingWorkflow({ 37124 }, { _, _ -> Result.success(Unit) },
                { Result.success(Unit) }).run("654321") { events += "B" to it }
            assertEquals("B" to PairingEvent.ApplySucceeded, events.last())
            val completedState = events.toList()
            oldResult.complete(Unit)
            old.join()
            assertTrue(oldReturned)
            assertTrue(old.isCancelled)
            assertEquals(completedState, events)
        }
    }

    @Test fun restoreTargetSurvivesRePairingConnectionRetryAndManualApplyRetry() = runTest {
        val targets = mutableListOf<Boolean>()
        var calls = 0
        val workflow = PairingWorkflow({ 37123 }, { _, _ -> Result.success(Unit) }, { target ->
            targets += target
            if (++calls == 1) Result.failure(AdbServiceNotFoundException()) else Result.success(Unit)
        }, targetMuted = false)
        val events = mutableListOf<PairingEvent>()
        workflow.run("123456", events::add)
        assertTrue(events.last() is PairingEvent.ApplyFailed)
        workflow.retryApply(events::add)
        assertEquals(listOf(false, false), targets)
        assertEquals(PairingEvent.ApplySucceeded, events.last())
    }

    @Test fun initialSetupStillDefaultsToMute() = runTest {
        var target: Boolean? = null
        PairingWorkflow({ 37123 }, { _, _ -> Result.success(Unit) }, {
            target = it
            Result.success(Unit)
        }).run("123456") { }
        assertEquals(true, target)
    }

    @Test fun slowPairingLeavesEnoughTimeForBothConnectionDiscoveryAttempts() = runTest {
        var attempts = 0
        var paired = 0
        val events = mutableListOf<PairingEvent>()
        PairingWorkflow({ 37123 }, { _, _ ->
            paired++
            delay(12_000)
            Result.success(Unit)
        }, {
            AdbConnectionResolver.resolve(emptyList(), { true }, {
                attempts++
                delay(7_000)
                if (attempts == 1) null else 41000
            })
            Result.success(Unit)
        }).run("123456", events::add)
        assertEquals(1, paired)
        assertEquals(2, attempts)
        assertEquals(28_300L, currentTime)
        assertEquals(PairingEvent.ApplySucceeded, events.last())
    }

    @Test fun rejectedIdentityStopsBothInitialAndManualApplyWithoutAutomaticRetry() = runTest {
        for (cause in listOf(SSLHandshakeException("Rejected"), SecurityException("Unverified"))) {
            val failure = AdbConnectionFailedException(cause)
            val events = mutableListOf<PairingEvent>()
            var attempts = 0
            val workflow = PairingWorkflow({ 37123 }, { _, _ -> Result.success(Unit) }, {
                attempts++
                Result.failure(failure)
            })
            workflow.run("123456", events::add)
            assertEquals(1, attempts)
            assertEquals(PairingEvent.ApplyFailed(failure), events.last())
            workflow.retryApply(events::add)
            assertEquals(2, attempts)
            assertEquals(PairingEvent.ApplyFailed(failure), events.last())
        }
    }

    @Test fun transientConnectionFailureCanStillRecoverWithoutRepeatingPairing() = runTest {
        var attempts = 0
        val events = mutableListOf<PairingEvent>()
        PairingWorkflow({ null }, { _, _ -> error("Already paired") }, {
            AdbConnectionResolver.resolve(emptyList(), { ++attempts == 2 }, { 41000 })
            Result.success(Unit)
        }).retryApply(events::add)
        assertEquals(2, attempts)
        assertEquals(listOf(PairingEvent.ApplyStarted, PairingEvent.ApplySucceeded), events)
    }

    @Test fun discoveryFailureRetriesApplyWithoutPairingAgain() = runTest {
        var pairs = 0
        var applies = 0
        val events = mutableListOf<PairingEvent>()
        PairingWorkflow({ 37123 }, { _, _ -> pairs++; Result.success(Unit) }, {
            AdbConnectionResolver.resolve(emptyList(), { true }, { if (++applies == 1) null else 41000 })
            Result.success(Unit)
        }).run("123456", events::add)
        assertEquals(1, pairs)
        assertEquals(2, applies)
        assertEquals(PairingEvent.ApplySucceeded, events.last())
    }

    @Test fun manualRetryDoesNotNeedCodeOrPairingPortAndIsBounded() = runTest {
        val failure = AdbServiceNotFoundException()
        val events = mutableListOf<PairingEvent>()
        var applies = 0
        PairingWorkflow({ error("must not discover pairing") }, { _, _ -> error("must not pair") }, {
            applies++
            Result.failure(failure)
        }).retryApply(events::add)
        assertEquals(1, applies)
        assertEquals(PairingEvent.ApplyFailed(failure), events.last())
        assertFalse(events.contains(PairingEvent.PairingStarted))
    }

    @Test fun cancellationWhileWaitingForRetryDoesNotApplyAgain() = runTest {
        var applies = 0
        val job = launch {
            PairingWorkflow({ null }, { _, _ -> error("must not pair") }, {
                AdbConnectionResolver.resolve(emptyList(), { true }, { applies++; null })
                Result.success(Unit)
            }).retryApply { }
        }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(1, applies)
    }

    @Test fun discoveredPortIsUsedAndApplyFollowsSuccessfulPairing() = runTest {
        val events = mutableListOf<PairingEvent>()
        var applied = false
        PairingWorkflow({ 37123 }, { port, code ->
            assertEquals(37123, port)
            assertEquals("123456", code)
            Result.success(Unit)
        }, { applied = true; Result.success(Unit) }).run("123456", events::add)
        assertTrue(applied)
        assertEquals(300L, currentTime)
        assertEquals(listOf(PairingEvent.PairingStarted, PairingEvent.PairingSucceeded,
            PairingEvent.ApplyStarted, PairingEvent.ApplySucceeded), events)
    }

    @Test fun missingOrInvalidPortTimesOutWithoutTryingToPair() = runTest {
        for (port in listOf(null, 0, 65536)) {
            val events = mutableListOf<PairingEvent>()
            PairingWorkflow({ port }, { _, _ -> error("must not pair") },
                { error("must not apply") }).run("123456", events::add)
            assertEquals(listOf(PairingEvent.DiscoveryTimedOut), events)
        }
        assertEquals(9000L, currentTime)
    }

    @Test fun latePortRequiresFreshSubmissionInsteadOfSilentlyReusingTheTimedOutCode() = runTest {
        var port: Int? = null
        val events = mutableListOf<PairingEvent>()
        val submitted = mutableListOf<String>()
        val targets = mutableListOf<Boolean>()
        val workflow = PairingWorkflow({ port }, { _, code ->
            submitted += code
            Result.success(Unit)
        }, { target -> targets += target; Result.success(Unit) }, targetMuted = false)
        workflow.run("123456", events::add)
        assertEquals(3_000L, currentTime)
        assertEquals(listOf(PairingEvent.DiscoveryTimedOut), events)
        port = 37123
        advanceTimeBy(500)
        assertTrue(submitted.isEmpty())
        workflow.run("654321", events::add)
        assertEquals(listOf("654321"), submitted)
        assertEquals(listOf(false), targets)
        assertEquals(PairingEvent.ApplySucceeded, events.last())
    }

    @Test fun portDiscoveredDuringWaitCanCompleteSetup() = runTest {
        var port: Int? = null
        val events = mutableListOf<PairingEvent>()
        val job = launch {
            PairingWorkflow({ port }, { _, _ -> Result.success(Unit) },
                { Result.success(Unit) }).run("123456", events::add)
        }
        runCurrent()
        advanceTimeBy(400)
        port = 37123
        job.join()
        assertEquals(PairingEvent.ApplySucceeded, events.last())
    }

    @Test fun pairingFailureDoesNotApplyAndRetainsOriginalCause() = runTest {
        val failure = IOException("pair denied")
        val events = mutableListOf<PairingEvent>()
        PairingWorkflow({ 37123 }, { _, _ -> Result.failure(failure) },
            { error("must not apply") }).run("123456", events::add)
        assertEquals(listOf(PairingEvent.PairingStarted, PairingEvent.PairingFailed(failure)), events)
    }

    @Test fun applyFailureIsDistinctFromPairingFailure() = runTest {
        val failure = IOException("verify failed")
        val events = mutableListOf<PairingEvent>()
        PairingWorkflow({ 37123 }, { _, _ -> Result.success(Unit) },
            { Result.failure(failure) }).run("123456", events::add)
        assertEquals(PairingEvent.ApplyFailed(failure), events.last())
        assertFalse(events.contains(PairingEvent.ApplySucceeded))
    }

    @Test fun retryReportsFiveRealSearchesAndKeepsTheLastFailure() = runTest {
        val events = mutableListOf<PairingEvent>()
        val searches = mutableListOf<Int>()
        val failure = AdbServiceNotFoundException()
        PairingWorkflow({ error("no pairing") }, { _, _ -> error("no pairing") }, {
            try {
                AdbConnectionResolver.resolve(emptyList(), { error("no endpoint") },
                    discover = { delay(7_000); throw failure }, onSearch = { searches += it })
                error("No endpoint expected")
            } catch (error: AdbServiceNotFoundException) {
                Result.failure(error)
            }
        }).retryApply(events::add)
        assertEquals(listOf(1, 2, 3, 4, 5), searches)
        assertEquals(43_000L, currentTime)
        assertEquals(PairingEvent.ApplyFailed(failure), events.last())
    }

    @Test fun neitherSetupNorRetryCutsOffAnActiveOperation() = runTest {
        val events = mutableListOf<PairingEvent>()
        var pairs = 0
        val workflow = PairingWorkflow({ 37123 }, { _, _ -> pairs++; Result.success(Unit) },
            { delay(85_000); Result.success(Unit) })
        workflow.run("123456", events::add)
        assertEquals(PairingEvent.ApplySucceeded, events.last())
        events.clear()
        workflow.retryApply(events::add)
        assertEquals(1, pairs)
        assertEquals(listOf(PairingEvent.ApplyStarted, PairingEvent.ApplySucceeded), events)
    }

    @Test fun serviceCancellationDoesNotReportFailureOrTimeout() = runTest {
        val events = mutableListOf<PairingEvent>()
        val job = launch {
            PairingWorkflow({ 37123 }, { _, _ -> awaitCancellation() },
                { error("must not apply") }).run("123456", events::add)
        }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(listOf(PairingEvent.PairingStarted), events)
    }

    @Test fun replacedGenerationCannotPublishSuccessOrContinueApply() = runTest {
        val generation = OperationGeneration()
        val token = generation.next()
        val events = mutableListOf<PairingEvent>()
        val workflow = PairingWorkflow({ 37123 }, { _, _ ->
            generation.invalidate()
            Result.success(Unit)
        }, { error("stale workflow must not apply") })
        try {
            workflow.run("123456") { event ->
                if (!generation.runIfCurrent(token) { events += event }) {
                    throw CancellationException("stale workflow")
                }
            }
            fail("expected cancellation")
        } catch (_: CancellationException) {
            assertEquals(listOf(PairingEvent.PairingStarted), events)
        }
    }

    @Test fun unexpectedExceptionIsReportedWithOriginalCause() = runTest {
        val failure = IllegalStateException("unavailable")
        val events = mutableListOf<PairingEvent>()
        PairingWorkflow({ throw failure }, { _, _ -> error("must not pair") },
            { error("must not apply") }).run("123456", events::add)
        val reported = (events.single() as PairingEvent.Failed).error
        assertEquals(failure.javaClass, reported.javaClass)
        assertEquals(failure.message, reported.message)
        // Coroutine stack-trace recovery may copy the exception and retain it as the cause.
        assertTrue(generateSequence<Throwable>(reported) { it.cause }.any { it === failure })
    }
}

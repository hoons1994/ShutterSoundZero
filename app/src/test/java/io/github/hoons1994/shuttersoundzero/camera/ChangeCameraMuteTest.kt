package io.github.hoons1994.shuttersoundzero.camera

import io.github.hoons1994.shuttersoundzero.core.coordination.CameraMuteOperationGate
import io.github.hoons1994.shuttersoundzero.core.coordination.CameraOperationBusyException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChangeCameraMuteTest {
    @Test fun overlappingScreensAndNotificationRetryNeverQueueASecondWrite() = runTest {
        var writes = 0
        var verified = 0
        var cleaned = 0
        fun screen() = ChangeCameraMute(
            apply = { _, _ -> writes++; Result.success(Unit) },
            verify = { if (++verified == 1) awaitCancellation() else true },
            disableWirelessDebugging = { cleaned++; Result.success(Unit) }
        )
        val first = launch { screen()(true) }
        runCurrent()
        assertEquals(1, writes)
        assertNull(CameraMuteOperationGate.tryBeginRequest())
        for (target in listOf(true, false)) {
            assertTrue(screen()(target).exceptionOrNull() is CameraOperationBusyException)
        }
        assertEquals(1, writes)
        first.cancelAndJoin()
        assertEquals(0, cleaned)
        assertTrue(screen()(false).isSuccess)
        assertEquals(2, writes)
        assertEquals(1, cleaned)
        assertFalse(CameraMuteOperationGate.isRequestActive)
    }

    @Test fun pairingOwnsTheSlotUntilCleanupAndStaleReleaseIsIgnored() = runTest {
        val change = ChangeCameraMute(
            apply = { _, _ -> error("duplicate write") },
            verify = { error("duplicate verification") },
            disableWirelessDebugging = { error("duplicate cleanup") }
        )
        val pairing = requireNotNull(CameraMuteOperationGate.tryBeginRequest())
        try {
            assertTrue(change(true).exceptionOrNull() is CameraOperationBusyException)
        } finally {
            pairing.close()
        }
        val replacement = requireNotNull(CameraMuteOperationGate.tryBeginRequest())
        try {
            pairing.close()
            assertTrue(CameraMuteOperationGate.isRequestActive)
            assertTrue(change(false).exceptionOrNull() is CameraOperationBusyException)
        } finally {
            replacement.close()
        }
    }

    @Test fun thrownCleanupFailureRetainsVerifiedResultAndExactTarget() = runTest {
        for (muted in listOf(true, false)) {
            val failure = SecurityException("permission check unavailable")
            val completed = mutableListOf<Boolean>()
            val change = ChangeCameraMute(
                { _, _ -> Result.success(Unit) }, { true }, { throw failure },
                onApplied = { completed += it }
            )
            val result = change(muted).getOrThrow()
            assertSame(failure, result.wirelessCleanup.exceptionOrNull())
            assertEquals(listOf(muted), completed)
        }
    }

    @Test fun cleanupCancellationRemainsCancellation() = runTest {
        val cancellation = CancellationException("cleanup cancelled")
        val change = ChangeCameraMute(
            { _, _ -> Result.success(Unit) }, { true }, { throw cancellation },
            onApplied = { error("Cancelled operation must not publish completion") }
        )
        try {
            change(true)
            fail("Expected cancellation")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }

    @Test fun verifiedCompletionNotifiesWithExactTargetAfterCleanup() = runTest {
        for (muted in listOf(true, false)) {
            val events = mutableListOf<String>()
            val change = ChangeCameraMute(
                apply = { it, _ -> events += "apply:$it"; Result.success(Unit) },
                verify = { events += "verify:$it"; true },
                disableWirelessDebugging = { events += "cleanup"; Result.success(Unit) },
                onApplied = { events += "completed:$it" }
            )
            assertTrue(change(muted).isSuccess)
            assertEquals(listOf("apply:$muted", "verify:$muted", "cleanup", "completed:$muted"), events)
        }
    }

    @Test fun failedOrUnverifiedChangeCannotQueueAnInvitation() = runTest {
        for (applySucceeds in listOf(true, false)) {
            val completed = mutableListOf<Boolean>()
            val change = ChangeCameraMute(
                apply = { _, _ -> if (applySucceeds) Result.success(Unit) else Result.failure(IOException()) },
                verify = { false },
                disableWirelessDebugging = { error("Must not clean up") },
                onApplied = { completed += it }
            )
            assertTrue(change(true).isFailure)
            assertTrue(completed.isEmpty())
        }
    }

    @Test fun cleanupFailureStillNotifiesVerifiedMuteCompletion() = runTest {
        val completed = mutableListOf<Boolean>()
        val change = ChangeCameraMute(
            { _, _ -> Result.success(Unit) }, { true }, { Result.failure(IOException("cleanup failed")) },
            onApplied = { completed += it }
        )
        assertTrue(change(true).isSuccess)
        assertEquals(listOf(true), completed)
    }

    @Test fun cancellingVerificationCannotQueueAnInvitation() = runTest {
        val completed = mutableListOf<Boolean>()
        val change = ChangeCameraMute(
            { _, _ -> Result.success(Unit) }, { awaitCancellation() }, { error("Must not clean up") },
            onApplied = { completed += it }
        )
        val job = launch { change(true) }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(completed.isEmpty())
    }

    @Test fun bothMuteAndRestoreConfirmBeforeCleanup() = runTest {
        for (muted in listOf(true, false)) {
            val calls = mutableListOf<String>()
            val change = ChangeCameraMute(
                apply = { it, _ -> calls += "apply:$it"; Result.success(Unit) },
                verify = { calls += "verify:$it"; true },
                disableWirelessDebugging = { calls += "cleanup"; Result.success(Unit) }
            )
            assertTrue(change(muted).getOrThrow().wirelessCleanup.isSuccess)
            assertEquals(listOf("apply:$muted", "verify:$muted", "cleanup"), calls)
        }
    }

    @Test fun failedApplyPreservesCauseAndDoesNotVerifyOrCleanup() = runTest {
        val failure = IOException("connection")
        val change = ChangeCameraMute(
            { _, _ -> Result.failure(failure) }, { error("must not verify") }, { error("must not clean up") }
        )
        assertSame(failure, change(true).exceptionOrNull())
    }

    @Test fun stateMismatchKeepsWirelessDebuggingAvailableForRecovery() = runTest {
        val change = ChangeCameraMute(
            { _, _ -> Result.success(Unit) }, { false }, { error("must not clean up") }
        )
        assertTrue(change(true).exceptionOrNull() is IOException)
    }

    @Test fun cleanupFailureStillReportsAppliedCameraSetting() = runTest {
        val failure = SecurityException("cleanup denied")
        val change = ChangeCameraMute(
            { _, _ -> Result.success(Unit) }, { true }, { Result.failure(failure) }
        )
        assertSame(failure, change(false).getOrThrow().wirelessCleanup.exceptionOrNull())
    }

    @Test fun cancellingVerificationCannotTurnOffWirelessDebugging() = runTest {
        val change = ChangeCameraMute(
            { _, _ -> Result.success(Unit) }, { awaitCancellation() }, { error("must not clean up") }
        )
        val job = launch { change(true) }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
    }

    @Test fun cancellationIsNotConvertedToAnOrdinaryFailure() = runTest {
        val cancellation = CancellationException("cancelled")
        val change = ChangeCameraMute(
            { _, _ -> throw cancellation }, { error("must not verify") }, { error("must not clean up") }
        )
        try {
            change(true)
            fail("expected cancellation")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }
}

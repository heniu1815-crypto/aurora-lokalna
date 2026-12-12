package dev.nanochat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class EngineStabilityTest {
    @Test fun neverStartsBeforePreviousRuntimeUnloads() = runBlocking {
        val blocked = CompletableDeferred<Unit>()
        val stages = mutableListOf<String>()
        val transaction = async {
            EngineHandoff.run(
                release = { stages += "releasing"; blocked.await(); stages += "released" },
                activate = { stages += "started" },
                commit = { stages += "saved" },
                discardCandidate = { fail("unexpected discard") },
                restore = { fail("unexpected restore") },
            )
        }
        yield()
        assertEquals(listOf("releasing"), stages)
        blocked.complete(Unit)
        transaction.await()
        assertEquals(listOf("releasing", "released", "started", "saved"), stages)
    }

    @Test fun candidateFailureClosesCandidateAndRestoresWithoutSaving() = runBlocking {
        val stages = mutableListOf<String>()
        val failure = runCatching {
            EngineHandoff.run(
                release = { stages += "release" }, activate = { error("bad candidate") },
                commit = { fail("candidate incorrectly committed") },
                discardCandidate = { stages += "discard" }, restore = { stages += "restore" },
            )
        }.exceptionOrNull()
        assertEquals("bad candidate", failure?.message)
        assertEquals(listOf("release", "discard", "restore"), stages)
    }

    @Test fun releaseFailureStartsNothingIncludingFallback() = runBlocking {
        val failure = runCatching {
            EngineHandoff.run(
                release = { error("old runtime still active") },
                activate = { fail("unsupported overlapping load") },
                commit = { fail("unexpected commit") },
                discardCandidate = { fail("nothing to discard") },
                restore = { fail("old runtime still active") },
            )
        }.exceptionOrNull()
        assertEquals("old runtime still active", failure?.message)
    }

    @Test fun viewModelCancellationDoesNotStartFallback() = runBlocking {
        val failure = runCatching {
            EngineHandoff.run(
                release = {}, activate = { throw CancellationException() },
                commit = { fail("unexpected commit") }, discardCandidate = { fail("VM gone") },
                restore = { fail("VM gone") },
            )
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }

    @Test fun refusesLowRamAndReleasesOnlyAboveHeadroomThreshold() {
        val mib = 1024L * 1024
        assertFalse(EngineHandoff.memoryAllowsLoad(4000 * mib, 256 * mib, true))
        assertFalse(EngineHandoff.memoryAllowsLoad(511 * mib, 256 * mib, false))
        assertTrue(EngineHandoff.memoryAllowsLoad(512 * mib, 256 * mib, false))
        assertFalse(EngineHandoff.memoryAllowsLoad(0L, 256 * mib, false))
        assertFalse(EngineHandoff.memoryAllowsLoad(1500 * mib, 256 * mib, false, 1000 * mib))
        assertTrue(EngineHandoff.memoryAllowsLoad(1600 * mib, 256 * mib, false, 1000 * mib))
    }

    @Test fun readyMemoryProceedsWithoutWaiting() = runBlocking {
        var reads = 0
        assertTrue(EngineHandoff.awaitRecoveredMemory(
            canLoad = { reads++; true },
            pause = { fail("no waiting when already safe") },
        ))
        assertEquals(1, reads)
    }

    @Test fun tpuReleaseWaitsForFullGgufBudgetNotJustBaseReserve() = runBlocking {
        val mib = 1024L * 1024L
        val samples = listOf(550L, 1142L, 1479L, 1755L)
        var sample = 0
        val loaded = EngineHandoff.awaitRecoveredMemory(
            canLoad = { EngineHandoff.memoryAllowsLoad(samples[sample] * mib, 256 * mib, false, 1066 * mib) },
            pause = { sample++ },
        )
        assertTrue(loaded)
        assertEquals(3, sample)
    }

    @Test fun sustainedLowMemoryDoesNotLoadAndRollsBackOnce() = runBlocking {
        var reads = 0
        var waits = 0
        val stages = mutableListOf<String>()
        val failed = runCatching {
            EngineHandoff.run(
                release = { stages += "release" },
                activate = {
                    check(EngineHandoff.awaitRecoveredMemory(
                        canLoad = { reads++; false },
                        pause = { waits++ },
                    ))
                    stages += "native load"
                },
                commit = { stages += "commit" },
                discardCandidate = { stages += "discard" },
                restore = { stages += "restore" },
            )
        }
        assertTrue(failed.isFailure)
        assertEquals(listOf("release", "discard", "restore"), stages)
        assertEquals(16, waits)
        assertEquals(17, reads)
    }

    @Test fun cancelledMemoryWaitStopsBeforeAnotherRead() = runBlocking {
        var reads = 0
        val failed = runCatching {
            EngineHandoff.awaitRecoveredMemory(
                canLoad = { reads++; false },
                pause = { throw CancellationException("screen closed") },
            )
        }
        assertTrue(failed.exceptionOrNull() is CancellationException)
        assertEquals(1, reads)
    }

    @Test fun cancellationBeforeStartNeverBindsHandle() {
        val control = GgufReplyAbort()
        control.requestStop()
        assertFalse(control.bind(7))
        control.signal { fail("no handle to signal") }
    }

    @Test fun stopsLiveHandleButNeverSignalsItAfterWorkerUnbinds() {
        val control = GgufReplyAbort()
        val cancelled = mutableListOf<Long>()
        assertTrue(control.bind(7))
        control.signal(cancelled::add)
        assertTrue(cancelled.isEmpty())
        control.requestStop()
        control.signal(cancelled::add)
        control.unbind()
        control.signal(cancelled::add)
        assertEquals(listOf(7L), cancelled)
    }

    @Test fun verifiesActualProbeContentNotOnlyNonEmptyOutput() {
        val (word, digit) = ModelProbeContract.cases
        assertTrue(ModelProbeContract.accepts(" OK\n", word))
        assertTrue(ModelProbeContract.accepts("7", digit))
        assertFalse(ModelProbeContract.accepts("OK but no", word))
        assertFalse(ModelProbeContract.accepts("<|user|>", word))
        assertFalse(ModelProbeContract.accepts("OK", digit))
        assertFalse(ModelProbeContract.accepts("", digit))
    }
}

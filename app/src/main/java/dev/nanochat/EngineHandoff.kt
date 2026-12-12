package dev.nanochat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/** Never activate a candidate or recover a previous engine before all releases finish. */
internal object EngineHandoff {
    suspend fun run(
        release: suspend () -> Unit,
        activate: suspend () -> Unit,
        commit: () -> Unit,
        discardCandidate: suspend () -> Unit,
        restore: suspend () -> Unit,
    ) {
        release()
        try {
            activate()
            commit()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            try {
                discardCandidate()
                restore()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (restoreFailed: Exception) {
                e.addSuppressed(restoreFailed)
            }
            throw e
        }
    }

    /** Wait only before opening a native handle; cancellation propagates to the caller. */
    suspend fun awaitRecoveredMemory(
        canLoad: () -> Boolean,
        pause: suspend () -> Unit = { kotlinx.coroutines.delay(250L) },
    ): Boolean {
        repeat(16) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (canLoad()) return true
            pause()
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        return canLoad()
    }

    /** Available bytes are a signal, not a reservation or a prediction of model footprint. */
    fun memoryAllowsLoad(available: Long, threshold: Long, low: Boolean, modelBytes: Long = 0): Boolean {
        val margin = 256L * 1024 * 1024
        if (low || threshold < 0 || available < threshold || modelBytes < 0) return false
        val headroom = available - threshold
        return headroom >= margin && headroom - margin >= modelBytes
    }
}

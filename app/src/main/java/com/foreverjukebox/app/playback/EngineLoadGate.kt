package com.foreverjukebox.app.playback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps main-thread resets of the engine and autocanonizer out of the off-main work that loads
 * them. A reset that arrives during the work runs right after it. Call every function on main.
 */
class EngineLoadGate {
    private val mutex = Mutex()
    private var working = false
    private var resetCount = 0
    private val deferredResets = mutableListOf<() -> Unit>()

    /**
     * Runs [work] on [Dispatchers.Default], one at a time. Returns null when a [reset] came after
     * this call, while the work waited or ran; a work still waiting then does not run.
     */
    suspend fun <T : Any> run(work: () -> T): T? {
        val tokenAtCall = token()
        return mutex.withLock {
            if (!isCurrent(tokenAtCall)) return null
            working = true
            try {
                val result = withContext(Dispatchers.Default) { work() }
                result.takeIf { isCurrent(tokenAtCall) }
            } finally {
                // Runs on main after the work ends, also when the caller was cancelled or the work threw.
                working = false
                runDeferredResets()
            }
        }
    }

    /** Changes with every [reset]; a caller that suspends after [run] checks it with [isCurrent] before it commits. */
    fun token(): Int = resetCount

    fun isCurrent(token: Int): Boolean = token == resetCount

    /** Runs [reset] now, or right after the running work. Every work called before it returns null. */
    fun reset(reset: () -> Unit) {
        resetCount += 1
        if (working) {
            deferredResets += reset
        } else {
            reset()
        }
    }

    // Every queued reset runs even when one throws; the first failure is rethrown after the last.
    @Suppress("TooGenericExceptionCaught")
    private fun runDeferredResets() {
        val resets = deferredResets.toList()
        deferredResets.clear()
        var failure: Throwable? = null
        for (reset in resets) {
            try {
                reset()
            } catch (error: Throwable) {
                val first = failure
                if (first == null) failure = error else first.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }
}

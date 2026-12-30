package com.xylora.app.data.network

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

private fun nowMs(): Long = System.nanoTime() / 1_000_000

/**
 * One identity recovery for all concurrent resolves. A resolve that was gated on an
 * identity someone else already replaced just retries. Repeated gates back off
 * (15 s doubling to 5 min) instead of changing identity again and again.
 */
internal class GateGovernor {
    private val lock = Mutex()
    private var strikes = 0
    private var blockedUntil = 0L

    /** True when the caller should retry. */
    suspend fun recover(seenEpoch: Int, currentEpoch: () -> Int, action: suspend () -> Unit): Boolean =
        lock.withLock {
            when {
                currentEpoch() != seenEpoch -> true
                nowMs() < blockedUntil -> false
                else -> {
                    strikes = (strikes + 1).coerceAtMost(6)
                    action()
                    blockedUntil = nowMs() + (15_000L shl (strikes - 1)).coerceAtMost(300_000L)
                    true
                }
            }
        }

    suspend fun onSuccess() = lock.withLock {
        strikes = 0
        blockedUntil = 0L
    }
}

/**
 * Remembers which clients keep failing. Penalties halve every 10 minutes, so a
 * demoted client gets its place back without a restart.
 */
internal class ClientHealth {
    private data class Penalty(val value: Double, val atMs: Long)

    private val penalties = ConcurrentHashMap<String, Penalty>()

    private fun current(name: String): Double = penalties[name]?.let {
        it.value * 0.5.pow((nowMs() - it.atMs) / 600_000.0)
    } ?: 0.0

    fun isWeak(name: String): Boolean = current(name) >= 1.5

    fun failed(name: String) {
        penalties[name] = Penalty(current(name) + 1.0, nowMs())
    }

    fun succeeded(name: String) {
        penalties.remove(name)
    }
}

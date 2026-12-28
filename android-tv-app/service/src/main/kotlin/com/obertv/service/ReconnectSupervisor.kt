package com.obertv.service

import kotlin.math.min
import kotlin.random.Random

/**
 * Política de backoff exponencial com jitter determinístico/aleatório para
 * reconexão automática após queda de Wi-Fi, suspensão da TV ou desconexão do console.
 */
class ReconnectBackoffPolicy(
    val initialDelayMs: Long = 250L,
    val maxDelayMs: Long = 5_000L,
    val multiplier: Double = 2.0,
    val jitterRatio: Double = 0.2,
    private val random: Random = Random.Default,
) {
    private var attempt: Int = 0

    fun currentAttempt(): Int = attempt

    fun nextDelayMs(): Long {
        val raw = (initialDelayMs * Math.pow(multiplier, attempt.toDouble())).toLong()
            .coerceAtMost(maxDelayMs)
        attempt = (attempt + 1).coerceAtMost(30)

        if (jitterRatio <= 0.0) return raw
        val spread = (raw * jitterRatio).toLong().coerceAtLeast(1L)
        val delta = random.nextLong(-spread, spread + 1L)
        return (raw + delta).coerceIn(50L, maxDelayMs)
    }

    fun reset() {
        attempt = 0
    }
}

enum class BridgeConnectionStatus {
    STOPPED,
    WAITING_FOR_XBOX,
    CONNECTED,
    RECOVERING_NETWORK,
    ERROR,
}

/**
 * Máquina de estados pura para supervisionar ciclo de vida do servidor,
 * quedas de rede e reinício automático com backoff exponencial.
 */
class ReconnectSupervisor(
    private val backoff: ReconnectBackoffPolicy = ReconnectBackoffPolicy(),
) {
    private val lock = Any()

    private var status: BridgeConnectionStatus = BridgeConnectionStatus.STOPPED
    private var networkAvailable: Boolean = true
    private var lastError: String? = null
    private var reconnectAttempts: Long = 0L

    fun currentStatus(): BridgeConnectionStatus = synchronized(lock) { status }
    fun lastError(): String? = synchronized(lock) { lastError }
    fun reconnectAttempts(): Long = synchronized(lock) { reconnectAttempts }
    fun isNetworkAvailable(): Boolean = synchronized(lock) { networkAvailable }

    fun onServiceStarted() = synchronized(lock) {
        lastError = null
        backoff.reset()
        status = if (networkAvailable) {
            BridgeConnectionStatus.WAITING_FOR_XBOX
        } else {
            BridgeConnectionStatus.RECOVERING_NETWORK
        }
    }

    fun onXboxConnected() = synchronized(lock) {
        lastError = null
        backoff.reset()
        status = BridgeConnectionStatus.CONNECTED
    }

    fun onXboxDisconnected(): Long = synchronized(lock) {
        if (status == BridgeConnectionStatus.STOPPED) return 0L
        reconnectAttempts++
        status = if (networkAvailable) {
            BridgeConnectionStatus.WAITING_FOR_XBOX
        } else {
            BridgeConnectionStatus.RECOVERING_NETWORK
        }
        backoff.nextDelayMs()
    }

    fun onNetworkLost() = synchronized(lock) {
        networkAvailable = false
        if (status != BridgeConnectionStatus.STOPPED) {
            status = BridgeConnectionStatus.RECOVERING_NETWORK
        }
    }

    fun onNetworkRestored(): Boolean = synchronized(lock) {
        val wasDown = !networkAvailable
        networkAvailable = true
        if (status == BridgeConnectionStatus.RECOVERING_NETWORK) {
            backoff.reset()
            status = BridgeConnectionStatus.WAITING_FOR_XBOX
            return true
        }
        return wasDown && status != BridgeConnectionStatus.STOPPED
    }

    fun onFatalBindError(reason: String): Long = synchronized(lock) {
        lastError = reason
        reconnectAttempts++
        status = BridgeConnectionStatus.ERROR
        backoff.nextDelayMs()
    }

    fun onServiceStopped() = synchronized(lock) {
        backoff.reset()
        status = BridgeConnectionStatus.STOPPED
    }

    companion object {
        fun clampRetryDelay(ms: Long): Long = min(ms.coerceAtLeast(50L), 10_000L)
    }
}

package com.obertv.core.metrics

import kotlin.math.abs

/**
 * Snapshot imutável de telemetria para consumo seguro pela UI (10-15 Hz).
 */
data class NetworkMetricsSnapshot(
    val sentPackets: Long = 0L,
    val receivedPackets: Long = 0L,
    val lostPackets: Long = 0L,
    val outOfOrderPackets: Long = 0L,
    val duplicatePackets: Long = 0L,
    val invalidPackets: Long = 0L,
    val droppedSnapshots: Long = 0L,
    val reconnectCount: Long = 0L,
    val srttMs: Double = 0.0,
    val lastRttMs: Double = 0.0,
    val minRttMs: Double = 0.0,
    val maxRttMs: Double = 0.0,
    val jitterMs: Double = 0.0,
    val lossRatePct: Double = 0.0,
)

/**
 * Rastreador em tempo real de RTT (EWMA), jitter (RFC 3550), perdas, reordenação e drops.
 * Implementação com janela circular de bits (256 sequências) para evitar alocações em runtime.
 */
class NetworkMetricsTracker {
    private val lock = Any()

    private var sentPackets: Long = 0L
    private var receivedPackets: Long = 0L
    private var lostPackets: Long = 0L
    private var outOfOrderPackets: Long = 0L
    private var duplicatePackets: Long = 0L
    private var invalidPackets: Long = 0L
    private var droppedSnapshots: Long = 0L
    private var reconnectCount: Long = 0L

    private var hasRtt: Boolean = false
    private var srttMs: Double = 0.0
    private var lastRttMs: Double = 0.0
    private var minRttMs: Double = Double.POSITIVE_INFINITY
    private var maxRttMs: Double = 0.0
    private var jitterMs: Double = 0.0

    private var hasSequence: Boolean = false
    private var highestSeq: Long = 0L
    // Janela deslizante de 256 bits para detectar duplicatas/reordenação sem alocação
    private val seenWindow = LongArray(4)

    fun recordSent() {
        synchronized(lock) { sentPackets++ }
    }

    fun recordInvalidPacket() {
        synchronized(lock) { invalidPackets++ }
    }

    fun recordDroppedSnapshot(count: Long = 1L) {
        synchronized(lock) { droppedSnapshots += count }
    }

    fun recordReconnect() {
        synchronized(lock) { reconnectCount++ }
    }

    fun recordRttNanos(rttNanos: Long) {
        val rttMs = (rttNanos.coerceAtLeast(0L)) / 1_000_000.0
        synchronized(lock) {
            if (rttMs < minRttMs) minRttMs = rttMs
            if (rttMs > maxRttMs) maxRttMs = rttMs

            if (!hasRtt) {
                srttMs = rttMs
                jitterMs = 0.0
                hasRtt = true
            } else {
                // EWMA: alpha = 1/8
                srttMs = 0.875 * srttMs + 0.125 * rttMs
                // Jitter suavizado RFC 3550: J = J + (|D| - J) / 16
                val delta = abs(rttMs - lastRttMs)
                jitterMs += (delta - jitterMs) / 16.0
            }
            lastRttMs = rttMs
        }
    }

    fun recordSequence(rawSequence: Int) {
        val seq = rawSequence.toLong() and 0xFFFFFFFFL
        synchronized(lock) {
            receivedPackets++
            if (!hasSequence) {
                hasSequence = true
                highestSeq = seq
                seenWindow.fill(0L)
                seenWindow[0] = 1L
                return
            }

            if (seq > highestSeq) {
                val shift = (seq - highestSeq).toInt()
                if (shift > 1) {
                    lostPackets += (shift - 1).toLong()
                }
                shiftSeenWindow(shift)
                seenWindow[0] = seenWindow[0] or 1L
                highestSeq = seq
            } else {
                val age = (highestSeq - seq).toInt()
                if (age >= 256) {
                    // Muito antigo: contabiliza como out-of-order tardio
                    outOfOrderPackets++
                    return
                }
                val wordIdx = age ushr 6
                val bitMask = 1L shl (age and 63)
                if ((seenWindow[wordIdx] and bitMask) != 0L) {
                    duplicatePackets++
                } else {
                    seenWindow[wordIdx] = seenWindow[wordIdx] or bitMask
                    outOfOrderPackets++
                    if (lostPackets > 0L) {
                        lostPackets--
                    }
                }
            }
        }
    }

    fun reset() {
        synchronized(lock) {
            sentPackets = 0L
            receivedPackets = 0L
            lostPackets = 0L
            outOfOrderPackets = 0L
            duplicatePackets = 0L
            invalidPackets = 0L
            droppedSnapshots = 0L
            reconnectCount = 0L
            hasRtt = false
            srttMs = 0.0
            lastRttMs = 0.0
            minRttMs = Double.POSITIVE_INFINITY
            maxRttMs = 0.0
            jitterMs = 0.0
            hasSequence = false
            highestSeq = 0L
            seenWindow.fill(0L)
        }
    }

    fun snapshot(overrideDroppedSnapshots: Long? = null): NetworkMetricsSnapshot {
        synchronized(lock) {
            val totalExpected = receivedPackets + lostPackets
            val lossPct = if (totalExpected > 0L) {
                (lostPackets.toDouble() / totalExpected.toDouble()) * 100.0
            } else {
                0.0
            }
            return NetworkMetricsSnapshot(
                sentPackets = sentPackets,
                receivedPackets = receivedPackets,
                lostPackets = lostPackets,
                outOfOrderPackets = outOfOrderPackets,
                duplicatePackets = duplicatePackets,
                invalidPackets = invalidPackets,
                droppedSnapshots = overrideDroppedSnapshots ?: droppedSnapshots,
                reconnectCount = reconnectCount,
                srttMs = srttMs,
                lastRttMs = lastRttMs,
                minRttMs = if (hasRtt) minRttMs else 0.0,
                maxRttMs = maxRttMs,
                jitterMs = jitterMs,
                lossRatePct = lossPct,
            )
        }
    }

    private fun shiftSeenWindow(shift: Int) {
        if (shift >= 256) {
            seenWindow.fill(0L)
            return
        }
        val wordShift = shift ushr 6
        val bitShift = shift and 63
        for (i in 3 downTo 0) {
            val src = i - wordShift
            var v = if (src >= 0) seenWindow[src] shl bitShift else 0L
            if (bitShift != 0 && src - 1 >= 0) {
                v = v or (seenWindow[src - 1] ushr (64 - bitShift))
            }
            seenWindow[i] = v
        }
    }
}

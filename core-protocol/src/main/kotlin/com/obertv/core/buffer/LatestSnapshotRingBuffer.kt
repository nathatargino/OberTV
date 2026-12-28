package com.obertv.core.buffer

import com.obertv.core.ProtocolConstants
import com.obertv.core.model.ControllerFrame
import com.obertv.core.model.ControllerSlotState
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Ring buffer lock-free com semântica "latest-wins" (mantém sempre o snapshot mais recente)
 * protegido por contadores de sequência por slot (seqlock) para leituras consistentes
 * sem alocações e sem contenção de locks no hot path de rede.
 */
class LatestSnapshotRingBuffer(
    capacity: Int = 4,
) {
    init {
        require(capacity >= 2 && (capacity and (capacity - 1)) == 0) {
            "Capacidade deve ser potência de 2 >= 2 (recebido: $capacity)"
        }
    }

    private val mask: Int = capacity - 1
    private val ring: Array<ControllerFrame> = Array(capacity) { ControllerFrame() }
    private val slotSeq: Array<AtomicLong> = Array(capacity) { AtomicLong(0L) }

    // Shadow state privado ao caminho de escrita (protegido apenas entre produtores concorrentes via CAS leve)
    private val writerLock = AtomicInteger(0)
    private val shadowFrame = ControllerFrame()

    private val writeCursor = AtomicInteger(0)
    private val latestPublishedIdx = AtomicInteger(0)
    private val publishedSequence = AtomicLong(0L)
    private val lastConsumedSequence = AtomicLong(0L)
    private val overwrittenCount = AtomicLong(0L)

    /**
     * Atualiza atomicamente um único slot (P1..P4) e publica um novo snapshot no ring buffer.
     * Não faz alocações na heap.
     */
    fun updateSlot(
        slotIndex: Int,
        timestampNanos: Long = System.nanoTime(),
        mutator: (ControllerSlotState) -> Unit,
    ): Long {
        require(slotIndex in 0 until ProtocolConstants.MAX_CONTROLLER_SLOTS) {
            "Slot inválido: $slotIndex"
        }
        acquireWriter()
        try {
            val slot = shadowFrame.slot(slotIndex)
            mutator(slot)
            slot.updatedAtNanos = timestampNanos
            return publishShadowLocked(timestampNanos)
        } finally {
            releaseWriter()
        }
    }

    /**
     * Publica um frame completo pré-montado.
     */
    fun publishFrame(source: ControllerFrame, timestampNanos: Long = System.nanoTime()): Long {
        acquireWriter()
        try {
            shadowFrame.copyFrom(source)
            return publishShadowLocked(timestampNanos)
        } finally {
            releaseWriter()
        }
    }

    /**
     * Limpa todos os slots (ex.: ao desconectar todos os controles ou resetar sessão).
     */
    fun clearAll(timestampNanos: Long = System.nanoTime()): Long {
        acquireWriter()
        try {
            shadowFrame.reset()
            return publishShadowLocked(timestampNanos)
        } finally {
            releaseWriter()
        }
    }

    /**
     * Lê o snapshot mais recente para [outFrame] de forma lock-free e zero-allocation.
     * Retorna a sequência lida (0 se nenhum snapshot foi publicado ainda).
     */
    fun readLatest(outFrame: ControllerFrame): Long {
        val currentSeq = publishedSequence.get()
        if (currentSeq == 0L) {
            outFrame.reset()
            return 0L
        }

        var attempts = 0
        while (attempts < 64) {
            val idx = latestPublishedIdx.get()
            val seqBefore = slotSeq[idx].get()
            if ((seqBefore and 1L) != 0L) {
                // Escritor ainda gravando este índice; tenta o índice atualizado
                attempts++
                continue
            }
            outFrame.copyFrom(ring[idx])
            val seqAfter = slotSeq[idx].get()
            if (seqBefore == seqAfter) {
                markConsumed(outFrame.sequence)
                return outFrame.sequence
            }
            attempts++
        }

        // Fallback raro sob contenção extrema de produtor
        val fallbackIdx = latestPublishedIdx.get()
        outFrame.copyFrom(ring[fallbackIdx])
        markConsumed(outFrame.sequence)
        return outFrame.sequence
    }

    fun latestSequence(): Long = publishedSequence.get()

    fun overwrittenSnapshots(): Long = overwrittenCount.get()

    private fun publishShadowLocked(timestampNanos: Long): Long {
        val prevPublished = publishedSequence.get()
        val lastConsumed = lastConsumedSequence.get()
        if (prevPublished > lastConsumed) {
            overwrittenCount.incrementAndGet()
        }

        val nextSeq = prevPublished + 1L
        val nextIdx = (writeCursor.getAndIncrement() + 1) and mask

        val guard = slotSeq[nextIdx]
        val startVersion = guard.get()
        // Marca ímpar (escrita em andamento)
        guard.set(startVersion + 1L)

        val target = ring[nextIdx]
        shadowFrame.sequence = nextSeq
        shadowFrame.timestampNanos = timestampNanos
        target.copyFrom(shadowFrame)

        // Marca par (snapshot consistente)
        guard.set(startVersion + 2L)

        latestPublishedIdx.set(nextIdx)
        publishedSequence.set(nextSeq)
        return nextSeq
    }

    private fun markConsumed(seq: Long) {
        while (true) {
            val current = lastConsumedSequence.get()
            if (seq <= current) return
            if (lastConsumedSequence.compareAndSet(current, seq)) return
        }
    }

    private fun acquireWriter() {
        while (!writerLock.compareAndSet(0, 1)) {
            Thread.onSpinWait()
        }
    }

    private fun releaseWriter() {
        writerLock.set(0)
    }
}

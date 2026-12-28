package com.obertv.input

import com.obertv.core.ProtocolConstants
import com.obertv.core.buffer.LatestSnapshotRingBuffer

/**
 * Gerenciador determinístico de slots P1–P4 com afinidade de reconexão e hot-plug seguro.
 *
 * Regras:
 * - Se um controle com [ControllerDeviceDescriptor.deviceKey] já esteve no slot K e esse slot
 *   estiver livre, ele retorna automaticamente ao slot K sem embaralhar os demais jogadores.
 * - Caso o slot preferido esteja ocupado, aloca o menor índice livre (0..3).
 * - Na desconexão, zera imediatamente o estado do slot no [LatestSnapshotRingBuffer] para
 *   evitar botões ou analógicos presos no console Xbox.
 */
class SlotManager(
    private val ringBuffer: LatestSnapshotRingBuffer,
    private val onSlotsChanged: ((List<AssignedSlotInfo>) -> Unit)? = null,
) {
    private val lock = Any()
    private val activeSlots = arrayOfNulls<ControllerDeviceDescriptor>(ProtocolConstants.MAX_CONTROLLER_SLOTS)
    private val deviceIdToSlot = HashMap<Int, Int>(8)
    private val keyToPreferredSlot = HashMap<String, Int>(16)

    fun onDeviceConnected(descriptor: ControllerDeviceDescriptor): Int? {
        val assignedSlot: Int
        val snapshot: List<AssignedSlotInfo>
        synchronized(lock) {
            // Já conectado com mesmo deviceKey? Atualiza metadados sem trocar slot
            for (i in activeSlots.indices) {
                if (activeSlots[i]?.deviceKey == descriptor.deviceKey) {
                    activeSlots[i]?.let { old -> deviceIdToSlot.remove(old.androidDeviceId) }
                    activeSlots[i] = descriptor
                    if (descriptor.androidDeviceId >= 0) {
                        deviceIdToSlot[descriptor.androidDeviceId] = i
                    }
                    snapshot = buildSnapshotLocked()
                    onSlotsChanged?.invoke(snapshot)
                    return i
                }
            }

            // Tenta recuperar slot de afinidade se estiver livre
            val preferred = keyToPreferredSlot[descriptor.deviceKey]
            val targetSlot = when {
                preferred != null && activeSlots[preferred] == null -> preferred
                else -> activeSlots.indexOfFirst { it == null }
            }

            if (targetSlot < 0) {
                return null // Todos os 4 slots ocupados
            }

            activeSlots[targetSlot] = descriptor
            keyToPreferredSlot[descriptor.deviceKey] = targetSlot
            if (descriptor.androidDeviceId >= 0) {
                deviceIdToSlot[descriptor.androidDeviceId] = targetSlot
            }
            assignedSlot = targetSlot
            snapshot = buildSnapshotLocked()
        }

        // Marca o slot como conectado (neutro inicialmente) no ring buffer
        ringBuffer.updateSlot(assignedSlot) { slot ->
            slot.reset()
            slot.connected = true
        }
        onSlotsChanged?.invoke(snapshot)
        return assignedSlot
    }

    fun onDeviceDisconnectedByAndroidId(androidDeviceId: Int): Int? {
        val removedSlot: Int
        val snapshot: List<AssignedSlotInfo>
        synchronized(lock) {
            val idx = deviceIdToSlot.remove(androidDeviceId) ?: return null
            activeSlots[idx] = null
            removedSlot = idx
            snapshot = buildSnapshotLocked()
        }

        ringBuffer.updateSlot(removedSlot) { slot ->
            slot.reset()
        }
        onSlotsChanged?.invoke(snapshot)
        return removedSlot
    }

    fun onDeviceDisconnectedByKey(deviceKey: String): Int? {
        val removedSlot: Int
        val snapshot: List<AssignedSlotInfo>
        synchronized(lock) {
            val idx = activeSlots.indexOfFirst { it?.deviceKey == deviceKey }
            if (idx < 0) return null
            activeSlots[idx]?.let { old -> deviceIdToSlot.remove(old.androidDeviceId) }
            activeSlots[idx] = null
            removedSlot = idx
            snapshot = buildSnapshotLocked()
        }

        ringBuffer.updateSlot(removedSlot) { slot ->
            slot.reset()
        }
        onSlotsChanged?.invoke(snapshot)
        return removedSlot
    }

    fun slotForAndroidDeviceId(androidDeviceId: Int): Int? = synchronized(lock) {
        deviceIdToSlot[androidDeviceId]
    }

    fun slotForDeviceKey(deviceKey: String): Int? = synchronized(lock) {
        val idx = activeSlots.indexOfFirst { it?.deviceKey == deviceKey }
        if (idx >= 0) idx else null
    }

    fun descriptorForSlot(slotIndex: Int): ControllerDeviceDescriptor? = synchronized(lock) {
        if (slotIndex in activeSlots.indices) activeSlots[slotIndex] else null
    }

    fun snapshot(): List<AssignedSlotInfo> = synchronized(lock) {
        buildSnapshotLocked()
    }

    fun resetAll() {
        val snapshot: List<AssignedSlotInfo>
        synchronized(lock) {
            activeSlots.fill(null)
            deviceIdToSlot.clear()
            snapshot = buildSnapshotLocked()
        }
        ringBuffer.clearAll()
        onSlotsChanged?.invoke(snapshot)
    }

    private fun buildSnapshotLocked(): List<AssignedSlotInfo> =
        List(ProtocolConstants.MAX_CONTROLLER_SLOTS) { idx ->
            AssignedSlotInfo(
                slotIndex = idx,
                label = "P${idx + 1}",
                descriptor = activeSlots[idx],
            )
        }
}

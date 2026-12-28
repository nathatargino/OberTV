package com.obertv.core.framing

/**
 * CRC-16/CCITT-FALSE (polinômio 0x1021, inicialização 0xFFFF, sem reflexão/xorout).
 * Tabela pré-computada para execução O(N) sem alocações no hot path.
 */
object Crc16 {
    private val TABLE = IntArray(256).apply {
        for (i in 0 until 256) {
            var crc = i shl 8
            for (bit in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
            this[i] = crc
        }
    }

    fun ccittFalse(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0xFFFF
        val end = offset + length
        var i = offset
        while (i < end) {
            val idx = ((crc ushr 8) xor (data[i].toInt() and 0xFF)) and 0xFF
            crc = ((crc shl 8) xor TABLE[idx]) and 0xFFFF
            i++
        }
        return crc
    }
}

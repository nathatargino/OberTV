package com.obertv.core

import com.obertv.core.buffer.LatestSnapshotRingBuffer
import com.obertv.core.framing.Crc16
import com.obertv.core.framing.DecodedObtvPacket
import com.obertv.core.framing.ObtvBinaryCodec
import com.obertv.core.framing.PacketValidationStatus
import com.obertv.core.metrics.NetworkMetricsTracker
import com.obertv.core.model.ButtonBits
import com.obertv.core.model.ControllerFrame
import com.obertv.core.model.ControllerSlotState
import com.obertv.core.processing.InputCalibrationConfig
import com.obertv.core.processing.InputNormalizer
import com.obertv.core.transport.ObtvUdpDataplane
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

class CoreProtocolTest {

    @Test
    fun `crc16 ccitt false matches standard check vector`() {
        val bytes = "123456789".toByteArray(Charsets.US_ASCII)
        assertEquals(0x29B1, Crc16.ccittFalse(bytes))
    }

    @Test
    fun `obtv binary codec roundtrip and strict invalid packet rejection`() {
        val payload = ByteArray(100) { idx -> if (idx == 0) 0xFF.toByte() else (idx and 0x7F).toByte() }
        val wire = ByteArray(256)
        val written = ObtvBinaryCodec.encode(
            packetType = ProtocolConstants.TYPE_INPUT_STATE,
            sequence = 42,
            timestampNanos = 9_876_543_210L,
            payload = payload,
            payloadOffset = 0,
            payloadLength = 100,
            outBuffer = wire,
            flags = ProtocolConstants.FLAG_HDMI_BACKGROUND_MODE,
            slotMask = 0x05,
        )
        assertEquals(122, written)

        val decoded = DecodedObtvPacket()
        assertEquals(PacketValidationStatus.OK, ObtvBinaryCodec.decode(wire, written, decoded))
        assertEquals(ProtocolConstants.TYPE_INPUT_STATE, decoded.packetType)
        assertEquals(ProtocolConstants.FLAG_HDMI_BACKGROUND_MODE, decoded.flags)
        assertEquals(0x05, decoded.slotMask)
        assertEquals(42, decoded.sequence)
        assertEquals(9_876_543_210L, decoded.timestampNanos)
        assertEquals(100, decoded.payloadLength)

        // 1. Pacote truncado
        assertEquals(PacketValidationStatus.ERR_TRUNCATED, ObtvBinaryCodec.decode(wire, 12, decoded))

        // 2. Magic inválido
        val badMagic = wire.copyOf(written)
        badMagic[0] = 0x00
        assertEquals(PacketValidationStatus.ERR_BAD_MAGIC, ObtvBinaryCodec.decode(badMagic, written, decoded))

        // 3. Versão não suportada
        val badVersion = wire.copyOf(written)
        badVersion[2] = 0x09
        assertEquals(PacketValidationStatus.ERR_UNSUPPORTED_VERSION, ObtvBinaryCodec.decode(badVersion, written, decoded))

        // 4. Tipo desconhecido
        val badType = wire.copyOf(written)
        badType[3] = 0x7F
        assertEquals(PacketValidationStatus.ERR_UNKNOWN_TYPE, ObtvBinaryCodec.decode(badType, written, decoded))

        // 5. Payload size incompatível com tipo
        val badPayloadSize = wire.copyOf(written)
        ObtvBinaryCodec.writeUInt16BE(badPayloadSize, 6, 50)
        assertEquals(
            PacketValidationStatus.ERR_INVALID_PAYLOAD_SIZE_FOR_TYPE,
            ObtvBinaryCodec.decode(badPayloadSize, written, decoded),
        )

        // 6. Tamanho total inconsistente
        assertEquals(PacketValidationStatus.ERR_LENGTH_MISMATCH, ObtvBinaryCodec.decode(wire, written - 1, decoded))

        // 7. 1 bit corrompido -> falha de CRC
        val badCrc = wire.copyOf(written)
        badCrc[55] = (badCrc[55].toInt() xor 0x01).toByte()
        assertEquals(PacketValidationStatus.ERR_CRC_MISMATCH, ObtvBinaryCodec.decode(badCrc, written, decoded))
    }

    @Test
    fun `input normalizer applies radial deadzone curve and sanitizes invalid floats`() {
        val cfg = InputCalibrationConfig(stickDeadzone = 0.10f, triggerDeadzone = 0.05f, responseExponent = 1.0f)
        val slot = ControllerSlotState(connected = true)

        // Dentro da deadzone -> zero
        InputNormalizer.normalizeLeftStick(0.05f, 0.05f, slot, cfg)
        assertEquals(0f, slot.leftX)
        assertEquals(0f, slot.leftY)

        // Exatamente na borda superior -> 1.0
        InputNormalizer.normalizeLeftStick(1.0f, 0.0f, slot, cfg)
        assertEquals(1.0f, slot.leftX, 1e-5f)
        assertEquals(0.0f, slot.leftY, 1e-5f)

        // Meio do caminho entre 0.10 e 1.0 -> 0.55 deve mapear para 0.50
        InputNormalizer.normalizeLeftStick(0.55f, 0.0f, slot, cfg)
        assertEquals(0.5f, slot.leftX, 1e-4f)

        // NaN / Infinity -> 0
        InputNormalizer.normalizeRightStick(Float.NaN, Float.POSITIVE_INFINITY, slot, cfg)
        assertEquals(0f, slot.rightX)
        assertEquals(0f, slot.rightY)

        // Gatilhos
        assertEquals(0f, InputNormalizer.normalizeTrigger(0.04f, cfg))
        assertEquals(1f, InputNormalizer.normalizeTrigger(1.2f, cfg))
        assertEquals(0.5f, InputNormalizer.normalizeTrigger(0.525f, cfg), 1e-4f)
    }

    @Test
    fun `lock free ring buffer guarantees latest wins and consistent concurrent reads`() {
        val rb = LatestSnapshotRingBuffer(capacity = 4)
        val stop = AtomicBoolean(false)
        val tornRead = AtomicBoolean(false)

        val producer = Thread {
            for (i in 1..20_000) {
                val v = (i % 1000) / 1000f
                rb.updateSlot(0) { s ->
                    s.connected = true
                    s.leftX = v
                    s.leftY = v
                    s.buttonGroup1 = if (i % 2 == 0) ButtonBits.A else ButtonBits.B
                }
            }
            stop.set(true)
        }

        val consumer = Thread {
            val out = ControllerFrame()
            while (!stop.get()) {
                val seq = rb.readLatest(out)
                if (seq > 0L) {
                    val s = out.slot(0)
                    // leftX e leftY sempre são atualizados com o mesmo valor -> nunca pode haver torn read
                    if (s.connected && abs(s.leftX - s.leftY) > 1e-6f) {
                        tornRead.set(true)
                    }
                }
            }
        }

        producer.start()
        consumer.start()
        producer.join(5000)
        consumer.join(5000)

        assertTrue(!tornRead.get(), "Detectada leitura inconsistente (torn read) no ring buffer")
        assertEquals(20_000L, rb.latestSequence())
        assertTrue(rb.overwrittenSnapshots() >= 0L)
    }

    @Test
    fun `metrics tracker computes ewma srtt rfc3550 jitter loss and out of order accurately`() {
        val tracker = NetworkMetricsTracker()
        tracker.recordRttNanos(10_000_000L) // 10 ms
        tracker.recordRttNanos(18_000_000L) // 18 ms -> srtt = 11.0, jitter = 0.5
        tracker.recordRttNanos(14_000_000L) // 14 ms -> srtt = 11.375, jitter = 0.5 + (4 - 0.5)/16 = 0.71875

        val rttSnap = tracker.snapshot()
        assertEquals(11.375, rttSnap.srttMs, 1e-6)
        assertEquals(0.71875, rttSnap.jitterMs, 1e-6)
        assertEquals(10.0, rttSnap.minRttMs, 1e-6)
        assertEquals(18.0, rttSnap.maxRttMs, 1e-6)

        // Sequências: 1, 2, 4 (gap=1), 5, 3 (out-of-order recupera gap), 5 (duplicada), 8 (gap=2)
        listOf(1, 2, 4, 5, 3, 5, 8).forEach { tracker.recordSequence(it) }
        val snap = tracker.snapshot()
        assertEquals(7L, snap.receivedPackets)
        assertEquals(1L, snap.outOfOrderPackets)
        assertEquals(1L, snap.duplicatePackets)
        assertEquals(2L, snap.lostPackets)
        assertTrue(snap.lossRatePct > 0.0)
    }

    @Test
    fun `udp dataplane exchanges input state heartbeat rtt and lan discovery locally`() {
        val receivedInputs = CountDownLatch(5)
        val announced = AtomicReference<String?>(null)
        val announceLatch = CountDownLatch(1)

        val server = ObtvUdpDataplane(
            bindPort = 0,
            heartbeatIntervalMs = 50L,
            deviceName = "OberTV-UnitTest",
            wsPort = 26401,
            onInputPayload = { _, _, len, _ ->
                if (len == 100) receivedInputs.countDown()
            },
        )
        val client = ObtvUdpDataplane(
            bindPort = 0,
            heartbeatIntervalMs = 30L,
            onDiscoveryAnnounce = { text, _ ->
                announced.set(text)
                announceLatch.countDown()
            },
        )

        server.start()
        client.start()
        try {
            val serverAddr = InetSocketAddress("127.0.0.1", server.localPort)
            client.setHeartbeatTarget("127.0.0.1", server.localPort)
            client.sendDiscoveryProbe("127.0.0.1", server.localPort)

            val payload = ByteArray(100).apply { this[0] = 0xFF.toByte() }
            repeat(5) {
                assertTrue(client.sendInputState(serverAddr, payload, slotMask = 0x01))
            }

            assertTrue(receivedInputs.await(2, TimeUnit.SECONDS))
            assertTrue(announceLatch.await(2, TimeUnit.SECONDS))
            assertTrue(announced.get()?.startsWith("OberTV-UnitTest|26401|") == true)

            // Aguarda alguns ciclos de heartbeat para preencher RTT
            Thread.sleep(150)
            val cliSnap = client.metricsSnapshot()
            assertTrue(cliSnap.sentPackets >= 5L)
            assertTrue(cliSnap.srttMs >= 0.0 && cliSnap.maxRttMs > 0.0)
            assertEquals(0L, server.metricsSnapshot().invalidPackets)
        } finally {
            client.close()
            server.close()
        }
    }
}

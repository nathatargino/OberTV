package com.obertv.adapter.oberon

import com.obertv.core.buffer.LatestSnapshotRingBuffer
import com.obertv.core.model.ButtonBits
import com.obertv.core.model.ControllerFrame
import com.obertv.core.model.RumbleFrame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.DataInputStream
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class OberonAdapterTest {

    @Test
    fun `handshake sanitizes newlines nulls and caps length under 255 bytes`() {
        val out = ByteArray(256)
        val len = OberonPacketCodec.encodeHandshake("OberTV\nSala\r\u00001", out)
        assertEquals(OberonWireConstants.OPCODE_HANDSHAKE, out[0])
        val name = String(out, 1, len - 1, Charsets.UTF_8)
        assertEquals("OberTVSala1", name)
        assertTrue(len <= OberonWireConstants.MAX_HANDSHAKE_PACKET_BYTES)

        val emptyLen = OberonPacketCodec.encodeHandshake("\n\r\u0000   ", out)
        assertEquals("OberTV", String(out, 1, emptyLen - 1, Charsets.UTF_8))
    }

    @Test
    fun `controller state serialization matches oberon wire format and y axis inversion`() {
        val frame = ControllerFrame()
        frame.slot(0).apply {
            connected = true
            leftX = 1.0f
            leftY = 1.0f // Cima (+1.0 interno -> -32767 no fio)
            rightX = -1.0f
            rightY = -1.0f // Baixo (-1.0 interno -> +32767 no fio)
            leftTrigger = 0.5f
            rightTrigger = 1.0f
            buttonGroup1 = ButtonBits.A or ButtonBits.RB or ButtonBits.MENU
            buttonGroup2 = ButtonBits.LEFT_STICK or ButtonBits.DPAD_UP or ButtonBits.XBOX_GUIDE
        }
        frame.slot(1).reset()
        frame.slot(2).apply {
            connected = true
            leftX = -0.5f
            leftY = 0.25f
        }
        frame.slot(3).reset()

        val wire = ByteArray(100)
        val written = OberonPacketCodec.encodeControllerState(frame, wire)
        assertEquals(100, written)

        // Slot 0
        assertEquals(0xFF.toByte(), wire[0])
        assertEquals(32767, OberonPacketCodec.readInt16LE(wire, 1))
        assertEquals(-32767, OberonPacketCodec.readInt16LE(wire, 3)) // Y invertido!
        assertEquals(-32767, OberonPacketCodec.readInt16LE(wire, 5))
        assertEquals(32767, OberonPacketCodec.readInt16LE(wire, 7)) // Y invertido!
        assertEquals(16384, OberonPacketCodec.readInt16LE(wire, 9))
        assertEquals(32767, OberonPacketCodec.readInt16LE(wire, 11))
        assertEquals((ButtonBits.A or ButtonBits.RB or ButtonBits.MENU), wire[13].toInt() and 0xFF)
        assertEquals((ButtonBits.LEFT_STICK or ButtonBits.DPAD_UP or ButtonBits.XBOX_GUIDE), wire[14].toInt() and 0xFF)

        // Slot 1 desconectado -> 25 bytes zerados
        for (i in 25 until 50) {
            assertEquals(0.toByte(), wire[i], "Byte $i de slot desconectado deveria ser 0")
        }
        // Slot 2 conectado
        assertEquals(0xFF.toByte(), wire[50])
        // Slot 3 desconectado
        assertEquals(0.toByte(), wire[75])

        // Round-trip decode
        val decoded = ControllerFrame()
        assertTrue(OberonPacketCodec.decodeControllerState(wire, wire.size, decoded))
        assertTrue(decoded.slot(0).connected)
        assertFalse(decoded.slot(1).connected)
        assertTrue(decoded.slot(2).connected)
        assertFalse(decoded.slot(3).connected)
        assertEquals(1.0f, decoded.slot(0).leftY, 1e-4f)
        assertEquals(-1.0f, decoded.slot(0).rightY, 1e-4f)
        assertEquals(frame.slot(0).buttonGroup1, decoded.slot(0).buttonGroup1)
        assertEquals(frame.slot(0).buttonGroup2, decoded.slot(0).buttonGroup2)
    }

    @Test
    fun `slot 0 keeps 0xff magic even when no controller is connected`() {
        val empty = ControllerFrame()
        val wire = ByteArray(100)
        OberonPacketCodec.encodeControllerState(empty, wire)
        assertEquals(0xFF.toByte(), wire[0])
        for (i in 1 until 100) {
            assertEquals(0.toByte(), wire[i])
        }
    }

    @Test
    fun `poll request decoding validates 17-byte rumble 1-byte legacy and rejects invalid packets`() {
        val rumble = RumbleFrame()

        val valid17 = ByteArray(17)
        valid17[0] = OberonWireConstants.OPCODE_POLL_REQUEST
        valid17[1] = 200.toByte()
        valid17[2] = 150.toByte()
        valid17[3] = 80.toByte()
        valid17[4] = 40.toByte()
        valid17[13] = 255.toByte() // Slot 3 LeftMotor

        assertEquals(
            OberonPollDecodeStatus.OK_WITH_RUMBLE,
            OberonPacketCodec.decodePollRequest(valid17, 17, rumble),
        )
        assertEquals(200, rumble.slot(0).leftMotor)
        assertEquals(150, rumble.slot(0).rightMotor)
        assertEquals(80, rumble.slot(0).leftTrigger)
        assertEquals(40, rumble.slot(0).rightTrigger)
        assertEquals(255, rumble.slot(3).leftMotor)

        val legacy1 = byteArrayOf(OberonWireConstants.OPCODE_POLL_REQUEST)
        assertEquals(
            OberonPollDecodeStatus.OK_LEGACY_NO_RUMBLE,
            OberonPacketCodec.decodePollRequest(legacy1, 1, rumble),
        )
        assertEquals(0, rumble.slot(0).leftMotor)

        val badOp = byteArrayOf(0x01)
        assertEquals(
            OberonPollDecodeStatus.ERR_INVALID_OPCODE,
            OberonPacketCodec.decodePollRequest(badOp, 1, rumble),
        )

        val badLen = ByteArray(5).apply { this[0] = OberonWireConstants.OPCODE_POLL_REQUEST }
        assertEquals(
            OberonPollDecodeStatus.ERR_INVALID_LENGTH,
            OberonPacketCodec.decodePollRequest(badLen, 5, rumble),
        )
    }

    @Test
    fun `websocket server completes xbox handshake and serves live ring buffer state on 0xfa polls`() {
        val rb = LatestSnapshotRingBuffer()
        rb.updateSlot(0) { s ->
            s.connected = true
            s.leftX = 0.75f
            s.leftY = 1.0f
            s.buttonGroup1 = ButtonBits.A
        }

        val rumbleLatch = CountDownLatch(1)
        val capturedLeftMotor = AtomicInteger(0)

        val server = OberonWebSocketServer(
            ringBuffer = rb,
            port = 0,
            deviceName = "OberTV-Lab",
            onRumble = { r ->
                if (r.slot(0).leftMotor == 180) {
                    capturedLeftMotor.set(r.slot(0).leftMotor)
                    rumbleLatch.countDown()
                }
            },
        )
        server.start()

        try {
            Socket("127.0.0.1", server.boundPort).use { client ->
                client.tcpNoDelay = true
                client.soTimeout = 3000
                val out = client.getOutputStream()
                val input = DataInputStream(client.getInputStream())

                val key = Base64.getEncoder().encodeToString("0123456789abcdef".toByteArray())
                val expectedAccept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1")
                        .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
                )

                val req = (
                    "GET / HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${server.boundPort}\r\n" +
                        "Upgrade: websocket\r\n" +
                        "Connection: Upgrade\r\n" +
                        "Sec-WebSocket-Key: $key\r\n" +
                        "Sec-WebSocket-Version: 13\r\n\r\n"
                    ).toByteArray(Charsets.US_ASCII)
                out.write(req)
                out.flush()

                // Lê cabeçalho HTTP 101
                val headerBuf = StringBuilder()
                while (!headerBuf.endsWith("\r\n\r\n")) {
                    headerBuf.append(input.readByte().toInt().toChar())
                }
                assertTrue(headerBuf.contains("101"))
                assertTrue(headerBuf.contains(expectedAccept))

                // 1. Recebe frame 0x0A de handshake
                val (hsOp, hsPayload) = readServerWsFrame(input)
                assertEquals(0x02, hsOp)
                assertEquals(OberonWireConstants.OPCODE_HANDSHAKE, hsPayload[0])
                assertEquals("OberTV-Lab", String(hsPayload, 1, hsPayload.size - 1, Charsets.UTF_8))

                // 2. Envia 0xFA com rumble no slot 0
                val poll = ByteArray(17)
                poll[0] = OberonWireConstants.OPCODE_POLL_REQUEST
                poll[1] = 180.toByte()
                sendMaskedClientBinaryFrame(out, poll)

                // 3. Recebe frame 0xFF de 100 bytes
                val (stateOp, statePayload) = readServerWsFrame(input)
                assertEquals(0x02, stateOp)
                assertEquals(100, statePayload.size)

                val decoded = ControllerFrame()
                assertTrue(OberonPacketCodec.decodeControllerState(statePayload, statePayload.size, decoded))
                assertEquals(0.75f, decoded.slot(0).leftX, 1e-3f)
                assertEquals(1.0f, decoded.slot(0).leftY, 1e-3f)
                assertEquals(ButtonBits.A, decoded.slot(0).buttonGroup1)

                assertTrue(rumbleLatch.await(2, TimeUnit.SECONDS))
                assertEquals(180, capturedLeftMotor.get())
            }
        } finally {
            server.close()
        }
    }

    private fun sendMaskedClientBinaryFrame(out: java.io.OutputStream, payload: ByteArray) {
        val mask = byteArrayOf(0x11, 0x22, 0x33, 0x44)
        val frame = ByteArray(2 + 4 + payload.size)
        frame[0] = 0x82.toByte()
        frame[1] = (0x80 or payload.size).toByte()
        System.arraycopy(mask, 0, frame, 2, 4)
        for (i in payload.indices) {
            frame[6 + i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        }
        out.write(frame)
        out.flush()
    }

    private fun readServerWsFrame(input: DataInputStream): Pair<Int, ByteArray> {
        val b1 = input.readUnsignedByte()
        val b2 = input.readUnsignedByte()
        val opcode = b1 and 0x0F
        var len = b2 and 0x7F
        if (len == 126) {
            len = input.readUnsignedShort()
        }
        val data = ByteArray(len)
        input.readFully(data)
        return opcode to data
    }
}

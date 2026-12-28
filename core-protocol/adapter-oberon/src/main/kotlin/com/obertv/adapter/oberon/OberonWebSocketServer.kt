package com.obertv.adapter.oberon

import com.obertv.core.buffer.LatestSnapshotRingBuffer
import com.obertv.core.metrics.NetworkMetricsSnapshot
import com.obertv.core.metrics.NetworkMetricsTracker
import com.obertv.core.model.ControllerFrame
import com.obertv.core.model.RumbleFrame
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Estado de conexão do servidor Oberon WebSocket com o console Xbox.
 */
data class OberonSessionState(
    val listening: Boolean = false,
    val listenPort: Int = OberonWireConstants.DEFAULT_WS_PORT,
    val clientConnected: Boolean = false,
    val clientAddress: String? = null,
    val pollCount: Long = 0L,
)

/**
 * Servidor WebSocket binário RFC 6455 puro (zero dependências externas, zero alocação no hot path)
 * 100% compatível com o cliente Xbox UWP do SamsidParty/OberonRemote (:26401).
 *
 * Comportamento exato validado contra Oberon/ConnectionTester.cs e Oberon/SocketClient.cs:
 * 1. Aceita upgrade HTTP/1.1 -> WebSocket (TCP_NODELAY=true, SO_KEEPALIVE=true).
 * 2. Envia imediatamente o frame binário de handshake [0x0A, UTF-8 deviceName] no OnOpen.
 * 3. Para cada frame binário 0xFA recebido, decodifica rumble, lê o snapshot mais recente
 *    do ring buffer lock-free e responde imediatamente com 100 bytes [0xFF, P1..P4].
 */
class OberonWebSocketServer(
    private val ringBuffer: LatestSnapshotRingBuffer,
    private val port: Int = OberonWireConstants.DEFAULT_WS_PORT,
    private val deviceName: String = "OberTV",
    private val onRumble: ((RumbleFrame) -> Unit)? = null,
    private val onSessionChanged: ((OberonSessionState) -> Unit)? = null,
) : Closeable {

    private val running = AtomicBoolean(false)
    private val metrics = NetworkMetricsTracker()
    private val sessionState = AtomicReference(OberonSessionState(listenPort = port))

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var activeClientSocket: Socket? = null

    private var acceptThread: Thread? = null

    val boundPort: Int
        get() = serverSocket?.localPort ?: -1

    fun currentSession(): OberonSessionState = sessionState.get()

    fun metricsSnapshot(): NetworkMetricsSnapshot =
        metrics.snapshot(overrideDroppedSnapshots = ringBuffer.overwrittenSnapshots())

    fun start() {
        if (!running.compareAndSet(false, true)) return

        val ss = ServerSocket().apply {
            reuseAddress = true
            soTimeout = 250
            bind(InetSocketAddress("0.0.0.0", port))
        }
        serverSocket = ss
        updateSession(OberonSessionState(listening = true, listenPort = ss.localPort))

        acceptThread = Thread(::acceptLoop, "oberon-ws-accept").apply {
            isDaemon = true
            start()
        }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { activeClientSocket?.close() }
        runCatching { serverSocket?.close() }
        acceptThread?.join(1000L)
        activeClientSocket = null
        serverSocket = null
        acceptThread = null
        updateSession(OberonSessionState(listening = false, listenPort = port))
    }

    private fun acceptLoop() {
        while (running.get()) {
            val ss = serverSocket ?: break
            val client = try {
                ss.accept()
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: Exception) {
                if (!running.get()) break
                continue
            }

            // Garante que apenas um console Xbox ativo exista por vez (mesma política do SocketClient)
            runCatching { activeClientSocket?.close() }
            activeClientSocket = client

            Thread({ handleClient(client) }, "oberon-ws-client").apply {
                isDaemon = true
                priority = Thread.MAX_PRIORITY - 1
                start()
            }
        }
    }

    private fun handleClient(socket: Socket) {
        val remoteIp = socket.inetAddress?.hostAddress ?: "unknown"
        val rumbleFrame = RumbleFrame()
        val controllerFrame = ControllerFrame()
        val rxPayload = ByteArray(512)
        val rxFrameMeta = WsFrameMeta()
        val txFrameBuf = ByteArray(2 + OberonWireConstants.STATE_PACKET_SIZE_BYTES)
        val handshakeBuf = ByteArray(OberonWireConstants.MAX_HANDSHAKE_PACKET_BYTES)
        val handshakeFrameBuf = ByteArray(4 + OberonWireConstants.MAX_HANDSHAKE_PACKET_BYTES)
        var polls = 0L

        try {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.soTimeout = 5000

            val input = BufferedInputStream(socket.getInputStream(), 4096)
            val output = socket.getOutputStream()

            if (!performHandshake(input, output)) {
                return
            }

            // Envia frame binário 0x0A imediatamente no OnOpen (exigido pelo ConnectionTester do Xbox)
            val hsLen = OberonPacketCodec.encodeHandshake(deviceName, handshakeBuf)
            writeServerFrame(output, OPCODE_BINARY, handshakeBuf, 0, hsLen, handshakeFrameBuf)

            updateSession(
                OberonSessionState(
                    listening = true,
                    listenPort = boundPort,
                    clientConnected = true,
                    clientAddress = remoteIp,
                    pollCount = 0L,
                )
            )

            // Cabeçalho fixo do frame WebSocket de 100 bytes: FIN=1 + Binary (0x82), payload=100 (0x64)
            txFrameBuf[0] = (0x80 or OPCODE_BINARY).toByte()
            txFrameBuf[1] = OberonWireConstants.STATE_PACKET_SIZE_BYTES.toByte()

            var lastPollArrivalNs = 0L

            while (running.get() && !socket.isClosed) {
                try {
                    readClientFrame(input, rxPayload, rxFrameMeta)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: EOFException) {
                    break
                }

                when (rxFrameMeta.opcode) {
                    OPCODE_CLOSE -> {
                        writeControlFrame(output, OPCODE_CLOSE, rxPayload, 0, rxFrameMeta.length.coerceAtMost(2))
                        break
                    }

                    OPCODE_PING -> {
                        writeControlFrame(output, OPCODE_PONG, rxPayload, 0, rxFrameMeta.length.coerceAtMost(125))
                    }

                    OPCODE_PONG -> {
                        // Keepalive confirmado
                    }

                    OPCODE_BINARY -> {
                        val arrivalNs = System.nanoTime()
                        val decodeStatus = OberonPacketCodec.decodePollRequest(rxPayload, rxFrameMeta.length, rumbleFrame)
                        if (decodeStatus == OberonPollDecodeStatus.OK_WITH_RUMBLE ||
                            decodeStatus == OberonPollDecodeStatus.OK_LEGACY_NO_RUMBLE
                        ) {
                            if (decodeStatus == OberonPollDecodeStatus.OK_WITH_RUMBLE) {
                                onRumble?.invoke(rumbleFrame)
                            }

                            // Lê snapshot mais recente (zero alocação) e escreve diretamente em txFrameBuf[2..101]
                            ringBuffer.readLatest(controllerFrame)
                            OberonPacketCodec.encodeControllerState(controllerFrame, txFrameBuf, offset = 2)

                            output.write(txFrameBuf, 0, 2 + OberonWireConstants.STATE_PACKET_SIZE_BYTES)
                            output.flush()

                            polls++
                            metrics.recordSent()
                            metrics.recordSequence(polls.toInt())

                            // Estima cadência/turnaround entre polls consecutivos para RTT/jitter local
                            if (lastPollArrivalNs != 0L) {
                                val intervalNs = arrivalNs - lastPollArrivalNs
                                // Filtra pausas longas (>250ms) para não distorcer a estimativa de latência ativa
                                if (intervalNs in 1L..250_000_000L) {
                                    metrics.recordRttNanos(intervalNs)
                                }
                            }
                            lastPollArrivalNs = arrivalNs

                            if ((polls and 0x3FL) == 1L) {
                                updateSession(
                                    OberonSessionState(
                                        listening = true,
                                        listenPort = boundPort,
                                        clientConnected = true,
                                        clientAddress = remoteIp,
                                        pollCount = polls,
                                    )
                                )
                            }
                        } else {
                            metrics.recordInvalidPacket()
                        }
                    }

                    else -> {
                        metrics.recordInvalidPacket()
                    }
                }
            }
        } catch (_: Exception) {
            // Queda normal de rede / desconexão do console
        } finally {
            rumbleFrame.reset()
            onRumble?.invoke(rumbleFrame)
            runCatching { socket.close() }
            if (activeClientSocket === socket) {
                activeClientSocket = null
                if (running.get()) {
                    metrics.recordReconnect()
                    updateSession(
                        OberonSessionState(
                            listening = true,
                            listenPort = boundPort,
                            clientConnected = false,
                            clientAddress = null,
                            pollCount = polls,
                        )
                    )
                }
            }
        }
    }

    private fun performHandshake(input: InputStream, output: OutputStream): Boolean {
        val headerBytes = ByteArray(4096)
        var total = 0
        while (total < headerBytes.size) {
            val b = input.read()
            if (b < 0) return false
            headerBytes[total++] = b.toByte()
            if (total >= 4 &&
                headerBytes[total - 4] == '\r'.code.toByte() &&
                headerBytes[total - 3] == '\n'.code.toByte() &&
                headerBytes[total - 2] == '\r'.code.toByte() &&
                headerBytes[total - 1] == '\n'.code.toByte()
            ) {
                break
            }
        }

        val requestText = String(headerBytes, 0, total, Charsets.US_ASCII)
        var wsKey: String? = null
        for (line in requestText.split("\r\n")) {
            val idx = line.indexOf(':')
            if (idx > 0 && line.substring(0, idx).equals("Sec-WebSocket-Key", ignoreCase = true)) {
                wsKey = line.substring(idx + 1).trim()
                break
            }
        }
        if (wsKey.isNullOrEmpty()) return false

        val acceptHash = MessageDigest.getInstance("SHA-1")
            .digest((wsKey + WS_GUID).toByteArray(Charsets.US_ASCII))
        val acceptKey = Base64.getEncoder().encodeToString(acceptHash)

        val response = (
            "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $acceptKey\r\n\r\n"
            ).toByteArray(Charsets.US_ASCII)
        output.write(response)
        output.flush()
        return true
    }

    private class WsFrameMeta(var opcode: Int = OPCODE_INVALID, var length: Int = 0)

    private fun readClientFrame(input: InputStream, outPayload: ByteArray, outMeta: WsFrameMeta) {
        val b1 = readByteOrThrow(input)
        val b2 = readByteOrThrow(input)
        val opcode = b1 and 0x0F
        val masked = (b2 and 0x80) != 0
        var length = (b2 and 0x7F).toLong()

        if (length == 126L) {
            length = ((readByteOrThrow(input) shl 8) or readByteOrThrow(input)).toLong()
        } else if (length == 127L) {
            length = 0L
            for (i in 0 until 8) {
                length = (length shl 8) or readByteOrThrow(input).toLong()
            }
        }

        val mask0: Int
        val mask1: Int
        val mask2: Int
        val mask3: Int
        if (masked) {
            mask0 = readByteOrThrow(input)
            mask1 = readByteOrThrow(input)
            mask2 = readByteOrThrow(input)
            mask3 = readByteOrThrow(input)
        } else {
            mask0 = 0
            mask1 = 0
            mask2 = 0
            mask3 = 0
        }

        if (length > outPayload.size) {
            // Drena frame inesperado grande demais com segurança sem estourar memória
            var remaining = length
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped <= 0) {
                    if (input.read() < 0) throw EOFException()
                    remaining--
                } else {
                    remaining -= skipped
                }
            }
            outMeta.opcode = OPCODE_INVALID
            outMeta.length = 0
            return
        }

        val intLen = length.toInt()
        readExact(input, outPayload, intLen)
        if (masked) {
            var i = 0
            while (i < intLen) {
                val m = when (i and 3) {
                    0 -> mask0
                    1 -> mask1
                    2 -> mask2
                    else -> mask3
                }
                outPayload[i] = ((outPayload[i].toInt() and 0xFF) xor m).toByte()
                i++
            }
        }
        outMeta.opcode = opcode
        outMeta.length = intLen
    }

    private fun writeServerFrame(
        output: OutputStream,
        opcode: Int,
        payload: ByteArray,
        offset: Int,
        length: Int,
        scratch: ByteArray,
    ) {
        var pos = 0
        scratch[pos++] = (0x80 or (opcode and 0x0F)).toByte()
        if (length < 126) {
            scratch[pos++] = length.toByte()
        } else {
            scratch[pos++] = 126.toByte()
            scratch[pos++] = ((length ushr 8) and 0xFF).toByte()
            scratch[pos++] = (length and 0xFF).toByte()
        }
        System.arraycopy(payload, offset, scratch, pos, length)
        output.write(scratch, 0, pos + length)
        output.flush()
    }

    private fun writeControlFrame(
        output: OutputStream,
        opcode: Int,
        payload: ByteArray,
        offset: Int,
        length: Int,
    ) {
        val len = length.coerceIn(0, 125)
        val buf = ByteArray(2 + len)
        buf[0] = (0x80 or (opcode and 0x0F)).toByte()
        buf[1] = len.toByte()
        if (len > 0) {
            System.arraycopy(payload, offset, buf, 2, len)
        }
        output.write(buf)
        output.flush()
    }

    private fun readByteOrThrow(input: InputStream): Int {
        val v = input.read()
        if (v < 0) throw EOFException("Stream WebSocket encerrado")
        return v
    }

    private fun readExact(input: InputStream, dst: ByteArray, length: Int) {
        var read = 0
        while (read < length) {
            val n = input.read(dst, read, length - read)
            if (n < 0) throw EOFException("EOF durante leitura de frame WebSocket")
            read += n
        }
    }

    private fun updateSession(state: OberonSessionState) {
        sessionState.set(state)
        onSessionChanged?.invoke(state)
    }

    companion object {
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val OPCODE_BINARY = 0x02
        private const val OPCODE_CLOSE = 0x08
        private const val OPCODE_PING = 0x09
        private const val OPCODE_PONG = 0x0A
        private const val OPCODE_INVALID = -1
    }
}

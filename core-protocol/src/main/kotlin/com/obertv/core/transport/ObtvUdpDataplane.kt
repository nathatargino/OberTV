package com.obertv.core.transport

import com.obertv.core.ProtocolConstants
import com.obertv.core.framing.DecodedObtvPacket
import com.obertv.core.framing.ObtvBinaryCodec
import com.obertv.core.framing.PacketValidationStatus
import com.obertv.core.metrics.NetworkMetricsSnapshot
import com.obertv.core.metrics.NetworkMetricsTracker
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Canal UDP dedicado OBTV/UDP v1 com timeouts curtos, heartbeat/keepalive em thread separada,
 * descoberta local LAN e zero alocações no hot path de envio/recepção.
 */
class ObtvUdpDataplane(
    private val bindPort: Int = ProtocolConstants.DEFAULT_UDP_PORT,
    private val socketTimeoutMs: Int = 50,
    private val heartbeatIntervalMs: Long = 200L,
    private val deviceName: String = "OberTV",
    private val wsPort: Int = 26401,
    private val onInputPayload: ((ByteArray, Int, Int, InetSocketAddress) -> Unit)? = null,
    private val onRumblePayload: ((ByteArray, Int, Int) -> Unit)? = null,
    private val onDiscoveryAnnounce: ((String, InetSocketAddress) -> Unit)? = null,
) : Closeable {

    private val running = AtomicBoolean(false)
    private val metrics = NetworkMetricsTracker()
    private val inputSequence = AtomicInteger(0)
    private val heartbeatSequence = AtomicInteger(0)
    private val heartbeatTarget = AtomicReference<InetSocketAddress?>(null)
    private val hdmiBackgroundMode = AtomicBoolean(false)

    @Volatile
    private var socket: DatagramSocket? = null
    private var rxThread: Thread? = null
    private var hbThread: Thread? = null

    private val txLock = Any()
    private val txBuffer = ByteArray(ProtocolConstants.HEADER_SIZE_BYTES + ProtocolConstants.MAX_PAYLOAD_SIZE_BYTES + ProtocolConstants.CRC_SIZE_BYTES)
    private val hbPayload = ByteArray(8)
    private val hbBuffer = ByteArray(ProtocolConstants.HEADER_SIZE_BYTES + 8 + ProtocolConstants.CRC_SIZE_BYTES)

    val localPort: Int
        get() = socket?.localPort ?: -1

    fun isRunning(): Boolean = running.get()

    fun setHdmiBackgroundMode(enabled: Boolean) {
        hdmiBackgroundMode.set(enabled)
    }

    fun setHeartbeatTarget(host: String?, port: Int = ProtocolConstants.DEFAULT_UDP_PORT) {
        heartbeatTarget.set(
            if (host.isNullOrBlank()) null else InetSocketAddress(InetAddress.getByName(host), port)
        )
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return

        val ds = DatagramSocket(null).apply {
            reuseAddress = true
            soTimeout = socketTimeoutMs
            bind(InetSocketAddress(bindPort))
        }
        socket = ds

        rxThread = Thread(::rxLoop, "obtv-udp-rx").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY - 1
            start()
        }

        hbThread = Thread(::heartbeatLoop, "obtv-udp-hb").apply {
            isDaemon = true
            start()
        }
    }

    fun sendInputState(
        target: InetSocketAddress,
        oberonPayload100Bytes: ByteArray,
        slotMask: Int,
        timestampNanos: Long = System.nanoTime(),
    ): Boolean {
        val ds = socket ?: return false
        if (!running.get()) return false
        val seq = inputSequence.incrementAndGet()
        val flags = if (hdmiBackgroundMode.get()) ProtocolConstants.FLAG_HDMI_BACKGROUND_MODE else 0

        synchronized(txLock) {
            val total = ObtvBinaryCodec.encode(
                packetType = ProtocolConstants.TYPE_INPUT_STATE,
                sequence = seq,
                timestampNanos = timestampNanos,
                payload = oberonPayload100Bytes,
                payloadOffset = 0,
                payloadLength = 100,
                outBuffer = txBuffer,
                flags = flags,
                slotMask = slotMask,
            )
            return try {
                ds.send(DatagramPacket(txBuffer, 0, total, target))
                metrics.recordSent()
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    fun sendDiscoveryProbe(broadcastHost: String = "255.255.255.255", port: Int = ProtocolConstants.DEFAULT_UDP_PORT): Boolean {
        val ds = socket ?: return false
        if (!running.get()) return false
        synchronized(txLock) {
            val total = ObtvBinaryCodec.encode(
                packetType = ProtocolConstants.TYPE_DISCOVERY_PROBE,
                sequence = heartbeatSequence.incrementAndGet(),
                timestampNanos = System.nanoTime(),
                payload = null,
                payloadOffset = 0,
                payloadLength = 0,
                outBuffer = txBuffer,
            )
            return try {
                ds.broadcast = true
                ds.send(DatagramPacket(txBuffer, 0, total, InetSocketAddress(InetAddress.getByName(broadcastHost), port)))
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    fun metricsSnapshot(droppedSnapshots: Long? = null): NetworkMetricsSnapshot =
        metrics.snapshot(droppedSnapshots)

    fun metricsTracker(): NetworkMetricsTracker = metrics

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { socket?.close() }
        rxThread?.join(500L)
        hbThread?.join(500L)
        socket = null
        rxThread = null
        hbThread = null
    }

    private fun rxLoop() {
        val rxBuf = ByteArray(1280)
        val packet = DatagramPacket(rxBuf, rxBuf.size)
        val decoded = DecodedObtvPacket()
        val pongOut = ByteArray(ProtocolConstants.HEADER_SIZE_BYTES + 8 + ProtocolConstants.CRC_SIZE_BYTES)
        val announceOut = ByteArray(256)

        while (running.get()) {
            val ds = socket ?: break
            packet.length = rxBuf.size
            try {
                ds.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: Exception) {
                if (!running.get()) break
                continue
            }

            val status = ObtvBinaryCodec.decode(rxBuf, packet.length, decoded)
            if (status != PacketValidationStatus.OK) {
                metrics.recordInvalidPacket()
                continue
            }

            val sender = InetSocketAddress(packet.address, packet.port)
            when (decoded.packetType) {
                ProtocolConstants.TYPE_INPUT_STATE -> {
                    metrics.recordSequence(decoded.sequence)
                    onInputPayload?.invoke(rxBuf, decoded.payloadOffset, decoded.payloadLength, sender)
                }

                ProtocolConstants.TYPE_RUMBLE_FEEDBACK -> {
                    onRumblePayload?.invoke(rxBuf, decoded.payloadOffset, decoded.payloadLength)
                }

                ProtocolConstants.TYPE_HEARTBEAT_PING -> {
                    val total = ObtvBinaryCodec.encode(
                        packetType = ProtocolConstants.TYPE_HEARTBEAT_PONG,
                        sequence = decoded.sequence,
                        timestampNanos = System.nanoTime(),
                        payload = rxBuf,
                        payloadOffset = decoded.payloadOffset,
                        payloadLength = 8,
                        outBuffer = pongOut,
                        flags = decoded.flags,
                        slotMask = decoded.slotMask,
                    )
                    runCatching { ds.send(DatagramPacket(pongOut, 0, total, sender)) }
                }

                ProtocolConstants.TYPE_HEARTBEAT_PONG -> {
                    val originNs = ObtvBinaryCodec.readInt64BE(rxBuf, decoded.payloadOffset)
                    metrics.recordRttNanos(System.nanoTime() - originNs)
                }

                ProtocolConstants.TYPE_DISCOVERY_PROBE -> {
                    val info = "$deviceName|$wsPort|$localPort".toByteArray(Charsets.UTF_8)
                    val total = ObtvBinaryCodec.encode(
                        packetType = ProtocolConstants.TYPE_DISCOVERY_ANNOUNCE,
                        sequence = decoded.sequence,
                        timestampNanos = System.nanoTime(),
                        payload = info,
                        payloadOffset = 0,
                        payloadLength = info.size,
                        outBuffer = announceOut,
                    )
                    runCatching { ds.send(DatagramPacket(announceOut, 0, total, sender)) }
                }

                ProtocolConstants.TYPE_DISCOVERY_ANNOUNCE -> {
                    val text = String(rxBuf, decoded.payloadOffset, decoded.payloadLength, Charsets.UTF_8)
                    onDiscoveryAnnounce?.invoke(text, sender)
                }
            }
        }
    }

    private fun heartbeatLoop() {
        while (running.get()) {
            val target = heartbeatTarget.get()
            val ds = socket
            if (target != null && ds != null) {
                val nowNs = System.nanoTime()
                ObtvBinaryCodec.writeInt64BE(hbPayload, 0, nowNs)
                val flags = if (hdmiBackgroundMode.get()) ProtocolConstants.FLAG_HDMI_BACKGROUND_MODE else 0
                val total = ObtvBinaryCodec.encode(
                    packetType = ProtocolConstants.TYPE_HEARTBEAT_PING,
                    sequence = heartbeatSequence.incrementAndGet(),
                    timestampNanos = nowNs,
                    payload = hbPayload,
                    payloadOffset = 0,
                    payloadLength = 8,
                    outBuffer = hbBuffer,
                    flags = flags,
                )
                runCatching {
                    ds.send(DatagramPacket(hbBuffer, 0, total, target))
                }
            }
            try {
                Thread.sleep(heartbeatIntervalMs)
            } catch (_: InterruptedException) {
                break
            }
        }
    }
}

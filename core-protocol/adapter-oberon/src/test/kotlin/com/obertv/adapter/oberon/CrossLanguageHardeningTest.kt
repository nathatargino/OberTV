package com.obertv.adapter.oberon

import com.obertv.core.buffer.LatestSnapshotRingBuffer
import com.obertv.core.model.ButtonBits
import com.obertv.core.model.ControllerFrame
import com.obertv.core.transport.ObtvUdpDataplane
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Teste de hardening cross-language (Fase 5): valida o servidor Kotlin real
 * (OberonWebSocketServer + ObtvUdpDataplane) diretamente contra o cliente Python
 * tools/udp-load-sim (xbox-mock e client UDP com bursts/reconexões).
 */
class CrossLanguageHardeningTest {

    private fun resolvePythonExe(): String? {
        val localAppData = System.getenv("LOCALAPPDATA")
        val candidates = listOfNotNull(
            localAppData?.let { "$it\\Python\\bin\\python.exe" },
            "python3",
            "python",
        )
        for (candidate in candidates) {
            val f = File(candidate)
            if (f.isAbsolute && f.exists()) return candidate
        }
        return null
    }

    private fun resolveUdpSimScript(): File? {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        repeat(4) {
            val script = File(dir, "tools/udp-load-sim/udp_load_sim.py")
            if (script.exists()) return script
            dir = dir?.parentFile
        }
        return null
    }

    @Test
    fun `kotlin oberon websocket server interoperates cleanly with python xbox-mock under hot-plug`() {
        val python = resolvePythonExe() ?: return
        val script = resolveUdpSimScript() ?: return

        val rb = LatestSnapshotRingBuffer(capacity = 4)
        rb.updateSlot(0) { s ->
            s.connected = true
            s.leftX = 0.5f
            s.leftY = 1.0f
            s.buttonGroup1 = ButtonBits.A
        }
        rb.updateSlot(1) { s ->
            s.connected = true
            s.rightX = -0.5f
            s.rightY = -0.25f
        }

        val server = OberonWebSocketServer(
            ringBuffer = rb,
            port = 0,
            deviceName = "OberTV-Hardening",
        )
        server.start()

        // Thread paralela simulando hot-plug de P3 durante a sessão ativa
        val hotPlugThread = Thread {
            Thread.sleep(20)
            rb.updateSlot(2) { s ->
                s.connected = true
                s.leftTrigger = 0.8f
                s.buttonGroup2 = ButtonBits.DPAD_UP
            }
            Thread.sleep(30)
            rb.updateSlot(2) { s -> s.reset() }
        }.apply { isDaemon = true; start() }

        try {
            val proc = ProcessBuilder(
                python,
                script.absolutePath,
                "xbox-mock",
                "--host",
                "127.0.0.1",
                "--port",
                server.boundPort.toString(),
                "--polls",
                "150",
            ).redirectErrorStream(true).start()

            val output = proc.inputStream.bufferedReader().readText()
            assertTrue(proc.waitFor(10, TimeUnit.SECONDS), "Timeout no xbox-mock: $output")
            assertEquals(0, proc.exitValue(), "xbox-mock falhou:\n$output")
            assertTrue(output.contains("\"device_name\": \"OberTV-Hardening\""), "Handshake divergente:\n$output")
            assertTrue(output.contains("\"received_packets\": 150"), "Nem todos os 150 polls foram recebidos:\n$output")
            assertTrue(output.contains("\"crc_or_format_errors\": 0"), "Erros de formato detectados:\n$output")
            assertEquals(0L, server.metricsSnapshot().invalidPackets)
        } finally {
            hotPlugThread.join(1000)
            server.close()
        }
    }

    @Test
    fun `kotlin obtv udp dataplane handles python udp-load-sim bursts and reconnects with zero crc errors`() {
        val python = resolvePythonExe() ?: return
        val script = resolveUdpSimScript() ?: return

        val decodedCount = AtomicInteger(0)
        val scratchFrame = ControllerFrame()
        val dataplane = ObtvUdpDataplane(
            bindPort = 0,
            deviceName = "OberTV-UDP-Hardening",
            onInputPayload = { buf, off, len, _ ->
                if (OberonPacketCodec.decodeControllerState(buf, len, scratchFrame, off)) {
                    decodedCount.incrementAndGet()
                }
            },
        )
        dataplane.start()

        try {
            val proc = ProcessBuilder(
                python,
                script.absolutePath,
                "client",
                "--host",
                "127.0.0.1",
                "--port",
                dataplane.localPort.toString(),
                "--duration-sec",
                "1.0",
                "--rate-hz",
                "200",
                "--burst-size",
                "2",
                "--heartbeat-hz",
                "25",
                "--reconnect-every-sec",
                "0.4",
            ).redirectErrorStream(true).start()

            val output = proc.inputStream.bufferedReader().readText()
            assertTrue(proc.waitFor(10, TimeUnit.SECONDS), "Timeout no udp-load-sim client: $output")
            assertEquals(0, proc.exitValue(), "udp-load-sim client falhou:\n$output")

            val snap = dataplane.metricsSnapshot()
            assertEquals(0L, snap.invalidPackets, "Pacotes inválidos/CRC no dataplane Kotlin")
            assertTrue(decodedCount.get() >= 200, "Poucos frames decodificados: ${decodedCount.get()}")
            assertTrue(output.contains("\"reconnect_count\": 2") || output.contains("\"reconnect_count\": 3"), output)
        } finally {
            dataplane.close()
        }
    }
}

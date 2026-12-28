package com.obertv.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class ServiceModuleTest {

    @Test
    fun `exponential backoff grows boundedly with jitter and resets on recovery`() {
        val policy = ReconnectBackoffPolicy(
            initialDelayMs = 250L,
            maxDelayMs = 5_000L,
            multiplier = 2.0,
            jitterRatio = 0.0,
            random = Random(7),
        )

        assertEquals(250L, policy.nextDelayMs())
        assertEquals(500L, policy.nextDelayMs())
        assertEquals(1_000L, policy.nextDelayMs())
        assertEquals(2_000L, policy.nextDelayMs())
        assertEquals(4_000L, policy.nextDelayMs())
        assertEquals(5_000L, policy.nextDelayMs())
        assertEquals(5_000L, policy.nextDelayMs())

        policy.reset()
        assertEquals(0, policy.currentAttempt())
        assertEquals(250L, policy.nextDelayMs())
    }

    @Test
    fun `reconnect supervisor handles wifi drop recovery and xbox disconnect transitions`() {
        val supervisor = ReconnectSupervisor(
            ReconnectBackoffPolicy(initialDelayMs = 200L, maxDelayMs = 2_000L, jitterRatio = 0.0)
        )

        assertEquals(BridgeConnectionStatus.STOPPED, supervisor.currentStatus())
        supervisor.onServiceStarted()
        assertEquals(BridgeConnectionStatus.WAITING_FOR_XBOX, supervisor.currentStatus())

        supervisor.onXboxConnected()
        assertEquals(BridgeConnectionStatus.CONNECTED, supervisor.currentStatus())

        // Queda momentânea de Wi-Fi
        supervisor.onNetworkLost()
        assertFalse(supervisor.isNetworkAvailable())
        assertEquals(BridgeConnectionStatus.RECOVERING_NETWORK, supervisor.currentStatus())

        // Retorno do Wi-Fi deve sinalizar recuperação
        assertTrue(supervisor.onNetworkRestored())
        assertTrue(supervisor.isNetworkAvailable())
        assertEquals(BridgeConnectionStatus.WAITING_FOR_XBOX, supervisor.currentStatus())

        // Erro de bind gera backoff
        val retry1 = supervisor.onFatalBindError("EADDRINUSE")
        assertEquals(BridgeConnectionStatus.ERROR, supervisor.currentStatus())
        assertEquals(200L, retry1)
        assertEquals("EADDRINUSE", supervisor.lastError())

        supervisor.onServiceStopped()
        assertEquals(BridgeConnectionStatus.STOPPED, supervisor.currentStatus())
    }

    @Test
    fun `lan network helper validates ipv4 and hostnames`() {
        assertTrue(LanNetworkHelper.isValidIpv4OrHost("192.168.1.50"))
        assertTrue(LanNetworkHelper.isValidIpv4OrHost("10.0.0.15"))
        assertTrue(LanNetworkHelper.isValidIpv4OrHost("xbox-sala.local"))
        assertFalse(LanNetworkHelper.isValidIpv4OrHost(""))
        assertFalse(LanNetworkHelper.isValidIpv4OrHost("999.999.1.1"))
        assertFalse(LanNetworkHelper.isValidIpv4OrHost("ws://bad host"))
    }
}

package com.obertv.service

import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Resolve o endereço IPv4 LAN principal da Android TV (priorizando Ethernet e Wi-Fi)
 * para exibição direta na tela de pareamento do Xbox Oberon.
 */
object LanNetworkHelper {

    fun resolveLocalIpv4(): String {
        return try {
            val candidates = mutableListOf<Pair<Int, String>>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "0.0.0.0"
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                val priority = when {
                    name.startsWith("eth") -> 0
                    name.startsWith("wlan") || name.startsWith("wifi") -> 1
                    else -> 2
                }
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        candidates.add(priority to ip)
                    }
                }
            }
            candidates.minByOrNull { it.first }?.second ?: "0.0.0.0"
        } catch (_: Exception) {
            "0.0.0.0"
        }
    }

    fun isValidIpv4OrHost(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        val ipv4Regex = Regex("""^((25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(25[0-5]|2[0-4]\d|1?\d?\d)$""")
        if (ipv4Regex.matches(trimmed)) return true
        // Se for composto apenas de dígitos e pontos, tinha de ser IPv4 válido (ex.: rejeita 999.999.1.1)
        if (trimmed.all { it.isDigit() || it == '.' }) return false
        val hostRegex = Regex("""^[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(\.[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)*$""")
        return trimmed.length <= 63 && hostRegex.matches(trimmed)
    }
}

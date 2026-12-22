package com.pocketllm.api.system

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Kind of non-loopback network endpoint exposed on the device. */
enum class NetworkAddressKind {
    /** Standard local network address on Wi-Fi, hotspot, USB tether, or Ethernet (RFC 1918). */
    LAN,

    /** Tailscale / Headscale overlay address in RFC 6598 CGNAT range (`100.64.0.0/10`). */
    TAILSCALE,

    /** Other private VPN / mesh overlay IPv4 (`10.x`, `172.16-31.x`, `192.168.x` on `tun*`/`wg*`/`zt*`). */
    VPN_PRIVATE,
}

/** One resolved device IP address along with its interface and classification. */
data class NetworkAddressEntry(
    val ip: String,
    val interfaceName: String,
    val kind: NetworkAddressKind,
)

/**
 * LAN and private/overlay (Tailscale, WireGuard, ZeroTier, VPN) endpoints currently usable to
 * reach the embedded server.
 *
 * @property primaryLanIp best LAN IPv4 address for clients, or `null` when no usable LAN interface exists.
 * @property allLanIps every usable LAN IPv4 address, ordered by preference.
 * @property interfaceName interface that owns [primaryLanIp], or `null`.
 * @property isWifiConnected whether a Wi-Fi station (`wlan*`) interface currently has a usable LAN IPv4.
 * @property tailscaleIp primary Tailscale IPv4 (`100.64.0.0/10`) if active, or `null`.
 * @property tailscaleIpv6 Tailscale IPv6 (`fd7a:115c:a1e0::/48`) if active, or `null`.
 * @property privateOverlayIps all detected Tailscale and private VPN IPv4 endpoints, ordered with
 *   Tailscale first.
 */
data class NetworkEndpointInfo(
    val primaryLanIp: String?,
    val allLanIps: List<String>,
    val interfaceName: String?,
    val isWifiConnected: Boolean,
    val tailscaleIp: String? = null,
    val tailscaleIpv6: String? = null,
    val privateOverlayIps: List<NetworkAddressEntry> = emptyList(),
)

/**
 * Resolves LAN and private/overlay (Tailscale / WireGuard / ZeroTier / VPN) endpoints and builds
 * copy-ready base URLs.
 *
 * Uses two complementary sources so detection works reliably across Android 8–16+:
 * 1. Android [ConnectivityManager] `LinkProperties` for active Wi-Fi, Ethernet, and `TRANSPORT_VPN`
 *    networks (crucial on Android 11+ where `NetworkInterface` can omit or hide active `tun0` VPNs).
 * 2. Standard `NetworkInterface.getNetworkInterfaces()` enumeration as fallback and supplement.
 *
 * Cellular carrier CGNAT interfaces (`rmnet*`, `ccmni*`, `pdp*`, `clat*`, ...) are strictly
 * excluded so carrier `100.64.x.x` addresses are never mistaken for Tailscale.
 */
class NetworkAddressResolver(context: Context? = null) {

    private val appContext: Context? = context?.applicationContext

    /** Enumerates LAN and overlay/VPN interfaces and returns the best endpoint information. */
    fun resolve(): NetworkEndpointInfo = resolveEndpointInfo(appContext)

    /**
     * Builds `http://<ip>:<port>` for clients.
     *
     * When [host] is a wildcard bind address (`0.0.0.0`, `::`, blank) the primary LAN IP from
     * [info] is substituted; if no LAN IP exists, falls back to the Tailscale / private overlay IP
     * before falling back to `127.0.0.1`. A concrete host is preserved as-is.
     */
    fun resolveBaseUrl(
        host: String = "127.0.0.1",
        port: Int,
        info: NetworkEndpointInfo,
    ): String = buildBaseUrl(host, port, info)

    companion object {
        private const val FALLBACK_HOST = "127.0.0.1"
        private const val UNKNOWN_IPV4_ORDER = Long.MAX_VALUE

        /** Cellular, carrier tunnel, and kernel virtual interfaces that are never reachable peers. */
        private val CELLULAR_OR_IGNORED_PREFIXES = listOf(
            "rmnet", "ccmni", "ccmi", "pdp", "dummy", "sit", "ip6tnl", "gre",
            "ipsec", "vti", "radio", "uwb", "clat", "nat", "ifb", "v4-",
        )

        /** Overlay / VPN interface prefixes (Tailscale on Android uses `tun0`). */
        private val OVERLAY_VPN_PREFIXES = listOf(
            "tailscale", "ts", "tun", "utun", "tap", "wg", "wireguard", "zt",
            "zerotier", "nebula", "netbird", "wt", "ppp",
        )

        private val BRIDGE_PREFIXES = listOf("swlan", "wifi", "br", "bridge", "p2p")

        private data class Candidate(
            val priority: Int,
            val interfaceName: String,
            val ip: String,
            val kind: NetworkAddressKind,
        )

        /** Enumerates LAN and overlay/VPN interfaces without an Android [Context]. */
        fun resolve(): NetworkEndpointInfo = resolveEndpointInfo(null)

        /** Builds `http://<ip>:<port>` for clients. See [NetworkAddressResolver.resolveBaseUrl]. */
        fun resolveBaseUrl(
            host: String = "127.0.0.1",
            port: Int,
            info: NetworkEndpointInfo,
        ): String = buildBaseUrl(host, port, info)

        /** Whether [host] is a wildcard bind address exposing all interfaces (LAN + Tailscale/VPN). */
        fun isWildcardHost(host: String): Boolean {
            val trimmed = host.trim()
            return trimmed.isEmpty() ||
                trimmed == "0.0.0.0" ||
                trimmed == "::" ||
                trimmed == "[::]" ||
                trimmed == "*"
        }

        /**
         * Returns copy-ready `http://<ip>:<port>` entries for all detected Tailscale and private
         * overlay/VPN IPv4 addresses (excluding duplicates of the primary LAN URL).
         */
        fun resolveOverlayUrls(
            port: Int,
            info: NetworkEndpointInfo,
        ): List<Pair<NetworkAddressEntry, String>> =
            info.privateOverlayIps.map { entry -> entry to "http://${entry.ip}:$port" }

        /** Returns true if [ip] is in RFC 6598 (`100.64.0.0/10`), used by Tailscale & Headscale. */
        fun isTailscaleCgnatIpv4(ip: String): Boolean {
            val parts = ip.split('.')
            if (parts.size != 4) return false
            val a = parts[0].toIntOrNull() ?: return false
            val b = parts[1].toIntOrNull() ?: return false
            val c = parts[2].toIntOrNull() ?: return false
            val d = parts[3].toIntOrNull() ?: return false
            if (c !in 0..255 || d !in 0..255) return false
            return a == 100 && b in 64..127
        }

        /** Returns true if [ip] is an RFC 1918 private IPv4 address (`10/8`, `172.16/12`, `192.168/16`). */
        fun isRfc1918PrivateIpv4(ip: String): Boolean {
            val parts = ip.split('.')
            if (parts.size != 4) return false
            val a = parts[0].toIntOrNull() ?: return false
            val b = parts[1].toIntOrNull() ?: return false
            val c = parts[2].toIntOrNull() ?: return false
            val d = parts[3].toIntOrNull() ?: return false
            if (c !in 0..255 || d !in 0..255) return false
            return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
        }

        /** Returns true if [ip] is a Tailscale ULA IPv6 address (`fd7a:115c:a1e0::/48`). */
        fun isTailscaleIpv6(ip: String): Boolean {
            val clean = ip.substringBefore('%').lowercase()
            return clean.startsWith("fd7a:115c:a1e0:")
        }

        private fun resolveEndpointInfo(context: Context?): NetworkEndpointInfo {
            val lanCandidates = ArrayList<Candidate>()
            val overlayCandidates = ArrayList<Candidate>()
            var tailscaleIpv6: String? = null
            val seenLan = HashSet<String>()
            val seenOverlay = HashSet<String>()

            fun recordAddress(interfaceName: String, address: InetAddress, isVpnTransport: Boolean) {
                if (address.isLoopbackAddress ||
                    address.isLinkLocalAddress ||
                    address.isAnyLocalAddress ||
                    address.isMulticastAddress
                ) {
                    return
                }
                if (address is Inet6Address) {
                    val raw = address.hostAddress?.substringBefore('%') ?: return
                    if (isTailscaleIpv6(raw) && tailscaleIpv6 == null) {
                        tailscaleIpv6 = raw
                    }
                    return
                }
                if (address !is Inet4Address) return
                val ip = address.hostAddress?.takeIf { it.isNotBlank() } ?: return
                val ifaceLower = interfaceName.lowercase()
                val isOverlayIface = isVpnTransport || isOverlayInterface(ifaceLower)

                if (isOverlayIface) {
                    when {
                        isTailscaleCgnatIpv4(ip) -> {
                            if (seenOverlay.add(ip)) {
                                overlayCandidates.add(
                                    Candidate(
                                        priority = 0,
                                        interfaceName = interfaceName,
                                        ip = ip,
                                        kind = NetworkAddressKind.TAILSCALE,
                                    ),
                                )
                            }
                        }
                        isRfc1918PrivateIpv4(ip) -> {
                            if (seenOverlay.add(ip)) {
                                overlayCandidates.add(
                                    Candidate(
                                        priority = 1,
                                        interfaceName = interfaceName,
                                        ip = ip,
                                        kind = NetworkAddressKind.VPN_PRIVATE,
                                    ),
                                )
                            }
                        }
                    }
                } else {
                    if (isCellularOrIgnored(ifaceLower)) return
                    if (isRfc1918PrivateIpv4(ip) || address.isSiteLocalAddress) {
                        if (seenLan.add(ip)) {
                            lanCandidates.add(
                                Candidate(
                                    priority = lanPriorityOf(ifaceLower),
                                    interfaceName = interfaceName,
                                    ip = ip,
                                    kind = NetworkAddressKind.LAN,
                                ),
                            )
                        }
                    }
                }
            }

            // Source 1: Android ConnectivityManager (reliably reports active TRANSPORT_VPN / tun0
            // Tailscale addresses even when OEM kernels restrict NetworkInterface enumeration).
            if (context != null) {
                collectFromConnectivityManager(context, ::recordAddress)
            }

            // Source 2: Java NetworkInterface enumeration.
            collectFromNetworkInterfaces(::recordAddress)

            val sortedLan = lanCandidates.sortedWith(
                compareBy<Candidate> { it.priority }
                    .thenBy { it.interfaceName }
                    .thenBy { ipv4Order(it.ip) },
            )
            val sortedOverlay = overlayCandidates.sortedWith(
                compareBy<Candidate> { it.priority }
                    .thenBy { it.interfaceName }
                    .thenBy { ipv4Order(it.ip) },
            )

            val primaryLan = sortedLan.firstOrNull()
            val primaryTailscale = sortedOverlay.firstOrNull { it.kind == NetworkAddressKind.TAILSCALE }
            val overlayEntries = sortedOverlay.map {
                NetworkAddressEntry(
                    ip = it.ip,
                    interfaceName = it.interfaceName,
                    kind = it.kind,
                )
            }

            return NetworkEndpointInfo(
                primaryLanIp = primaryLan?.ip,
                allLanIps = sortedLan.map { it.ip }.distinct(),
                interfaceName = primaryLan?.interfaceName,
                isWifiConnected = sortedLan.any { it.interfaceName.lowercase().startsWith("wlan") },
                tailscaleIp = primaryTailscale?.ip,
                tailscaleIpv6 = tailscaleIpv6,
                privateOverlayIps = overlayEntries,
            )
        }

        @Suppress("DEPRECATION")
        private fun collectFromConnectivityManager(
            context: Context,
            record: (interfaceName: String, address: InetAddress, isVpnTransport: Boolean) -> Unit,
        ) {
            try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return
                val networks = cm.allNetworks ?: return
                for (network in networks) {
                    val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull() ?: continue
                    val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    val isWifiOrEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    if (!isVpn && !isWifiOrEth) continue

                    val linkProps = runCatching { cm.getLinkProperties(network) }.getOrNull() ?: continue
                    val ifaceName = linkProps.interfaceName?.takeIf { it.isNotBlank() }
                        ?: if (isVpn) "tun0" else "wlan0"
                    for (linkAddr in linkProps.linkAddresses) {
                        val addr = linkAddr.address ?: continue
                        record(ifaceName, addr, isVpn)
                    }
                }
            } catch (_: Throwable) {
                // Missing permission or non-Android JVM test runtime: silently fall back to NetworkInterface.
            }
        }

        private fun collectFromNetworkInterfaces(
            record: (interfaceName: String, address: InetAddress, isVpnTransport: Boolean) -> Unit,
        ) {
            val interfaces = try {
                NetworkInterface.getNetworkInterfaces()
            } catch (_: Throwable) {
                null
            } ?: return

            while (interfaces.hasMoreElements()) {
                val networkInterface = try {
                    interfaces.nextElement()
                } catch (_: Throwable) {
                    null
                } ?: continue

                val name = try {
                    networkInterface.name
                } catch (_: Throwable) {
                    null
                }
                if (name.isNullOrBlank() || name.equals("lo", ignoreCase = true)) continue

                val lower = name.lowercase()
                val isOverlay = isOverlayInterface(lower)
                if (!isOverlay && isCellularOrIgnored(lower)) continue

                val isUsable = try {
                    networkInterface.isUp && !networkInterface.isLoopback
                } catch (_: Throwable) {
                    true
                }
                if (!isUsable) continue

                val addresses = try {
                    networkInterface.inetAddresses
                } catch (_: Throwable) {
                    null
                } ?: continue

                while (addresses.hasMoreElements()) {
                    val address = try {
                        addresses.nextElement()
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    record(name, address, isOverlay)
                }
            }
        }

        private fun buildBaseUrl(host: String, port: Int, info: NetworkEndpointInfo): String {
            val trimmedHost = host.trim()
            val ip = if (isWildcardHost(trimmedHost)) {
                info.primaryLanIp?.takeIf { it.isNotBlank() }
                    ?: info.tailscaleIp?.takeIf { it.isNotBlank() }
                    ?: info.privateOverlayIps.firstOrNull()?.ip?.takeIf { it.isNotBlank() }
                    ?: FALLBACK_HOST
            } else {
                trimmedHost
            }
            return "http://$ip:$port"
        }

        private fun lanPriorityOf(lower: String): Int = when {
            lower.startsWith("wlan") -> 0
            lower.startsWith("ap") || lower.startsWith("softap") -> 1
            lower.startsWith("rndis") || lower.startsWith("usb") -> 2
            lower.startsWith("eth") -> 3
            else -> if (BRIDGE_PREFIXES.any { lower.startsWith(it) }) 4 else 10
        }

        private fun isOverlayInterface(lower: String): Boolean =
            OVERLAY_VPN_PREFIXES.any { lower.startsWith(it) }

        private fun isCellularOrIgnored(lower: String): Boolean {
            if (lower == "lo") return true
            return CELLULAR_OR_IGNORED_PREFIXES.any { lower.startsWith(it) }
        }

        private fun ipv4Order(ip: String): Long {
            val parts = ip.split('.')
            if (parts.size != 4) return UNKNOWN_IPV4_ORDER
            var value = 0L
            for (part in parts) {
                val octet = part.toIntOrNull() ?: return UNKNOWN_IPV4_ORDER
                if (octet !in 0..255) return UNKNOWN_IPV4_ORDER
                value = (value shl 8) or octet.toLong()
            }
            return value
        }
    }
}

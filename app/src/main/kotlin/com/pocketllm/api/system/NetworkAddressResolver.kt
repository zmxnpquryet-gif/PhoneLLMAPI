package com.pocketllm.api.system

import android.content.Context
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * LAN endpoints currently usable to reach the embedded server.
 *
 * @property primaryLanIp best LAN IPv4 address for clients, or `null` when no
 *   usable LAN interface exists.
 * @property allLanIps every usable LAN IPv4 address, ordered by preference.
 * @property interfaceName interface that owns [primaryLanIp], or `null`.
 * @property isWifiConnected whether a Wi-Fi station (`wlan*`) interface currently
 *   has a usable site-local IPv4 address.
 */
data class NetworkEndpointInfo(
    val primaryLanIp: String?,
    val allLanIps: List<String>,
    val interfaceName: String?,
    val isWifiConnected: Boolean,
)

/**
 * Resolves LAN endpoints and builds copy-ready base URLs.
 *
 * Only non-loopback, site-local IPv4 addresses are considered. Interfaces that
 * commonly carry LAN traffic are preferred in this order: `wlan*`, `ap*`,
 * `rndis*`, `eth*`, followed by other bridge-like interfaces. Cellular, VPN and
 * tunnel interfaces (`rmnet*`, `tun*`, `ppp*`, ...) are excluded because they are
 * not reachable from other devices on the local network.
 *
 * The class is stateless and safe to call from any thread. The optional
 * [Context] mirrors typical DI construction and is currently unused; [resolve]
 * does not require the `ACCESS_NETWORK_STATE` permission.
 */
class NetworkAddressResolver(@Suppress("UNUSED_PARAMETER") context: Context? = null) {

    /** Enumerates LAN interfaces and returns the best endpoint information. */
    fun resolve(): NetworkEndpointInfo = resolveEndpointInfo()

    /**
     * Builds `http://<ip>:<port>` for clients.
     *
     * When [host] is a wildcard bind address (`0.0.0.0`, `::`, blank) the primary
     * LAN IP from [info] is substituted; when no LAN IP exists it falls back to
     * `127.0.0.1`. A concrete host is preserved as-is.
     */
    fun resolveBaseUrl(
        host: String = "0.0.0.0",
        port: Int,
        info: NetworkEndpointInfo,
    ): String = buildBaseUrl(host, port, info)

    companion object {
        private const val FALLBACK_HOST = "127.0.0.1"
        private const val UNKNOWN_IPV4_ORDER = Long.MAX_VALUE

        private val EXCLUDED_PREFIXES = listOf(
            "rmnet", "ccmni", "ccmi", "pdp", "tun", "tap", "ppp", "dummy",
            "sit", "ip6tnl", "gre", "ipsec", "vti", "radio", "uwb", "clat",
            "nat", "ifb", "v4-",
        )

        private val BRIDGE_PREFIXES = listOf("swlan", "wifi", "br", "bridge", "p2p")

        private data class LanCandidate(
            val priority: Int,
            val interfaceName: String,
            val ip: String,
        )

        /** Enumerates LAN interfaces and returns the best endpoint information. */
        fun resolve(): NetworkEndpointInfo = resolveEndpointInfo()

        /**
         * Builds `http://<ip>:<port>` for clients. See
         * [NetworkAddressResolver.resolveBaseUrl].
         */
        fun resolveBaseUrl(
            host: String = "0.0.0.0",
            port: Int,
            info: NetworkEndpointInfo,
        ): String = buildBaseUrl(host, port, info)

        private fun resolveEndpointInfo(): NetworkEndpointInfo {
            val candidates = collectCandidates()
            val primary = candidates.firstOrNull()
            return NetworkEndpointInfo(
                primaryLanIp = primary?.ip,
                allLanIps = candidates.map { it.ip }.distinct(),
                interfaceName = primary?.interfaceName,
                isWifiConnected = candidates.any { it.interfaceName.lowercase().startsWith("wlan") },
            )
        }

        private fun buildBaseUrl(host: String, port: Int, info: NetworkEndpointInfo): String {
            val trimmedHost = host.trim()
            val isWildcard = trimmedHost.isEmpty() ||
                trimmedHost == "0.0.0.0" ||
                trimmedHost == "::" ||
                trimmedHost == "[::]" ||
                trimmedHost == "*"
            val ip = if (isWildcard) {
                info.primaryLanIp?.takeIf { it.isNotBlank() } ?: FALLBACK_HOST
            } else {
                trimmedHost
            }
            return "http://$ip:$port"
        }

        private fun collectCandidates(): List<LanCandidate> {
            val result = ArrayList<LanCandidate>()
            val interfaces = try {
                NetworkInterface.getNetworkInterfaces()
            } catch (t: Throwable) {
                null
            } ?: return emptyList()

            while (interfaces.hasMoreElements()) {
                val networkInterface = try {
                    interfaces.nextElement()
                } catch (t: Throwable) {
                    null
                } ?: continue
                val name = try {
                    networkInterface.name
                } catch (t: Throwable) {
                    null
                }
                if (name.isNullOrBlank() || isExcluded(name)) continue

                val isUsable = try {
                    networkInterface.isUp && !networkInterface.isLoopback
                } catch (t: Throwable) {
                    // Some OEM kernels deny interface flags; keep the interface and
                    // rely on the address checks below instead.
                    true
                }
                if (!isUsable) continue

                val addresses = try {
                    networkInterface.inetAddresses
                } catch (t: Throwable) {
                    null
                } ?: continue

                while (addresses.hasMoreElements()) {
                    val address = try {
                        addresses.nextElement()
                    } catch (t: Throwable) {
                        null
                    } ?: continue
                    if (address !is Inet4Address) continue
                    if (address.isLoopbackAddress ||
                        address.isLinkLocalAddress ||
                        address.isAnyLocalAddress ||
                        address.isMulticastAddress
                    ) {
                        continue
                    }
                    if (!address.isSiteLocalAddress) continue
                    val hostAddress = address.hostAddress ?: continue
                    result.add(
                        LanCandidate(
                            priority = priorityOf(name),
                            interfaceName = name,
                            ip = hostAddress,
                        ),
                    )
                }
            }

            return result.sortedWith(
                compareBy<LanCandidate> { it.priority }
                    .thenBy { it.interfaceName }
                    .thenBy { ipv4Order(it.ip) },
            )
        }

        private fun priorityOf(interfaceName: String): Int {
            val lower = interfaceName.lowercase()
            return when {
                lower.startsWith("wlan") -> 0
                lower.startsWith("ap") || lower.startsWith("softap") -> 1
                lower.startsWith("rndis") || lower.startsWith("usb") -> 2
                lower.startsWith("eth") -> 3
                else -> if (BRIDGE_PREFIXES.any { lower.startsWith(it) }) 4 else 10
            }
        }

        private fun isExcluded(interfaceName: String): Boolean {
            val lower = interfaceName.lowercase()
            if (lower == "lo") return true
            return EXCLUDED_PREFIXES.any { lower.startsWith(it) }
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

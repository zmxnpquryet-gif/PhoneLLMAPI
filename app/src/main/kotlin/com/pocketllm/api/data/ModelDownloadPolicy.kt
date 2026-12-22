package com.pocketllm.api.data

import okhttp3.Dns
import okhttp3.HttpUrl
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * The initial request must be a Hugging Face model file. Follow only the registry's own
 * HTTPS download infrastructure. Never delegate a redirect or DNS lookup to a proxy.
 */
internal object RegistryPolicy {
    private val cdns = setOf("cdn-lfs.huggingface.co", "cdn-lfs.hf.co", "cdn-lfs-us-1.hf.co", "cdn-lfs-eu-1.hf.co")
    private fun approvedHost(host: String): Boolean =
        host == "huggingface.co" || host in cdns || host.endsWith(".xethub.hf.co")

    fun validate(url: HttpUrl, redirect: Boolean) {
        require(url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty()) {
            "Model downloads require HTTPS on port 443 without credentials"
        }
        require(approvedHost(url.host)) { "Unapproved model download host" }
        if (!redirect) {
            val parts = url.pathSegments
            require(url.host == "huggingface.co" && parts.size >= 5 && parts[2] == "resolve" &&
                parts.last().endsWith(".gguf", ignoreCase = true)
            ) { "Use a Hugging Face GGUF resolve URL" }
        }
    }

    // This is OkHttp's resolver, not a separate preflight lookup. The exact verified
    // addresses returned here are the addresses the transport uses for its connections.
    fun dns(delegate: Dns): Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!approvedHost(hostname)) throw UnknownHostException("Unapproved download host")
            val results = delegate.lookup(hostname)
            if (results.isEmpty() || !results.all(::publicAddress)) {
                throw UnknownHostException("Model registry must resolve only to public addresses")
            }
            return results
        }
    }

    private fun publicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return false
        val bytes = address.address.map { it.toInt() and 255 }
        val (a, b, c, d) = bytes
        if (bytes.size == 4) {
            return a in 1..223 &&
                !(a == 100 && b in 64..127) && // shared address space, including Tailscale
                !(a == 192 && (b == 0 || (b == 88 && c == 99))) &&
                !(a == 198 && (b in 18..19 || (b == 51 && c == 100))) &&
                !(a == 203 && b == 0 && c == 113)
        }
        // Global unicast only, excluding transition, documentation and special ranges.
        return bytes.size == 16 && a in 0x20..0x3f &&
            !(a == 0x20 && b == 0x01 && (c < 2 || (c == 0x0d && d == 0xb8))) &&
            !(a == 0x20 && b == 0x02) && !(a == 0x3f && b == 0xff)
    }
}

private const val GIB = 1L shl 30

/** Limits include any bytes already present in a resumed file. */
data class ModelStorageLimits(
    val perModelBytes: Long = 8 * GIB,
    val totalBytes: Long = 24 * GIB,
    val reserveBytes: Long = GIB,
) {
    init {
        require(perModelBytes > 0 && totalBytes >= perModelBytes && reserveBytes > 0)
    }

    internal fun fileLimit(directory: File, part: File): Long {
        var remaining = totalBytes
        val entries = directory.listFiles() ?: throw IOException("Cannot check model storage")
        for (file in entries) {
            if (file != part && file.isFile) remaining = (remaining - file.length()).coerceAtLeast(0)
        }
        return minOf(perModelBytes, remaining)
    }

    internal fun checkWrite(limit: Long, existing: Long, incoming: Long, usable: Long) {
        if (existing !in 0..limit || incoming < 0 || incoming > limit - existing) {
            throw IOException("Model storage quota exceeded")
        }
        if (usable < reserveBytes || incoming > usable - reserveBytes) {
            throw IOException("Insufficient device storage to preserve free space")
        }
    }
}

package com.cdgapp.plexoh.data.shield

import com.cdgapp.plexoh.domain.model.DohStats
import com.cdgapp.plexoh.domain.model.ShieldDohMode
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Pure-OkHttp RFC 8484 DNS-over-HTTPS (DoH) resolver & domain-level ad blocker
 * targeting AdGuard DNS (https://dns.adguard-dns.com/dns-query) with in-memory TTL cache.
 */
@Singleton
class AdGuardDohResolver @Inject constructor() : Dns {

    internal data class CachedDnsResult(
        val addresses: List<InetAddress>,
        val isBlocked: Boolean,
        val expiresAtMillis: Long
    )

    @Volatile
    private var dohMode: ShieldDohMode = ShieldDohMode.OFF

    private val cache = ConcurrentHashMap<String, CachedDnsResult>(512)
    private val queriesCount = AtomicInteger(0)
    private val blockedCount = AtomicInteger(0)
    private val _stats = MutableStateFlow(DohStats())
    val stats: StateFlow<DohStats> = _stats.asStateFlow()

    private val bootstrapDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            when (hostname.lowercase(Locale.US)) {
                "dns.adguard-dns.com", "adguard-dns.com" -> listOf(
                    InetAddress.getByAddress(byteArrayOf(94.toByte(), 140.toByte(), 14.toByte(), 14.toByte())),
                    InetAddress.getByAddress(byteArrayOf(94.toByte(), 140.toByte(), 15.toByte(), 15.toByte()))
                )
                else -> Dns.SYSTEM.lookup(hostname)
            }
    }

    private val dohTransportClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(bootstrapDns)
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(2500, TimeUnit.MILLISECONDS)
            .writeTimeout(2500, TimeUnit.MILLISECONDS)
            .build()
    }

    fun setDohMode(mode: ShieldDohMode) {
        if (dohMode != mode) {
            dohMode = mode
            cache.clear()
        }
    }

    fun getDohMode(): ShieldDohMode = dohMode

    fun isEnabled(): Boolean = dohMode != ShieldDohMode.OFF

    override fun lookup(hostname: String): List<InetAddress> {
        val endpoint = dohMode.endpointUrl ?: return Dns.SYSTEM.lookup(hostname)
        val cleanHost = hostname.trim().lowercase(Locale.US)
        if (cleanHost.isBlank() || cleanHost == "localhost" || isIpLiteral(cleanHost)) {
            return Dns.SYSTEM.lookup(hostname)
        }

        val resolved = resolveViaDoh(cleanHost, endpoint)
        if (resolved != null) {
            if (resolved.isBlocked) {
                throw java.net.UnknownHostException("Blocked by AdGuard DoH: $cleanHost")
            }
            if (resolved.addresses.isNotEmpty()) {
                return resolved.addresses
            }
        }
        return Dns.SYSTEM.lookup(hostname)
    }

    /**
     * Checks via AdGuard DoH whether [host] resolves to a sinkhole IP (0.0.0.0 / ::) or NXDOMAIN.
     * Safe for WebView's background shouldInterceptRequest thread with short timeout + TTL caching.
     */
    fun isDomainBlockedByDoh(host: String?): Boolean {
        val endpoint = dohMode.endpointUrl ?: return false
        val cleanHost = host?.trim()?.lowercase(Locale.US)?.takeIf {
            it.contains('.') && !isIpLiteral(it) && it != "dns.adguard-dns.com"
        } ?: return false

        val resolved = resolveViaDoh(cleanHost, endpoint) ?: return false
        return resolved.isBlocked
    }

    private fun resolveViaDoh(cleanHost: String, endpoint: String): CachedDnsResult? {
        val now = System.currentTimeMillis()
        cache[cleanHost]?.let { cached ->
            if (cached.expiresAtMillis > now) {
                return cached
            }
            cache.remove(cleanHost)
        }

        val wireQuery = buildDnsAQuery(cleanHost) ?: return null
        val request = Request.Builder()
            .url(endpoint)
            .post(wireQuery.toRequestBody(DNS_MESSAGE_MEDIA_TYPE))
            .header("Accept", "application/dns-message")
            .header("Content-Type", "application/dns-message")
            .build()

        val result = runCatching {
            dohTransportClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val bytes = response.body?.bytes() ?: return@use null
                parseDnsAResponse(bytes, now)
            }
        }.getOrNull() ?: return null

        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.clear()
        }
        cache[cleanHost] = result

        val q = queriesCount.incrementAndGet()
        val b = if (result.isBlocked) blockedCount.incrementAndGet() else blockedCount.get()
        _stats.update { DohStats(queriesResolved = q, domainsBlocked = b) }
        return result
    }

    internal fun buildDnsAQuery(host: String): ByteArray? {
        val labels = host.split('.').filter { it.isNotEmpty() }
        if (labels.isEmpty()) return null
        val out = ByteArrayOutputStream(64)
        // Header: ID=0x1337, Flags=0x0100 (standard query, RD=1), QDCOUNT=1, AN=0, NS=0, AR=0
        out.write(0x13)
        out.write(0x37)
        out.write(0x01)
        out.write(0x00)
        out.write(0x00)
        out.write(0x01)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)
        out.write(0x00)

        for (label in labels) {
            val encoded = label.toByteArray(Charsets.US_ASCII)
            if (encoded.size > 63) return null
            out.write(encoded.size)
            out.write(encoded)
        }
        out.write(0x00)
        // QTYPE = A (1), QCLASS = IN (1)
        out.write(0x00)
        out.write(0x01)
        out.write(0x00)
        out.write(0x01)
        return out.toByteArray()
    }

    internal fun parseDnsAResponse(packet: ByteArray, nowMillis: Long): CachedDnsResult? {
        if (packet.size < 12) return null
        val rcode = packet[3].toInt() and 0x0F
        val qdCount = ((packet[4].toInt() and 0xFF) shl 8) or (packet[5].toInt() and 0xFF)
        val anCount = ((packet[6].toInt() and 0xFF) shl 8) or (packet[7].toInt() and 0xFF)

        var offset = 12
        repeat(qdCount) {
            offset = skipDnsName(packet, offset) ?: return null
            offset += 4 // QTYPE + QCLASS
            if (offset > packet.size) return null
        }

        val addresses = ArrayList<InetAddress>(anCount.coerceAtLeast(1))
        var minTtlSec = DEFAULT_TTL_SECONDS
        var hasSinkholeIp = false

        repeat(anCount) {
            offset = skipDnsName(packet, offset) ?: return@repeat
            if (offset + 10 > packet.size) return@repeat
            val type = ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)
            val ttl = ((packet[offset + 4].toLong() and 0xFF) shl 24) or
                ((packet[offset + 5].toLong() and 0xFF) shl 16) or
                ((packet[offset + 6].toLong() and 0xFF) shl 8) or
                (packet[offset + 7].toLong() and 0xFF)
            val rdLen = ((packet[offset + 8].toInt() and 0xFF) shl 8) or (packet[offset + 9].toInt() and 0xFF)
            offset += 10
            if (offset + rdLen > packet.size) return@repeat

            if (ttl > 0L) {
                minTtlSec = minOf(minTtlSec, ttl.coerceIn(30L, 3600L))
            }
            if (type == 1 && rdLen == 4) {
                val ipBytes = packet.copyOfRange(offset, offset + 4)
                val isZero = ipBytes[0].toInt() == 0 && ipBytes[1].toInt() == 0 &&
                    ipBytes[2].toInt() == 0 && ipBytes[3].toInt() == 0
                if (isZero) {
                    hasSinkholeIp = true
                } else {
                    runCatching { InetAddress.getByAddress(ipBytes) }.getOrNull()?.let(addresses::add)
                }
            } else if (type == 28 && rdLen == 16) {
                val ipBytes = packet.copyOfRange(offset, offset + 16)
                if (ipBytes.all { it.toInt() == 0 }) {
                    hasSinkholeIp = true
                } else {
                    runCatching { InetAddress.getByAddress(ipBytes) }.getOrNull()?.let(addresses::add)
                }
            }
            offset += rdLen
        }

        // AdGuard DNS returns 0.0.0.0 / :: for blocked ad/tracker domains
        val blocked = hasSinkholeIp || (rcode == 0 && anCount > 0 && addresses.isEmpty())
        val ttlMs = (if (blocked) minTtlSec.coerceAtLeast(120L) else minTtlSec) * 1000L
        return CachedDnsResult(
            addresses = addresses,
            isBlocked = blocked,
            expiresAtMillis = nowMillis + ttlMs
        )
    }

    private fun skipDnsName(packet: ByteArray, startOffset: Int): Int? {
        var idx = startOffset
        var steps = 0
        while (idx < packet.size && steps < 128) {
            val len = packet[idx].toInt() and 0xFF
            if (len == 0) return idx + 1
            if ((len and 0xC0) == 0xC0) {
                return if (idx + 2 <= packet.size) idx + 2 else null
            }
            idx += 1 + len
            steps++
        }
        return null
    }

    private fun isIpLiteral(host: String): Boolean {
        if (host.contains(':')) return true
        return host.all { it.isDigit() || it == '.' }
    }

    companion object {
        private val DNS_MESSAGE_MEDIA_TYPE = "application/dns-message".toMediaType()
        private const val MAX_CACHE_ENTRIES = 1024
        private const val DEFAULT_TTL_SECONDS = 300L
    }
}

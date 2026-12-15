package com.cdgapp.plexoh.data.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Xml
import com.cdgapp.plexoh.data.diagnostics.DiagnosticLogger
import com.cdgapp.plexoh.domain.model.ScreencastDevice
import com.cdgapp.plexoh.domain.model.ScreencastProtocol
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.TimeUnit
import org.xmlpull.v1.XmlPullParser

internal data class DlnaDevice(
    val device: ScreencastDevice,
    val controlUrl: URL
)

internal object DlnaDeviceDiscovery {
    private const val SSDP_ADDRESS = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val SEARCH_REQUEST =
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: 239.255.255.250:1900\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: 2\r\n" +
            "ST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n"

    private val lockGuard = Any()
    @Volatile
    private var sharedMulticastLock: WifiManager.MulticastLock? = null

    fun discover(context: Context): List<DlnaDevice> {
        val locations = linkedSetOf<URL>()
        val multicastLock = acquireMulticastLock(context)
        try {
            DatagramSocket(null).use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(0))
                socket.soTimeout = 350
                val request = SEARCH_REQUEST.toByteArray(Charsets.US_ASCII)
                socket.send(
                    DatagramPacket(
                        request,
                        request.size,
                        InetAddress.getByName(SSDP_ADDRESS),
                        SSDP_PORT
                    )
                )
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                while (System.nanoTime() < deadline) {
                    val bytes = ByteArray(4096)
                    val packet = DatagramPacket(bytes, bytes.size)
                    try {
                        socket.receive(packet)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    }
                    val headers = packet.data
                        .copyOfRange(0, packet.length)
                        .toString(Charsets.ISO_8859_1)
                        .lineSequence()
                        .mapNotNull { line ->
                            val separator = line.indexOf(':')
                            if (separator <= 0) null else {
                                line.substring(0, separator).trim().lowercase() to
                                    line.substring(separator + 1).trim()
                            }
                        }
                        .toMap()
                    headers["location"]?.let { raw ->
                        parseLocalHttpUrl(raw)?.let(locations::add)
                    }
                }
            }
        } finally {
            releaseMulticastLock(multicastLock)
        }
        return locations.mapNotNull(::readDeviceDescription)
            .distinctBy { it.device.id }
    }

    private fun acquireMulticastLock(context: Context): WifiManager.MulticastLock? {
        return synchronized(lockGuard) {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return@synchronized null
            val lock = sharedMulticastLock ?: wifiManager.createMulticastLock("plexoh-dlna-discovery")?.apply {
                setReferenceCounted(false)
            }.also { sharedMulticastLock = it }
                ?: return@synchronized null
            runCatching {
                if (!lock.isHeld) lock.acquire()
                lock
            }.onFailure { error ->
                DiagnosticLogger.record("DlnaDeviceDiscovery", "No se pudo adquirir MulticastLock", error)
            }.getOrNull()
        }
    }

    private fun releaseMulticastLock(lock: WifiManager.MulticastLock?) {
        if (lock == null) return
        synchronized(lockGuard) {
            runCatching {
                if (lock.isHeld) lock.release()
            }.onFailure { error ->
                DiagnosticLogger.record("DlnaDeviceDiscovery", "No se pudo liberar MulticastLock", error)
            }
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun isMulticastLockHeldForTest(): Boolean = synchronized(lockGuard) {
        sharedMulticastLock?.isHeld == true
    }

    internal fun readDeviceDescription(location: URL): DlnaDevice? {
        val connection = location.openConnection() as? HttpURLConnection ?: return null
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 3_000
        connection.readTimeout = 3_000
        return try {
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { input ->
                val parser = Xml.newPullParser()
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                parser.setInput(input, Charsets.UTF_8.name())
                var friendlyName: String? = null
                var udn: String? = null
                var controlPath: String? = null
                var serviceType: String? = null
                var urlBase: String? = null
                var currentTag: String? = null
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> currentTag = parser.name.substringAfter(':')
                        XmlPullParser.TEXT -> {
                            val value = parser.text.trim()
                            when (currentTag?.lowercase()) {
                                "friendlyname" -> if (value.isNotBlank()) friendlyName = value
                                "udn" -> if (value.isNotBlank()) udn = value
                                "urlbase" -> if (value.isNotBlank()) urlBase = value
                                "controlurl" -> if (value.isNotBlank()) controlPath = value
                                "servicetype" -> if (value.contains("AVTransport", ignoreCase = true)) {
                                    serviceType = value
                                }
                            }
                        }
                        XmlPullParser.END_TAG -> currentTag = null
                    }
                    event = parser.next()
                }
                val id = udn ?: location.toExternalForm()
                val control = controlPath?.takeIf { serviceType != null } ?: return@use null
                val base = urlBase?.let(::parseLocalHttpUrl) ?: location
                val controlUrl = parseLocalHttpUrl(URL(base, control).toExternalForm()) ?: return@use null
                DlnaDevice(
                    device = ScreencastDevice(
                        id = id,
                        name = friendlyName ?: "Smart TV",
                        protocol = ScreencastProtocol.DLNA
                    ),
                    controlUrl = controlUrl
                )
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun parseLocalHttpUrl(raw: String): URL? {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        if (!uri.scheme.equals("http", ignoreCase = true)) return null
        val host = uri.host ?: return null
        val resolvedAddresses = runCatching { InetAddress.getAllByName(host).toList() }.getOrNull()
            ?: return null
        if (resolvedAddresses.isEmpty() || resolvedAddresses.any {
                !it.isSiteLocalAddress && !it.isLinkLocalAddress && !it.isLoopbackAddress
            }
        ) return null
        return runCatching { URL(uri.toASCIIString()) }.getOrNull()
    }
}

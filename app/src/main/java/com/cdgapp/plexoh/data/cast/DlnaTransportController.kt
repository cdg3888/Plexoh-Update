package com.cdgapp.plexoh.data.cast

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal class DlnaTransportController(private val context: Context) {
    private var activeDevice: DlnaDevice? = null
    private var localServer: LanMediaServer? = null

    fun play(device: DlnaDevice, rawUrl: String, title: String, mimeType: String) {
        stop()
        val mediaUrl = if (
            rawUrl.startsWith("file://", true) ||
            rawUrl.startsWith("content://", true) ||
            rawUrl.startsWith("/")
        ) {
            LanMediaServer.start(context, rawUrl, mimeType).also { localServer = it }.url
        } else {
            require(rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) {
                "Este dispositivo DLNA solo admite archivos locales y URL HTTP(S)"
            }
            rawUrl
        }
        val metadata = buildDidlMetadata(mediaUrl, title, mimeType)
        invoke(device, "SetAVTransportURI", buildString {
            append("<InstanceID>0</InstanceID>")
            append("<CurrentURI>${xmlEscape(mediaUrl)}</CurrentURI>")
            append("<CurrentURIMetaData>${xmlEscape(metadata)}</CurrentURIMetaData>")
        })
        invoke(device, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
        activeDevice = device
    }

    fun stop() {
        val device = activeDevice
        try {
            if (device != null) invoke(device, "Stop", "<InstanceID>0</InstanceID>")
        } finally {
            activeDevice = null
            stopLocalServer()
        }
    }

    private fun stopLocalServer() {
        localServer?.close()
        localServer = null
    }

    private fun invoke(device: DlnaDevice, action: String, arguments: String) {
        val serviceType = "urn:schemas-upnp-org:service:AVTransport:1"
        val body = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body><u:$action xmlns:u="$serviceType">$arguments</u:$action></s:Body>
            </s:Envelope>
        """.trimIndent()
        val connection = device.controlUrl.openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.requestMethod = "POST"
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            connection.setRequestProperty("SOAPAction", "\"$serviceType#$action\"")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) {
                val details = connection.errorStream?.bufferedReader()?.use {
                    CharArray(300).let { buffer ->
                        val read = it.read(buffer)
                        if (read > 0) String(buffer, 0, read) else ""
                    }
                }.orEmpty()
                error("La TV rechazó la acción DLNA $action ($status): ${details.take(300)}")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun buildDidlMetadata(url: String, title: String, mimeType: String): String {
        val escapedTitle = xmlEscape(title)
        val escapedUrl = xmlEscape(url)
        val escapedMime = xmlEscape(mimeType)
        val protocolInfo = "http-get:*:$escapedMime:*"
        val encoded = URLEncoder.encode(title, Charsets.UTF_8.name())
        return """
            <DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
              <item id="0" parentID="-1" restricted="1">
                <dc:title>$escapedTitle</dc:title>
                <upnp:class>object.item.videoItem</upnp:class>
                <res protocolInfo="$protocolInfo" id="$encoded">$escapedUrl</res>
              </item>
            </DIDL-Lite>
        """.trimIndent()
    }

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}

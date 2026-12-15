package com.cdgapp.plexoh.data.playback

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Lightweight local proxy allowing media players to play remote streams requiring
 * Cookie, Authorization, Origin, Referer, and User-Agent headers, including HLS playlists.
 */
class LocalStreamHeaderProxy(
    private val baseHeaders: Map<String, String>,
    baseClient: OkHttpClient = DEFAULT_HTTP_CLIENT,
    private val bindAddress: InetAddress = InetAddress.getByName("127.0.0.1"),
    private val advertisedHost: String = bindAddress.hostAddress ?: "127.0.0.1",
    requireAccessToken: Boolean = false
) : Closeable {

    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val running = AtomicBoolean(true)
    private val serverSocket = ServerSocket(0, 32, bindAddress)
    private val port: Int = serverSocket.localPort
    private val accessToken: String? = if (requireAccessToken) {
        UUID.randomUUID().toString().replace("-", "")
    } else {
        null
    }
    @Volatile private var rootOrigin: String? = null
    private val baseUrl: String = buildString {
        append("http://")
        append(advertisedHost)
        append(':')
        append(port)
        accessToken?.let { append("/$it") }
    }
    private val executor: ExecutorService = Executors.newFixedThreadPool(6)
    private val perUrlHeaders: MutableMap<String, Map<String, String>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Map<String, String>>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>?): Boolean =
                size > MAX_URL_HEADER_ENTRIES
        }
    )

    init {
        executor.execute {
            while (running.get() && !serverSocket.isClosed) {
                val clientSocket = runCatching { serverSocket.accept() }.getOrNull() ?: break
                executor.execute { handleClient(clientSocket) }
            }
        }
    }

    fun registerUrl(targetUrl: String, extraHeaders: Map<String, String> = emptyMap()): String {
        require(targetUrl.startsWith("http://", true) || targetUrl.startsWith("https://", true)) {
            "El proxy solo admite streams HTTP(S)"
        }
        if (accessToken != null) {
            val targetOrigin = originOf(targetUrl)
                ?: error("La URL del stream no tiene un origen HTTP válido")
            synchronized(this) {
                if (rootOrigin == null) rootOrigin = targetOrigin
            }
        }
        perUrlHeaders[targetUrl] = extraHeaders
        val encoded = URLEncoder.encode(targetUrl, "UTF-8")
        return "$baseUrl/proxy?u=$encoded"
    }

    private fun handleClient(socket: Socket) {
        socket.use { clientSock ->
            runCatching {
                clientSock.soTimeout = 30_000
                val reader = BufferedReader(InputStreamReader(BufferedInputStream(clientSock.getInputStream()), Charsets.UTF_8))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawPath = parts[1]

                val incomingHeaders = linkedMapOf<String, String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val k = line.substring(0, idx).trim()
                        val v = line.substring(idx + 1).trim()
                        incomingHeaders[k] = v
                    }
                }

                val targetUrl = extractTargetUrl(rawPath) ?: return
                val reqBuilder = Request.Builder().url(targetUrl)
                if (method == "HEAD") {
                    reqBuilder.head()
                } else {
                    reqBuilder.get()
                }

                val targetOrigin = originOf(targetUrl)
                val originHeaders = if (accessToken == null || targetOrigin != null && targetOrigin == rootOrigin) {
                    baseHeaders
                } else {
                    baseHeaders.filterKeys { !it.equals("Cookie", true) && !it.equals("Authorization", true) }
                }
                val mergedHeaders = LinkedHashMap<String, String>(originHeaders)
                perUrlHeaders[targetUrl]?.let { mergedHeaders.putAll(it) }
                mergedHeaders.forEach { (k, v) ->
                    if (isForwardableHeader(k, v)) {
                        reqBuilder.header(k, v)
                    }
                }
                incomingHeaders.entries.firstOrNull { it.key.equals("Range", ignoreCase = true) }?.let { (_, rangeVal) ->
                    reqBuilder.header("Range", rangeVal)
                }

                client.newCall(reqBuilder.build()).execute().use { upstream ->
                    val out = BufferedOutputStream(clientSock.getOutputStream())
                    val contentType = upstream.header("Content-Type").orEmpty()
                    val cleanUrlPath = targetUrl.substringBefore('?').substringBefore('#').lowercase()
                    val isM3u8 = method != "HEAD" && (
                        cleanUrlPath.endsWith(".m3u8") ||
                            contentType.contains("mpegurl", ignoreCase = true)
                        )

                    if (upstream.isSuccessful && isM3u8) {
                        val rawPlaylist = upstream.body?.string().orEmpty()
                        val rewritten = rewriteHlsPlaylist(rawPlaylist, upstream.request.url.toString())
                        val bytes = rewritten.toByteArray(Charsets.UTF_8)
                        val statusMsg = upstream.message.ifBlank { "OK" }
                        out.write("HTTP/1.1 ${upstream.code} $statusMsg\r\n".toByteArray(Charsets.US_ASCII))
                        out.write("Content-Type: application/vnd.apple.mpegurl; charset=utf-8\r\n".toByteArray(Charsets.US_ASCII))
                        out.write("Content-Length: ${bytes.size}\r\n".toByteArray(Charsets.US_ASCII))
                        out.write("Connection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                        out.write(bytes)
                        out.flush()
                    } else {
                        val statusMsg = upstream.message.ifBlank { "OK" }
                        out.write("HTTP/1.1 ${upstream.code} $statusMsg\r\n".toByteArray(Charsets.US_ASCII))
                        if (contentType.isNotBlank()) {
                            out.write("Content-Type: $contentType\r\n".toByteArray(Charsets.US_ASCII))
                        }
                        upstream.header("Content-Length")?.let {
                            out.write("Content-Length: $it\r\n".toByteArray(Charsets.US_ASCII))
                        }
                        upstream.header("Content-Range")?.let {
                            out.write("Content-Range: $it\r\n".toByteArray(Charsets.US_ASCII))
                        }
                        upstream.header("Accept-Ranges")?.let {
                            out.write("Accept-Ranges: $it\r\n".toByteArray(Charsets.US_ASCII))
                        }
                        out.write("Connection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))

                        if (method != "HEAD") {
                            upstream.body?.byteStream()?.use { bodyStream ->
                                val buffer = ByteArray(16 * 1024)
                                while (running.get()) {
                                    val read = bodyStream.read(buffer)
                                    if (read == -1) break
                                    out.write(buffer, 0, read)
                                }
                            }
                        }
                        out.flush()
                    }
                }
            }
        }
    }

    private fun extractTargetUrl(rawPath: String): String? {
        val authorizedPath = if (accessToken == null) {
            rawPath
        } else {
            val prefix = "/$accessToken/"
            if (!rawPath.startsWith(prefix)) return null
            rawPath.removePrefix("/$accessToken")
        }
        val query = authorizedPath.substringAfter('?', "")
        if (query.isBlank()) return null
        val encoded = query.split('&')
            .firstOrNull { it.startsWith("u=") }
            ?.substringAfter('=')
            ?: return null
        val targetUrl = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull()
            ?: return null
        if (targetUrl !in perUrlHeaders) return null
        return targetUrl.takeIf {
            it.startsWith("http://", true) || it.startsWith("https://", true)
        }
    }

    private fun originOf(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val port = when {
            uri.port >= 0 -> uri.port
            scheme == "https" -> 443
            else -> 80
        }
        return "$scheme://$host:$port"
    }

    private fun isForwardableHeader(name: String, value: String): Boolean {
        if (name.isBlank() || value.isBlank() || '\r' in value || '\n' in value) return false
        if (name.equals("Host", true) || name.equals("Range", true)) return false
        if (accessToken == null) return true
        return name.lowercase() in LAN_CAST_HEADERS
    }

    private fun rewriteHlsPlaylist(body: String, playlistUrl: String): String {
        val baseUri = runCatching { URI(playlistUrl) }.getOrNull() ?: return body
        return body.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trim()
            when {
                trimmed.isBlank() -> line
                trimmed.startsWith("#") -> {
                    URI_ATTR_REGEX.replace(line) { match ->
                        val rawRef = match.groupValues[1]
                        val resolved = runCatching { baseUri.resolve(rawRef).toString() }.getOrNull() ?: rawRef
                        """URI="${registerUrl(resolved)}""""
                    }
                }
                else -> {
                    val resolved = runCatching { baseUri.resolve(trimmed).toString() }.getOrNull() ?: trimmed
                    registerUrl(resolved)
                }
            }
        }
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket.close() }
        runCatching { executor.shutdownNow() }
    }

    companion object {
        private const val MAX_URL_HEADER_ENTRIES = 4_096
        private val LAN_CAST_HEADERS = setOf(
            "accept",
            "accept-language",
            "authorization",
            "cookie",
            "origin",
            "referer",
            "sec-fetch-dest",
            "sec-fetch-mode",
            "sec-fetch-site",
            "user-agent"
        )
        private val URI_ATTR_REGEX = Regex("""URI="([^"]+)"""")
        private val DEFAULT_HTTP_CLIENT: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        fun forLanCast(baseHeaders: Map<String, String>): LocalStreamHeaderProxy {
            val host = resolveLanAddress()
            return LocalStreamHeaderProxy(
                baseHeaders = baseHeaders,
                bindAddress = InetAddress.getByName("0.0.0.0"),
                advertisedHost = host.hostAddress
                    ?: error("No se pudo determinar la dirección local para la transmisión"),
                requireAccessToken = true
            )
        }

        private fun resolveLanAddress(): InetAddress {
            val interfaces = NetworkInterface.getNetworkInterfaces()
                ?: error("No se encontró una dirección IPv4 de la red local")
            while (interfaces.hasMoreElements()) {
                val network = interfaces.nextElement()
                if (!network.isUp || network.isLoopback) continue
                val addresses = network.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (!address.isLoopbackAddress &&
                        address.isSiteLocalAddress &&
                        address.address.size == 4
                    ) {
                        return address
                    }
                }
            }
            error("No se encontró una dirección IPv4 de la red local")
        }
    }
}

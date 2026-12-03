package io.github.zahakj.tandem

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Non-RoMM networking stays HTTPS-only even though Android must permit dynamic RoMM HTTP origins. */
object HttpsOnly {
    fun imageClient(checkNetwork: () -> Unit = NetGate::check): okhttp3.OkHttpClient = okhttp3.OkHttpClient.Builder()
        .followSslRedirects(false)
        .addInterceptor { chain ->
            url(chain.request().url.toString())
            chain.proceed(chain.request())
        }
        .addNetworkInterceptor { chain ->
            checkNetwork()
            url(chain.request().url.toString())
            chain.proceed(chain.request())
        }
        .build()

    fun url(address: String): URL {
        val uri = try { URI(address) } catch (_: Exception) { throw IOException("Invalid HTTPS URL") }
        if (!uri.scheme.equals("https", true) || uri.host.isNullOrBlank() || uri.rawUserInfo != null ||
            uri.port != -1 && uri.port !in 1..65535) throw IOException("HTTPS required")
        return uri.toURL()
    }

    /** Follow ordinary HTTPS redirects explicitly, validating each destination before any socket or credentials. */
    fun request(
        address: String, headers: Map<String, String> = emptyMap(), post: ByteArray? = null,
        connectTimeout: Int = 12_000, readTimeout: Int = 25_000,
        checkNetwork: () -> Unit = NetGate::check,
        open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    ): HttpURLConnection {
        var target = url(address)
        var nextHeaders = headers
        var body = post
        repeat(20) {
            checkNetwork()
            val connection = open(target)
            var returned = false
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = connectTimeout
                connection.readTimeout = readTimeout
                nextHeaders.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                if (body != null) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(body.size)
                    checkNetwork()
                    connection.outputStream.use { it.write(body!!) }
                }
                checkNetwork()
                val status = connection.responseCode
                checkNetwork()
                if (status !in listOf(301, 302, 303, 307, 308)) {
                    returned = true
                    return connection
                }
                val location = connection.getHeaderField("Location") ?: throw IOException("Missing HTTPS redirect")
                val next = url(URL(target, location).toString())
                val sameOrigin = target.host.equals(next.host, true) && target.portOrDefault() == next.portOrDefault()
                if (status in listOf(301, 302, 303)) body = null
                if (!sameOrigin) {
                    if (body != null) throw IOException("Cross-origin POST redirect blocked")
                    // Remote APIs can redirect to CDNs. Custom credentials must stay at the original origin.
                    nextHeaders = nextHeaders.filterKeys { it.equals("Accept", true) || it.equals("User-Agent", true) }
                }
                target = next
            } finally {
                if (!returned) connection.disconnect()
            }
        }
        throw IOException("Too many HTTPS redirects")
    }

    private fun URL.portOrDefault() = if (port == -1) 443 else port
}

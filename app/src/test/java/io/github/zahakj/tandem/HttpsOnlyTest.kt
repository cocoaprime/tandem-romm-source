package io.github.zahakj.tandem

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HttpsOnlyTest {
    private class Connection(private val code: Int = 200, private val location: String? = null) : HttpURLConnection(URL("https://fixture.example.test")) {
        var closed = false
        val sent = ByteArrayOutputStream()
        override fun getResponseCode() = code
        override fun getHeaderField(name: String) = if (name == "Location") location else null
        override fun getOutputStream() = sent
        override fun connect() = Unit
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
    }

    @Test fun cleartextAndUnsafeUrlsAreRejectedBeforeOpening() {
        for (url in listOf("http://fixture.example.test", "ftp://fixture.example.test", "https://user:password@fixture.example.test", "https://fixture.example.test:0")) {
            var opened = false
            assertThrows(IOException::class.java) { HttpsOnly.request(url, checkNetwork = {}, open = { opened = true; Connection() }) }
            assertFalse(opened)
        }
    }

    @Test fun httpsRedirectsWorkButDowngradesStopBeforeTheSecondConnection() {
        val connections = mutableListOf<Connection>()
        assertThrows(IOException::class.java) {
            HttpsOnly.request("https://fixture.example.test", checkNetwork = {}, open = {
                Connection(302, "http://fixture.example.test/next").also(connections::add)
            })
        }
        assertEquals(1, connections.size)
        assertTrue(connections.single().closed)
        val redirect = Connection(302, "/next")
        val final = Connection()
        val targets = mutableListOf<String>()
        val result = HttpsOnly.request("https://fixture.example.test", mapOf("Authorization" to "synthetic-token"), checkNetwork = {}, open = {
            targets += it.toString()
            if (targets.size == 1) redirect else final
        })
        assertSame(final, result)
        assertEquals(listOf("https://fixture.example.test", "https://fixture.example.test/next"), targets)
        assertEquals("synthetic-token", final.getRequestProperty("Authorization"))
        assertFalse(final.instanceFollowRedirects)
        assertTrue(redirect.closed)
    }

    @Test fun crossOriginRedirectsStripCustomCredentialsAndBlockPostBodyForwarding() {
        val redirect = Connection(302, "https://cdn.example.test/next")
        val final = Connection()
        var count = 0
        HttpsOnly.request("https://fixture.example.test", mapOf("Authorization" to "synthetic-token", "X-Api-Key" to "synthetic-key", "Accept" to "image/*"),
            checkNetwork = {}, open = { if (++count == 1) redirect else final })
        assertNull(final.getRequestProperty("Authorization"))
        assertNull(final.getRequestProperty("X-Api-Key"))
        assertEquals("image/*", final.getRequestProperty("Accept"))
        count = 0
        val postRedirect = Connection(307, "https://cdn.example.test/next")
        assertThrows(IOException::class.java) {
            HttpsOnly.request("https://fixture.example.test", post = "synthetic-secret".toByteArray(), checkNetwork = {}, open = { count++; postRedirect })
        }
        assertEquals(1, count)
        assertTrue(postRedirect.closed)
    }

    @Test fun privateModeAndCleartextAreBlockedForSharedNetworkingAndImages() {
        var opened = false
        assertThrows(PrivateOffline::class.java) { HttpsOnly.request("https://fixture.example.test", checkNetwork = { throw PrivateOffline() }, open = { opened = true; Connection() }) }
        assertFalse(opened)
        val images = HttpsOnly.imageClient {}
        assertFalse(images.followSslRedirects)
        assertTrue(images.followRedirects)
        val failure = assertThrows(IOException::class.java) { images.newCall(okhttp3.Request.Builder().url("http://127.0.0.1:1/image.png").build()).execute().close() }
        assertEquals("HTTPS required", failure.message)
    }
}

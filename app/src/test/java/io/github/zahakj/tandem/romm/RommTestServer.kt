package io.github.zahakj.tandem.romm

import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext

/**
 * JDK loopback HTTP(S) server. Reflection keeps the host-only jdk.httpserver module out of Android's
 * compile classpath; the JVM running these tests supplies it. No dependency or app trust change is needed.
 */
internal class RommTestServer(tls: SSLContext? = null, private val respond: (Request) -> Reply) : Closeable {
    data class Request(val address: URI, val authorization: String?)
    data class Reply(val body: ByteArray = byteArrayOf(), val type: String = "application/json", val status: Int = 200, val location: String? = null)
    private val serverType = Class.forName("com.sun.net.httpserver.HttpServer")
    private val exchangeType = Class.forName("com.sun.net.httpserver.HttpExchange")
    private val handlerType = Class.forName("com.sun.net.httpserver.HttpHandler")
    private val factoryType = Class.forName(if (tls == null) "com.sun.net.httpserver.HttpServer" else "com.sun.net.httpserver.HttpsServer")
    private val server = factoryType.getMethod("create", InetSocketAddress::class.java, Int::class.javaPrimitiveType)
        .invoke(null, InetSocketAddress("127.0.0.1", 0), 0)
    private val threads = Executors.newCachedThreadPool { task -> Thread(task, "romm-loopback-fixture").apply { isDaemon = true } }
    private val failure = AtomicReference<Throwable?>(null)
    val port: Int get() = (serverType.getMethod("getAddress").invoke(server) as InetSocketAddress).port

    init {
        if (tls != null) {
            val configurator = Class.forName("com.sun.net.httpserver.HttpsConfigurator")
            factoryType.getMethod("setHttpsConfigurator", configurator).invoke(server, configurator.getConstructor(SSLContext::class.java).newInstance(tls))
        }
        val handler = Proxy.newProxyInstance(handlerType.classLoader, arrayOf(handlerType)) { _, method, args ->
            if (method.name == "handle") {
                val exchange = args!![0]
                try {
                    val address = exchangeType.getMethod("getRequestURI").invoke(exchange) as URI
                    @Suppress("UNCHECKED_CAST")
                    val headers = exchangeType.getMethod("getRequestHeaders").invoke(exchange) as Map<String, List<String>>
                    val reply = respond(Request(address, headers.entries.firstOrNull { it.key.equals("Authorization", true) }?.value?.firstOrNull()))
                    @Suppress("UNCHECKED_CAST")
                    val responseHeaders = exchangeType.getMethod("getResponseHeaders").invoke(exchange) as MutableMap<String, List<String>>
                    responseHeaders["Content-Type"] = listOf(reply.type)
                    reply.location?.let { responseHeaders["Location"] = listOf(it) }
                    exchangeType.getMethod("sendResponseHeaders", Int::class.javaPrimitiveType, Long::class.javaPrimitiveType)
                        .invoke(exchange, reply.status, if (reply.body.isEmpty()) -1L else reply.body.size.toLong())
                    (exchangeType.getMethod("getResponseBody").invoke(exchange) as OutputStream).use { it.write(reply.body) }
                } catch (e: InvocationTargetException) {
                    if (e.cause !is IOException) failure.compareAndSet(null, e.cause ?: e)
                } catch (e: Exception) { failure.compareAndSet(null, e) }
                finally { exchangeType.getMethod("close").invoke(exchange) }
            }
            null
        }
        serverType.getMethod("createContext", String::class.java, handlerType).invoke(server, "/", handler)
        serverType.getMethod("setExecutor", Executor::class.java).invoke(server, threads)
        serverType.getMethod("start").invoke(server)
    }

    override fun close() {
        serverType.getMethod("stop", Int::class.javaPrimitiveType).invoke(server, 0)
        threads.shutdownNow()
        check(threads.awaitTermination(10, TimeUnit.SECONDS))
        failure.get()?.let { throw AssertionError("Loopback fixture failed", it) }
    }
}

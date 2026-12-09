package io.github.zahakj.tandem.romm

import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Device-only configuration. Never include credentials in diagnostics or user-facing errors. */
@Serializable
data class RommConfig(
    val server: String = "", val token: String = "", val enabled: Boolean = false,
    val approvedHttpServer: String = "",
) {
    val configured: Boolean get() = server.isNotEmpty() && token.isNotEmpty()
    // Binding the complete normalized root also invalidates approval when a proxy subpath changes.
    val allowHttpConnections: Boolean get() = approvedHttpServer == server && server.startsWith("http://")

    fun withServer(address: String): RommConfig {
        val normalized = RommAddress.normalizeInput(address)
        return if (normalized == server) this else RommConfig(server = normalized)
    }

    fun withHttpApproval(allow: Boolean): RommConfig {
        require(!allow || RommAddress.normalize(server).startsWith("http://")) { "Enter an HTTP server URL first" }
        return copy(approvedHttpServer = if (allow) server else "")
    }
    override fun toString() = "RommConfig(redacted, enabled=$enabled)"
}

object RommAddress {
    /** Scheme-less input needs an explicit protocol choice; parsing never grants HTTP approval. */
    fun needsScheme(text: String): Boolean {
        val input = text.trim()
        val hasScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(input)
        val hostWithPort = Regex("^[A-Za-z0-9.-]+:[0-9]+(?:/.*)?$").matches(input)
        val explicitHttp = input.startsWith("http:", true) || input.startsWith("https:", true)
        return !hasScheme || hostWithPort && !explicitHttp
    }

    fun normalizeInput(text: String, chosenScheme: String? = null): String {
        val input = text.trim()
        if (!needsScheme(input)) return normalize(input)
        require(chosenScheme == "http" || chosenScheme == "https") { "Choose HTTP or HTTPS for this server" }
        return normalize("$chosenScheme://$input")
    }

    /** A website root, optionally under a reverse-proxy subpath; never credentials, query parameters or an API URL. */
    fun normalize(text: String): String {
        require(text.length <= 2048) { "Server URL is too long" }
        val uri = try { URI(text.trim()) } catch (_: Exception) { throw IllegalArgumentException("Enter a valid HTTP or HTTPS server URL") }
        require((uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) && !uri.host.isNullOrBlank() && uri.rawAuthority != null) { "Use an HTTP or HTTPS server URL" }
        require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) { "The URL must not contain credentials, a query or a fragment" }
        require(uri.port == -1 || uri.port in 1..65535) { "Enter a valid server port" }
        val path = uri.rawPath.orEmpty().trimEnd('/')
        require(!path.contains('%') && !path.contains('\\') && path.split('/').none { it == "." || it == ".." }) { "Use a plain server root path" }
        require(!path.endsWith("/api") && !path.endsWith("/openapi.json")) { "Enter the website URL, without /api or /openapi.json" }
        require(!uri.rawAuthority.endsWith(':')) { "Enter a valid server port" }
        return "${uri.scheme.lowercase()}://${uri.rawAuthority}$path"
    }

    fun validToken(token: String): Boolean = token.length in 1..4096 && token.all { it.code in 33..126 }
}

data class RommResponse(val status: Int, val body: String, val contentType: String? = null)
data class RommBinaryResponse(val status: Int, val bytes: ByteArray, val contentType: String? = null)

/** Blocking, bounded GET. Only the explicitly configured origin is used; redirects and HTTP caching are disabled. */
fun interface RommTransport {
    fun get(url: String, bearer: String?): RommResponse
}

class RommHttpTransport(
    private val policy: RommNetworkPolicy,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : RommTransport {
    override fun get(url: String, bearer: String?): RommResponse {
        val response = bytes(url, bearer, MAX_BYTES, "application/json")
        return RommResponse(response.status, response.bytes.toString(Charsets.UTF_8), response.contentType)
    }

    /** Also used for bounded cover reads. Callers must validate returned resource paths before requesting them. */
    fun bytes(url: String, bearer: String?, maxBytes: Int, accept: String = "image/*"): RommBinaryResponse {
        require(maxBytes in 1..MAX_BYTES)
        val target = policy.target(url)
        policy.checkToken(bearer)
        val connection = open(target)
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 12_000
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", accept)
            if (bearer != null) {
                require(RommAddress.validToken(bearer)) { "Invalid API token" }
                connection.setRequestProperty("Authorization", "Bearer $bearer")
            }
            policy.check()
            val status = connection.responseCode
            policy.check()
            val type = connection.contentType
            RommDiagnostics.record(RommDiagnosticEvent(RommDiagnostics.endpoint(url), status, RommDiagnostics.contentType(type)))
            // Do not retain server error bodies: a proxy can echo credentials or private addresses.
            if (status != 200) return RommBinaryResponse(status, byteArrayOf(), type)
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    policy.check()
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val count = input.read(buffer)
                    policy.check()
                    if (count < 0) break
                    if (out.size() + count > maxBytes) throw IOException("Response too large")
                    out.write(buffer, 0, count)
                }
            }
            return RommBinaryResponse(status, out.toByteArray(), type)
        } finally {
            connection.disconnect()
        }
    }

    companion object { const val MAX_BYTES = 8 * 1024 * 1024 }
}

enum class RommProblem(val message: String) {
    Disabled("RoMM is disabled"),
    Configuration("Set a valid RoMM server URL and API token first"),
    HttpDisabled("HTTP is not approved for this server. Enable Allow HTTP connections in RoMM settings"),
    Origin("RoMM blocked a request outside the configured server"),
    PrivateMode("Private mode is on; Tandem stays offline"),
    Authentication("Token rejected. Check that it is valid and has not expired"),
    Permission("Access denied. The token needs platforms.read permission"),
    LibraryPermission("Access denied. Browsing needs platforms.read and roms.read token permissions"),
    Redirect("Server redirected the request. Enter its final website URL; redirects are blocked"),
    Unsupported("This RoMM API does not provide the capability Tandem needs. Check the server API and proxy configuration"),
    Contract("The server did not return the expected RoMM API. Check the website URL and proxy"),
    Parsing("Could not parse the RoMM response. Check Connection Diagnostics and server API compatibility"),
    Missing("This game or file is unavailable, hidden from this user, or no longer on the server"),
    Request("RoMM rejected the API parameters (422). Check API compatibility"),
    RateLimit("RoMM is limiting requests (429). Wait and try again"),
    Timeout("Connection timed out. Check the network or Tailscale connection and try again"),
    Tls("TLS verification failed. Check the server certificate and device clock"),
    Network("Could not reach RoMM. Check the network, server URL and Tailscale connection"),
    Server("RoMM could not complete the request. Try again later"),
}

sealed interface RommResult {
    data class Connected(val platforms: Int, val version: String = "5.4.1", val games: Long? = null) : RommResult
    data class Failed(val problem: RommProblem) : RommResult
}

/** Explicit read-only diagnostics. Platform access alone is never reported as a working library. */
class RommClient(
    private val transport: RommTransport,
    private val checkNetwork: () -> Unit,
    private val diagnostics: RommDiagnosticSink,
) {
    constructor(transport: RommTransport, checkNetwork: () -> Unit) : this(transport, checkNetwork, RommDiagnostics)

    var report = RommConnectionReport()
        private set

    fun test(config: RommConfig): RommResult {
        report = RommConnectionReport()
        val client = RommLibraryClient(config, transport, checkNetwork, diagnostics)
        return try {
            val contract = client.compatibility()
            report = report.copy(version = contract.version, mode = contract.mode, stage = RommEndpoint.Platforms,
                downloads = contract.downloads)
            val platforms = client.platforms()
            report = report.copy(platforms = platforms.size, stage = RommEndpoint.Games)
            val page = client.probeGames()
            report = report.copy(sampledGames = page.items.size, total = page.total, complete = true)
            RommResult.Connected(platforms.size, contract.version, page.total)
        } catch (e: RommBrowseFailure) {
            report = report.copy(problem = e.problem)
            RommResult.Failed(e.problem)
        }
    }
}

data class RommConnectionReport(
    val version: String? = null,
    val mode: RommCompatibilityMode? = null,
    val stage: RommEndpoint = RommEndpoint.Schema,
    val platforms: Int? = null,
    val sampledGames: Int? = null,
    val total: Long? = null,
    val downloads: Boolean = false,
    val complete: Boolean = false,
    val problem: RommProblem? = null,
) {
    val summary: String get() = buildString {
        version?.let { append("RoMM $it · ") }
        platforms?.let { append("$it platforms OK · ") }
        if (complete) {
            append("${sampledGames ?: 0} games parsed")
            total?.let { append(" / $it visible") }
            if (!downloads) append(" · Download API unavailable")
        } else {
            append(when (stage) {
                RommEndpoint.Schema -> "Server/API check: "
                RommEndpoint.Platforms -> "Platform access: "
                else -> "Game access: "
            })
            append(problem?.message ?: "Not tested")
        }
    }
}

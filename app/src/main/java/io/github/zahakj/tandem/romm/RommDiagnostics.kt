package io.github.zahakj.tandem.romm

import android.util.Log
import java.net.URI

enum class RommEndpoint { Schema, Platforms, Games, Details, Content, Artwork, Other }
enum class RommContentType { Json, Html, Image, Binary, Other, Missing }

/** Only fixed route labels, validated versions, numbers and enums. No URLs, queries, bodies or exceptions. */
data class RommDiagnosticEvent(
    val endpoint: RommEndpoint,
    val status: Int? = null,
    val contentType: RommContentType? = null,
    val version: String? = null,
    val mode: RommCompatibilityMode? = null,
    val count: Int? = null,
    val offset: Int? = null,
    val limit: Int? = null,
    val total: Long? = null,
    val problem: RommProblem? = null,
    val downloadProblem: RommDownloadProblem? = null,
    val failed: Boolean = false,
)

fun interface RommDiagnosticSink { fun record(event: RommDiagnosticEvent) }

object RommDiagnostics : RommDiagnosticSink {
    override fun record(event: RommDiagnosticEvent) {
        // Android logging is absent in host JVM tests; a diagnostic must never break a request.
        runCatching { Log.i("TandemRoMM", event.toString()) }
    }

    fun downloadFailure(error: Exception, cancelled: Boolean): RommDiagnosticEvent = RommDiagnosticEvent(
        RommEndpoint.Content, failed = true,
        problem = when (error) {
            is RommBrowseFailure -> error.problem
            is java.net.SocketTimeoutException -> RommProblem.Timeout
            is javax.net.ssl.SSLException -> RommProblem.Tls
            is io.github.zahakj.tandem.PrivateOffline -> RommProblem.PrivateMode
            else -> null
        },
        downloadProblem = if (cancelled) RommDownloadProblem.Cancelled else (error as? RommDownloadFailure)?.problem,
    )

    fun endpoint(url: String): RommEndpoint {
        val path = runCatching { URI(url).path }.getOrNull().orEmpty()
        return when {
            path.endsWith("/openapi.json") -> RommEndpoint.Schema
            path.endsWith("/api/platforms") -> RommEndpoint.Platforms
            path.endsWith("/api/roms") -> RommEndpoint.Games
            Regex(".*/api/roms/[0-9]+").matches(path) -> RommEndpoint.Details
            Regex(".*/api/roms/[0-9]+/content/.*").matches(path) -> RommEndpoint.Content
            path.contains("/assets/romm/resources/roms/") -> RommEndpoint.Artwork
            else -> RommEndpoint.Other
        }
    }

    fun contentType(value: String?): RommContentType {
        val type = value?.substringBefore(';')?.trim()?.lowercase()
        return when {
            type.isNullOrEmpty() -> RommContentType.Missing
            type == "application/json" || type.startsWith("application/") && type.endsWith("+json") -> RommContentType.Json
            type == "text/html" -> RommContentType.Html
            type.startsWith("image/") -> RommContentType.Image
            type in setOf("application/octet-stream", "application/zip") -> RommContentType.Binary
            else -> RommContentType.Other
        }
    }
}

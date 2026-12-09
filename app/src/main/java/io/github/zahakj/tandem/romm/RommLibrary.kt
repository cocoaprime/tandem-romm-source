package io.github.zahakj.tandem.romm

import io.github.zahakj.tandem.PrivateOffline
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import javax.net.ssl.SSLException

/** Normalized projections of the supported RoMM contracts; no remote record is a local Tandem Game. */
@Serializable
data class RommPlatformInfo(
    val id: Long,
    val name: String,
    val slug: String = "",
    @SerialName("fs_slug") val fsSlug: String = "",
    @SerialName("custom_name") val customName: String? = null,
    @SerialName("rom_count") val romCount: Long = 0,
) {
    val title: String get() = customName?.takeIf { it.isNotBlank() } ?: name
}

/** Filter a display projection only; keep the original platform response available when the preference changes. */
fun visibleRommPlatforms(platforms: List<RommPlatformInfo>, hideEmpty: Boolean): List<RommPlatformInfo> =
    if (hideEmpty) platforms.filter { it.romCount > 0 } else platforms

@Serializable
data class RommMetadata(
    val genres: List<String> = emptyList(),
    val developers: List<String> = emptyList(),
    val publishers: List<String> = emptyList(),
    @SerialName("player_count") val players: String = "",
    /** Unix seconds in Tandem; the API codec converts RoMM's wire milliseconds. */
    @SerialName("first_release_date") val released: Long? = null,
)

@Serializable
data class RommGameInfo(
    val id: Long,
    @SerialName("platform_id") val platformId: Long,
    @SerialName("fs_name") val fileName: String,
    @SerialName("fs_size_bytes") val size: Long,
    val name: String? = null,
    val summary: String? = null,
    val metadatum: RommMetadata? = null,
    @SerialName("path_cover_small") val coverSmall: String? = null,
    @SerialName("path_cover_large") val coverLarge: String? = null,
    @SerialName("has_file_on_disk") val onDisk: Boolean = true,
    @SerialName("has_simple_single_file") val simpleFile: Boolean = true,
) {
    val title: String get() = name?.takeIf { it.isNotBlank() } ?: fileName
}

@Serializable
data class RommGamePage(val items: List<RommGameInfo>, val total: Long? = null, val limit: Int, val offset: Int) {
    val nextOffset: Int? get() {
        if (items.isEmpty() || offset > Int.MAX_VALUE - limit) return null
        return (offset + limit).takeIf { if (total == null) items.size == limit else it.toLong() < total }
    }
}

/** Safe typed failures only: never display raw proxy bodies, URLs, credentials or parser exceptions. */
class RommBrowseFailure(val problem: RommProblem) : IOException(problem.message)

/** One configured session. Only GET; no requests until called explicitly by the browser. Blocking: use IO. */
class RommLibraryClient(
    private val config: RommConfig,
    private val transport: RommTransport,
    private val checkNetwork: () -> Unit,
    private val diagnostics: RommDiagnosticSink,
) {
    constructor(config: RommConfig, transport: RommTransport, checkNetwork: () -> Unit) :
        this(config, transport, checkNetwork, RommDiagnostics)

    private var contract: RommApiContract? = null

    fun compatibility(): RommApiContract = safely(RommEndpoint.Schema) { verify() }

    fun platforms(): List<RommPlatformInfo> = safely(RommEndpoint.Platforms) {
        verify()
        RommApiCodec.platforms(get("/api/platforms", RommProblem.Permission)).also {
            diagnostics.record(RommDiagnosticEvent(RommEndpoint.Platforms, count = it.size))
        }
    }

    fun games(platformId: Long, search: String = "", offset: Int = 0): RommGamePage = safely(RommEndpoint.Games) {
        require(platformId > 0)
        loadGames(platformId, search, offset)
    }

    /** Unfiltered first page also validates roms.read when there are no visible platforms. */
    internal fun probeGames(): RommGamePage = safely(RommEndpoint.Games) { loadGames(null, "", 0) }

    private fun loadGames(platformId: Long?, search: String, offset: Int): RommGamePage {
        require(offset >= 0 && search.length <= 200)
        val parameters = verify().parameters
        val query = mutableListOf<String>()
        if (platformId != null) query += "platform_ids=$platformId"
        query += listOf("limit=$PAGE_SIZE", "offset=$offset")
        if (search.isNotBlank()) query += "search_term=" + URLEncoder.encode(search.trim(), "UTF-8")
        for (name in listOf("with_char_index", "with_filter_values", "with_rom_id_index", "with_provider_metadata", "with_files")) {
            if (name in parameters) query += "$name=false"
        }
        if ("with_total" in parameters) query += "with_total=true"
        return RommApiCodec.page(get("/api/roms?${query.joinToString("&")}"), offset, platformId).also {
            diagnostics.record(RommDiagnosticEvent(RommEndpoint.Games, count = it.items.size,
                offset = it.offset, limit = it.limit, total = it.total))
        }
    }

    fun prepareDownload(game: RommGameInfo): RommPreparedDownload = safely(RommEndpoint.Details) {
        if (!verify().downloads) throw RommBrowseFailure(RommProblem.Unsupported)
        require(game.id > 0)
        val body = get("/api/roms/${game.id}")
        val details = RommApiCodec.game(body)
        if (!details.onDisk) throw RommBrowseFailure(RommProblem.Missing)
        val layout = RommApiCodec.manifest(body).layout(game.copy(simpleFile = details.simpleFile))
        RommPreparedDownload(layout, details)
    }

    internal fun shortcutGame(shortcut: RommShortcut): RommGameInfo = safely(RommEndpoint.Details) {
        if (!verify().details) throw RommBrowseFailure(RommProblem.Unsupported)
        require(shortcut.gameId > 0 && shortcut.serverKey == RommDownloadNames.serverKey(config.server))
        val game = RommApiCodec.game(get("/api/roms/${shortcut.gameId}"))
        require(game.id == shortcut.gameId && game.platformId == shortcut.platformId)
        game
    }

    private fun verify(): RommApiContract {
        contract?.let { return it }
        return RommApiContract.parse(response(transport.get("${root()}/openapi.json", null), RommEndpoint.Schema)).also {
            contract = it
            diagnostics.record(RommDiagnosticEvent(RommEndpoint.Schema, version = it.version, mode = it.mode))
        }
    }

    private fun root(): String {
        return RommNetworkPolicy.server(config)
    }

    private fun get(path: String, permission: RommProblem = RommProblem.LibraryPermission): String {
        checkNetwork()
        val url = root() + path
        return response(transport.get(url, config.token), RommDiagnostics.endpoint(url), permission)
    }

    private fun response(response: RommResponse, endpoint: RommEndpoint, permission: RommProblem = RommProblem.LibraryPermission): String {
        val type = RommDiagnostics.contentType(response.contentType)
        diagnostics.record(RommDiagnosticEvent(endpoint, status = response.status, contentType = type))
        val problem = when (response.status) {
            200 -> {
                // Missing MIME is tolerated for older proxies; a declared non-JSON success is never a library.
                if (type != RommContentType.Missing && type != RommContentType.Json) throw RommBrowseFailure(RommProblem.Contract)
                return response.body
            }
            401 -> RommProblem.Authentication
            403 -> permission
            in 300..399 -> RommProblem.Redirect
            404 -> if (endpoint == RommEndpoint.Details) RommProblem.Missing else RommProblem.Contract
            422 -> RommProblem.Request
            429 -> RommProblem.RateLimit
            else -> RommProblem.Server
        }
        throw RommBrowseFailure(problem)
    }

    private fun <T> safely(endpoint: RommEndpoint, block: () -> T): T {
        try {
            root()
            checkNetwork()
            val value = block()
            checkNetwork()
            return value
        } catch (e: RommBrowseFailure) {
            diagnostics.record(RommDiagnosticEvent(endpoint, problem = e.problem)); throw e
        } catch (e: RommDownloadFailure) { throw e
        } catch (e: InterruptedException) { throw e
        } catch (e: CancellationException) { throw e
        } catch (_: PrivateOffline) { fail(endpoint, RommProblem.PrivateMode)
        } catch (_: SocketTimeoutException) { fail(endpoint, RommProblem.Timeout)
        } catch (_: SSLException) { fail(endpoint, RommProblem.Tls)
        } catch (_: SerializationException) { fail(endpoint, RommProblem.Parsing)
        } catch (_: IOException) { fail(endpoint, RommProblem.Network)
        } catch (_: Exception) { fail(endpoint, RommProblem.Contract) }
    }

    private fun fail(endpoint: RommEndpoint, problem: RommProblem): Nothing {
        diagnostics.record(RommDiagnosticEvent(endpoint, problem = problem))
        throw RommBrowseFailure(problem)
    }

    companion object { const val PAGE_SIZE = 50 }
}

/** Only a returned cover for this exact game under the verified same-server resource directory is eligible. */
object RommArtworkAddress {
    const val MAX_BYTES = 4 * 1024 * 1024

    fun resolve(server: String, game: RommGameInfo, large: Boolean = false): String? = candidates(server, game, large).firstOrNull()

    fun candidates(server: String, game: RommGameInfo, large: Boolean): List<String> =
        (if (large) listOf(game.coverLarge, game.coverSmall) else listOf(game.coverSmall, game.coverLarge))
            .filterNotNull().mapNotNull { resolvePath(server, game, it) }.distinct()

    private fun resolvePath(server: String, game: RommGameInfo, supplied: String): String? {
        return runCatching {
            val base = URI(RommAddress.normalize(server))
            val raw = URI(supplied.replace(" ", "%20"))
            require(raw.rawUserInfo == null && raw.rawFragment == null && raw.rawAuthority == null && raw.scheme == null)
            val prefix = "/assets/romm/resources/roms/${game.platformId}/${game.id}/cover/"
            val path = raw.rawPath
            require(path.startsWith(prefix))
            val file = path.removePrefix(prefix)
            require(Regex("(?:small|big)\\.(?:png|jpg|jpeg|webp|avif)", RegexOption.IGNORE_CASE).matches(file))
            // The resource exists without its cache-busting query; ignore untrusted query values entirely.
            "${base.scheme}://${base.rawAuthority}${base.rawPath.trimEnd('/')}$path"
        }.getOrNull()
    }
}

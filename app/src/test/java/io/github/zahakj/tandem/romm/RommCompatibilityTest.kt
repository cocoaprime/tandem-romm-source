package io.github.zahakj.tandem.romm

import io.github.zahakj.tandem.data.GameMeta
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

/**
 * Synthetic responses derived from the tagged 5.4.1/5.5.2 schemas; no live-instance claims.
 * Sources: rommapp/romm backend/endpoints/responses/rom.py and endpoints/roms/__init__.py at those tags.
 * 5.5.2 commit: 5c58486bfbf647878f23812c6e1919d7b63fe6ed.
 */
class RommCompatibilityTest {
    private val config = RommConfig("https://fixture.example.test:8443/proxy/romm", "rmm_" + "a".repeat(64), true)
    private val versions = listOf("5.4.1", "5.5.2")
    private fun fixture(version: String, name: String) = javaClass.getResource("/romm/$version/$name.json")!!.readText()
    private fun response(body: String, status: Int = 200, type: String? = "application/json") = RommResponse(status, body, type)
    private fun failure(problem: RommProblem, action: () -> Unit) =
        assertEquals(problem, assertThrows(RommBrowseFailure::class.java, action).problem)

    @Test fun bothTaggedContractsNormalizeNullPlayersMetadataDatesAndArtwork() {
        for (version in versions) {
            val game = RommApiCodec.page(fixture(version, "page"), 0, 4).items.single()
            assertEquals("Fixture.gba", game.title)
            assertEquals("", game.metadatum!!.players)
            assertEquals(946684800L, game.metadatum.released)
            assertEquals("2000-01-01T00:00:00Z", Instant.ofEpochSecond(game.metadatum.released!!).toString())
            val imported = RommImport.merge(GameMeta(), game, RommInstallOrigin("synthetic", 4, 9), null)
            assertEquals(2000, imported.year)
            assertEquals("${config.server}/assets/romm/resources/roms/4/9/cover/small.png",
                RommArtworkAddress.resolve(config.server, game))
        }
    }

    @Test fun unknownPlayerCountReproducesTheOldStrictModelFailure() {
        val body = fixture("5.5.2", "game")
        assertThrows(kotlinx.serialization.SerializationException::class.java) {
            Json { ignoreUnknownKeys = true }.decodeFromString<RommGameInfo>(body)
        }
        assertEquals("", RommApiCodec.game(body).metadatum!!.players)
    }

    @Test fun missingAndNullOptionalMetadataHaveTheSameInternalDefaults() {
        val bare = """{"id":9,"platform_id":4,"fs_name":"Fixture.gba","fs_size_bytes":64}"""
        assertNull(RommApiCodec.game(bare).metadatum)
        assertNull(RommApiCodec.game(bare.dropLast(1) + ",\"metadatum\":null}").metadatum)
        val optional = bare.dropLast(1) + """, "metadatum":{"genres":null,"developers":null,"publishers":null,"player_count":null,"first_release_date":null}}"""
        assertEquals(RommMetadata(), RommApiCodec.game(optional).metadatum)
    }

    @Test fun requiredGameIdentityAndMetadataTypesAreNeverCoercedOrDropped() {
        val original = fixture("5.5.2", "page")
        for (bad in listOf(original.replace("\"id\": 9", "\"id\": \"9\""),
            original.replace("\"platform_id\": 4", "\"platform_id\": null"),
            original.replace("\"player_count\": null", "\"player_count\": []"))) {
            assertThrows(kotlinx.serialization.SerializationException::class.java) { RommApiCodec.page(bad, 0, 4) }
        }
    }

    @Test fun sharedDetectionUsesApiCapabilitiesRegardlessOfVersion() {
        for (version in versions) {
            val contract = RommApiContract.parse(fixture(version, "openapi"))
            assertEquals(version, contract.version)
            assertTrue(contract.details && contract.downloads)
            assertEquals(version == "5.5.2", contract.pairing)
        }
        for (version in listOf("4.0.0", "5.3.9", "5.6.0", "6.0.0", "5.5.2-rc1", "untrusted private text")) {
            val contract = RommApiContract.parse(fixture("5.5.2", "openapi").replace("5.5.2", version))
            assertEquals(RommCompatibilityMode.LimitOffset, contract.mode)
            assertTrue(contract.details && contract.downloads)
            assertFalse(contract.version.contains("untrusted"))
        }
    }

    @Test fun missingOrNonStringVersionDoesNotDisableACompatibleLibrary() {
        for (replacement in listOf("\"version\": null", "\"version\": 6", "\"unused\": \"fixture\"")) {
            val spec = fixture("5.5.2", "openapi").replace("\"version\": \"5.5.2\"", replacement)
            val client = RommLibraryClient(config, RommTransport { _, token ->
                response(if (token == null) spec else fixture("5.5.2", "page"))
            }) {}
            assertEquals("unknown", client.compatibility().version)
            assertEquals(9L, client.games(4).items.single().id)
        }
    }

    @Test fun schemaLocalParameterRefsWorkAndCyclesOrRemoteRefsNeverTriggerFetches() {
        val original = Json.parseToJsonElement(fixture("5.5.2", "openapi")).jsonObject
        val paths = original.getValue("paths").jsonObject.toMutableMap()
        val roms = paths.getValue("/api/roms").jsonObject
        val params = roms.getValue("get").jsonObject.getValue("parameters").jsonArray
        val components = buildJsonObject { put("parameters", buildJsonObject { put("platform", params[0]) }) }
        val ref = buildJsonObject { put("\$ref", "#/components/parameters/platform") }
        paths["/api/roms"] = buildJsonObject {
            put("parameters", JsonArray(listOf(ref)))
            put("get", buildJsonObject { put("parameters", JsonArray(params.drop(1))) })
        }
        val spec = JsonObject(original + ("paths" to JsonObject(paths)) + ("components" to components)).toString()
        assertTrue("platform_ids" in RommApiContract.parse(spec).parameters)
        assertThrows(IllegalArgumentException::class.java) { RommApiContract.parse(spec.replace("#/components/parameters/platform", "https://untrusted.example.test/schema")) }
        val cycle = spec.replace("\"name\":\"platform_ids\",\"in\":\"query\"", "\"\$ref\":\"#/components/parameters/platform\"")
        assertThrows(IllegalArgumentException::class.java) { RommApiContract.parse(cycle) }
    }

    @Test fun gameQueriesFollowCapabilitiesAndNeverSendRemovedOrUndocumentedParameters() {
        for (version in versions) {
            val requests = mutableListOf<String>()
            val client = RommLibraryClient(config, RommTransport { url, token ->
                requests += url
                response(fixture(version, if (token == null) "openapi" else "page"))
            }) {}
            client.games(4, "A&B / #? + Pokémon")
            val query = requests.last()
            assertTrue(query.contains("search_term=A%26B+%2F+%23%3F+%2B+Pok%C3%A9mon"))
            assertEquals(version == "5.4.1", query.contains("with_filter_values=false"))
            assertEquals(version == "5.5.2", query.contains("with_provider_metadata=false"))
            assertTrue(query.contains("with_files=false"))
        }
    }

    @Test fun diagnosticsChecksGamePermissionsEvenWhenPlatformsAreEmpty() {
        for (code in listOf(401, 403, 422, 429, 500)) {
            val client = RommClient(RommTransport { url, _ -> when {
                url.endsWith("openapi.json") -> response(fixture("5.5.2", "openapi"))
                url.endsWith("platforms") -> response("[]")
                else -> response("private data", code)
            } }) {}
            assertTrue(client.test(config) is RommResult.Failed)
            assertEquals(0, client.report.platforms)
            assertEquals(RommEndpoint.Games, client.report.stage)
            assertFalse(client.report.complete)
            assertFalse(client.report.summary.contains("private data"))
            if (code == 403) assertEquals(RommProblem.LibraryPermission, client.report.problem)
            if (code == 401) assertEquals(RommProblem.Authentication, client.report.problem)
        }
    }

    @Test fun malformedAndHtmlSuccessesNeverReportAnEmptyOrWorkingLibrary() {
        for ((body, type, problem) in listOf(Triple("<html>login</html>", "text/html", RommProblem.Contract),
            Triple("{", "application/json", RommProblem.Parsing), Triple("{}", "application/json", RommProblem.Parsing),
            Triple("[]", "application/json", RommProblem.Parsing))) {
            val client = RommClient(RommTransport { url, _ -> when {
                url.endsWith("openapi.json") -> response(fixture("5.5.2", "openapi"))
                url.endsWith("platforms") -> response(fixture("5.5.2", "platforms"))
                else -> response(body, type = type)
            } }) {}
            assertEquals(RommResult.Failed(problem), client.test(config))
            assertFalse(client.report.complete)
            assertEquals(1, client.report.platforms)
        }
    }

    @Test fun emptyVisibleLibraryIsValidOnlyAfterSuccessfulRomResponseParsing() {
        val client = RommClient(RommTransport { url, _ -> when {
            url.endsWith("openapi.json") -> response(fixture("5.5.2", "openapi"))
            url.endsWith("platforms") -> response("[]")
            else -> response("""{"items":[],"total":0,"limit":50,"offset":0}""")
        } }) {}
        assertEquals(RommResult.Connected(0, "5.5.2", 0), client.test(config))
        assertTrue(client.report.complete)
        assertTrue(client.report.summary.contains("0 visible"))
    }

    @Test fun paginationRetrievesEveryGameAcrossThreePagesOnBothContracts() {
        for (version in versions) for (knownTotal in listOf(true, false)) {
            val requests = mutableListOf<Int>()
            val game = Json.parseToJsonElement(fixture(version, "game")).jsonObject
            val client = RommLibraryClient(config, RommTransport { url, token ->
                if (token == null) response(fixture(version, "openapi")) else {
                    val offset = Regex("[?&]offset=(\\d+)").find(url)!!.groupValues[1].toInt()
                    requests += offset
                    val items = (offset until minOf(offset + 50, 123)).map { JsonObject(game + ("id" to JsonPrimitive(it + 1))) }
                    response(buildJsonObject {
                        put("items", JsonArray(items)); put("total", if (knownTotal) JsonPrimitive(123) else JsonNull)
                        put("limit", 50); put("offset", offset)
                    }.toString())
                }
            }) {}
            var all = RommHomePage()
            while (all.nextOffset != null) all = all.append(client.games(4, offset = all.nextOffset!!))
            assertEquals((1L..123L).toList(), all.games.map { it.id })
            assertEquals(listOf(0, 50, 100), requests)
        }
    }

    @Test fun missingFileFlagAndHiddenDetailsFailBeforeDownloadPublication() {
        val game = RommApiCodec.game(fixture("5.5.2", "game"))
        val missing = fixture("5.5.2", "game").replace("\"missing_from_fs\": false", "\"missing_from_fs\": true")
        failure(RommProblem.Missing) { RommApiCodec.manifest(missing).layout(game) }
        val client = RommLibraryClient(config, RommTransport { _, token ->
            if (token == null) response(fixture("5.5.2", "openapi")) else response("private body", 404)
        }) {}
        failure(RommProblem.Missing) { client.prepareDownload(game) }
    }

    @Test fun diagnosticEventsContainVersionCountsAndStatusWithoutCredentialsQueriesOrBodies() {
        val events = mutableListOf<RommDiagnosticEvent>()
        val client = RommLibraryClient(config, RommTransport { _, token ->
            if (token == null) response(fixture("5.5.2", "openapi"))
            else response(fixture("5.5.2", "page"))
        }, {}, RommDiagnosticSink(events::add))
        client.games(4, "private-search")
        assertTrue(events.any { it.version == "5.5.2" && it.mode == RommCompatibilityMode.LimitOffset })
        assertTrue(events.any { it.status == 200 && it.contentType == RommContentType.Json })
        assertTrue(events.any { it.count == 1 && it.total == 1L && it.offset == 0 })
        val logged = events.joinToString()
        for (secret in listOf(config.server, config.token, "private-search", "Fixture.gba")) assertFalse(logged.contains(secret))
        assertEquals(RommContentType.Other, RommDiagnostics.contentType("private-token"))
        assertEquals(RommEndpoint.Content, RommDiagnostics.endpoint("${config.server}/api/roms/9/content/private-name?token=private"))
    }

    @Test fun downloadDiagnosticsClassifyFailuresWithoutLoggingExceptionMessages() {
        val failure = RommDiagnostics.downloadFailure(java.net.SocketTimeoutException(config.token), false)
        assertTrue(failure.failed)
        assertEquals(RommProblem.Timeout, failure.problem)
        assertFalse(failure.toString().contains(config.token))
        assertEquals(RommDownloadProblem.Integrity,
            RommDiagnostics.downloadFailure(RommDownloadFailure(RommDownloadProblem.Integrity), false).downloadProblem)
        assertEquals(RommDownloadProblem.Cancelled,
            RommDiagnostics.downloadFailure(java.io.IOException(config.server), true).downloadProblem)
    }
}

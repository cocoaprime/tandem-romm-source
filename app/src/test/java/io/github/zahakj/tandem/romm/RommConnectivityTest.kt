package io.github.zahakj.tandem.romm

import io.github.zahakj.tandem.Platform
import io.github.zahakj.tandem.PrivateOffline
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

/** Real loopback sockets and synthetic RoMM 5.4.1 responses; no device or production server access. */
@RunWith(Parameterized::class)
class RommConnectivityTest(private val scheme: String, private val version: String) {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var server: RommTestServer
    private lateinit var config: RommConfig
    private val access = RommNetworkAccess()
    private val requests = CopyOnWriteArrayList<Pair<String, String?>>()
    private val redirects = mutableMapOf<String, String>()
    private var privateMode = false
    private val bytes = ByteArray(131_072) { it.toByte() }
    private val cue = "FILE \"Tracks/Track.bin\" BINARY\n  TRACK 01 MODE2/2352\n".toByteArray()
    private val basePath = "/proxy/romm"
    private val token = if (version == "5.5.2") "rmm_" + "a".repeat(64) else "synthetic-token"

    private fun sha1(data: ByteArray) = MessageDigest.getInstance("SHA-1").digest(data).joinToString("") { "%02x".format(it) }
    private fun game(id: Int = 9): String = if (id == 9) """{"id":9,"platform_id":4,"fs_name":"Fixture.gba","fs_size_bytes":${bytes.size},"name":"Synthetic game","summary":"Fixture metadata","metadatum":{"genres":["Puzzle"],"player_count":${if (version == "5.5.2") "null" else "\"1\""},"first_release_date":946684800000},"path_cover_small":"/assets/romm/resources/roms/4/9/cover/small.png","files":[{"id":31,"rom_id":9,"file_name":"Fixture.gba","file_size_bytes":${bytes.size},"is_top_level":true,"sha1_hash":"${sha1(bytes)}"}]}"""
        else """{"id":10,"platform_id":4,"fs_name":"Bundle","fs_size_bytes":${bytes.size + cue.size},"has_simple_single_file":false,"full_path":"roms/fixture/Bundle","files":[{"id":32,"rom_id":10,"file_name":"Game.cue","file_size_bytes":${cue.size},"is_top_level":true,"full_path":"roms/fixture/Bundle/Game.cue","sha1_hash":"${sha1(cue)}"},{"id":33,"rom_id":10,"file_name":"Track.bin","file_size_bytes":${bytes.size},"is_top_level":false,"full_path":"roms/fixture/Bundle/Tracks/Track.bin","sha1_hash":"${sha1(bytes)}"}]}"""

    private val spec = """{"info":{"version":"$version"},"paths":{"/api/platforms":{"get":{}},"/api/roms":{"get":{"parameters":[{"name":"platform_ids","in":"query"},{"name":"search_term","in":"query"},{"name":"limit","in":"query"},{"name":"offset","in":"query"}]}},"/api/roms/{id}":{"get":{}},"/api/roms/{id}/content/{file_name}":{"get":{"parameters":[{"name":"file_ids","in":"query"}]}}}}"""

    @Before fun start() {
        server = RommTestServer(if (scheme == "https") serverTls else null) { request ->
            val path = request.address.path
            val auth = request.authorization
            requests += request.address.toString() to auth
            val redirect = redirects[path]
            when {
                redirect != null -> RommTestServer.Reply(status = 302, location = redirect)
                !path.endsWith("/openapi.json") && auth != "Bearer $token" -> RommTestServer.Reply(status = 401)
                else -> {
                    val body = when (path) {
                        "$basePath/openapi.json" -> spec.toByteArray()
                        "$basePath/api/platforms" -> """[{"id":4,"name":"Fixture platform","rom_count":2}]""".toByteArray()
                        "$basePath/api/roms" -> """{"items":[${game()}],"total":1,"limit":50,"offset":0}""".toByteArray()
                        "$basePath/api/roms/9" -> game().toByteArray()
                        "$basePath/api/roms/10" -> game(10).toByteArray()
                        "$basePath/assets/romm/resources/roms/4/9/cover/small.png" -> byteArrayOf(1, 2, 3, 4)
                        else -> if (request.address.rawQuery == "file_ids=32") cue else bytes
                    }
                    RommTestServer.Reply(body, when {
                        path.contains("/content/") -> "application/octet-stream"
                        path.contains("/cover/") -> "image/png"
                        else -> "application/json"
                    })
                }
            }
        }
        config = RommConfig("$scheme://127.0.0.1:${server.port}$basePath", token, true)
        if (scheme == "http") config = config.withHttpApproval(true)
        access.update(config)
    }

    @After fun stop() { server.close() }
    private fun policy() = access.policy(config) { if (privateMode) throw PrivateOffline() }
    private fun open(url: URL): HttpURLConnection = (url.openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
        // Trust only this test server's generated certificate; hostname verification stays enabled.
        if (this is HttpsURLConnection) sslSocketFactory = clientTls.socketFactory
    }
    private fun transport(policy: RommNetworkPolicy) = RommHttpTransport(policy, ::open)
    private fun api(): RommLibraryClient {
        val policy = policy()
        return RommLibraryClient(config, transport(policy), policy::check)
    }
    private fun control(policy: RommNetworkPolicy) = RommTransferControl(policy::check)
    private val psx = Platform("psx", "PlayStation", "PS1", listOf("psx"), setOf("cue", "m3u"), emptySet(), emptyList(), emptyList())

    @Test fun probeBrowseMetadataArtworkAndAuthenticationUseConfiguredProtocolPortAndSubpath() {
        val policy = policy()
        assertEquals(RommResult.Connected(1, version, 1), RommClient(transport(policy), policy::check).test(config))
        val api = api()
        assertEquals(4L, api.platforms().single().id)
        val game = api.games(4, "A & B").items.single()
        assertEquals("Fixture metadata", game.summary)
        assertEquals(listOf("Puzzle"), game.metadatum!!.genres)
        assertEquals(game.id, api.prepareDownload(game).game.id)
        val art = RommArtworkAddress.resolve(config.server, game)!!
        assertTrue(art.startsWith("${config.server}/assets/"))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), transport(policy).bytes(art, config.token, 100).bytes)
        assertTrue(requests.any { it.first.contains("search_term=A+%26+B") })
        assertTrue(requests.filter { it.first.endsWith("openapi.json") }.all { it.second == null })
        assertTrue(requests.filterNot { it.first.endsWith("openapi.json") }.all { it.second == "Bearer $token" })
        assertTrue(requests.all { it.first.startsWith("$basePath/") })
    }

    @Test fun singleFileStreamsAndVerifiesOnABackgroundWorker() {
        val prepared = api().prepareDownload(RommGameInfo(9, 4, "Fixture.gba", bytes.size.toLong()))
        val folder = temp.newFolder("games").canonicalFile
        val policy = policy()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val result = worker.submit<RommDownloaded> {
                RommDownloader(RommHttpStreamTransport(policy, ::open), RommDownloadStore(temp.newFolder("state")).newLog())
                    .download(config, 9, prepared.layout.parts.single().file, folder, control(policy))
            }.get(20, TimeUnit.SECONDS)
            assertTrue(result.checksumVerified)
            assertArrayEquals(bytes, result.file.readBytes())
            assertEquals(listOf("Fixture.gba"), folder.list()!!.toList())
        } finally { worker.shutdownNow() }
    }

    @Test fun multiFileDownloadsPreserveNestedPathsAndValidateEveryPart() {
        val layout = api().prepareDownload(RommGameInfo(10, 4, "Bundle", (bytes.size + cue.size).toLong(), simpleFile = false)).layout
        val folder = temp.newFolder("games").canonicalFile
        val policy = policy()
        val origin = RommInstallOrigin(RommDownloadNames.serverKey(config.server), 4, 10)
        val result = RommFolderDownloader(RommHttpStreamTransport(policy, ::open), RommDownloadStore(temp.newFolder("state")))
            .download(config, origin, layout, layout.launchFor(psx)!!, RommDestination(psx, folder), control(policy), {})
        assertTrue(result.checksumVerified)
        assertTrue(result.bundle!!.complete())
        assertArrayEquals(cue, File(folder, "Bundle/Game.cue").readBytes())
        assertArrayEquals(bytes, File(folder, "Bundle/Tracks/Track.bin").readBytes())
        assertTrue(requests.any { it.first.endsWith("file_ids=32") })
        assertTrue(requests.any { it.first.endsWith("file_ids=33") })
    }

    @Test fun revocationDuringMultiFileDownloadStopsBeforeTheNextMemberAndCleansStaging() {
        val layout = api().prepareDownload(RommGameInfo(10, 4, "Bundle", (bytes.size + cue.size).toLong(), simpleFile = false)).layout
        val folder = temp.newFolder("games").canonicalFile
        val policy = policy()
        assertThrows(RommBrowseFailure::class.java) {
            RommFolderDownloader(RommHttpStreamTransport(policy, ::open), RommDownloadStore(temp.newFolder("state")))
                .download(config, RommInstallOrigin(RommDownloadNames.serverKey(config.server), 4, 10), layout, layout.launchFor(psx)!!,
                    RommDestination(psx, folder), control(policy), {}, progress = { _, _ -> access.revoke() })
        }
        assertTrue(folder.list()!!.isEmpty())
        assertFalse(requests.any { it.first.endsWith("file_ids=33") })
    }

    @Test fun revokedConfigurationBlocksApiArtworkAndNewStreamsBeforeAnyRequest() {
        val policy = policy()
        access.update(config.withHttpApproval(false).copy(enabled = false))
        assertThrows(RommBrowseFailure::class.java) { transport(policy).get("${config.server}/openapi.json", null) }
        assertThrows(RommBrowseFailure::class.java) { transport(policy).bytes("${config.server}/assets/romm/resources/roms/4/9/cover/small.png", config.token, 100) }
        assertThrows(RommBrowseFailure::class.java) { RommHttpStreamTransport(policy, ::open).open("${config.server}/api/roms/9/content/Fixture.gba?file_ids=31", config.token, control(policy)) }
        assertTrue(requests.isEmpty())
    }

    @Test fun unapprovedHttpAndDisablingHttpAloneBlockEveryTransportWithoutASocket() {
        val unapproved = config.copy(server = config.server.replace("https://", "http://"), approvedHttpServer = "")
        val policy = RommNetworkPolicy(unapproved)
        assertEquals(RommResult.Failed(RommProblem.HttpDisabled), RommClient(transport(policy), policy::check).test(unapproved))
        assertEquals(RommProblem.HttpDisabled, assertThrows(RommBrowseFailure::class.java) {
            transport(policy).bytes("${unapproved.server}/assets/romm/resources/roms/4/9/cover/small.png", unapproved.token, 100)
        }.problem)
        assertEquals(RommProblem.HttpDisabled, assertThrows(RommBrowseFailure::class.java) {
            RommHttpStreamTransport(policy, ::open).open("${unapproved.server}/api/roms/9/content/Fixture.gba?file_ids=31", unapproved.token, RommTransferControl {})
        }.problem)
        assertTrue(requests.isEmpty())
        val approved = unapproved.withHttpApproval(true)
        access.update(approved)
        val old = access.policy(approved) {}
        access.update(approved.withHttpApproval(false))
        assertThrows(RommBrowseFailure::class.java) { transport(old).get("${approved.server}/openapi.json", null) }
        assertTrue(requests.isEmpty())
    }

    @Test fun revocationClosesAnExistingStreamWithoutPublishing() {
        val prepared = api().prepareDownload(RommGameInfo(9, 4, "Fixture.gba", bytes.size.toLong()))
        val folder = temp.newFolder("games").canonicalFile
        val policy = policy()
        assertThrows(RommBrowseFailure::class.java) {
            RommDownloader(RommHttpStreamTransport(policy, ::open), RommDownloadStore(temp.newFolder("state")).newLog())
                .download(config, 9, prepared.layout.parts.single().file, folder, control(policy), progress = { _, _ -> access.revoke() })
        }
        assertTrue(folder.list()!!.isEmpty())
    }

    @Test fun redirectsIncludingDowngradeAndCrossOriginNeverReceiveASecondRequest() {
        for (location in listOf("${config.server}/api/platforms", "http://127.0.0.1:${server.port}$basePath/api/platforms",
            "http://127.0.0.1:1/collect", "https://other.example.test/collect")) {
            requests.clear()
            redirects["$basePath/openapi.json"] = location
            val policy = policy()
            assertEquals(RommResult.Failed(RommProblem.Redirect), RommClient(transport(policy), policy::check).test(config))
            assertEquals(1, requests.size)
            assertNull(requests.single().second)
            redirects.clear()
            redirects["$basePath/api/platforms"] = location
            assertEquals(RommResult.Failed(RommProblem.Redirect), RommClient(transport(policy), policy::check).test(config))
            assertEquals(3, requests.size)
            assertEquals("Bearer $token", requests.last().second)
            redirects.clear()
        }
    }

    @Test fun authenticationPrivateModeAndCrossOriginAreEnforced() {
        val bad = config.copy(token = "rejected-synthetic-token")
        val policy = RommNetworkPolicy(bad)
        assertEquals(RommResult.Failed(RommProblem.Authentication), RommClient(transport(policy), policy::check).test(bad))
        requests.clear()
        privateMode = true
        val gated = policy()
        assertEquals(RommResult.Failed(RommProblem.PrivateMode), RommClient(transport(gated), gated::check).test(config))
        assertTrue(requests.isEmpty())
        privateMode = false
        assertThrows(RommBrowseFailure::class.java) { transport(policy()).get("$scheme://127.0.0.1:1$basePath/api/platforms", config.token) }
        assertTrue(requests.isEmpty())
    }

    @Test fun platformTlsRejectsAnUntrustedCertificateEvenWhenHttpIsApproved() {
        var reached = false
        val tls = RommTestServer(serverTls) { reached = true; RommTestServer.Reply() }
        try {
            val secure = config.copy(server = "https://127.0.0.1:${tls.port}")
            val policy = RommNetworkPolicy(secure)
            // The production opener uses platform trust; no injected test CA here.
            assertEquals(RommResult.Failed(RommProblem.Tls), RommClient(RommHttpTransport(policy), policy::check).test(secure))
            assertFalse(reached)
        } finally { tls.close() }
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}-{1}") fun schemes() =
            listOf("http", "https").flatMap { scheme -> listOf("5.4.1", "5.5.2").map { arrayOf(scheme, it) } }
        private lateinit var keys: File
        private lateinit var serverTls: SSLContext
        private lateinit var clientTls: SSLContext

        @JvmStatic @BeforeClass fun createLocalCertificate() {
            keys = java.nio.file.Files.createTempDirectory("romm-test-tls-").toFile()
            val storeFile = File(keys, "fixture.p12")
            val keytool = File(System.getProperty("java.home"), "bin/keytool" + if (System.getProperty("os.name").orEmpty().startsWith("Windows")) ".exe" else "")
            val process = ProcessBuilder(keytool.path, "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
                "-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1,dns:localhost", "-storetype", "PKCS12", "-keystore", storeFile.path,
                "-storepass", "synthetic-test-password", "-keypass", "synthetic-test-password", "-noprompt").redirectErrorStream(true).start()
            process.inputStream.readBytes()
            assertEquals(0, process.waitFor())
            val store = KeyStore.getInstance("PKCS12").apply { storeFile.inputStream().use { load(it, "synthetic-test-password".toCharArray()) } }
            val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, "synthetic-test-password".toCharArray()) }
            serverTls = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
            val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); setCertificateEntry("fixture", store.getCertificate("fixture")) }
            val trusted = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }
            clientTls = SSLContext.getInstance("TLS").apply { init(null, trusted.trustManagers, null) }
        }

        @JvmStatic @AfterClass fun clearLocalCertificate() { keys.deleteRecursively() }
    }
}

package io.github.zahakj.tandem.romm

import io.github.zahakj.tandem.PrivateOffline
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import javax.crypto.KeyGenerator

class RommNetworkPolicyTest {
    private val http = RommConfig("http://romm.example.test:8080/proxy/romm", "synthetic-token", true)
    private val approved = http.withHttpApproval(true)

    @Test fun explicitSchemesArePreservedForAllSupportedAddressKinds() {
        for (host in listOf("192.0.2.1", "[2001:db8::1]", "[fd7a:115c:a1e0::1]", "100.64.0.1", "romm", "server.internal", "server.example.ts.net")) {
            assertEquals("https://$host:8443/proxy/romm", RommAddress.normalizeInput("$host:8443/proxy/romm/", "https"))
            for (scheme in listOf("http", "https")) {
                val address = "$scheme://$host:8080/proxy/romm"
                assertEquals(address, RommAddress.normalizeInput(" ${scheme.uppercase()}://$host:8080/proxy/romm/ "))
            }
        }
    }

    @Test fun bareAddressesRequireAChoiceAndEitherChoicePreservesPortsAndSubpaths() {
        for (address in listOf("romm", "server.internal:8080/proxy", "192.0.2.1", "[2001:db8::1]:8080/romm")) {
            assertTrue(RommAddress.needsScheme(address))
            assertThrows(IllegalArgumentException::class.java) { RommAddress.normalizeInput(address) }
            for (scheme in listOf("http", "https")) {
                val normalized = RommAddress.normalizeInput(address, scheme)
                assertEquals("$scheme://$address", normalized)
                assertFalse(RommConfig().withServer(normalized).allowHttpConnections)
            }
        }
        for (address in listOf("http://romm", "HTTPS://romm", "http:8080", "ftp://romm")) assertFalse(RommAddress.needsScheme(address))
        assertThrows(IllegalArgumentException::class.java) { RommAddress.normalizeInput("server", "ftp") }
        assertEquals("http://romm", RommAddress.normalizeInput("http://romm", "https"))
    }

    @Test fun parsingAnHttpAddressGrantsNoApprovalAndProbeNeverCallsTheTransport() {
        assertFalse(RommConfig().allowHttpConnections)
        var calls = 0
        val client = RommClient(RommTransport { _, _ -> calls++; error("Must not connect") }) {}
        assertEquals(RommResult.Failed(RommProblem.HttpDisabled), client.test(http))
        assertEquals(0, calls)
        assertEquals(RommProblem.HttpDisabled, assertThrows(RommBrowseFailure::class.java) {
            RommLibraryClient(http, RommTransport { _, _ -> calls++; error("Must not connect") }) {}.platforms()
        }.problem)
        assertEquals(0, calls)
    }

    @Test fun approvalIsBoundToSchemeHostPortAndProxyPath() {
        assertTrue(approved.allowHttpConnections)
        for (server in listOf("https://romm.example.test:8080/proxy/romm", "http://other.example.test:8080/proxy/romm",
            "http://romm.example.test:8081/proxy/romm", "http://romm.example.test:8080/other")) {
            assertFalse(approved.copy(server = server).allowHttpConnections)
            val changed = approved.withServer(server)
            assertFalse(changed.allowHttpConnections)
            assertFalse(changed.enabled)
            assertEquals("", changed.token)
        }
        assertEquals(approved, approved.withServer("${approved.server}/"))
        assertFalse(approved.withHttpApproval(false).allowHttpConnections)
        assertThrows(IllegalArgumentException::class.java) { RommConfig("https://romm.example.test").withHttpApproval(true) }
    }

    @Test fun requestPolicyRejectsUnapprovedOriginsCredentialsAndEscapes() {
        val policy = RommNetworkPolicy(approved)
        assertEquals("http", policy.target("${approved.server}/api/platforms").protocol)
        for (url in listOf("https://romm.example.test:8080/proxy/romm/api/platforms", "http://other.example.test:8080/proxy/romm/api/platforms",
            "http://romm.example.test:8081/proxy/romm/api/platforms", "http://u:p@romm.example.test:8080/proxy/romm/api/platforms",
            "http://romm.example.test:8080/outside", "${approved.server}/../api/platforms", "${approved.server}/%2e%2e/api/platforms",
            "${approved.server}/api/platforms#fragment", "ftp://romm.example.test:8080/proxy/romm/api/platforms")) {
            assertEquals(url, RommProblem.Origin, assertThrows(RommBrowseFailure::class.java) { policy.target(url) }.problem)
        }
        assertThrows(RommBrowseFailure::class.java) { policy.checkToken("other-token") }
        assertEquals("http://ROMM.example.test:80/api/platforms", RommNetworkPolicy(
            http.copy(server = "http://romm.example.test").withHttpApproval(true)).target("http://ROMM.example.test:80/api/platforms").toString())
    }

    @Test fun approvalNeverAllowsAnHttpsSessionToDowngrade() {
        val https = RommConfig("https://romm.example.test/proxy/romm", http.token, true, approved.server)
        assertThrows(RommBrowseFailure::class.java) { RommNetworkPolicy(https).target("http://romm.example.test/proxy/romm/api/platforms") }
    }

    @Test fun revocationInvalidatesOldSessionsEvenAfterReapproval() {
        val access = RommNetworkAccess()
        access.update(approved)
        val policy = access.policy(approved) {}
        policy.check()
        access.update(approved.withHttpApproval(false))
        assertThrows(RommBrowseFailure::class.java) { policy.check() }
        access.update(approved)
        assertThrows(RommBrowseFailure::class.java) { policy.check() }
        access.policy(approved) {}.check()
        access.revoke()
        assertThrows(RommBrowseFailure::class.java) { access.policy(approved) {}.check() }
    }

    @Test fun approvalDoesNotBypassPrivateModeOrDisabledState() {
        assertThrows(PrivateOffline::class.java) { RommNetworkPolicy(approved, checkNetwork = { throw PrivateOffline() }).check() }
        assertEquals(RommProblem.Disabled, assertThrows(RommBrowseFailure::class.java) { RommNetworkPolicy(approved.copy(enabled = false)).check() }.problem)
    }

    @Test fun encryptedSettingsRoundTripAndLegacyConfigurationKeepsItsDefaults() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        for (config in listOf(approved, approved.withHttpApproval(false), RommConfig("https://romm.example.test", http.token, true))) {
            val ciphertext = RommCipher.encrypt(Json.encodeToString(config).toByteArray(), key)
            val reloaded = Json.decodeFromString<RommConfig>(RommCipher.decrypt(ciphertext, key).toString(Charsets.UTF_8))
            assertEquals(config, reloaded)
            assertEquals(config.allowHttpConnections, reloaded.allowHttpConnections)
            assertFalse(ciphertext.toString(Charsets.ISO_8859_1).contains(http.token))
            assertFalse(config.toString().contains(config.server))
        }
        val old = Json.decodeFromString<RommConfig>("""{"server":"https://romm.example.test","token":"synthetic-token","enabled":true}""")
        assertTrue(old.enabled)
        assertTrue(old.configured)
        assertFalse(old.allowHttpConnections)
        RommNetworkPolicy(old).check()
    }
}

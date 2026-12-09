package io.github.zahakj.tandem.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.zahakj.tandem.NetGate
import io.github.zahakj.tandem.data.HomeStore
import io.github.zahakj.tandem.romm.RommAddress
import io.github.zahakj.tandem.romm.RommClient
import io.github.zahakj.tandem.romm.RommConfig
import io.github.zahakj.tandem.romm.RommHttpTransport
import io.github.zahakj.tandem.romm.RommNetworkAccess
import io.github.zahakj.tandem.romm.RommResult
import io.github.zahakj.tandem.romm.RommVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** Shared by both displays. Loading/saving is local; only the explicit test action probes the server here. */
internal object RommSettingsState {
    private val scope = MainScope()
    private lateinit var vault: RommVault
    private var initialized = false
    private var storageFailed = false
    private var testJob: Job? = null
    private val access = RommNetworkAccess()
    fun networkPolicy(snapshot: RommConfig) = access.policy(snapshot, NetGate::check)

    private fun revokeNetwork() {
        access.revoke()
        RommDownloads.cancelAll("RoMM settings changed; retry the download after configuring")
    }
    var config by mutableStateOf(RommConfig())
        private set
    var busy by mutableStateOf(false)
        private set
    var testing by mutableStateOf(false)
        private set
    var status by mutableStateOf("Loading configuration…")
        private set
    var manualResult by mutableStateOf(false)
        private set

    fun start(context: Context) {
        if (initialized) return
        initialized = true
        busy = true
        scope.launch {
            try {
                config = withContext(Dispatchers.IO) {
                    vault = RommVault(context)
                    vault.load()
                }
                access.update(config)
                status = disconnected()
            } catch (_: Exception) {
                storageFailed = true
                status = "Secure storage could not be read. Use Forget RoMM, then configure again"
            } finally { busy = false }
        }
    }

    private fun disconnected() = if (config.enabled) "Disconnected · test connection to check" else "Disabled"

    fun available(): Boolean {
        if (busy) { Toasts.show("Wait for RoMM to finish, or cancel the connection test"); return false }
        if (storageFailed) { Toasts.show("Use Forget RoMM to reset the unreadable configuration"); return false }
        return true
    }

    fun save(next: RommConfig) {
        if (!available()) return
        revokeNetwork()
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { vault.save(next) }
                config = next
                access.update(next)
                manualResult = false
                status = disconnected()
            } catch (_: Exception) {
                status = "Secure configuration could not be saved. RoMM stays offline until saved again"
            } finally { busy = false }
        }
    }

    fun forget() {
        if (busy) { Toasts.show("Wait for RoMM to finish, or cancel the connection test"); return }
        revokeNetwork()
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { vault.clear() }
                config = RommConfig()
                manualResult = false
                storageFailed = false
                status = "Disabled · configuration removed"
            } catch (_: Exception) {
                status = "Could not remove secure configuration. Try again"
            } finally { busy = false }
        }
    }

    fun test() {
        if (!available()) return
        busy = true
        testing = true
        status = "Connecting…"
        val snapshot = config
        testJob = scope.launch {
            try {
                val result = runInterruptible(Dispatchers.IO) {
                    val policy = networkPolicy(snapshot)
                    val client = RommClient(RommHttpTransport(policy), policy::check)
                    client.test(snapshot) to client.report
                }
                status = result.second.summary
                manualResult = true
                if (result.first is RommResult.Connected) RommHome.retryConnectionIfFailed()
            } catch (e: CancellationException) {
                status = disconnected()
                throw e
            } finally {
                busy = false
                testing = false
                testJob = null
            }
        }
    }

    fun cancelTest() { testJob?.cancel() }
}

/** Uses Tandem's settings rows, side-panel help and controller keyboard on either library display. */
@Composable
fun rommSettings(): SettingSection {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(Unit) { RommSettingsState.start(context) }
    val privateMode = NetGate.closed
    LaunchedEffect(privateMode) { if (privateMode) RommSettingsState.cancelTest() }
    val config = RommSettingsState.config
    return SettingSection(
        "RoMM",
        listOf(
            SettingRow(
                "RoMM server URL", config.server.ifEmpty { "Not set" }, Palette.Sky, Glyph.Key,
                "Enter the IP / Web address without '/api'. Ports and reverse-proxy subpaths are supported. HTTPS requires a valid certificate. Changing servers removes the token and HTTP approval, disabling RoMM until new server details are added.\n\n" +
                    "By default, HTTP connections are disabled. You must first input your HTTP address and then enable \"Allow HTTP connections\" below.",
                helpEmphasis = "By default, HTTP connections are disabled. You must first input your HTTP address and then enable \"Allow HTTP connections\" below.",
                keywords = "romm address http https tailscale twingate host server",
            ) {
                if (!RommSettingsState.available()) return@SettingRow
                TextEntry.ask("RoMM server URL", config.server) { entered ->
                    fun saveAddress(scheme: String? = null) {
                        val next = try { config.withServer(RommAddress.normalizeInput(entered, scheme)) } catch (_: IllegalArgumentException) {
                            Toasts.show("Enter a valid HTTP or HTTPS website URL without credentials, query, fragment or /api")
                            return
                        }
                        if (RommSettingsState.config == config && next != config) RommSettingsState.save(next)
                    }
                    if (RommAddress.needsScheme(entered)) {
                        // Validate the address before asking; choosing HTTPS here does not save or connect.
                        try { RommAddress.normalizeInput(entered, "https") } catch (_: IllegalArgumentException) {
                            Toasts.show("Enter a valid server address without credentials, query, fragment or /api")
                            return@ask
                        }
                        Confirm.ask("Choose RoMM protocol", "This address has no protocol. Choose HTTPS or HTTP. HTTP still requires Allow HTTP connections before connecting.",
                            "HTTPS", alt = "HTTP", altAction = { saveAddress("http") }) { saveAddress("https") }
                    } else saveAddress()
                }
            },
            SettingRow(
                "Allow HTTP connections", "", Palette.Peach, Glyph.Shield,
                "HTTP does not encrypt API credentials, library information or downloads. Use only trusted networks or an encrypted VPN. Approval applies only to this server and resets when its address changes. Enter an explicit http:// URL first.",
                toggle = config.allowHttpConnections, keywords = "romm http unencrypted security lan vpn tailscale twingate",
            ) {
                if (!RommSettingsState.available()) return@SettingRow
                if (config.allowHttpConnections) RommSettingsState.save(config.withHttpApproval(false))
                else if (!config.server.startsWith("http://")) Toasts.show("Enter an explicit http:// RoMM server URL first, then allow HTTP")
                else Confirm.ask(
                    "Allow HTTP connections?",
                    "HTTP exposes API credentials, library information and downloads. Use only a trusted network or encrypted VPN. Allow for this RoMM server?",
                    "Allow HTTP",
                ) {
                    if (RommSettingsState.config == config) RommSettingsState.save(config.withHttpApproval(true))
                }
            },
            SettingRow(
                "RoMM API token", if (config.token.isEmpty()) "Not set" else "Saved securely", Palette.Sky, Glyph.Key,
                "In RoMM Administration → Client API Tokens, create a token with only platforms.read and roms.read for browsing and downloads. Paste the complete rmm_ token here. Existing RoMM OAuth access tokens also work until they expire; Tandem does not refresh them. Credentials are encrypted with Android Keystore and excluded from backups. Leave blank to remove. Changing servers requires a new token.",
                keywords = "romm authentication client api token credentials",
            ) {
                if (!RommSettingsState.available()) return@SettingRow
                if (config.server.isEmpty()) { Toasts.show("Set the RoMM server URL first"); return@SettingRow }
                // Never populate a text editor with the stored token.
                TextEntry.ask("RoMM Client API Token", secret = true) { entered ->
                    val token = entered.trim()
                    if (token.isNotEmpty() && !RommAddress.validToken(token)) Toasts.show("Enter the token without spaces or control characters")
                    else RommSettingsState.save(config.copy(token = token, enabled = config.enabled && token.isNotEmpty()))
                }
            },
            SettingRow(
                "Enable RoMM", "", Palette.Mint, Glyph.Key,
                "Optional RoMM library, reviewed with 5.4.1 and 5.5.2. Enabling it refreshes the library in the background. Configure a server and token first. Private mode keeps Tandem offline.",
                toggle = config.enabled, keywords = "romm remote server enable disable",
            ) {
                if (!RommSettingsState.available()) return@SettingRow
                if (!config.configured) Toasts.show("Set the RoMM server URL and API token first")
                else RommSettingsState.save(config.copy(enabled = !config.enabled))
            },
            SettingRow(
                "Test RoMM connection", if (privateMode) "Private mode · offline" else if (RommSettingsState.testing || RommSettingsState.manualResult) RommSettingsState.status
                else RommHome.connectionStatus ?: RommSettingsState.status, Palette.Mint, Glyph.Refresh,
                "Connection Diagnostics checks the running API, platform access and a page of games separately. It validates JSON, credentials and read permissions, including an empty visible library. The result shows the detected version, platform count and parsed game sample. An empty visible library may reflect user visibility restrictions. Downloads and artwork need separate testing. Safe technical details are available in the TandemRoMM device log.",
                action = if (RommSettingsState.testing) "Cancel" else "Test", keywords = "romm connect disconnected status error retry",
            ) { if (RommSettingsState.testing) RommSettingsState.cancelTest() else RommSettingsState.test() },
            SettingRow(
                "Hide empty RoMM platforms", "", Palette.Mint, Glyph.Cartridge,
                "Show only remote platforms with games, using RoMM's reported game count. Enabled by default. Turn this off to include empty platforms. Your local systems are unaffected.",
                toggle = HomeStore.settings.rommHideEmptyPlatforms, keywords = "romm platforms filter empty games declutter",
            ) { HomeStore.updateSettings { it.copy(rommHideEmptyPlatforms = !it.rommHideEmptyPlatforms) } },
            SettingRow(
                "Browse RoMM library", if (config.enabled) "Platforms and games" else "Configure and enable first", Palette.Sky, Glyph.Cartridge,
                "Browse remote platforms, games, cover art and metadata. Local-file indicators use platform, filename and size. You can also find downloadable games in Home's systems.",
                opens = true, keywords = "romm remote library browse platforms games artwork",
            ) { Nav.go(Route.Tool("romm")) },
            SettingRow(
                "Forget RoMM", "", Palette.Peach, Glyph.Key,
                "Remove the server and encrypted token from this device and disable RoMM. Your local library and server content stay as they are.",
                keywords = "romm disconnect logout remove token",
            ) { RommSettingsState.forget() },
        ),
    )
}

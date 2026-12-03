package io.github.zahakj.tandem.romm

import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

/** Revokes old sessions even if the same configuration is subsequently enabled again. */
class RommNetworkAccess {
    private val active = AtomicReference(RommConfig())

    fun update(config: RommConfig) { active.set(config.copy()) }
    fun revoke() { update(RommConfig()) }

    fun policy(config: RommConfig, checkNetwork: () -> Unit): RommNetworkPolicy {
        val session = active.get()
        return RommNetworkPolicy(config, { session == config && active.get() === session }, checkNetwork)
    }
}

/** Every RoMM socket uses this policy, including anonymous probes, covers and background file streams. */
class RommNetworkPolicy(
    private val config: RommConfig,
    private val isCurrent: () -> Boolean = { true },
    private val checkNetwork: () -> Unit = {},
) {
    fun check() {
        checkNetwork()
        if (!isCurrent()) throw RommBrowseFailure(RommProblem.Disabled)
        server(config)
    }

    fun checkToken(token: String?) {
        if (token != null && (token != config.token || !RommAddress.validToken(token)))
            throw RommBrowseFailure(RommProblem.Configuration)
    }

    fun target(address: String): URL {
        check()
        val root = URI(server(config))
        val target = try { URI(address) } catch (_: Exception) { throw RommBrowseFailure(RommProblem.Origin) }
        if (target.rawUserInfo != null || target.rawFragment != null || target.host.isNullOrBlank() ||
            target.port != -1 && target.port !in 1..65535 ||
            origin(target) != origin(root) || target.rawAuthority?.endsWith(':') == true)
            throw RommBrowseFailure(RommProblem.Origin)
        // Keep credentials inside the configured proxy root as well as the exact scheme/host/effective port.
        val path = target.path.orEmpty()
        val base = root.path.orEmpty()
        if ((path != base && !path.startsWith("$base/")) || path.contains('\\') ||
            path.split('/').any { it == "." || it == ".." }) throw RommBrowseFailure(RommProblem.Origin)
        return target.toURL()
    }

    companion object {
        fun server(config: RommConfig): String {
            if (!config.enabled) throw RommBrowseFailure(RommProblem.Disabled)
            if (!RommAddress.validToken(config.token)) throw RommBrowseFailure(RommProblem.Configuration)
            val root = try { RommAddress.normalize(config.server) } catch (_: IllegalArgumentException) {
                throw RommBrowseFailure(RommProblem.Configuration)
            }
            if (root.startsWith("http://") && !config.allowHttpConnections)
                throw RommBrowseFailure(RommProblem.HttpDisabled)
            return root
        }

        private fun origin(uri: URI): Triple<String, String, Int> {
            val scheme = uri.scheme.orEmpty().lowercase()
            return Triple(scheme, uri.host.orEmpty().lowercase(), if (uri.port != -1) uri.port else if (scheme == "https") 443 else 80)
        }
    }
}

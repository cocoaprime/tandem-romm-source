package io.github.zahakj.tandem.romm

import kotlinx.serialization.json.*

enum class RommCompatibilityMode { LimitOffset }

/** Verified operation capabilities, never URLs or executable instructions from the server schema. */
data class RommApiContract(
    val version: String,
    val mode: RommCompatibilityMode,
    val parameters: Set<String>,
    val details: Boolean,
    val downloads: Boolean,
    val pairing: Boolean,
) {
    companion object {
        // Version is diagnostic only. Log just the numeric core, never arbitrary server-provided text.
        private val versionPattern = Regex("v?(\\d{1,5}\\.\\d{1,5}\\.\\d{1,5})(?:[-+][A-Za-z0-9.-]{1,64})?")

        fun parse(body: String): RommApiContract {
            val root = Json.parseToJsonElement(body) as? JsonObject ?: error("Expected OpenAPI object")
            val supplied = (root["info"] as? JsonObject)?.get("version") as? JsonPrimitive
            val version = supplied?.takeIf { it.isString }?.content?.let(versionPattern::matchEntire)
                ?.groupValues?.get(1) ?: "unknown"
            val paths = root["paths"] as? JsonObject ?: error("Missing paths")

            // FastAPI normally inlines parameters; accept bounded local JSON refs too. Never fetch remote refs.
            fun resolve(value: JsonElement?): JsonObject? {
                var current = value as? JsonObject ?: return null
                val seen = hashSetOf<String>()
                repeat(16) {
                    val ref = (current["\$ref"] as? JsonPrimitive)?.content ?: return current
                    require(ref.startsWith("#/") && seen.add(ref))
                    var target: JsonElement = root
                    for (key in ref.removePrefix("#/").split('/')) {
                        target = (target as? JsonObject)?.get(key.replace("~1", "/").replace("~0", "~"))
                            ?: error("Missing reference")
                    }
                    current = target as? JsonObject ?: error("Invalid reference")
                }
                error("Reference depth")
            }
            fun operation(path: String, method: String = "get") = resolve(resolve(paths[path])?.get(method))
            fun queryParameters(path: String): Set<String> {
                val item = resolve(paths[path])
                val operation = operation(path)
                return ((item?.get("parameters") as? JsonArray).orEmpty() +
                    (operation?.get("parameters") as? JsonArray).orEmpty()).mapNotNull { element ->
                    val p = resolve(element)
                    if ((p?.get("in") as? JsonPrimitive)?.content == "query")
                        (p["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content else null
                }.toSet()
            }
            require(operation("/api/platforms") != null && operation("/api/roms") != null)
            val parameters = queryParameters("/api/roms")
            require(parameters.containsAll(setOf("platform_ids", "search_term", "limit", "offset")))
            val details = operation("/api/roms/{id}") != null
            val downloads = details && operation("/api/roms/{id}/content/{file_name}") != null &&
                "file_ids" in queryParameters("/api/roms/{id}/content/{file_name}")
            return RommApiContract(version, RommCompatibilityMode.LimitOffset, parameters, details, downloads,
                operation("/api/auth/device/init", "post") != null && operation("/api/auth/device/token", "post") != null)
        }
    }
}

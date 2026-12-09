package io.github.zahakj.tandem.romm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

/** Wire models stop server nullability and timestamp units at the API boundary. Required identity stays strict. */
internal object RommApiCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun platforms(body: String): List<RommPlatformInfo> {
        val root = json.parseToJsonElement(body) as? JsonArray ?: throw SerializationException("Expected platforms array")
        root.forEach { value ->
            val item = objectValue(value)
            numbers(item, "id")
            if ("rom_count" in item) numbers(item, "rom_count")
        }
        return json.decodeFromJsonElement<List<RommPlatformInfo>>(root).also { list ->
            require(list.all { it.id > 0 && it.name.isNotBlank() && it.romCount >= 0 })
            require(list.map { it.id }.distinct().size == list.size)
        }.sortedBy { it.title.lowercase() }
    }

    fun game(body: String): RommGameInfo = decodeGame(objectValue(json.parseToJsonElement(body)))

    private fun decodeGame(root: JsonObject): RommGameInfo {
        numbers(root, "id", "platform_id", "fs_size_bytes")
        return json.decodeFromJsonElement<ApiGame>(root).game()
    }

    fun page(body: String, offset: Int, platformId: Long? = null): RommGamePage {
        val root = objectValue(json.parseToJsonElement(body))
        numbers(root, "limit", "offset")
        if (root["total"] != null && root["total"] != JsonNull) numbers(root, "total")
        val items = root["items"] as? JsonArray ?: throw SerializationException("Expected ROM items array")
        val page = RommGamePage(items.map { decodeGame(objectValue(it)) },
            (root["total"] as? JsonPrimitive)?.longOrNull, root.getValue("limit").jsonPrimitive.int, root.getValue("offset").jsonPrimitive.int)
        require(page.offset == offset && page.limit in 1..RommLibraryClient.PAGE_SIZE && page.items.size <= page.limit)
        require(page.total == null || page.total >= 0)
        // A claimed nonempty result without any rows is inconsistent, not proof of an empty library.
        require(page.items.isNotEmpty() || page.total == null || page.total <= offset)
        require(platformId == null || page.items.all { it.platformId == platformId })
        require(page.items.map { it.id }.distinct().size == page.items.size)
        return page
    }

    fun manifest(body: String): RommDownloadManifest = json.decodeFromString(body)

    private fun objectValue(value: JsonElement): JsonObject = value as? JsonObject
        ?: throw SerializationException("Expected API object")

    private fun numbers(root: JsonObject, vararg keys: String) {
        for (key in keys) {
            val value = root[key] as? JsonPrimitive
            if (value == null || value.isString || value.longOrNull == null) throw SerializationException("Invalid API integer")
        }
    }

    @Serializable private data class ApiMetadata(
        val genres: List<String>? = null,
        val developers: List<String>? = null,
        val publishers: List<String>? = null,
        @SerialName("player_count") val players: String? = null,
        @SerialName("first_release_date") val releasedMillis: Long? = null,
    ) {
        fun metadata() = RommMetadata(genres.orEmpty(), developers.orEmpty(), publishers.orEmpty(),
            players.orEmpty(), releasedMillis?.let { Math.floorDiv(it, 1000L) })
    }

    @Serializable private data class ApiGame(
        val id: Long,
        @SerialName("platform_id") val platformId: Long,
        @SerialName("fs_name") val fileName: String,
        @SerialName("fs_size_bytes") val size: Long,
        val name: String? = null,
        val summary: String? = null,
        val metadatum: ApiMetadata? = null,
        @SerialName("path_cover_small") val coverSmall: String? = null,
        @SerialName("path_cover_large") val coverLarge: String? = null,
        @SerialName("has_file_on_disk") val onDisk: Boolean = true,
        @SerialName("has_simple_single_file") val simpleFile: Boolean = true,
    ) {
        fun game(): RommGameInfo {
            require(id > 0 && platformId > 0 && fileName.isNotBlank() && size >= 0)
            return RommGameInfo(id, platformId, fileName, size, name, summary, metadatum?.metadata(),
                coverSmall, coverLarge, onDisk, simpleFile)
        }
    }
}

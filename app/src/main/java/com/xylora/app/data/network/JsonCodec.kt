package com.xylora.app.data.network

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Small JSON helpers shared by download metadata and update manifests. */
object JsonCodec {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private val headerSerializer = MapSerializer(String.serializer(), String.serializer())

    fun encodeHeaders(headers: Map<String, String>): String = runCatching {
        json.encodeToString(headerSerializer, headers)
    }.getOrDefault("{}")

    fun decodeHeaders(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { json.decodeFromString(headerSerializer, raw) }.getOrDefault(emptyMap())
    }

    val instance: Json get() = json
}

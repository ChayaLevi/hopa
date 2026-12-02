package com.hopa.stores

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The providers this build knows, read from a JSON file.
 *
 * The file is data (`{"providers":[...]}`), never code: adding a provider does
 * not change the flow. A missing or broken file is an empty list, so the UI can
 * say "no provider configured" instead of crashing.
 */
class OAuthProviderStore(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun all(): List<OAuthProvider> = load().filter { it.id.isNotBlank() }

    fun byId(id: String): OAuthProvider? = all().firstOrNull { it.id.equals(id, ignoreCase = true) }

    private fun load(): List<OAuthProvider> {
        if (!file.exists()) {
            return emptyList()
        }
        return runCatching {
            json.decodeFromString<ProvidersFile>(file.readText()).providers
        }.getOrDefault(emptyList())
    }

    @Serializable
    private data class ProvidersFile(
        val version: Int = 1,
        val providers: List<OAuthProvider> = emptyList(),
    )
}

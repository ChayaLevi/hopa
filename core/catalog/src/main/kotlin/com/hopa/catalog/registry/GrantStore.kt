package com.hopa.catalog.registry

import java.io.File
import kotlinx.serialization.json.Json

/**
 * Grants on disk. The file holds scopes and timestamps only; tokens never live
 * here. A revoked grant stays visible (with no scopes) so the consent screen can
 * show it, and every check fails closed.
 */
class GrantStore(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun grant(app: String, scopes: List<String>, expiresAt: Long = 0): AuthGrant {
        val cleaned = scopes.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val grant = AuthGrant(
            app = app,
            scopes = cleaned,
            grantedAt = now(),
            expiresAt = expiresAt,
        )
        write(all().filterNot { it.app.equals(app, ignoreCase = true) } + grant)
        return grant
    }

    fun revoke(app: String) {
        write(
            all().map {
                if (it.app.equals(app, ignoreCase = true)) {
                    it.copy(scopes = emptyList(), revokedAt = now())
                } else {
                    it
                }
            },
        )
    }

    fun list(): List<AuthGrant> = all().sortedByDescending { it.grantedAt }

    /** Fails closed: no record, no scope, expired or revoked means no. */
    fun may(app: String, scope: String): Boolean {
        val record = all().firstOrNull { it.app.equals(app, ignoreCase = true) }
            ?: return false
        return record.active(now()) && record.covers(scope)
    }

    private fun all(): List<AuthGrant> {
        if (!file.exists()) {
            return emptyList()
        }
        return runCatching {
            json.decodeFromString<List<AuthGrant>>(file.readText())
        }.getOrDefault(emptyList())
    }

    private fun write(grants: List<AuthGrant>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(grants))
        }
    }
}

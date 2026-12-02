package com.hopa.feature.capabilities

import com.hopa.stores.LinkedAccount
import com.hopa.stores.OAuthProvider

/** One app the person granted, as the consent screen shows it. */
data class GrantRow(
    val app: String,
    val label: String,
    val scopes: List<String>,
    val grantedAt: Long,
    val revoked: Boolean,
)

data class AppChoice(
    val packageName: String,
    val label: String,
)

data class ConnectedAppsUiState(
    val grants: List<GrantRow> = emptyList(),
    val apps: List<AppChoice> = emptyList(),
    val providers: List<OAuthProvider> = emptyList(),
    val linked: List<LinkedAccount> = emptyList(),
    val selected: String = "",
    val loading: Boolean = true,
)

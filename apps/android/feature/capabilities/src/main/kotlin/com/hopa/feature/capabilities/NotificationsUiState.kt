package com.hopa.feature.capabilities

import com.hopa.stores.DigestEntry

/** One installed app and whether the person allows its alerts in the digest. */
data class AllowedApp(
    val packageName: String,
    val label: String,
    val allowed: Boolean,
)

data class NotificationsUiState(
    val entries: List<DigestEntry> = emptyList(),
    val apps: List<AllowedApp> = emptyList(),
    val loading: Boolean = true,
)

package com.hopa.backend.sync.client

/**
 * What one [SyncEngine.pull] did. [skipped] lists the seqs that were not applied
 * because the op was unusable: an unknown kind, or a known kind whose decrypted
 * payload has a shape or value problem. A skipped op still advances the cursor,
 * so it cannot wedge the member's log.
 *
 * A duplicate turn is not a skip: the store already holds it, so nothing was
 * lost.
 */
data class SyncReport(
    val applied: Int,
    val skipped: List<Long>,
)

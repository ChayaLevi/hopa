package com.hopa.backend.sync.client

import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Pure helpers an app uses to build its push batch. */
object SyncBacklog {
    /** Turns per thread in ascending `at` (the payload's), tie by turn id. */
    fun orderTurns(turns: List<SyncDraft>): List<SyncDraft> = turns.sortedWith(
        compareBy<SyncDraft>({ it.threadId }, { atOf(it) }, { it.turnId.orEmpty() }),
    )

    /** Deterministic id for a title push: `"<threadId>:<updatedAt>:<deviceId>"`. */
    fun titleOpId(threadId: String, updatedAt: Long, deviceId: String): String = "$threadId:$updatedAt:$deviceId"

    private fun atOf(draft: SyncDraft): Long = draft.payload["at"]?.jsonPrimitive?.longOrNull ?: draft.clientAt
}

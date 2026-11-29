package com.hopa.backend.sync.client

import java.security.MessageDigest
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Pure helpers an app uses to build its push batch. */
object SyncBacklog {
    /** Turns per thread in ascending `at` (the payload's), tie by turn id. */
    fun orderTurns(turns: List<SyncDraft>): List<SyncDraft> = turns.sortedWith(
        compareBy<SyncDraft>({ it.threadId }, { atOf(it) }, { it.turnId.orEmpty() }),
    )

    /**
     * Deterministic id for a title push: `"<threadId>:title:<hash>:<deviceId>"`,
     * where `<hash>` is the first 8 bytes of SHA-256 over the UTF-8 title, as 16
     * lowercase hex characters.
     *
     * The thread's timestamp is deliberately not part of the id. A message bumps
     * `updatedAt` on every device that sees it, so a timestamp-keyed id would let
     * a device republish its stale title as a new op after someone else renamed.
     * With this id the same title stays one op per device, and only a rename
     * produces a new one. Two devices renaming to the same title still get two
     * ids (the device id differs); the later seq wins harmlessly.
     */
    fun titleOpId(threadId: String, title: String, deviceId: String): String =
        "$threadId:$TITLE:${hash(title)}:$deviceId"

    /**
     * Deterministic id for a tombstone: `"<threadId>:deleted:<deletedAt>:<deviceId>"`.
     * A deletion is final in v0, so the deletion time is what identifies it; a
     * thread deleted again (were restore ever added) would need a newer time.
     */
    fun tombstoneOpId(threadId: String, deletedAt: Long, deviceId: String): String =
        "$threadId:$DELETED:$deletedAt:$deviceId"

    private fun hash(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        val out = StringBuilder(HASH_CHARS)
        for (index in 0 until HASH_CHARS / 2) {
            val byte = digest[index].toInt() and 0xFF
            out.append(HEX[byte ushr 4]).append(HEX[byte and 0x0F])
        }
        return out.toString()
    }

    private fun atOf(draft: SyncDraft): Long = draft.payload["at"]?.jsonPrimitive?.longOrNull ?: draft.clientAt

    private const val TITLE = "title"
    private const val DELETED = "deleted"
    private const val HASH_CHARS = 16
    private const val HEX = "0123456789abcdef"
}

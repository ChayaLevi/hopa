package com.hopa.backend.sync.client

import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Pushes sealed drafts and applies remote ops in seq order. It owns no storage:
 * [SyncTarget] merges into the app's store and [SyncCursor] remembers the last
 * applied seq.
 *
 * A pull never skips an op it cannot open (a bad tag throws and leaves the
 * cursor at the last good seq) but does skip an op whose kind this build does
 * not know, writing the cursor past it so a newer client cannot wedge an older
 * one.
 */
class SyncEngine(
    private val http: SyncHttp,
    private val codec: SyncCodec,
    private val target: SyncTarget,
    private val cursor: SyncCursor,
    private val token: () -> String,
    private val baseUrl: () -> String,
) {
    /**
     * Seals every draft, then sends them in batches of at most [MAX_BATCH] and
     * merges the answers ([PushAnswer.head] of the last batch, acks in order).
     * An empty input makes no call. A push never advances the cursor.
     */
    suspend fun push(drafts: List<SyncDraft>): PushAnswer {
        if (drafts.isEmpty()) return PushAnswer(cursor.read(), emptyList())
        val sealed = drafts.map(codec::seal)
        var head = cursor.read()
        val accepted = mutableListOf<PushAck>()
        for (batch in sealed.chunked(MAX_BATCH)) {
            val answer = http.push(token(), baseUrl(), batch)
            head = answer.head
            accepted += answer.accepted
        }
        return PushAnswer(head, accepted)
    }

    /** Pulls every page after the cursor and returns how many ops were applied. */
    suspend fun pull(limit: Int = DEFAULT_PULL_LIMIT): Int {
        require(limit > 0) { "limit must be positive" }
        var applied = 0
        var more: Boolean
        do {
            val before = cursor.read()
            val page = http.pull(token(), baseUrl(), before, limit)
            var last = before
            for (op in page.ops.sortedBy { it.seq }) {
                if (op.seq <= last) continue
                if (apply(op)) applied++
                cursor.write(op.seq)
                last = op.seq
            }
            more = page.hasMore && last > before
        } while (more)
        return applied
    }

    private suspend fun apply(op: RemoteSyncOp): Boolean = when (op.kind) {
        SyncKind.TURN_APPEND -> applyTurn(op)
        SyncKind.THREAD_UPSERT -> applyThread(op)
        null -> false
    }

    private suspend fun applyTurn(op: RemoteSyncOp): Boolean {
        val turnId = op.turnId
        if (turnId.isNullOrBlank()) return false
        if (target.hasTurn(op.threadId, turnId)) return false
        val payload = codec.open(op)
        val role = payload["role"]?.jsonPrimitive?.contentOrNull
        val text = payload["text"]?.jsonPrimitive?.contentOrNull
        if (role == null || role !in ROLES || text.isNullOrBlank()) return false
        val at = payload["at"]?.jsonPrimitive?.longOrNull ?: op.clientAt
        target.appendTurn(op.threadId, turnId, role, text, at)
        return true
    }

    private suspend fun applyThread(op: RemoteSyncOp): Boolean {
        val payload = codec.open(op)
        val deletedAt = payload["deletedAt"]?.jsonPrimitive?.longOrNull ?: 0L
        val title = payload["title"]?.jsonPrimitive?.contentOrNull
        val clientAt = payload["clientAt"]?.jsonPrimitive?.longOrNull ?: op.clientAt
        target.applyThread(op.threadId, title, deletedAt, clientAt)
        return true
    }

    companion object {
        /** Ops one push may carry, matching the server. */
        const val MAX_BATCH = 100

        /** The default page size, matching the server's maximum. */
        const val DEFAULT_PULL_LIMIT = 200

        private val ROLES = setOf("user", "assistant")
    }
}

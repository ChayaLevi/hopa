package com.hopa.backend.sync

import java.security.MessageDigest

/**
 * The household's op log. Every call is scoped to one household and one member:
 * a member's devices share a log, and a member of the same household reads none
 * of another member's ops. The seq counter is the household's, so the log a
 * member reads has gaps where other members wrote.
 */
interface SyncStore {
    /** Appends at the household's next seq. Same opId returns the stored seq as duplicate. */
    fun append(householdId: String, memberId: String, deviceId: String, op: NewSyncOp): SyncAck

    /** Ops of [memberId] with seq > after, ascending, at most limit. */
    fun opsAfter(householdId: String, memberId: String, after: Long, limit: Int): List<SyncOp>

    /** Latest seq written in the household (0 when none). */
    fun head(householdId: String): Long

    /**
     * Appends [ops] for one device in order. Returns the acks in the same order.
     * Enforces the per-push cap and body limits before any write; a rejected batch
     * writes nothing.
     */
    fun appendBatch(householdId: String, memberId: String, deviceId: String, ops: List<NewSyncOp>): List<SyncAck>
}

/**
 * The op id is already stored with another body, or the turn is already in its
 * thread. Thrown by a [SyncStore] so a rejected batch rolls back whole; the
 * service turns it into `E_CONFLICT`.
 */
class SyncConflict(message: String) : RuntimeException(message)

/** SHA-256 of an op body: what a replay compares, and what `body_hash` stores. */
internal fun bodyHash(body: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(body)

/** Lower-case hex, in the form Postgres `encode(body_hash, 'hex')` returns. */
internal fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

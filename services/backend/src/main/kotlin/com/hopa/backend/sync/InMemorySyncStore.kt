package com.hopa.backend.sync

/**
 * The op log for protocol tests. One lock per store keeps the seq, the op-id
 * index and the turn index consistent, as the head row and the unique indexes do
 * in Postgres. A batch is resolved in full before anything is written, so a
 * conflict halfway leaves no trace, as a rolled-back transaction does not.
 */
class InMemorySyncStore(
    private val clock: () -> Long = System::currentTimeMillis,
) : SyncStore {
    private class Stored(val op: SyncOp, val bodyHashHex: String)

    private class Pending(val op: NewSyncOp, val seq: Long, val bodyHashHex: String, val turnKey: String?)

    private val lock = Any()
    private val heads = mutableMapOf<String, Long>()
    private val log = mutableMapOf<String, MutableList<Stored>>()
    private val byOpId = mutableMapOf<String, Stored>()
    private val turns = mutableSetOf<String>()

    override fun append(householdId: String, memberId: String, deviceId: String, op: NewSyncOp): SyncAck =
        appendBatch(householdId, memberId, deviceId, listOf(op)).single()

    override fun appendBatch(
        householdId: String,
        memberId: String,
        deviceId: String,
        ops: List<NewSyncOp>,
    ): List<SyncAck> {
        checkBatch(ops)
        if (ops.isEmpty()) return emptyList()
        return synchronized(lock) { appendLocked(householdId, memberId, deviceId, ops) }
    }

    override fun opsAfter(householdId: String, memberId: String, after: Long, limit: Int): List<SyncOp> =
        synchronized(lock) {
            log[householdId].orEmpty()
                .asSequence()
                .map { it.op }
                .filter { it.memberId == memberId && it.seq > after }
                .take(limit)
                .toList()
        }

    override fun head(householdId: String): Long = synchronized(lock) { heads[householdId] ?: 0L }

    private fun appendLocked(
        householdId: String,
        memberId: String,
        deviceId: String,
        ops: List<NewSyncOp>,
    ): List<SyncAck> {
        var head = heads[householdId] ?: 0L
        val pending = mutableListOf<Pending>()
        val pendingByOpId = mutableMapOf<String, Pending>()
        val pendingTurns = mutableSetOf<String>()
        val acks = ops.map { op ->
            val key = "$householdId/${op.opId}"
            val hash = hex(bodyHash(op.body))
            val stored = byOpId[key]
            val waiting = pendingByOpId[key]
            when {
                stored != null -> duplicate(stored.op.seq, stored.bodyHashHex, hash, op.opId)
                waiting != null -> duplicate(waiting.seq, waiting.bodyHashHex, hash, op.opId)
                else -> {
                    val turnKey = turnKey(householdId, op)
                    if (turnKey != null && (turnKey in turns || !pendingTurns.add(turnKey))) {
                        throw SyncConflict("the turn is already stored in its thread")
                    }
                    head += 1
                    val next = Pending(op, head, hash, turnKey)
                    pending += next
                    pendingByOpId[key] = next
                    SyncAck(op.opId, head, duplicate = false)
                }
            }
        }
        // Nothing was written above: a conflict has left the log untouched.
        val createdAt = clock()
        for (next in pending) {
            val stored = Stored(
                SyncOp(
                    seq = next.seq,
                    opId = next.op.opId,
                    kind = next.op.kind,
                    threadId = next.op.threadId,
                    turnId = next.op.turnId,
                    fromDevice = deviceId,
                    memberId = memberId,
                    body = next.op.body.copyOf(),
                    clientAt = next.op.clientAt,
                    createdAt = createdAt,
                ),
                next.bodyHashHex,
            )
            log.getOrPut(householdId) { mutableListOf() } += stored
            byOpId["$householdId/${next.op.opId}"] = stored
            next.turnKey?.let { turns += it }
        }
        if (pending.isNotEmpty()) heads[householdId] = head
        return acks
    }

    private fun duplicate(seq: Long, storedHash: String, sentHash: String, opId: String): SyncAck {
        if (storedHash != sentHash) throw SyncConflict("the op id is already stored with another body")
        return SyncAck(opId, seq, duplicate = true)
    }

    private fun turnKey(householdId: String, op: NewSyncOp): String? =
        if (op.kind == SyncService.KIND_TURN_APPEND) "$householdId/${op.threadId}/${op.turnId}" else null

    private fun checkBatch(ops: List<NewSyncOp>) {
        require(ops.size <= SyncService.MAX_OPS_PER_PUSH) {
            "a push carries at most ${SyncService.MAX_OPS_PER_PUSH} ops"
        }
        for (op in ops) {
            require(op.body.size >= SyncService.MIN_OP_BYTES) {
                "ciphertext is shorter than IV and tag"
            }
            require(op.body.size <= SyncService.MAX_OP_BYTES) {
                "ciphertext is larger than ${SyncService.MAX_OP_BYTES} bytes"
            }
        }
    }
}

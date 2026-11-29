package com.hopa.app.link.sync

import com.hopa.backend.pairing.BackendUrls
import com.hopa.backend.sync.client.SyncBacklog
import com.hopa.backend.sync.client.SyncCodec
import com.hopa.backend.sync.client.SyncCursor
import com.hopa.backend.sync.client.SyncDraft
import com.hopa.backend.sync.client.SyncEngine
import com.hopa.backend.sync.client.SyncHttp
import com.hopa.backend.sync.client.SyncHttpException
import com.hopa.backend.sync.client.SyncKind
import com.hopa.backend.sync.client.SyncTarget
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.stores.AppSettings
import com.hopa.stores.ConversationStore
import com.hopa.stores.SettingsRepository
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The app's half of sync v0: one pull-then-push pass against the household op
 * log, on the same store the chat already uses.
 *
 * A pass is built from the stored identity each time, so a sign-out or a token
 * rotation takes effect on the next pass without a restart. The engine owns
 * the wire rules; this class only maps [ConversationStore] rows to its target,
 * builds the local backlog and serializes passes.
 */
internal class BackendSync(
    private val settings: SettingsRepository,
    private val store: ConversationStore,
    private val http: SyncHttp,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Serializes passes: a trigger that lands mid-pass waits instead of racing. */
    private val pass = Mutex()
    private val triggers = Any()

    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = CHANGES_BUFFER)
    /** Thread ids a pass changed, or `""` when more than one did. */
    val changes: SharedFlow<String> = _changes.asSharedFlow()

    @Volatile
    private var running = false
    private var pending: Job? = null

    /** One pull-then-push pass; waits for a pass already in flight. */
    suspend fun syncNow(): SyncOutcome = withContext(Dispatchers.IO) {
        pass.withLock { runPass() }
    }

    /** Begin coalescing local and remote triggers into passes. */
    fun start() {
        running = true
    }

    /** Stop triggering passes. One already in flight is allowed to finish. */
    fun stop() {
        running = false
        synchronized(triggers) {
            pending?.cancel()
            pending = null
        }
    }

    /** A turn was appended locally. */
    fun onLocalTurn(threadId: String) = schedule()

    /** A thread was renamed locally. */
    fun onLocalRename(threadId: String) = schedule()

    /** A thread was deleted locally. */
    fun onLocalDelete(threadId: String) = schedule()

    /** The gateway said a peer wrote up to some seq. */
    fun onRemoteChanged() = schedule()

    /**
     * Coalesces triggers into one pass: a trigger inside the window replaces
     * the pending one, so a burst of writes costs one pull.
     */
    private fun schedule() {
        if (!running) {
            return
        }
        synchronized(triggers) {
            pending?.cancel()
            pending = scope.launch {
                delay(DEBOUNCE_MS)
                try {
                    syncNow()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A pass reports its own failures; a trigger never crashes the scope.
                }
            }
        }
    }

    private suspend fun runPass(): SyncOutcome {
        val current = settings.settings.first()
        val token = settings.backendAccessToken()
        if (current.backendDeviceId.isBlank() || current.backendUrl.isBlank() || token.isBlank()) {
            return SyncOutcome.SignedOut
        }
        val storedKey = settings.backendContentKey()
        if (storedKey.isBlank()) {
            return SyncOutcome.SignedOut
        }
        val key = decodeKey(storedKey) ?: return SyncOutcome.Failed("E_KEY")

        val startedAt = current.backendSyncSeq
        val cursor = PassCursor(startedAt)
        val target = StoreTarget(store)
        val baseUrl = BackendUrls.httpBase(current.backendUrl)
        val engine = SyncEngine(
            http = http,
            codec = SyncCodec(key),
            target = target,
            cursor = cursor,
            token = { token },
            baseUrl = { baseUrl },
        )

        return try {
            val report = engine.pull()
            val pushed = push(engine, current, target)
            // Only a finished pass may move the cursor: a refused call must be
            // retried from the same seq, and replaying is idempotent.
            if (cursor.read() != startedAt) {
                settings.setBackendSyncSeq(cursor.read())
            }
            publish(target.changed)
            SyncOutcome.Done(report.applied, pushed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refused: SyncHttpException) {
            SyncOutcome.Failed(
                refused.code?.takeIf { it.isNotBlank() }
                    ?: if (refused.status == UNAUTHORIZED) "E_AUTH" else "E_SYNC",
            )
        } catch (_: Exception) {
            // A bad tag, a transport reset or an unparsable body: the code is all
            // the caller gets, because a message could quote plaintext.
            SyncOutcome.Failed("E_SYNC")
        }
    }

    /**
     * Sends the whole local set. Ids are deterministic, so the server dedupes a
     * turn this phone received from a peer and a title it already holds.
     */
    private suspend fun push(engine: SyncEngine, current: AppSettings, target: StoreTarget): Int {
        val drafts = backlog(current)
        if (drafts.isEmpty()) {
            return 0
        }
        val answer = engine.push(drafts)
        val threads = drafts.associate { it.opId to it.threadId }
        for (ack in answer.accepted) {
            if (!ack.duplicate) {
                threads[ack.opId]?.let(target::markChanged)
            }
        }
        return answer.accepted.count { !it.duplicate }
    }

    private suspend fun backlog(current: AppSettings): List<SyncDraft> {
        val device = current.backendDeviceId
        val turns = mutableListOf<SyncDraft>()
        val threads = mutableListOf<SyncDraft>()
        for (thread in store.allWithDeleted()) {
            for (message in thread.messages) {
                if (message.role !in ROLES || message.text.isBlank()) {
                    continue
                }
                val at = message.timestamp.takeIf { it > 0 } ?: now()
                turns += SyncDraft(
                    opId = message.id,
                    kind = SyncKind.TURN_APPEND,
                    threadId = thread.id,
                    turnId = message.id,
                    payload = buildJsonObject {
                        put("role", message.role)
                        put("text", message.text)
                        put("at", at)
                    },
                    clientAt = at,
                )
            }
            // The title id is keyed by the local revision: a rename or a delete
            // writes a newer `updatedAt`, so the next pass is a new op.
            val at = thread.updatedAt
            threads += SyncDraft(
                opId = SyncBacklog.titleOpId(thread.id, at, device),
                kind = SyncKind.THREAD_UPSERT,
                threadId = thread.id,
                turnId = null,
                payload = buildJsonObject {
                    if (thread.deletedAt == 0L) {
                        put("title", thread.title)
                    }
                    put("deletedAt", thread.deletedAt)
                    put("clientAt", at)
                },
                clientAt = at,
            )
        }
        return threads + SyncBacklog.orderTurns(turns)
    }

    private fun publish(changed: Set<String>) {
        val id = when {
            changed.isEmpty() -> return
            changed.size == 1 -> changed.single()
            else -> ALL_THREADS
        }
        _changes.tryEmit(id)
    }

    private fun decodeKey(stored: String): ByteArray? = runCatching {
        Base64.getDecoder().decode(stored)
    }.getOrNull()?.takeIf { it.size == CONTENT_KEY_BYTES }

    /** The cursor for one pass, persisted to settings only after it succeeds. */
    private class PassCursor(initial: Long) : SyncCursor {
        private var seq = initial

        override fun read(): Long = seq

        override fun write(seq: Long) {
            this.seq = seq
        }
    }

    /**
     * [ConversationStore] as [SyncTarget]. One snapshot serves every `hasTurn`
     * in a pass, so a long thread list is not re-read per op; each applied op
     * updates the snapshot so a later op in the same pass sees it.
     */
    private class StoreTarget(private val store: ConversationStore) : SyncTarget {
        private var rows: Map<String, Conversation>? = null
        private val changedIds = linkedSetOf<String>()

        val changed: Set<String> get() = changedIds

        fun markChanged(threadId: String) {
            changedIds += threadId
        }

        private suspend fun rows(): Map<String, Conversation> =
            rows ?: store.allWithDeleted().associateBy { it.id }.also { rows = it }

        private suspend fun remember(row: Conversation) {
            rows = rows() + (row.id to row)
        }

        override suspend fun hasTurn(threadId: String, turnId: String): Boolean =
            rows()[threadId]?.messages?.any { it.id == turnId } == true

        override suspend fun appendTurn(
            threadId: String,
            turnId: String,
            role: String,
            text: String,
            at: Long,
        ) {
            val existing = rows()[threadId]
            val message = ChatMessage(turnId, role, text, at)
            // A blank title keeps the stored one (and "New chat" for a fresh row).
            store.adopt(
                Conversation(
                    id = threadId,
                    title = "",
                    messages = listOf(message),
                    updatedAt = at,
                ),
            )
            remember(
                existing?.copy(
                    messages = (existing.messages + message).distinctBy { it.id },
                    updatedAt = maxOf(existing.updatedAt, at),
                ) ?: Conversation(
                    id = threadId,
                    title = NEW_CHAT,
                    messages = listOf(message),
                    updatedAt = at,
                ),
            )
            markChanged(threadId)
        }

        override suspend fun applyThread(
            threadId: String,
            title: String?,
            deletedAt: Long,
            clientAt: Long,
        ) {
            val existing = rows()[threadId]
            val gone = maxOf(existing?.deletedAt ?: 0, deletedAt) > 0
            // A rename is a revision: an op older than what this phone already
            // has must not undo a newer local title (our own last push is such
            // an op when it comes back on the next pull).
            val stale = existing != null && clientAt < existing.updatedAt
            // A tombstone is final: a later title must not resurrect the thread,
            // and a deleted thread never takes a title.
            val nextTitle = if (gone || stale) "" else title.orEmpty()
            store.adopt(
                Conversation(
                    id = threadId,
                    title = nextTitle,
                    updatedAt = clientAt,
                    deletedAt = deletedAt,
                ),
            )
            val row = Conversation(
                id = threadId,
                title = nextTitle.ifBlank { existing?.title ?: NEW_CHAT },
                messages = existing?.messages.orEmpty(),
                updatedAt = maxOf(existing?.updatedAt ?: 0, clientAt),
                deletedAt = maxOf(existing?.deletedAt ?: 0, deletedAt),
                pinned = existing?.pinned ?: false,
                archivedAt = existing?.archivedAt ?: 0,
            )
            remember(row)
            val changed = existing == null ||
                row.deletedAt != existing.deletedAt ||
                (!gone && !stale && title != null && title != existing.title) ||
                clientAt > existing.updatedAt
            if (changed) {
                markChanged(threadId)
            }
        }
    }

    private companion object {
        /** Wait this long for the rest of a burst before one pass. */
        const val DEBOUNCE_MS = 250L

        /** Room for a UI collector that is briefly busy. */
        const val CHANGES_BUFFER = 32

        /** `""` asks a collector to reload everything, not one thread. */
        const val ALL_THREADS = ""

        const val CONTENT_KEY_BYTES = 32
        const val UNAUTHORIZED = 401
        const val NEW_CHAT = "New chat"

        val ROLES = setOf("user", "assistant")
    }
}

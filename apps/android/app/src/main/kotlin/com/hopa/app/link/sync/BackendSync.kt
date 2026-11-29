package com.hopa.app.link.sync

import com.hopa.backend.pairing.BackendUrls
import com.hopa.backend.sync.client.PullAnswer
import com.hopa.backend.sync.client.PushAnswer
import com.hopa.backend.sync.client.RemoteSyncOp
import com.hopa.backend.sync.client.SealedOp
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
import kotlinx.serialization.json.JsonObject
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
 *
 * Two local rules matter here:
 * - A title this phone changed since the last finished pass is *pending*: a
 *   pulled title for that thread is ignored until our own op is pushed, so a
 *   peer's older op cannot silently undo a rename this phone has not sent yet.
 * - An op this device wrote is inert when it comes back on a later pull (see
 *   [OwnOpsIgnored]); the cursor still moves past it.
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

    /** Titles in the store when the last pass finished; a difference is a local rename. */
    private var syncedTitles: Map<String, String>? = null

    /** One pull-then-push pass; waits for a pass already in flight. */
    suspend fun syncNow(): SyncOutcome = withContext(Dispatchers.IO) {
        try {
            pass.withLock { runPass() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A store read, a bad tag or a transport reset: the code is all the
            // caller gets, because a message could quote plaintext.
            SyncOutcome.Failed("E_SYNC")
        }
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
        val pendingTitles = pendingTitles(store.allWithDeleted().associate { it.id to it.title })
        val target = StoreTarget(store, pendingTitles)
        val baseUrl = BackendUrls.httpBase(current.backendUrl)
        val engine = SyncEngine(
            http = OwnOpsIgnored(http, current.backendDeviceId),
            codec = SyncCodec(key),
            target = target,
            cursor = cursor,
            token = { token },
            baseUrl = { baseUrl },
        )

        val report = try {
            engine.pull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refused: SyncHttpException) {
            return SyncOutcome.Failed(failureCode(refused))
        } catch (_: Exception) {
            return SyncOutcome.Failed("E_SYNC")
        }

        // The pull is done: persist its cursor and announce what it applied even
        // when the push below fails, or the next pass would see duplicates and
        // never announce those turns.
        if (cursor.read() != startedAt) {
            settings.setBackendSyncSeq(cursor.read())
        }
        publish(target.changed)

        val backlog = try {
            backlog(current)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return SyncOutcome.Failed("E_SYNC")
        }
        var pushed = 0
        if (backlog.drafts.isNotEmpty()) {
            val answer = try {
                engine.push(backlog.drafts)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (refused: SyncHttpException) {
                return SyncOutcome.Failed(failureCode(refused))
            } catch (_: Exception) {
                return SyncOutcome.Failed("E_SYNC")
            }
            pushed = answer.accepted.count { !it.duplicate }
        }
        // Only a finished pass knows the server holds these titles.
        syncedTitles = backlog.titles
        return SyncOutcome.Done(report.applied, pushed, backlog.skippedTurns)
    }

    /**
     * Threads whose title differs from the one the last finished pass saw. A
     * brand-new process has no baseline, so nothing is pending: a rename made
     * while the app was closed cannot be told from a peer's.
     */
    private fun pendingTitles(local: Map<String, String>): Set<String> {
        val seen = syncedTitles ?: return emptySet()
        return local.filter { (threadId, title) -> seen[threadId] != title }.keys
    }

    /**
     * Sends the whole local set. Ids are deterministic, so the server dedupes a
     * turn this phone received from a peer and a title it already holds.
     */
    private suspend fun backlog(current: AppSettings): Backlog {
        val device = current.backendDeviceId
        val turns = mutableListOf<SyncDraft>()
        val threads = mutableListOf<SyncDraft>()
        val titles = mutableMapOf<String, String>()
        var skippedTurns = 0
        for (thread in store.allWithDeleted()) {
            titles[thread.id] = thread.title
            for (message in thread.messages) {
                if (message.role !in ROLES || message.text.isBlank()) {
                    continue
                }
                val at = message.timestamp.takeIf { it > 0 } ?: now()
                val payload = buildJsonObject {
                    put("role", message.role)
                    put("text", message.text)
                    put("at", at)
                }
                // One op the codec refuses would fail the whole pass, and the
                // thread stays in allWithDeleted() even when deleted. Keep this
                // turn local and let the rest of the log through.
                if (!fits(payload)) {
                    skippedTurns += 1
                    continue
                }
                turns += SyncDraft(
                    opId = message.id,
                    kind = SyncKind.TURN_APPEND,
                    threadId = thread.id,
                    turnId = message.id,
                    payload = payload,
                    clientAt = at,
                )
            }
            // A tombstone is keyed by its deletion time; a live title by its
            // content, so a message cannot republish a stale one.
            val opId = if (thread.deletedAt > 0L) {
                SyncBacklog.tombstoneOpId(thread.id, thread.deletedAt, device)
            } else {
                SyncBacklog.titleOpId(thread.id, thread.title, device)
            }
            val payload = buildJsonObject {
                if (thread.deletedAt == 0L) {
                    put("title", thread.title)
                }
                put("deletedAt", thread.deletedAt)
                put("clientAt", thread.updatedAt)
            }
            if (fits(payload)) {
                threads += SyncDraft(
                    opId = opId,
                    kind = SyncKind.THREAD_UPSERT,
                    threadId = thread.id,
                    turnId = null,
                    payload = payload,
                    clientAt = thread.updatedAt,
                )
            }
        }
        return Backlog(
            drafts = threads + SyncBacklog.orderTurns(turns),
            skippedTurns = skippedTurns,
            titles = titles,
        )
    }

    private fun fits(payload: JsonObject): Boolean =
        payload.toString().toByteArray(Charsets.UTF_8).size <= MAX_PLAINTEXT_BYTES

    private fun failureCode(refused: SyncHttpException): String =
        refused.code?.takeIf { it.isNotBlank() }
            ?: if (refused.status == UNAUTHORIZED) "E_AUTH" else "E_SYNC"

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

    private class Backlog(
        val drafts: List<SyncDraft>,
        val skippedTurns: Int,
        val titles: Map<String, String>,
    )

    /** The cursor for one pass, persisted to settings only after it finishes. */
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
    private class StoreTarget(
        private val store: ConversationStore,
        private val pendingTitles: Set<String>,
    ) : SyncTarget {
        private var rows: Map<String, Conversation>? = null
        private val changedIds = linkedSetOf<String>()

        val changed: Set<String> get() = changedIds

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
            changedIds += threadId
        }

        override suspend fun applyThread(
            threadId: String,
            title: String?,
            deletedAt: Long,
            clientAt: Long,
        ) {
            val existing = rows()[threadId]
            val gone = maxOf(existing?.deletedAt ?: 0, deletedAt) > 0
            // Server seq order decides a title, except for a rename this phone
            // has not pushed yet: that local title stays until our op is sent.
            val localPending = threadId in pendingTitles
            // A tombstone is final: a later title must not resurrect the thread,
            // and a deleted thread never takes a title.
            val nextTitle = if (gone || localPending) "" else title.orEmpty()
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
                (!gone && !localPending && title != null && title != existing.title) ||
                clientAt > existing.updatedAt
            if (changed) {
                changedIds += threadId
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

        /**
         * PayloadCipher's blob is `IV(12) || ciphertext || tag(16)`, so a
         * plaintext may be this much smaller than the codec's ciphertext cap.
         */
        const val SEAL_OVERHEAD_BYTES = 12 + 16

        /** The most plaintext one op may seal; one byte more makes seal() throw. */
        const val MAX_PLAINTEXT_BYTES = SyncCodec.MAX_CIPHERTEXT_BYTES - SEAL_OVERHEAD_BYTES

        const val CONTENT_KEY_BYTES = 32
        const val UNAUTHORIZED = 401
        const val NEW_CHAT = "New chat"

        val ROLES = setOf("user", "assistant")
    }
}

/**
 * Hides this device's own ops from the engine: their seq is still applied to the
 * cursor (kind `null` is a recorded skip), but their content is never merged
 * again. Re-applying our own older title on the next pull was how a rename could
 * be undone by its own echo.
 */
private class OwnOpsIgnored(
    private val inner: SyncHttp,
    private val device: String,
) : SyncHttp {
    override suspend fun push(token: String, baseUrl: String, ops: List<SealedOp>): PushAnswer =
        inner.push(token, baseUrl, ops)

    override suspend fun pull(token: String, baseUrl: String, after: Long, limit: Int): PullAnswer {
        val page = inner.pull(token, baseUrl, after, limit)
        if (page.ops.none { it.fromDevice == device }) {
            return page
        }
        return page.copy(
            ops = page.ops.map { op ->
                if (op.fromDevice != device) {
                    op
                } else {
                    RemoteSyncOp(
                        seq = op.seq,
                        opId = op.opId,
                        kind = null,
                        threadId = op.threadId,
                        turnId = op.turnId,
                        fromDevice = op.fromDevice,
                        memberId = op.memberId,
                        clientAt = op.clientAt,
                        at = op.at,
                        ciphertext = op.ciphertext,
                    )
                }
            },
        )
    }
}

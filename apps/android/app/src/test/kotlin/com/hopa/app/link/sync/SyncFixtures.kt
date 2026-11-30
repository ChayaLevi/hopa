package com.hopa.app.link.sync

import com.hopa.backend.sync.client.PullAnswer
import com.hopa.backend.sync.client.PushAck
import com.hopa.backend.sync.client.PushAnswer
import com.hopa.backend.sync.client.RemoteSyncOp
import com.hopa.backend.sync.client.SealedOp
import com.hopa.backend.sync.client.SyncCodec
import com.hopa.backend.sync.client.SyncDraft
import com.hopa.backend.sync.client.SyncHttp
import com.hopa.backend.sync.client.SyncHttpException
import com.hopa.backend.sync.client.SyncKind
import com.hopa.contracts.json.HopaJson
import com.hopa.stores.AppSettings
import com.hopa.stores.SettingsRepository
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The 32-byte household key both ends of these tests share. */
internal val TEST_CONTENT_KEY: ByteArray = ByteArray(32) { index -> index.toByte() }

internal val TEST_CONTENT_KEY_BASE64: String =
    Base64.getEncoder().encodeToString(TEST_CONTENT_KEY)

/** Another household's key, for the "never mix two pairings" cases. */
internal val OTHER_CONTENT_KEY_BASE64: String =
    Base64.getEncoder().encodeToString(ByteArray(32) { index -> (index + 64).toByte() })

/**
 * Settings in memory. Unlike the session fixture it keeps the bridge token too,
 * because the ownership rule reads both sides.
 */
internal class FakeSyncSettings(
    url: String = "wss://hopa.test/v1/gateway",
    device: String = "",
    access: String = "",
    contentKey: String = "",
) : SettingsRepository {
    private val state = MutableStateFlow(
        AppSettings(backendUrl = url, backendDeviceId = device),
    )

    override val settings: StateFlow<AppSettings> = state
    val current: AppSettings get() = state.value

    private var accessToken = access
    private var refreshToken = ""
    private var privateKey = ""
    private var content = contentKey
    private var bridge = ""
    private var bridgeRefreshToken = ""
    private var model = ""

    /**
     * Runs right after the access token is read, so a test can model a pairing
     * claim landing between the reads one pass makes.
     */
    var afterTokenRead: (suspend () -> Unit)? = null

    fun withBridge(): FakeSyncSettings = apply {
        state.value = state.value.copy(useBridge = true, bridgeUrl = "http://pc.test:8123")
        bridge = "bridge-token"
    }

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        state.value = transform(state.value)
    }

    override suspend fun modelKey(): String = model
    override suspend fun hasModelKey(): Boolean = model.isNotBlank()
    override suspend fun setModelKey(value: String) {
        model = value
    }

    override suspend fun bridgeToken(): String = bridge
    override suspend fun setBridgeToken(value: String) {
        bridge = value
    }

    override suspend fun bridgeRefresh(): String = bridgeRefreshToken
    override suspend fun setBridgeRefresh(value: String) {
        bridgeRefreshToken = value
    }

    override suspend fun backendAccessToken(): String {
        val value = accessToken
        afterTokenRead?.invoke()
        return value
    }
    override suspend fun setBackendAccessToken(value: String) {
        accessToken = value
    }

    override suspend fun backendRefreshToken(): String = refreshToken
    override suspend fun setBackendRefreshToken(value: String) {
        refreshToken = value
    }

    override suspend fun backendPrivateKey(): String = privateKey
    override suspend fun setBackendPrivateKey(value: String) {
        privateKey = value
    }

    override suspend fun backendContentKey(): String = content
    override suspend fun setBackendContentKey(value: String) {
        content = value
    }

    override suspend fun clearBackend() {
        accessToken = ""
        refreshToken = ""
        privateKey = ""
        content = ""
        state.value = state.value.copy(
            backendDeviceId = "",
            backendSyncSeq = 0,
            backendSyncHouseholdId = "",
            backendSyncDeviceId = "",
            backendSyncedTitles = "",
            backendSyncedTitlesHouseholdId = "",
            backendCredentialEpoch = 0,
        )
    }
}

/** The op log one household shares; a view per device stamps who pushed. */
internal class SharedSyncLog(key: ByteArray = TEST_CONTENT_KEY) {
    private val codec = SyncCodec(key)
    val stored = mutableListOf<RemoteSyncOp>()
    private val byId = mutableMapOf<String, RemoteSyncOp>()

    fun seal(draft: SyncDraft): String = codec.seal(draft).ct

    fun open(op: RemoteSyncOp): JsonObject = codec.open(op)

    fun append(
        opId: String,
        kind: SyncKind,
        threadId: String,
        turnId: String?,
        clientAt: Long,
        ct: String,
        fromDevice: String,
    ): RemoteSyncOp {
        val seq = (stored.maxOfOrNull { it.seq } ?: 0L) + 1
        val row = RemoteSyncOp(
            seq = seq,
            opId = opId,
            kind = kind,
            threadId = threadId,
            turnId = turnId,
            fromDevice = fromDevice,
            memberId = "member-1",
            clientAt = clientAt,
            at = "2026-11-20T00:00:00Z",
            ciphertext = Base64.getDecoder().decode(ct),
        )
        stored += row
        byId[opId] = row
        return row
    }

    fun find(opId: String): RemoteSyncOp? = byId[opId]
}

/**
 * The sync routes in memory: it stores ops by op id, assigns seqs in push order
 * and dedupes a repeated id the way the server does. Seeded ops stand in for a
 * peer's writes. [forDevice] makes a second phone or PC view over the same log.
 */
internal class FakeSyncServer private constructor(
    private val log: SharedSyncLog,
    private val device: String,
) : SyncHttp {
    constructor(
        key: ByteArray = TEST_CONTENT_KEY,
        device: String = "d1",
        log: SharedSyncLog = SharedSyncLog(key),
    ) : this(log, device)

    /** A view of the same log that stamps pushes with another device's id. */
    fun forDevice(device: String): FakeSyncServer = FakeSyncServer(log, device)

    /** Every push body, in call order. */
    val pushBatches = mutableListOf<List<SealedOp>>()

    /** The `after` of every pull, in call order. */
    val pullAfters = mutableListOf<Long>()

    /** The base URL every call carried. */
    val baseUrls = mutableListOf<String>()

    var pulls = 0
        private set

    /** Fails both routes, as a refused session would. */
    var failure: SyncHttpException? = null

    /** Fails only the push, so the pull's work is still visible. */
    var pushFailure: SyncHttpException? = null

    override suspend fun push(token: String, baseUrl: String, ops: List<SealedOp>): PushAnswer {
        (pushFailure ?: failure)?.let { throw it }
        baseUrls += baseUrl
        pushBatches += ops
        val accepted = ops.map { op ->
            val duplicate = log.find(op.opId)
            if (duplicate != null) {
                PushAck(op.opId, duplicate.seq, duplicate = true)
            } else {
                val row = log.append(op.opId, op.kind, op.threadId, op.turnId, op.clientAt, op.ct, device)
                PushAck(op.opId, row.seq, duplicate = false)
            }
        }
        return PushAnswer(head = log.stored.size.toLong(), accepted = accepted)
    }

    override suspend fun pull(token: String, baseUrl: String, after: Long, limit: Int): PullAnswer {
        failure?.let { throw it }
        pulls += 1
        baseUrls += baseUrl
        pullAfters += after
        val page = log.stored.filter { it.seq > after }.sortedBy { it.seq }.take(limit)
        val last = page.lastOrNull()?.seq ?: after
        return PullAnswer(
            ops = page,
            hasMore = log.stored.any { it.seq > last },
            head = log.stored.size.toLong(),
        )
    }

    fun seed(
        kind: SyncKind,
        threadId: String,
        turnId: String?,
        payload: JsonObject,
        opId: String,
        clientAt: Long,
        fromDevice: String = "pc",
    ): RemoteSyncOp = log.append(
        opId,
        kind,
        threadId,
        turnId,
        clientAt,
        log.seal(SyncDraft(opId, kind, threadId, turnId, payload, clientAt)),
        fromDevice,
    )

    fun opCount(opId: String): Int = log.stored.count { it.opId == opId }

    /** The title the last accepted thread upsert left for [threadId]. */
    fun titleOf(threadId: String): String? = log.stored.asReversed()
        .firstOrNull { it.kind == SyncKind.THREAD_UPSERT && it.threadId == threadId }
        ?.let { op -> log.open(op)["title"]?.jsonPrimitive?.content }
}

/** The `turn.append` payload the engine expects. */
internal fun turnPayload(role: String, text: String, at: Long): JsonObject =
    HopaJson.element.parseToJsonElement(
        """{"role":"$role","text":"$text","at":$at}""",
    ).jsonObject

/** A `thread.upsert` payload; an absent title means "no title change". */
internal fun threadPayload(title: String?, deletedAt: Long, clientAt: Long): JsonObject =
    HopaJson.element.parseToJsonElement(
        buildString {
            append("{")
            if (title != null) append("\"title\":\"$title\",")
            append("\"deletedAt\":$deletedAt,\"clientAt\":$clientAt}")
        },
    ).jsonObject

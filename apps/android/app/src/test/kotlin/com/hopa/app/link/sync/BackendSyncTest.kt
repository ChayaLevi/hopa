package com.hopa.app.link.sync

import com.hopa.backend.sync.client.SyncHttpException
import com.hopa.backend.sync.client.SyncKind
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.stores.InMemoryConversationStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BackendSyncTest {
    @Test
    fun `a signed-out phone takes no pass and makes no call`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        val sync = BackendSync(
            settings = FakeSyncSettings(device = "", access = "", contentKey = ""),
            store = store,
            http = server,
            scope = this,
        )

        assertEquals(SyncOutcome.SignedOut, sync.syncNow())
        assertEquals(0, server.pulls)
        assertTrue(server.pushBatches.isEmpty())
    }

    @Test
    fun `a paired phone with no household key makes no call`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        val sync = BackendSync(
            settings = FakeSyncSettings(device = "d1", access = "a1", contentKey = ""),
            store = store,
            http = server,
            scope = this,
        )

        assertEquals(SyncOutcome.SignedOut, sync.syncNow())
        assertEquals(0, server.pulls)
        assertTrue(server.pushBatches.isEmpty())
    }

    @Test
    fun `a local turn is pushed every pass and the server dedupes it`() = runBlocking {
        val store = InMemoryConversationStore()
        val chat = store.create()
        store.append(chat.id, ChatMessage("m-1", "user", "hello", 10))
        val server = FakeSyncServer()
        val sync = BackendSync(
            settings = signedIn(),
            store = store,
            http = server,
            scope = this,
        )

        val first = sync.syncNow() as SyncOutcome.Done
        // The thread upsert travels with the turn.
        assertEquals(2, first.pushed)
        assertEquals(1, server.pushBatches.size)
        assertTrue(server.pushBatches.single().any { it.opId == "m-1" && it.turnId == "m-1" })
        assertEquals(1, server.opCount("m-1"))
        assertEquals("https://hopa.test", server.baseUrls.first())

        val second = sync.syncNow() as SyncOutcome.Done
        assertEquals(2, server.pushBatches.size)
        assertTrue(server.pushBatches[1].any { it.opId == "m-1" })
        assertEquals(1, server.opCount("m-1"))
        assertEquals(0, second.pushed)
        assertEquals(1, store.allWithDeleted().single { it.id == chat.id }.messages.size)
    }

    @Test
    fun `a remote turn is applied once with its id and timestamp`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        server.seed(
            kind = SyncKind.TURN_APPEND,
            threadId = "c-remote",
            turnId = "m-remote",
            payload = turnPayload("user", "from the pc", 42),
            opId = "m-remote",
            clientAt = 42,
        )
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)

        val report = sync.syncNow() as SyncOutcome.Done

        assertEquals(1, report.applied)
        val thread = store.allWithDeleted().single { it.id == "c-remote" }
        val message = thread.messages.single()
        assertEquals("m-remote", message.id)
        assertEquals("user", message.role)
        assertEquals("from the pc", message.text)
        assertEquals(42, message.timestamp)

        sync.syncNow()
        assertEquals(1, store.allWithDeleted().single { it.id == "c-remote" }.messages.size)
    }

    @Test
    fun `a remote title renames and a later local rename wins`() = runBlocking {
        val store = InMemoryConversationStore()
        store.adopt(
            Conversation(
                id = "c-1",
                title = "Old",
                messages = listOf(ChatMessage("m-1", "user", "hi", 5)),
                updatedAt = 5,
            ),
        )
        val server = FakeSyncServer()
        server.seed(
            kind = SyncKind.THREAD_UPSERT,
            threadId = "c-1",
            turnId = null,
            payload = threadPayload("Remote", deletedAt = 0, clientAt = 10),
            opId = "remote-title",
            clientAt = 10,
        )
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)

        sync.syncNow()
        assertEquals("Remote", store.allWithDeleted().single { it.id == "c-1" }.title)

        store.rename("c-1", "Mine")
        sync.syncNow()
        assertEquals("Mine", server.titleOf("c-1"))
    }

    @Test
    fun `a tombstone hides the thread and a later title does not revive it`() = runBlocking {
        val store = InMemoryConversationStore()
        store.adopt(
            Conversation(
                id = "c-1",
                title = "Live",
                messages = listOf(ChatMessage("m-1", "user", "hi", 5)),
                updatedAt = 5,
            ),
        )
        val server = FakeSyncServer()
        server.seed(
            kind = SyncKind.THREAD_UPSERT,
            threadId = "c-1",
            turnId = null,
            payload = threadPayload(null, deletedAt = 99, clientAt = 20),
            opId = "tombstone",
            clientAt = 20,
        )
        server.seed(
            kind = SyncKind.THREAD_UPSERT,
            threadId = "c-1",
            turnId = null,
            payload = threadPayload("Back", deletedAt = 0, clientAt = 30),
            opId = "title-after-delete",
            clientAt = 30,
        )
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)

        sync.syncNow()

        val thread = store.allWithDeleted().single { it.id == "c-1" }
        assertTrue(thread.deletedAt > 0)
        assertFalse(store.all().any { it.id == "c-1" })
        assertEquals("Live", thread.title)
    }

    @Test
    fun `the cursor advances so the next pull asks after the last applied seq`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        server.seed(
            SyncKind.TURN_APPEND,
            "c-1",
            "m-1",
            turnPayload("user", "one", 10),
            opId = "m-1",
            clientAt = 10,
        )
        server.seed(
            SyncKind.TURN_APPEND,
            "c-1",
            "m-2",
            turnPayload("assistant", "two", 11),
            opId = "m-2",
            clientAt = 11,
        )
        val settings = signedIn()
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)

        val first = sync.syncNow() as SyncOutcome.Done
        assertEquals(2, first.applied)
        assertEquals(2, settings.current.backendSyncSeq)

        sync.syncNow()
        assertEquals(listOf(0L, 2L), server.pullAfters)
        assertEquals(2, store.allWithDeleted().single { it.id == "c-1" }.messages.size)
    }

    @Test
    fun `a pass announces the thread it changed`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer()
        server.seed(
            SyncKind.TURN_APPEND,
            "c-remote",
            "m-remote",
            turnPayload("assistant", "hello", 42),
            opId = "m-remote",
            clientAt = 42,
        )
        val sync = BackendSync(settings = signedIn(), store = store, http = server, scope = this)
        val seen = mutableListOf<String>()
        val collector = launch(Dispatchers.Unconfined) { sync.changes.collect { seen += it } }

        sync.syncNow()
        collector.cancel()

        assertEquals(listOf("c-remote"), seen)
    }

    @Test
    fun `a refused call fails without moving the cursor`() = runBlocking {
        val store = InMemoryConversationStore()
        val server = FakeSyncServer().apply {
            failure = SyncHttpException("E_AUTH", "unauthorized", 401)
        }
        val settings = signedIn()
        settings.update { it.copy(backendSyncSeq = 5) }
        val sync = BackendSync(settings = settings, store = store, http = server, scope = this)

        assertEquals(SyncOutcome.Failed("E_AUTH"), sync.syncNow())
        assertEquals(5, settings.current.backendSyncSeq)
        assertTrue(server.pushBatches.isEmpty())
    }

    private fun signedIn(): FakeSyncSettings = FakeSyncSettings(
        device = "d1",
        access = "a1",
        contentKey = TEST_CONTENT_KEY_BASE64,
    )
}

package com.hopa.app.link.remote

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.BackendState
import com.hopa.backend.link.TaskDraft
import com.hopa.backend.wire.BackendEnvelope
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The phone's side of a send: the frame carries only ciphertext, and a peer's
 * answer is shown only when it belongs to the send and opens under the
 * household key.
 */
class RemoteTaskSenderTest {
    private val key = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun `a send is sealed, addressed and reported as sent`() = runBlocking {
        val link = SendRecordingLink()
        val sender = RemoteTaskSender(deviceId = { "phone-1" }, link = { link }, contentKey = { key })

        val state = sender.send("pc-1", "Studio", "open the settings app")

        assertEquals(TaskSendState.Sent("Studio", link.frames.single().id), state)
        val frame = link.frames.single()
        assertEquals("task.create", frame.type)
        assertEquals("pc-1", frame.to)
        assertEquals("phone-1", frame.from)
        assertEquals("open the settings app", TaskDraft.goalOf(key, frame.body))
        assertFalse(frame.body.containsKey("goal"), "the goal must not travel in plaintext")
    }

    @Test
    fun `a sealed result after the acceptance ack is shown`() = runBlocking {
        val link = SendRecordingLink()
        val sender = RemoteTaskSender(deviceId = { "phone-1" }, link = { link }, contentKey = { key })
        sender.send("pc-1", "Studio", "open settings")

        sender.onReply(ack("srv-1"))
        sender.onReply(result("srv-1", sealedText("opened it")))

        assertEquals(TaskSendState.Replied("Studio", "opened it"), sender.state.value)
    }

    @Test
    fun `a result from another device is ignored`() = runBlocking {
        val link = SendRecordingLink()
        val sender = RemoteTaskSender(deviceId = { "phone-1" }, link = { link }, contentKey = { key })
        sender.send("pc-1", "Studio", "open settings")

        sender.onReply(ack("srv-1"))
        sender.onReply(result("srv-1", sealedText("not yours"), from = "tablet-9"))

        assertTrue(sender.state.value is TaskSendState.Sent)
    }

    @Test
    fun `a result before the ack names an id is ignored`() = runBlocking {
        val link = SendRecordingLink()
        val sender = RemoteTaskSender(deviceId = { "phone-1" }, link = { link }, contentKey = { key })
        sender.send("pc-1", "Studio", "open settings")

        sender.onReply(result("srv-1", sealedText("too early")))

        assertTrue(sender.state.value is TaskSendState.Sent)
    }

    @Test
    fun `a result sealed under another key is a schema failure`() = runBlocking {
        val link = SendRecordingLink()
        val sender = RemoteTaskSender(deviceId = { "phone-1" }, link = { link }, contentKey = { key })
        sender.send("pc-1", "Studio", "open settings")

        sender.onReply(ack("srv-1"))
        sender.onReply(
            result(
                "srv-1",
                Base64.getUrlEncoder().withoutPadding().encodeToString(
                    PayloadCipher.seal(ByteArray(32) { (it + 40).toByte() }, """{"text":"x"}""".toByteArray()),
                ),
            ),
        )

        assertEquals(TaskSendState.Failed("E_SCHEMA"), sender.state.value)
    }

    @Test
    fun `a peer error is its stable code`() = runBlocking {
        val link = SendRecordingLink()
        val sender = RemoteTaskSender(deviceId = { "phone-1" }, link = { link }, contentKey = { key })
        sender.send("pc-1", "Studio", "open settings")

        sender.onReply(ack("srv-1"))
        sender.onReply(
            BackendEnvelope(
                id = "e-err",
                type = "task.error",
                ts = 0,
                from = "pc-1",
                to = "phone-1",
                task = "srv-1",
                body = buildJsonObject {
                    put("code", "E_POLICY")
                    put("message", "refused")
                    put("retryable", false)
                },
            ),
        )

        assertEquals(TaskSendState.Failed("E_POLICY"), sender.state.value)
    }

    @Test
    fun `no link is a device failure, not a crash`() = runBlocking {
        val sender = RemoteTaskSender(deviceId = { "phone-1" }, link = { null }, contentKey = { key })

        assertEquals(TaskSendState.Failed("E_DEVICE"), sender.send("pc-1", "Studio", "open settings"))
    }

    @Test
    fun `no household key is a schema failure`() = runBlocking {
        val sender = RemoteTaskSender(deviceId = { "phone-1" }, link = { SendRecordingLink() }, contentKey = { null })

        assertEquals(TaskSendState.Failed("E_SCHEMA"), sender.send("pc-1", "Studio", "open settings"))
    }

    private fun ack(serverTask: String): BackendEnvelope = BackendEnvelope(
        id = "e-ack",
        type = "task.ack",
        ts = 0,
        from = "server",
        to = "phone-1",
        body = buildJsonObject { put("task", serverTask) },
    )

    private fun result(serverTask: String, sealed: String, from: String = "pc-1"): BackendEnvelope = BackendEnvelope(
        id = "e-result",
        type = "task.result",
        ts = 0,
        from = from,
        to = "phone-1",
        task = serverTask,
        body = buildJsonObject { put("sealed", sealed) },
    )

    private fun sealedText(text: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(
        PayloadCipher.seal(key, buildJsonObject { put("text", text) }.toString().toByteArray()),
    )
}

private class SendRecordingLink : BackendLink {
    val frames = mutableListOf<BackendEnvelope>()
    override val state = MutableStateFlow<BackendState>(BackendState.Disconnected)
    override var onTask: (suspend (BackendEnvelope) -> Unit)? = null
    override var onApproval: (suspend (BackendEnvelope) -> Unit)? = null

    override fun start(scope: CoroutineScope) = Unit
    override suspend fun stop() = Unit

    override suspend fun send(frame: BackendEnvelope) {
        frames += frame
    }

    override suspend fun ack(task: BackendEnvelope) = Unit
    override suspend fun ping() = Unit
}

package com.hopa.app.link.remote

import com.hopa.backend.crypto.PayloadCipher
import com.hopa.backend.link.BackendLink
import com.hopa.backend.link.TaskDraft
import com.hopa.backend.wire.BackendEnvelope
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** How the last task this phone sent to a peer is going. */
sealed interface TaskSendState {
    data object Idle : TaskSendState

    /** The frame left this phone; the peer has not answered yet. */
    data class Sent(val toName: String, val taskId: String) : TaskSendState

    /** The peer ran the task and its answer came back sealed. */
    data class Replied(val toName: String, val text: String) : TaskSendState

    /** A stable code only; an English message never crosses the wire. */
    data class Failed(val code: String) : TaskSendState
}

/**
 * One direction of a composer: seal a goal with the household key, send the
 * `task.create`, and follow the peer's answer on the same socket.
 *
 * The server reassigns the task id when it accepts a create, so correlation
 * mirrors [com.hopa.sidecar.backend.BackendGateway]'s approval slot: the first
 * `task.ack` after a send teaches the server-assigned id, and only a reply from
 * the peer we addressed, naming exactly that id, completes the send. A result
 * that arrives before the ack, or from another device, is never shown.
 *
 * Only one send is in flight: the composer is one dialog, and a second send
 * replaces the pending one instead of interleaving two conversations.
 */
class RemoteTaskSender(
    private val deviceId: () -> String,
    private val link: () -> BackendLink?,
    private val contentKey: suspend () -> ByteArray?,
) {
    private val _state = MutableStateFlow<TaskSendState>(TaskSendState.Idle)
    val state: StateFlow<TaskSendState> = _state.asStateFlow()

    private class Pending(val toDeviceId: String, val toName: String) {
        @Volatile
        var serverTask: String? = null
    }

    @Volatile
    private var pending: Pending? = null

    /** For a sheet opening again: the last answer belongs to the last send. */
    fun reset() {
        pending = null
        _state.value = TaskSendState.Idle
    }

    /** Seals and sends one goal; the outcome is also [state] by the time it returns. */
    suspend fun send(toDeviceId: String, toName: String, goal: String): TaskSendState {
        val live = link() ?: return fail("E_DEVICE")
        val key = contentKey() ?: return fail("E_SCHEMA")
        val frame = try {
            TaskDraft.create(key, toDeviceId, deviceId(), goal)
        } catch (invalid: IllegalArgumentException) {
            return fail("E_SCHEMA")
        }
        val request = Pending(toDeviceId, toName)
        pending = request
        try {
            live.send(frame)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            return fail("E_DEVICE")
        }
        return publish(TaskSendState.Sent(toName, frame.id))
    }

    /**
     * A relayed reply on this device's socket. Frames that are not a reply to
     * the pending send are ignored, so a late answer cannot overwrite a newer
     * one.
     */
    suspend fun onReply(frame: BackendEnvelope) {
        val request = pending ?: return
        when (frame.type) {
            "task.ack" -> {
                val serverTask = (frame.body["task"] as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                if (serverTask != null) request.serverTask = serverTask
            }

            "task.result", "task.error" -> {
                // A decision is only accepted after the acceptance ack named
                // the id, from the peer we addressed, and for exactly that id.
                val serverTask = request.serverTask ?: return
                if (frame.from != request.toDeviceId) return
                if (frame.task != serverTask) return
                val next = if (frame.type == "task.error") {
                    TaskSendState.Failed(
                        (frame.body["code"] as? JsonPrimitive)?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                            ?: "E_AGENT",
                    )
                } else {
                    val text = openText(frame)
                    if (text == null) TaskSendState.Failed("E_SCHEMA") else TaskSendState.Replied(request.toName, text)
                }
                pending = null
                _state.value = next
            }
        }
    }

    /** The peer's `{"sealed": base64url({"text": …})}` answer, or null. */
    private suspend fun openText(frame: BackendEnvelope): String? {
        val sealed = (frame.body["sealed"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val key = contentKey() ?: return null
        return try {
            val blob = Base64.getUrlDecoder().decode(sealed)
            val body = Json.parseToJsonElement(String(PayloadCipher.open(key, blob), Charsets.UTF_8)).jsonObject
            (body["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        } catch (unreadable: Exception) {
            null
        }
    }

    private fun fail(code: String): TaskSendState {
        pending = null
        return publish(TaskSendState.Failed(code))
    }

    private fun publish(next: TaskSendState): TaskSendState {
        _state.value = next
        return next
    }
}

package com.hopa.sidecar.backend

import com.hopa.backend.sync.client.SyncCursor
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The one number the household op log needs: `{"seq":N}`. */
@Serializable
private data class CursorState(val seq: Long = 0)

private val json = Json {
    ignoreUnknownKeys = true
}

/**
 * The seq this PC applied up to, written atomically like the session file. It
 * holds no title, message or key, only the position.
 */
internal class SyncCursorFile(private val file: Path) : SyncCursor {
    override fun read(): Long {
        if (!Files.exists(file)) return 0
        return runCatching {
            json.decodeFromString(CursorState.serializer(), Files.readString(file)).seq.coerceAtLeast(0)
        }.getOrDefault(0)
    }

    override fun write(seq: Long) {
        writeAtomically(file, json.encodeToString(CursorState.serializer(), CursorState(seq)), ownerOnly = false)
    }
}

/**
 * The title this PC last synced per thread. A title that differs from its entry
 * is an unsent local edit; a title applied from the log is recorded here so the
 * next pass does not echo it back.
 */
internal class SyncedTitlesFile(private val file: Path) {
    fun read(): Map<String, String> {
        if (!Files.exists(file)) return emptyMap()
        return runCatching {
            json.parseToJsonElement(Files.readString(file)).jsonObject
                .mapValues { (_, value) -> value.jsonPrimitive.contentOrNull.orEmpty() }
                .filterValues { it.isNotBlank() }
        }.getOrDefault(emptyMap())
    }

    fun write(titles: Map<String, String>) {
        val jsonObject = JsonObject(titles.mapValues { (_, title) -> JsonPrimitive(title) })
        writeAtomically(file, jsonObject.toString(), ownerOnly = true)
    }
}

/**
 * Temp file then rename, so a crash leaves the previous version intact rather
 * than half a document. Title text is private, so that file stays owner-only
 * where the filesystem supports it.
 */
private fun writeAtomically(file: Path, text: String, ownerOnly: Boolean) {
    val directory = file.toAbsolutePath().parent
    Files.createDirectories(directory)
    val temp = Files.createTempFile(directory, file.fileName.toString(), ".tmp")
    try {
        Files.writeString(temp, text)
        if (ownerOnly) {
            runCatching {
                Files.getFileAttributeView(temp, PosixFileAttributeView::class.java)
                    ?.setPermissions(PosixFilePermissions.fromString("rw-------"))
            }
        }
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        runCatching { Files.deleteIfExists(temp) }
    }
}

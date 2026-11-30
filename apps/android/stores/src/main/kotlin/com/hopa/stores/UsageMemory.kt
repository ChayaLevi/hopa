package com.hopa.stores

import kotlinx.serialization.Serializable

/**
 * One remembered app choice: the task family and the app that was used for it.
 * Counts and the last use make the memory visible and keep it honest.
 */
@Serializable
data class AppChoice(
    val task: String,
    val packageName: String,
    val count: Int = 1,
    val lastUsed: Long = 0,
)

/**
 * The per-task app memory behind routing. It is written only after a run that
 * actually used an app, never inferred from clipboard or notifications.
 */
interface UsageMemoryStore {
    suspend fun all(): List<AppChoice>

    /** Remember [packageName] for [task]; a different app replaces the choice. */
    suspend fun record(task: String, packageName: String, now: Long = System.currentTimeMillis())

    suspend fun clear(task: String)

    suspend fun clearAll()
}

/**
 * What the model may see about previous choices. Short, factual, and only the
 * task, package and count; no message content or names of people.
 */
suspend fun UsageMemoryStore.promptText(): String {
    val rows = all()
    if (rows.isEmpty()) {
        return ""
    }
    return "App choices the person made before: " +
        rows.joinToString("; ") { "${it.task} -> ${it.packageName} (${it.count}x)" } +
        ". Prefer those apps when they fit the task."
}

/** The JVM implementation for tests and previews. */
class InMemoryUsageMemory : UsageMemoryStore {
    private val rows = linkedMapOf<String, AppChoice>()

    override suspend fun all(): List<AppChoice> = rows.values.sortedByDescending { it.lastUsed }

    override suspend fun record(task: String, packageName: String, now: Long) {
        if (task.isBlank() || packageName.isBlank()) {
            return
        }
        val previous = rows[task]
        rows[task] = if (previous == null || previous.packageName != packageName) {
            AppChoice(task = task, packageName = packageName, count = 1, lastUsed = now)
        } else {
            previous.copy(count = previous.count + 1, lastUsed = now)
        }
    }

    override suspend fun clear(task: String) {
        rows.remove(task)
    }

    override suspend fun clearAll() {
        rows.clear()
    }
}

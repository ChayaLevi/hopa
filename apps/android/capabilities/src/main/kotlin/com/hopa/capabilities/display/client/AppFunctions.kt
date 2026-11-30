package com.hopa.capabilities.display.client

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** One function an installed app declares to the system. */
data class DeclaredFunction(
    val packageName: String,
    val name: String,
    val functionId: String,
    val category: String = "",
    val version: Long = 0,
)

/**
 * The helper answers `appfn <package>` with the platform's AppFunctions JSON.
 * The card walks the tree for `schemaName` values; the capability screen also
 * needs the callable id and the schema version, so it reads all three.
 */
object AppFunctions {
    fun names(json: String): List<String> = functions(json).map { it.name }.distinct()

    fun functions(json: String): List<DeclaredFunction> {
        val root = runCatching { Json.parseToJsonElement(json) }.getOrNull() ?: return emptyList()
        val found = mutableListOf<DeclaredFunction>()
        collect(root, found)
        return found.distinctBy { it.functionId.ifBlank { it.name } }
    }

    private fun collect(element: JsonElement, out: MutableList<DeclaredFunction>) {
        when (element) {
            is JsonObject -> {
                val names = strings(element["schemaName"])
                if (names.isNotEmpty()) {
                    val id = strings(element["functionId"]).firstOrNull().orEmpty()
                    val category = strings(element["schemaCategory"]).firstOrNull().orEmpty()
                    val version = (element["schemaVersion"] as? JsonArray)
                        ?.firstOrNull()
                        ?.let { (it as? JsonPrimitive)?.longOrNull }
                        ?: 0L
                    val packageName = strings(element["packageName"]).firstOrNull().orEmpty()
                    names.forEach { name ->
                        out += DeclaredFunction(
                            packageName = packageName,
                            name = name,
                            functionId = id,
                            category = category,
                            version = version,
                        )
                    }
                } else {
                    element.values.forEach { collect(it, out) }
                }
            }

            is JsonArray -> element.forEach { collect(it, out) }
            else -> Unit
        }
    }

    private fun strings(element: JsonElement?): List<String> =
        (element as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.filter { it.isNotBlank() }
            .orEmpty()
}

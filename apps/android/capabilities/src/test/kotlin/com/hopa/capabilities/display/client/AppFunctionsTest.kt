package com.hopa.capabilities.display.client

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppFunctionsTest {
    @Test
    fun `schema names are collected once`() {
        val json = """
            {
              "com.example.app": [
                {
                  "AppFunctionStaticMetadata-1": {
                    "schemaName": ["openSettings", "readList"],
                    "serviceName": ["com.example.Service"]
                  }
                },
                {
                  "AppFunctionStaticMetadata-2": {
                    "schemaName": ["openSettings"]
                  }
                }
              ]
            }
        """.trimIndent()
        assertEquals(listOf("openSettings", "readList"), AppFunctions.names(json))
    }

    @Test
    fun `a helper error has no names`() {
        assertTrue(AppFunctions.names("err app functions are not supported").isEmpty())
    }

    @Test
    fun `a function keeps its callable id and schema version`() {
        val json = """
            {
              "com.example.app": [
                {
                  "AppFunctionStaticMetadata-com.example.app": {
                    "schemaName": ["getEvents"],
                    "schemaCategory": ["calendar"],
                    "schemaVersion": [3],
                    "functionId": ["com.example.app#getEvents"],
                    "packageName": ["com.example.app"]
                  }
                }
              ]
            }
        """.trimIndent()

        val function = AppFunctions.functions(json).single()
        assertEquals("com.example.app", function.packageName)
        assertEquals("getEvents", function.name)
        assertEquals("com.example.app#getEvents", function.functionId)
        assertEquals("calendar", function.category)
        assertEquals(3L, function.version)
    }
}

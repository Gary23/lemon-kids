package com.lemonkids.shared.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskSortOrderSerializationTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun legacyRowWithoutSortOrderDefaultsToZero() {
        val task = json.decodeFromString<Task>("""{"id":"task-1","title":"练字"}""")
        assertEquals(0, task.sortOrder)
    }

    @Test
    fun sortOrderRoundTripsThroughJson() {
        val raw = """{"id":"task-2","title":"跳绳","sort_order":4}"""
        val decoded = json.decodeFromString<Task>(raw)
        assertEquals(4, decoded.sortOrder)

        val encoded = json.encodeToString(decoded)
        val redecoded = json.decodeFromString<Task>(encoded)
        assertEquals(4, redecoded.sortOrder)
    }
}

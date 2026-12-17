package com.hermesandroid.relay.network.upstream

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelModelsTest {
    @Test
    fun groupsIdeasByStatusInFirstSeenOrderWithoutReorderingGroupMembers() {
        val queuedSecond = PanelIdea(JsonPrimitive(20), "Queued second", "queued")
        val active = PanelIdea(JsonPrimitive("IDEA-3"), "Active", "active")
        val completed = PanelIdea(JsonPrimitive(4), "Completed", "done")
        val queuedFirst = PanelIdea(JsonPrimitive(10), "Queued first", "queued")

        val groups = groupPanelIdeasByStatus(listOf(queuedSecond, active, completed, queuedFirst))

        assertEquals(listOf("queued", "active", "done"), groups.keys.toList())
        assertEquals(listOf(queuedSecond, queuedFirst), groups["queued"])
        assertEquals(listOf(active), groups["active"])
        assertEquals(listOf(completed), groups["done"])
    }

    @Test
    fun groupingAnEmptyIdeaListReturnsNoGroups() {
        assertTrue(groupPanelIdeasByStatus(emptyList()).isEmpty())
    }

    @Test
    fun omittedListArtifactsDecodeAsEmptyForOldIdeaRows() {
        val row = Json.decodeFromString<PanelIdea>("""{"id":17,"title":"Example","status":"queued"}""")

        assertEquals(JsonPrimitive(17), row.id)
        assertTrue(row.artifacts.isEmpty())
    }

    @Test
    fun explicitListArtifactsRetainServerOrder() {
        val row = Json.decodeFromString<PanelIdea>(
            """{"id":"IDEA-17","title":"Example","status":"queued","artifacts":["spec.md","notes.md"]}""",
        )

        assertEquals(listOf("spec.md", "notes.md"), row.artifacts)
    }
}

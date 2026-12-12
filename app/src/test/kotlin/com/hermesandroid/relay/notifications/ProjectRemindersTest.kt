package com.hermesandroid.relay.notifications

import com.hermesandroid.relay.network.upstream.ProjectMemo
import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectRemindersTest {
    @Test
    fun selectsOnlyIncompleteTodosThatAreDueInTheFuture() {
        val todo = ProjectMemo("future", "todo", "Future", "", 2_000L, false, false)
        val memos = listOf(
            todo,
            todo.copy(id = "done", done = true),
            todo.copy(id = "note", type = "note"),
            todo.copy(id = "undated", dueAt = null),
            todo.copy(id = "due-now", dueAt = 1_000L),
            todo.copy(id = "past", dueAt = 999L),
        )

        assertEquals(
            listOf(ProjectReminder("future", "Future", 2_000L)),
            projectRemindersFor(memos, now = 1_000L),
        )
    }
}

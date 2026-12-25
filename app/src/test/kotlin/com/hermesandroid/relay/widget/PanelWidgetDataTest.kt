package com.hermesandroid.relay.widget

import com.hermesandroid.relay.network.upstream.PanelCodexQuota
import com.hermesandroid.relay.network.upstream.PanelIdea
import com.hermesandroid.relay.network.upstream.PanelOcgQuota
import com.hermesandroid.relay.network.upstream.PanelQuota
import com.hermesandroid.relay.network.upstream.PanelQuotaWindow
import com.hermesandroid.relay.network.upstream.ProjectMemo
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PanelWidgetDataTest {
    @Test
    fun quotaUsesOnlyOcgMonthlyAndCodexWeekly() {
        val quota = PanelQuota(
            ocg = PanelOcgQuota(
                rolling = PanelQuotaWindow(50.0),
                monthly = PanelQuotaWindow(24.0),
            ),
            codex = PanelCodexQuota(
                fiveHours = PanelQuotaWindow(70.0),
                weekly = PanelQuotaWindow(14.0),
            ),
        )

        assertEquals(WidgetQuota(76, 86, codexFiveHourRemaining = 30), quota.widgetQuota())
    }

    @Test
    fun quotaPreservesPreviousFiveHourWhenTheRefreshTimesOut() {
        val previous = WidgetQuota(
            ocgMonthly = 50, codexWeekly = 40,
            codexFiveHourRemaining = 30,
            codexFiveHourResetsAt = "12-25 20:32",
            codexFiveHourNextReset = "12-26 01:32",
        )
        val partial = PanelQuota(
            ocg = PanelOcgQuota(monthly = PanelQuotaWindow(35.0)),
            codex = PanelCodexQuota(weekly = PanelQuotaWindow(45.0)),
        )

        assertEquals(
            WidgetQuota(65, 55, 30, "12-25 20:32", "12-26 01:32"),
            partial.widgetQuota(previous),
        )
    }

    @Test
    fun shortResetTimeKeepsOnlyTheClock() {
        assertEquals("20:32", shortResetTime("12-25 20:32"))
        assertNull(shortResetTime(" "))
    }

    @Test
    fun ideasUseTheThreeHighestIds() {
        val ideas = listOf("IDEA-002", "IDEA-022", "IDEA-020", "IDEA-1000")
            .map { PanelIdea(JsonPrimitive(it), it, "open") }

        assertEquals(listOf("IDEA-1000", "IDEA-022", "IDEA-020"), ideas.widgetIdeaTitles())
    }

    @Test
    fun memosShowOnlyOpenTodosWithDatedItemsFirst() {
        val memos = listOf(
            memo("old undated", updatedAt = 5),
            memo("later", dueAt = 20),
            memo("note", type = "note", dueAt = 1),
            memo("complete", dueAt = 2, done = true),
            memo("earlier", dueAt = 10),
            memo("new undated", updatedAt = 10),
        )

        assertEquals(listOf("earlier", "later", "new undated"), memos.widgetTodoTitles())
    }

    private fun memo(
        title: String,
        type: String = "todo",
        dueAt: Long? = null,
        done: Boolean = false,
        updatedAt: Long = 0,
    ): ProjectMemo = ProjectMemo(
        id = title,
        type = type,
        title = title,
        body = "",
        dueAt = dueAt,
        done = done,
        pinned = false,
        updatedAt = updatedAt,
    )
}

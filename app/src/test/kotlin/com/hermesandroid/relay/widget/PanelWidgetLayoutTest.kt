package com.hermesandroid.relay.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelWidgetLayoutTest {
    @Test
    fun wideLayoutStartsAt220Dp() {
        assertFalse(useWidePanel(0))
        assertFalse(useWidePanel(219))
        assertTrue(useWidePanel(220))
        assertTrue(useWidePanel(320))
    }

    @Test
    fun eachTabHasIndependentPreferenceKeys() {
        assertEquals("selected_view", PanelView.selectedKey)
        assertEquals("refreshing_at", PanelWidgetCache.refreshingAtKey)
        PanelView.entries.forEach { view ->
            assertEquals("cache_${view.name}", view.cacheKey)
            assertEquals("failed_${view.name}", view.failedKey)
        }
    }

    @Test
    fun footerAlwaysFitsEvenWithAnErrorAndFourQuotaRows() {
        val rows = listOf("error", "month", "week", "5h", "reset")
        assertEquals(listOf("error", "month", "week", "5h", "last"), panelLines(rows, "last"))
        assertEquals(listOf("never"), panelLines(emptyList(), "never"))
    }
}

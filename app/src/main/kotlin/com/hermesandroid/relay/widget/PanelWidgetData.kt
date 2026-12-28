package com.hermesandroid.relay.widget

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.hermesandroid.relay.R
import com.hermesandroid.relay.data.Connection
import com.hermesandroid.relay.network.upstream.PanelIdea
import com.hermesandroid.relay.network.upstream.PanelQuota
import com.hermesandroid.relay.network.upstream.ProjectMemo
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

internal enum class PanelView(val label: Int, val emptyLabel: Int) {
    QUOTA(R.string.widget_panel_quota, R.string.widget_panel_quota_empty),
    IDEAS(R.string.widget_panel_ideas, R.string.widget_panel_ideas_empty),
    MEMOS(R.string.widget_panel_memos, R.string.widget_panel_memos_empty),
    STATUS(R.string.widget_panel_status, R.string.widget_panel_status_empty);

    val cacheKey get() = stringPreferencesKey("cache_$name")
    val failedKey get() = booleanPreferencesKey("failed_$name")

    companion object {
        val selectedKey = stringPreferencesKey("selected_view")

        fun fromName(name: String?): PanelView? = entries.firstOrNull { it.name == name }
    }
}

@Serializable
internal data class PanelWidgetCache(
    val connectionId: String,
    val baseUrl: String,
    val fetchedAt: Long = 0L,
    val titles: List<String> = emptyList(),
    val quota: WidgetQuota? = null,
) {
    fun belongsTo(connection: Connection?): Boolean =
        connection != null && connection.id == connectionId && connection.apiServerUrl == baseUrl

    companion object {
        val refreshingAtKey = longPreferencesKey("refreshing_at")

        fun decode(raw: String?): PanelWidgetCache? =
            raw?.let { runCatching { Json.decodeFromString<PanelWidgetCache>(it) }.getOrNull() }
    }
}

@Serializable
internal data class WidgetQuota(
    val ocgMonthly: Int,
    val codexWeekly: Int,
    val codexFiveHourRemaining: Int? = null,
    val codexFiveHourResetsAt: String? = null,
    val codexFiveHourNextReset: String? = null,
    /** true = 这次响应缺字段，下面某些数字是沿用的上一次旧值（B36：别把旧数字当真值显示）。 */
    val stale: Boolean = false,
)

internal fun PanelQuota.widgetQuota(previous: WidgetQuota? = null): WidgetQuota? {
    val ocgMonthly = ocg.monthly?.remainingPercent ?: previous?.ocgMonthly ?: return null
    val codexWeekly = codex.weekly?.remainingPercent ?: previous?.codexWeekly ?: return null
    val fiveHour = codex.fiveHours
    val fiveHourFromPrevious = fiveHour?.remainingPercent == null && previous?.codexFiveHourRemaining != null
    return WidgetQuota(
        ocgMonthly = ocgMonthly,
        codexWeekly = codexWeekly,
        codexFiveHourRemaining = fiveHour?.remainingPercent ?: previous?.codexFiveHourRemaining,
        codexFiveHourResetsAt = fiveHour?.resetsAt ?: previous?.codexFiveHourResetsAt,
        codexFiveHourNextReset = fiveHour?.nextReset ?: previous?.codexFiveHourNextReset,
        stale = ocg.monthly == null || codex.weekly == null || fiveHourFromPrevious,
    )
}

internal fun shortResetTime(raw: String?): String? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (text.length > 5) text.substring(text.length - 5) else text
}

private val numberedId = Regex("^(.*?)([0-9]+)$")

internal fun List<PanelIdea>.widgetIdeaTitles(): List<String> =
    sortedWith(compareByDescending<PanelIdea> {
        numberedId.matchEntire(it.id.content)?.groupValues?.get(1) ?: it.id.content
    }.thenByDescending {
        numberedId.matchEntire(it.id.content)?.groupValues?.get(2)?.toLongOrNull()
    }.thenByDescending { it.id.content })
        .take(3)
        .map { it.title }

internal fun List<ProjectMemo>.widgetTodoTitles(): List<String> =
    filter { it.type == "todo" && !it.done }
        .sortedWith(
            compareBy<ProjectMemo> { it.dueAt == null }
                .thenBy { it.dueAt }
                .thenByDescending { it.updatedAt },
        )
        .take(3)
        .map { it.title }

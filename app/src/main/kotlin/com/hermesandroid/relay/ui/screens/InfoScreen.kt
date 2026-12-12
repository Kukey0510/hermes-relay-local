package com.hermesandroid.relay.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hermesandroid.relay.R
import com.hermesandroid.relay.network.upstream.HermesApiClient
import com.hermesandroid.relay.network.upstream.PanelIdea
import com.hermesandroid.relay.network.upstream.PanelQuota
import com.hermesandroid.relay.network.upstream.PanelQuotaWindow
import com.hermesandroid.relay.network.upstream.PanelTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun InfoScreen(apiClient: () -> HermesApiClient?) {
    val scope = rememberCoroutineScope()
    val quota = remember { PanelCardState<PanelQuota>() }
    val ideas = remember { PanelCardState<List<PanelIdea>>() }
    val tags = remember { PanelCardState<List<PanelTag>>() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(stringResource(R.string.tab_info_title), style = MaterialTheme.typography.titleLarge)
        }
        panelCard(R.string.tab_info_quota, quota, scope) { apiClient()?.getPanelQuota() }
        panelCard(R.string.tab_info_ideas, ideas, scope) { apiClient()?.getPanelIdeas() }
        panelCard(R.string.tab_info_tags, tags, scope) { apiClient()?.getPanelTags() }

        quota.result?.getOrNull()?.let { result ->
            item { QuotaDetails(result) }
        }
        ideas.result?.getOrNull()?.let { rows ->
            item { Text(stringResource(R.string.tab_info_ideas), style = MaterialTheme.typography.titleMedium) }
            if (rows.isEmpty()) item { Text(stringResource(R.string.tab_info_ideas_empty)) }
            items(rows) { idea ->
                ListItem(
                    headlineContent = { Text(idea.title) },
                    supportingContent = {
                        Text(stringResource(R.string.tab_info_idea_details, idea.id.content, idea.status))
                    },
                )
            }
        }
        tags.result?.getOrNull()?.let { rows ->
            item { Text(stringResource(R.string.tab_info_tags), style = MaterialTheme.typography.titleMedium) }
            if (rows.isEmpty()) item { Text(stringResource(R.string.tab_info_tags_empty)) }
            items(rows) { tag ->
                ListItem(
                    headlineContent = { Text(tag.name) },
                    trailingContent = { Text(stringResource(R.string.tab_info_tag_count, tag.count)) },
                )
            }
        }
    }
}

private class PanelCardState<T> {
    var loading by mutableStateOf(false)
    var unavailable by mutableStateOf(false)
    var result by mutableStateOf<Result<T>?>(null)
}

private fun <T> LazyListScope.panelCard(
    title: Int,
    state: PanelCardState<T>,
    scope: CoroutineScope,
    fetch: suspend () -> Result<T>?,
) {
    item(key = title) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.loading,
            onClick = {
                state.loading = true
                state.result = null
                state.unavailable = false
                scope.launch {
                    try {
                        val result = fetch()
                        state.unavailable = result == null
                        state.result = result
                    } finally {
                        state.loading = false
                    }
                }
            },
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                val status = when {
                    state.loading -> R.string.tab_info_loading
                    state.unavailable -> R.string.tab_info_no_connection
                    state.result?.isFailure == true -> R.string.tab_info_error
                    else -> null
                }
                status?.let { Text(stringResource(it)) }
            }
        }
    }
}

@Composable
private fun QuotaDetails(quota: PanelQuota) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("OCG", style = MaterialTheme.typography.titleMedium)
        QuotaWindow(R.string.tab_info_five_hours, quota.ocg.rolling)
        QuotaWindow(R.string.tab_info_this_week, quota.ocg.weekly)
        QuotaWindow(R.string.tab_info_this_month, quota.ocg.monthly)
        Text("Codex", style = MaterialTheme.typography.titleMedium)
        quota.codex.plan?.let { Text(stringResource(R.string.tab_info_plan, it)) }
        QuotaWindow(R.string.tab_info_five_hours, quota.codex.fiveHours)
        QuotaWindow(R.string.tab_info_this_week, quota.codex.weekly)
    }
}

@Composable
private fun QuotaWindow(label: Int, window: PanelQuotaWindow?) {
    Text(
        if (window == null) {
            // The gateway answers a null window (plus an error string) when one usage script
            // cannot be parsed; render it as unknown instead of dropping the whole card.
            stringResource(label) + " · --"
        } else {
            stringResource(
                R.string.tab_info_quota_window,
                stringResource(label),
                window.remainingPercent,
                window.resetsAt ?: "--",
            )
        },
    )
}

package com.hermesandroid.relay.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InfoScreen(apiClient: () -> HermesApiClient?) {
    val scope = rememberCoroutineScope()
    val quota = remember { PanelTabState<PanelQuota>() }
    val ideas = remember { PanelTabState<List<PanelIdea>>() }
    val tags = remember { PanelTabState<List<PanelTag>>() }
    var selected by rememberSaveable { mutableStateOf(0) }

    val loadQuota = { quota.load(scope) { apiClient()?.getPanelQuota() } }
    val loadIdeas = { ideas.load(scope) { apiClient()?.getPanelIdeas() } }
    val loadTags = { tags.load(scope) { apiClient()?.getPanelTags() } }
    val tabs = listOf(
        R.string.tab_info_quota to loadQuota,
        R.string.tab_info_ideas to loadIdeas,
        R.string.tab_info_tags to loadTags,
    )

    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = selected) {
            tabs.forEachIndexed { index, (label, load) ->
                Tab(
                    selected = selected == index,
                    onClick = {
                        selected = index
                        load()
                    },
                    text = { Text(stringResource(label)) },
                )
            }
        }

        key(selected) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (selected) {
                    0 -> panelContent(quota, loadQuota) { value ->
                        item {
                            if (value.hasQuotaData()) {
                                QuotaDetails(value)
                            } else {
                                Text(stringResource(R.string.tab_info_quota_empty))
                            }
                        }
                    }
                    1 -> panelContent(ideas, loadIdeas) { rows ->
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
                    2 -> panelContent(tags, loadTags) { rows ->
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
        }
    }
}

private class PanelTabState<T> {
    var loading by mutableStateOf(false)
        private set
    var unavailable by mutableStateOf(false)
        private set
    var result by mutableStateOf<Result<T>?>(null)
        private set

    fun load(scope: CoroutineScope, fetch: suspend () -> Result<T>?) {
        if (loading || result?.isSuccess == true) return
        loading = true
        unavailable = false
        result = null
        scope.launch {
            try {
                result = fetch()
                unavailable = result == null
            } finally {
                loading = false
            }
        }
    }
}

private fun <T : Any> LazyListScope.panelContent(
    state: PanelTabState<T>,
    load: () -> Unit,
    content: LazyListScope.(T) -> Unit,
) {
    val result = state.result?.getOrNull()
    if (result != null) {
        content(result)
    } else if (state.loading) {
        item { Text(stringResource(R.string.tab_info_loading)) }
    } else {
        item {
            val error = when {
                state.unavailable -> R.string.tab_info_no_connection
                state.result?.isFailure == true -> R.string.tab_info_error
                else -> null
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                Button(onClick = load) {
                    Text(stringResource(if (error == null) R.string.tab_info_load else R.string.tab_info_retry))
                }
            }
        }
    }
}

private fun PanelQuota.hasQuotaData(): Boolean =
    ocg.rolling != null || ocg.weekly != null || ocg.monthly != null ||
        codex.fiveHours != null || codex.weekly != null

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
            // cannot be parsed; render it as unknown when other quota data is available.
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

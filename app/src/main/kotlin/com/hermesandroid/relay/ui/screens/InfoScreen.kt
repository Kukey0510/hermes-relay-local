package com.hermesandroid.relay.ui.screens

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hermesandroid.relay.R
import com.hermesandroid.relay.network.upstream.HermesApiClient
import com.hermesandroid.relay.network.upstream.PanelIdea
import com.hermesandroid.relay.network.upstream.PanelIdeaDetail
import com.hermesandroid.relay.network.upstream.PanelQuota
import com.hermesandroid.relay.network.upstream.PanelQuotaWindow
import com.hermesandroid.relay.network.upstream.SessionTag
import com.hermesandroid.relay.network.upstream.TagSession
import com.hermesandroid.relay.network.upstream.groupPanelIdeasByStatus
import com.hermesandroid.relay.ui.components.MarkdownContent
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun InfoScreen(apiClient: () -> HermesApiClient?) {
    val scope = rememberCoroutineScope()
    val quota = remember { PanelTabState<PanelQuota>() }
    val ideas = remember { PanelTabState<List<PanelIdea>>() }
    val tags = remember { PanelTabState<List<SessionTag>>() }
    val expandedTags = remember { mutableStateMapOf<String, Boolean>() }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var openIdea by remember { mutableStateOf<PanelIdea?>(null) }

    val tabs = listOf(R.string.tab_info_quota, R.string.tab_info_ideas, R.string.tab_info_tags)

    Row(Modifier.fillMaxSize()) {
        key(selected) {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (selected) {
                    0 -> panelContent(quota, loading) { value ->
                        item {
                            if (value.hasQuotaData()) {
                                QuotaDetails(value)
                            } else {
                                Text(stringResource(R.string.tab_info_quota_empty))
                            }
                        }
                    }
                    1 -> panelContent(ideas, loading) { rows ->
                        if (rows.isEmpty()) item { Text(stringResource(R.string.tab_info_ideas_empty)) }
                        for ((status, group) in groupPanelIdeasByStatus(rows)) {
                            item {
                                Text(
                                    stringResource(R.string.tab_info_idea_group, status, group.size),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                            items(group) { idea ->
                                key(idea.id) { IdeaRow(idea) { openIdea = idea } }
                            }
                        }
                    }
                    2 -> panelContent(tags, loading) { rows ->
                        if (rows.isEmpty()) item { Text(stringResource(R.string.tab_info_tags_empty)) }
                        for (tag in rows) {
                            val expanded = expandedTags[tag.name] == true
                            item { TagHeader(tag, expanded) { expandedTags[tag.name] = !expanded } }
                            if (expanded) {
                                tag.note?.takeIf { it.isNotBlank() }?.let { note ->
                                    item { Text(note, style = MaterialTheme.typography.bodyMedium) }
                                }
                                items(tag.sessions) { session -> TagSessionRow(session) }
                            }
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier.width(112.dp).fillMaxHeight()
                .padding(end = 8.dp, top = 12.dp, bottom = 12.dp)
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(4.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tabs.forEachIndexed { index, label ->
                    InfoTab(label, selected == index) { selected = index }
                }
            }
            IconButton(
                modifier = Modifier.align(Alignment.End),
                enabled = !loading,
                onClick = {
                    if (!loading) {
                        loading = true
                        scope.launch {
                            try {
                                val client = apiClient()
                                coroutineScope {
                                    launch { quota.load { client?.getPanelQuota() } }
                                    launch { ideas.load { client?.getPanelIdeas() } }
                                    launch { tags.load { client?.getSessionTags() } }
                                }
                            } finally {
                                loading = false
                            }
                        }
                    }
                },
            ) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = stringResource(
                        if (loading) R.string.tab_info_loading else R.string.tab_info_refresh,
                    ),
                )
            }
        }
    }

    openIdea?.let { idea ->
        key(idea.id) {
            IdeaDetailDialog(idea, apiClient) { openIdea = null }
        }
    }
}

@Composable
private fun InfoTab(label: Int, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(if (selected) colors.primaryContainer else colors.surfaceContainerHigh)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(label),
            color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun IdeaRow(idea: PanelIdea, onClick: () -> Unit) {
    val status = idea.status.trim()
    val title = idea.title.trim()
    val summary = if (status.isNotEmpty() && title.substringBefore('·').trimEnd() == status) {
        title.substringAfter('·', "").trimStart()
    } else {
        title
    }
    val artifactNames = remember(idea.artifacts) {
        idea.artifacts.mapNotNull { path ->
            path.substringAfterLast('/').substringAfterLast('\\').takeIf { it.isNotBlank() }
        }.joinToString(" · ")
    }

    ListItem(
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        headlineContent = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (status.isNotEmpty()) PanelBadge(status, Modifier.widthIn(max = 80.dp))
                Text(summary.ifBlank { idea.id.content }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        supportingContent = if (artifactNames.isNotEmpty()) {
            {
                Text(
                    artifactNames,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        } else {
            null
        },
    )
}

@Composable
private fun PanelBadge(label: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private class PanelTabState<T : Any> {
    var value by mutableStateOf<T?>(null)
        private set
    var error by mutableStateOf<Int?>(null)
        private set

    suspend fun load(fetch: suspend () -> Result<T>?) {
        error = null
        val result = fetch()
        if (result == null) {
            error = R.string.tab_info_no_connection
        } else {
            result.fold(
                onSuccess = { value = it },
                onFailure = { error = R.string.tab_info_error },
            )
        }
    }
}

private fun <T : Any> LazyListScope.panelContent(
    state: PanelTabState<T>,
    loading: Boolean,
    content: LazyListScope.(T) -> Unit,
) {
    val error = state.error
    if (error != null) item { Text(stringResource(error), color = MaterialTheme.colorScheme.error) }
    val value = state.value
    if (value != null) {
        content(value)
    } else if (error == null) {
        item {
            Text(stringResource(if (loading) R.string.tab_info_loading else R.string.tab_info_load_hint))
        }
    }
}

@Composable
private fun TagHeader(tag: SessionTag, expanded: Boolean, onToggle: () -> Unit) {
    val count = stringResource(R.string.tab_info_tag_count, tag.sessions.size)
    val summary = remember(tag.note) {
        tag.note?.trim()?.takeIf { it.isNotEmpty() }?.replace(Regex("\\s+"), " ")
    }
    ListItem(
        modifier = Modifier.clickable(
            onClickLabel = stringResource(if (expanded) R.string.stats_collapse else R.string.stats_expand),
            role = Role.Button,
            onClick = onToggle,
        ),
        headlineContent = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tag.name,
                    modifier = Modifier.weight(1f, fill = false),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PanelBadge(count)
            }
        },
        supportingContent = if (summary != null) {
            { Text(summary, fontWeight = FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        } else {
            null
        },
        trailingContent = {
            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
        },
    )
}

@Composable
private fun TagSessionRow(session: TagSession) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copyLabel = stringResource(R.string.chat_copy_session_id)
    val copiedMessage = stringResource(R.string.tab_info_session_copied)
    ListItem(
        headlineContent = { Text(session.title ?: session.sessionId) },
        trailingContent = {
            IconButton(onClick = {
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(copyLabel, session.sessionId)))
                    Toast.makeText(context, copiedMessage, Toast.LENGTH_SHORT).show()
                }
            }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = copyLabel)
            }
        },
    )
}

@Composable
private fun IdeaDetailDialog(
    idea: PanelIdea,
    apiClient: () -> HermesApiClient?,
    onDismiss: () -> Unit,
) {
    val state = remember { PanelTabState<PanelIdeaDetail>() }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) { state.load { apiClient()?.getPanelIdeaDetail(idea.id.content) } }

    val detail = state.value
    val error = state.error
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(12.dp).widthIn(max = 840.dp).fillMaxWidth().fillMaxHeight(0.9f),
            shape = MaterialTheme.shapes.large,
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        detail?.title ?: idea.title,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.common_close))
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when {
                        detail != null -> {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(stringResource(R.string.tab_info_idea_details, detail.id, detail.status))
                                    if (detail.code.isNotBlank()) Text(detail.code)
                                    if (detail.description.isNotBlank()) Text(detail.description)
                                }
                            }
                            items(detail.artifacts) { artifact ->
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(artifact.name, style = MaterialTheme.typography.titleMedium)
                                    MarkdownContent(
                                        content = artifact.content,
                                        textColor = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.fillMaxWidth(),
                                        truncateLongContent = false,
                                    )
                                }
                            }
                        }
                        error != null -> item {
                            Column {
                                Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.tab_info_retry)) }
                            }
                        }
                        else -> item { Text(stringResource(R.string.tab_info_loading)) }
                    }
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
            ) + (window.nextReset?.let { " " + stringResource(R.string.tab_info_quota_next_reset, it) } ?: "")
        },
    )
}

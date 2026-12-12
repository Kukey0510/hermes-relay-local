package com.hermesandroid.relay.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermesandroid.relay.R
import com.hermesandroid.relay.network.upstream.HermesApiClient
import com.hermesandroid.relay.network.upstream.ProjectMemo
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ProjectsScreen(apiClient: () -> HermesApiClient?) {
    var result by remember { mutableStateOf<Result<List<ProjectMemo>>?>(null) }
    var request by remember { mutableStateOf(0) }
    var todosExpanded by rememberSaveable { mutableStateOf(true) }
    var notesExpanded by rememberSaveable { mutableStateOf(true) }
    var expandedMemos by remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(request) {
        result = apiClient()?.getProjectMemos()
            ?: Result.failure(IllegalStateException("No active connection"))
    }

    val memos = result?.getOrNull().orEmpty()
    val todos = remember(memos) {
        memos.filter { it.type == "todo" }.sortedWith(compareBy(nullsLast()) { it.dueAt })
    }
    val notes = remember(memos) {
        memos.filter { it.type == "note" }.sortedWith(compareBy(nullsLast(reverseOrder())) { it.updatedAt })
    }
    val refresh: () -> Unit = {
        result = null
        request++
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.tab_projects_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
            )
            IconButton(onClick = refresh, enabled = result != null) {
                Icon(Icons.Filled.Refresh, stringResource(R.string.tab_projects_refresh))
            }
        }

        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MemoGroupChip(R.string.tab_projects_todos, todosExpanded) { todosExpanded = !todosExpanded }
            MemoGroupChip(R.string.tab_projects_notes, notesExpanded) { notesExpanded = !notesExpanded }
        }

        LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
            when {
                result == null -> item {
                    Text(stringResource(R.string.tab_projects_loading), Modifier.padding(16.dp))
                }
                result?.isFailure == true -> item {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.tab_projects_error))
                        Button(onClick = refresh) { Text(stringResource(R.string.tab_projects_retry)) }
                    }
                }
                todos.isEmpty() && notes.isEmpty() -> item {
                    Text(stringResource(R.string.tab_projects_empty), Modifier.padding(16.dp))
                }
            }

            if (todosExpanded) {
                memoItems(todos, expandedMemos) { expandedMemos = it }
            }
            if (todosExpanded && notesExpanded && todos.isNotEmpty() && notes.isNotEmpty()) {
                item { HorizontalDivider(Modifier.padding(horizontal = 16.dp)) }
            }
            if (notesExpanded) {
                memoItems(notes, expandedMemos) { expandedMemos = it }
            }
        }
    }
}

@Composable
private fun MemoGroupChip(@StringRes label: Int, expanded: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = expanded,
        onClick = onClick,
        label = { Text(stringResource(label)) },
        trailingIcon = {
            Icon(
                if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = null,
            )
        },
    )
}

private fun LazyListScope.memoItems(
    memos: List<ProjectMemo>,
    expandedMemos: Set<String>,
    onExpandedMemosChange: (Set<String>) -> Unit,
) {
    items(memos, key = { it.id }) { memo ->
        val expanded = memo.id in expandedMemos
        ProjectMemoRow(memo, expanded) {
            onExpandedMemosChange(if (expanded) expandedMemos - memo.id else expandedMemos + memo.id)
        }
    }
}

@Composable
private fun ProjectMemoRow(memo: ProjectMemo, expanded: Boolean, onClick: () -> Unit) {
    val isTodo = memo.type == "todo"
    val completed = isTodo && memo.done
    val summary = when {
        completed -> stringResource(R.string.tab_projects_completed)
        isTodo -> memo.dueAt?.let {
            dueDateFormatter.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
        } ?: stringResource(R.string.tab_projects_no_due_date)
        else -> memo.body.lineSequence().first()
    }

    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        ListItem(
            headlineContent = {
                Text(memo.title, textDecoration = if (completed) TextDecoration.LineThrough else null)
            },
            supportingContent = {
                Text(summary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            trailingContent = {
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = stringResource(
                        if (expanded) R.string.tab_projects_collapse_body else R.string.tab_projects_expand_body,
                    ),
                )
            },
        )
        if (expanded) {
            Text(
                memo.body.ifEmpty { stringResource(R.string.tab_projects_no_body) },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private val dueDateFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

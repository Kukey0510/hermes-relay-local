package com.hermesandroid.relay.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hermesandroid.relay.R
import com.hermesandroid.relay.network.upstream.HermesApiClient
import com.hermesandroid.relay.network.upstream.ProjectMemo
import com.hermesandroid.relay.notifications.ProjectReminders
import com.hermesandroid.relay.notifications.projectRemindersFor
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ProjectsScreen(connectionId: String?, apiClient: () -> HermesApiClient?) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    var pendingDelete by remember { mutableStateOf<ProjectMemo?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deleteFailed by remember { mutableStateOf(false) }
    var notificationsAllowed by remember {
        mutableStateOf(ProjectReminders.hasNotificationPermission(context))
    }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> notificationsAllowed = granted }
    var result by remember { mutableStateOf<Result<List<ProjectMemo>>?>(null) }
    var request by remember { mutableStateOf(0) }
    var todosExpanded by rememberSaveable { mutableStateOf(true) }
    var notesExpanded by rememberSaveable { mutableStateOf(true) }
    var expandedMemos by remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(request) {
        val client = apiClient()
        result = if (connectionId != null && client != null) {
            ProjectReminders.refresh(appContext, connectionId, client)
        } else {
            Result.failure(IllegalStateException("No active connection"))
        }
    }

    val memos = result?.getOrNull().orEmpty()
    val hasReminders = remember(memos) {
        projectRemindersFor(memos, System.currentTimeMillis()).isNotEmpty()
    }
    LaunchedEffect(hasReminders) {
        notificationsAllowed = ProjectReminders.hasNotificationPermission(context)
        if (hasReminders && ProjectReminders.claimNotificationPrompt(context)) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val todos = remember(memos) {
        memos.filter { it.type == "todo" }.sortedWith(compareBy(nullsLast()) { it.dueAt })
    }
    val notes = remember(memos) {
        memos.filter { it.type == "note" }.sortedWith(compareBy(nullsLast(reverseOrder())) { it.updatedAt })
    }
    val refresh: () -> Unit = {
        result = null
        deleteFailed = false
        request++
    }

    pendingDelete?.let { memo ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.tab_projects_delete_confirm)) },
            text = { Text(stringResource(R.string.tab_projects_delete_message, memo.title)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    val client = apiClient()
                    if (client == null || connectionId == null) {
                        deleteFailed = true
                    } else {
                        deleting = true
                        deleteFailed = false
                        scope.launch {
                            try {
                                ProjectReminders.delete(appContext, connectionId, client, memo.id)
                                    .onSuccess {
                                        result = Result.success(memos.filterNot { it.id == memo.id })
                                        expandedMemos = expandedMemos - memo.id
                                    }
                                    .onFailure { deleteFailed = true }
                            } finally {
                                deleting = false
                            }
                        }
                    }
                }) { Text(stringResource(R.string.tab_projects_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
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
            IconButton(onClick = refresh, enabled = result != null && !deleting) {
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
            if (deleteFailed) item {
                Text(
                    stringResource(R.string.tab_projects_delete_error),
                    Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (hasReminders && !notificationsAllowed) item {
                Text(stringResource(R.string.project_reminder_permission), Modifier.padding(16.dp))
            }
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
                memoItems(todos, expandedMemos, !deleting, { pendingDelete = it }) { expandedMemos = it }
            }
            if (todosExpanded && notesExpanded && todos.isNotEmpty() && notes.isNotEmpty()) {
                item { HorizontalDivider(Modifier.padding(horizontal = 16.dp)) }
            }
            if (notesExpanded) {
                memoItems(notes, expandedMemos, !deleting, { pendingDelete = it }) { expandedMemos = it }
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
    deleteEnabled: Boolean,
    onDelete: (ProjectMemo) -> Unit,
    onExpandedMemosChange: (Set<String>) -> Unit,
) {
    items(memos, key = { it.id }) { memo ->
        val expanded = memo.id in expandedMemos
        ProjectMemoRow(memo, expanded, deleteEnabled, { onDelete(memo) }) {
            onExpandedMemosChange(if (expanded) expandedMemos - memo.id else expandedMemos + memo.id)
        }
    }
}

@Composable
private fun ProjectMemoRow(
    memo: ProjectMemo,
    expanded: Boolean,
    deleteEnabled: Boolean,
    onDelete: () -> Unit,
    onClick: () -> Unit,
) {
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = stringResource(
                            if (expanded) R.string.tab_projects_collapse_body else R.string.tab_projects_expand_body,
                        ),
                    )
                    IconButton(onClick = onDelete, enabled = deleteEnabled) {
                        Icon(Icons.Filled.DeleteOutline, stringResource(R.string.tab_projects_delete))
                    }
                }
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

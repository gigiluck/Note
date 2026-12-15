package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.ActionItem
import com.example.data.model.TaskPriority
import com.example.data.model.UiState
import com.example.ui.components.ActionItemCard
import com.example.ui.components.TaskEditorDialog

private enum class TaskFilter(val label: String) {
    PENDING("Belum Selesai"),
    COMPLETED("Selesai"),
    ALL("Semua"),
}

@Composable
fun TasksHubScreen(
    tasksState: UiState<List<ActionItem>>,
    onToggleTask: (ActionItem) -> Unit,
    onAddTask: (title: String, assignee: String, dueDate: String, priority: TaskPriority) -> Unit,
    onUpdateTask: (itemId: String, title: String, assignee: String, dueDate: String, priority: TaskPriority) -> Unit,
    onDeleteTask: (String) -> Unit,
    onOpenMeeting: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedFilter by remember { mutableStateOf(TaskFilter.PENDING) }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<ActionItem?>(null) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                Text(
                    text = "Daftar Tugas",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Semua tindak lanjut dari rapat maupun tugas mandiri",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TaskFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter.label) },
                        modifier = Modifier.testTag("tasks_filter_${filter.name.lowercase()}"),
                    )
                }
            }

            when (tasksState) {
                UiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                is UiState.Error -> {
                    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Text(
                                text = tasksState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }

                is UiState.Success -> {
                    val items = tasksState.data
                    val filtered = remember(items, selectedFilter) {
                        when (selectedFilter) {
                            TaskFilter.PENDING -> items.filter { !it.completed }
                            TaskFilter.COMPLETED -> items.filter { it.completed }
                            TaskFilter.ALL -> items
                        }
                    }

                    if (filtered.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Checklist,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                                modifier = Modifier.size(60.dp),
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = stringResource(R.string.empty_tasks_title),
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.empty_tasks_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(
                                start = 20.dp,
                                end = 20.dp,
                                top = 8.dp,
                                bottom = 104.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(filtered, key = { it.id }) { item ->
                                ActionItemCard(
                                    item = item,
                                    showMeetingTitle = true,
                                    onToggleCompleted = { onToggleTask(item) },
                                    onEdit = { editingTask = item },
                                    onDelete = { onDeleteTask(item.id) },
                                    onOpenMeeting = {
                                        if (item.meetingId.isNotBlank()) {
                                            onOpenMeeting(item.meetingId)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { showAddDialog = true },
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text("Tambah Tugas") },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 20.dp)
                .testTag("fab_add_task"),
        )
    }

    if (showAddDialog) {
        TaskEditorDialog(
            dialogTitle = "Tambah Tugas Baru",
            onDismiss = { showAddDialog = false },
            onConfirm = { title, assignee, dueDate, priority ->
                onAddTask(title, assignee, dueDate, priority)
                showAddDialog = false
            },
        )
    }

    editingTask?.let { target ->
        TaskEditorDialog(
            dialogTitle = "Ubah Tugas",
            initialTitle = target.title,
            initialAssignee = target.assignee,
            initialDueDate = target.dueDateHint,
            initialPriority = target.parsedPriority,
            onDismiss = { editingTask = null },
            onConfirm = { title, assignee, dueDate, priority ->
                onUpdateTask(target.id, title, assignee, dueDate, priority)
                editingTask = null
            },
        )
    }
}

package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.ActionItem
import com.example.data.model.Meeting
import com.example.data.model.UiState
import com.example.ui.components.ActionItemCard
import com.example.ui.components.ExportWordBottomSheet
import com.example.ui.components.TaskEditorDialog
import com.example.ui.components.formatDurationLabel
import com.example.ui.components.formatMeetingDateLabel
import com.example.ui.theme.TranscriptMonoStyle
import com.example.ui.viewmodel.AudioPlaybackState
import com.example.ui.viewmodel.MeetingDetailViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MeetingDetailScreen(
    viewModel: MeetingDetailViewModel,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    val meetingState by viewModel.meetingState.collectAsStateWithLifecycle()
    val tasksState by viewModel.tasksState.collectAsStateWithLifecycle()
    val isRegeneratingAi by viewModel.isRegeneratingAi.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val meeting = (meetingState as? UiState.Success)?.data
    val tasks = (tasksState as? UiState.Success)?.data.orEmpty()

    LaunchedEffect(meeting?.localAudioFileName) {
        viewModel.prepareAudioIfAvailable(context, meeting?.localAudioFileName)
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var showExportSheet by remember { mutableStateOf(false) }
    var showEditMeetingDialog by remember { mutableStateOf(false) }
    var showAddTaskDialog by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<ActionItem?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = meeting?.title ?: "Detail Rapat",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("detail_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                    }
                },
                actions = {
                    if (meeting != null) {
                        IconButton(
                            onClick = { viewModel.toggleStar(meeting) },
                            modifier = Modifier.testTag("detail_star_button"),
                        ) {
                            Icon(
                                imageVector = if (meeting.starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = if (meeting.starred) "Hapus favorit" else "Tandai favorit",
                                tint = if (meeting.starred) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = { showEditMeetingDialog = true },
                            modifier = Modifier.testTag("detail_edit_button"),
                        ) {
                            Icon(Icons.Filled.Edit, contentDescription = "Edit rapat")
                        }
                        IconButton(
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.testTag("detail_delete_button"),
                        ) {
                            Icon(
                                Icons.Filled.DeleteOutline,
                                contentDescription = "Hapus rapat",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            if (meeting != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { viewModel.regenerateSummaryWithAi(meeting, tasks) },
                            enabled = !isRegeneratingAi && meeting.transcript.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.height(50.dp).testTag("detail_regenerate_ai_button"),
                        ) {
                            if (isRegeneratingAi) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Analisis AI")
                        }

                        Button(
                            onClick = { showExportSheet = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .testTag("detail_export_word_button"),
                        ) {
                            Icon(Icons.Filled.Description, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.export_word))
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            when (meetingState) {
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
                                text = (meetingState as UiState.Error).message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }

                is UiState.Success -> {
                    if (meeting == null) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Catatan rapat tidak ditemukan.")
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 720.dp)
                                .fillMaxSize(),
                        ) {
                            // Header Metadata + Audio Player
                            Column(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = formatMeetingDateLabel(meeting.createdAt),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Text(
                                            text = "Durasi ${formatDurationLabel(meeting.durationSeconds)}",
                                            style = TranscriptMonoStyle,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }

                                if (playbackState.isAvailable) {
                                    AudioPlayerBar(
                                        state = playbackState,
                                        onTogglePlay = { viewModel.toggleAudioPlayback() },
                                        onSeek = { viewModel.seekAudio(it) },
                                    )
                                }
                            }

                            TabRow(
                                selectedTabIndex = selectedTab,
                                containerColor = MaterialTheme.colorScheme.background,
                            ) {
                                Tab(
                                    selected = selectedTab == 0,
                                    onClick = { selectedTab = 0 },
                                    text = { Text(stringResource(R.string.tab_summary)) },
                                    modifier = Modifier.testTag("detail_tab_summary"),
                                )
                                Tab(
                                    selected = selectedTab == 1,
                                    onClick = { selectedTab = 1 },
                                    text = { Text("Tugas (${tasks.size})") },
                                    modifier = Modifier.testTag("detail_tab_tasks"),
                                )
                                Tab(
                                    selected = selectedTab == 2,
                                    onClick = { selectedTab = 2 },
                                    text = { Text(stringResource(R.string.tab_transcript)) },
                                    modifier = Modifier.testTag("detail_tab_transcript"),
                                )
                            }

                            when (selectedTab) {
                                0 -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(horizontal = 20.dp, vertical = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        if (meeting.topics.isNotEmpty()) {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                meeting.topics.forEach { topic ->
                                                    Surface(
                                                        color = MaterialTheme.colorScheme.primaryContainer,
                                                        shape = RoundedCornerShape(10.dp),
                                                    ) {
                                                        Text(
                                                            text = topic,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        Card(
                                            shape = RoundedCornerShape(18.dp),
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Column(modifier = Modifier.padding(16.dp)) {
                                                Text(
                                                    text = "Ringkasan Eksekutif",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                                Spacer(modifier = Modifier.height(8.dp))
                                                Text(
                                                    text = meeting.summary.ifBlank { "Belum ada ringkasan." },
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        }
                                    }
                                }

                                1 -> {
                                    LazyColumn(
                                        contentPadding = PaddingValues(
                                            horizontal = 20.dp,
                                            vertical = 14.dp,
                                        ),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        item(key = "add_task_btn") {
                                            OutlinedButton(
                                                onClick = { showAddTaskDialog = true },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("detail_add_task_button"),
                                            ) {
                                                Icon(Icons.Filled.Add, contentDescription = null)
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Tambah Tugas ke Rapat Ini")
                                            }
                                        }
                                        if (tasks.isEmpty()) {
                                            item(key = "empty_tasks") {
                                                Surface(
                                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                                    shape = RoundedCornerShape(14.dp),
                                                    modifier = Modifier.fillMaxWidth(),
                                                ) {
                                                    Text(
                                                        text = "Belum ada daftar tugas untuk rapat ini.",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(16.dp),
                                                    )
                                                }
                                            }
                                        } else {
                                            items(tasks, key = { it.id }) { item ->
                                                ActionItemCard(
                                                    item = item,
                                                    showMeetingTitle = false,
                                                    onToggleCompleted = { viewModel.toggleTaskCompleted(item) },
                                                    onEdit = { editingTask = item },
                                                    onDelete = { viewModel.deleteTask(item.id) },
                                                )
                                            }
                                        }
                                    }
                                }

                                else -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(horizontal = 20.dp, vertical = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End,
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    clipboard.setText(AnnotatedString(meeting.transcript))
                                                    Toast.makeText(context, "Transkrip disalin.", Toast.LENGTH_SHORT).show()
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.testTag("detail_copy_transcript_button"),
                                            ) {
                                                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Salin Transkrip")
                                            }
                                        }

                                        Card(
                                            shape = RoundedCornerShape(18.dp),
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                text = meeting.transcript.ifBlank { "Transkrip belum tersedia." },
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showExportSheet && meeting != null) {
        ExportWordBottomSheet(
            meeting = meeting,
            actionItems = tasks,
            onDismiss = { showExportSheet = false },
        )
    }

    if (showEditMeetingDialog && meeting != null) {
        EditMeetingDialog(
            meeting = meeting,
            onDismiss = { showEditMeetingDialog = false },
            onSave = { title, summary, transcript ->
                viewModel.updateMeetingDetails(
                    title = title,
                    summary = summary,
                    transcript = transcript,
                    topics = meeting.topics,
                )
                showEditMeetingDialog = false
            },
        )
    }

    if (showAddTaskDialog && meeting != null) {
        TaskEditorDialog(
            dialogTitle = "Tambah Tugas",
            onDismiss = { showAddTaskDialog = false },
            onConfirm = { title, assignee, dueDate, priority ->
                viewModel.addTask(meeting.title, title, assignee, dueDate, priority)
                showAddTaskDialog = false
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
                viewModel.updateTask(target.id, title, assignee, dueDate, priority)
                editingTask = null
            },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Hapus Catatan Rapat?") },
            text = { Text("Catatan rapat beserta seluruh daftar tugas terkait akan dihapus permanen.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        viewModel.deleteMeeting(onNavigateBack)
                    },
                ) {
                    Text("Hapus")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Batal")
                }
            },
        )
    }
}

@Composable
private fun AudioPlayerBar(
    state: AudioPlaybackState,
    onTogglePlay: () -> Unit,
    onSeek: (Int) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier.testTag("detail_audio_play_button"),
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (state.isPlaying) "Jeda rekaman" else "Putar rekaman",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }

            Slider(
                value = state.currentMs.toFloat(),
                onValueChange = { onSeek(it.toInt()) },
                valueRange = 0f..state.totalMs.coerceAtLeast(1).toFloat(),
                modifier = Modifier.weight(1f),
            )

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = "${formatDurationLabel((state.currentMs / 1000).toLong())} / ${formatDurationLabel((state.totalMs / 1000).toLong())}",
                style = TranscriptMonoStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EditMeetingDialog(
    meeting: Meeting,
    onDismiss: () -> Unit,
    onSave: (title: String, summary: String, transcript: String) -> Unit,
) {
    var title by remember { mutableStateOf(meeting.title) }
    var summary by remember { mutableStateOf(meeting.summary) }
    var transcript by remember { mutableStateOf(meeting.transcript) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Catatan Rapat", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(150) },
                    label = { Text("Judul Rapat") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("edit_meeting_title_input"),
                )
                OutlinedTextField(
                    value = summary,
                    onValueChange = { summary = it.take(20000) },
                    label = { Text("Ringkasan") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().testTag("edit_meeting_summary_input"),
                )
                OutlinedTextField(
                    value = transcript,
                    onValueChange = { transcript = it.take(100000) },
                    label = { Text("Transkrip") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth().testTag("edit_meeting_transcript_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, summary, transcript) },
                enabled = title.trim().isNotEmpty(),
                modifier = Modifier.testTag("edit_meeting_save_button"),
            ) {
                Text("Simpan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        },
    )
}

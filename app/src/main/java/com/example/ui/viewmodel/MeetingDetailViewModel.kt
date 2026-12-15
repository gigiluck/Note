package com.example.ui.viewmodel

import android.content.Context
import android.media.MediaPlayer
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.MeetingAiService
import com.example.audio.MeetingAudioRecorder
import com.example.data.model.ActionItem
import com.example.data.model.Meeting
import com.example.data.model.TaskPriority
import com.example.data.model.UiState
import com.example.data.repository.MeetingRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AudioPlaybackState(
    val isAvailable: Boolean = false,
    val isPlaying: Boolean = false,
    val currentMs: Int = 0,
    val totalMs: Int = 0,
)

class MeetingDetailViewModel(
    private val repository: MeetingRepository,
    private val aiService: MeetingAiService,
    private val currentUserId: String,
    private val meetingId: String,
) : ViewModel() {

    val meetingState: StateFlow<UiState<Meeting?>> = repository.observeMeeting(currentUserId, meetingId)
        .map<Meeting?, UiState<Meeting?>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing meeting detail", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Gagal memuat detail rapat."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading,
        )

    val tasksState: StateFlow<UiState<List<ActionItem>>> = repository.observeMeetingActionItems(currentUserId, meetingId)
        .map<List<ActionItem>, UiState<List<ActionItem>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing meeting action items", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Gagal memuat daftar tugas rapat."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading,
        )

    private val _isRegeneratingAi = MutableStateFlow(false)
    val isRegeneratingAi: StateFlow<Boolean> = _isRegeneratingAi.asStateFlow()

    private val _playbackState = MutableStateFlow(AudioPlaybackState())
    val playbackState: StateFlow<AudioPlaybackState> = _playbackState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null
    private var loadedFileName: String? = null

    fun prepareAudioIfAvailable(context: Context, fileName: String?) {
        if (fileName.isNullOrBlank()) {
            _playbackState.value = AudioPlaybackState(isAvailable = false)
            return
        }
        if (loadedFileName == fileName && mediaPlayer != null) return

        val file = MeetingAudioRecorder.resolveAudioFile(context, fileName)
        if (file == null) {
            _playbackState.value = AudioPlaybackState(isAvailable = false)
            return
        }
        releasePlayer()
        try {
            val player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                setOnCompletionListener {
                    progressJob?.cancel()
                    _playbackState.value = _playbackState.value.copy(
                        isPlaying = false,
                        currentMs = 0,
                    )
                }
            }
            mediaPlayer = player
            loadedFileName = fileName
            _playbackState.value = AudioPlaybackState(
                isAvailable = true,
                isPlaying = false,
                currentMs = 0,
                totalMs = player.duration.coerceAtLeast(1),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to prepare audio player", e)
            _playbackState.value = AudioPlaybackState(isAvailable = false)
        }
    }

    fun toggleAudioPlayback() {
        val player = mediaPlayer ?: return
        if (player.isPlaying) {
            player.pause()
            progressJob?.cancel()
            _playbackState.value = _playbackState.value.copy(
                isPlaying = false,
                currentMs = player.currentPosition,
            )
        } else {
            player.start()
            _playbackState.value = _playbackState.value.copy(isPlaying = true)
            progressJob?.cancel()
            progressJob = viewModelScope.launch {
                while (mediaPlayer?.isPlaying == true) {
                    _playbackState.value = _playbackState.value.copy(
                        currentMs = mediaPlayer?.currentPosition ?: 0,
                    )
                    delay(200L)
                }
            }
        }
    }

    fun seekAudio(positionMs: Int) {
        val player = mediaPlayer ?: return
        val clamped = positionMs.coerceIn(0, _playbackState.value.totalMs)
        player.seekTo(clamped)
        _playbackState.value = _playbackState.value.copy(currentMs = clamped)
    }

    fun toggleStar(meeting: Meeting) {
        viewModelScope.launch {
            repository.toggleMeetingStar(currentUserId, meeting.id, !meeting.starred)
                .onFailure { _events.tryEmit("Gagal memperbarui favorit.") }
        }
    }

    fun updateMeetingDetails(
        title: String,
        summary: String,
        transcript: String,
        topics: List<String>,
    ) {
        viewModelScope.launch {
            repository.updateMeetingContent(
                userId = currentUserId,
                meetingId = meetingId,
                title = title,
                transcript = transcript,
                summary = summary,
                topics = topics,
            ).onSuccess {
                _events.tryEmit("Perubahan rapat disimpan.")
            }.onFailure { err ->
                _events.tryEmit(err.localizedMessage ?: "Gagal menyimpan perubahan.")
            }
        }
    }

    fun regenerateSummaryWithAi(meeting: Meeting, existingTasks: List<ActionItem>) {
        if (meeting.transcript.isBlank()) {
            _events.tryEmit("Transkrip masih kosong untuk dianalisis.")
            return
        }
        viewModelScope.launch {
            _isRegeneratingAi.value = true
            try {
                val result = aiService.regenerateSummaryFromTranscript(
                    currentTitle = meeting.title,
                    transcript = meeting.transcript,
                )
                val newTitle = if (meeting.title.startsWith("Rapat ") && result.suggestedTitle.isNotBlank()) {
                    result.suggestedTitle
                } else {
                    meeting.title
                }
                val newSummary = result.liveSummary.ifBlank { meeting.summary }
                val newTopics = (meeting.topics + result.topics).distinct().take(15)

                repository.updateMeetingContent(
                    userId = currentUserId,
                    meetingId = meeting.id,
                    title = newTitle,
                    transcript = meeting.transcript,
                    summary = newSummary,
                    topics = newTopics,
                )

                val existingTitles = existingTasks.map { it.title.lowercase().trim() }.toSet()
                result.actionItems.forEach { aiTask ->
                    if (aiTask.title.lowercase().trim() !in existingTitles) {
                        repository.addActionItem(
                            userId = currentUserId,
                            meetingId = meeting.id,
                            meetingTitle = newTitle,
                            title = aiTask.title,
                            assignee = aiTask.assignee,
                            dueDateHint = aiTask.dueDateHint,
                            priority = aiTask.priority,
                        )
                    }
                }
                _events.tryEmit("Ringkasan & daftar tugas berhasil diperbarui dengan AI.")
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI summary regeneration timed out", e)
                _events.tryEmit("Waktu analisis AI habis. Silakan coba lagi.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI summary regeneration failed", e)
                _events.tryEmit(e.localizedMessage ?: "Gagal memperbarui ringkasan dengan AI.")
            } finally {
                _isRegeneratingAi.value = false
            }
        }
    }

    fun toggleTaskCompleted(item: ActionItem) {
        viewModelScope.launch {
            repository.toggleActionItemCompleted(currentUserId, item.id, !item.completed)
                .onFailure { _events.tryEmit("Gagal memperbarui status tugas.") }
        }
    }

    fun addTask(
        meetingTitle: String,
        title: String,
        assignee: String,
        dueDateHint: String,
        priority: TaskPriority,
    ) {
        viewModelScope.launch {
            repository.addActionItem(
                userId = currentUserId,
                meetingId = meetingId,
                meetingTitle = meetingTitle,
                title = title,
                assignee = assignee,
                dueDateHint = dueDateHint,
                priority = priority,
            ).onSuccess {
                _events.tryEmit("Tugas ditambahkan.")
            }.onFailure { err ->
                _events.tryEmit(err.localizedMessage ?: "Gagal menambahkan tugas.")
            }
        }
    }

    fun updateTask(
        itemId: String,
        title: String,
        assignee: String,
        dueDateHint: String,
        priority: TaskPriority,
    ) {
        viewModelScope.launch {
            repository.updateActionItem(
                userId = currentUserId,
                itemId = itemId,
                title = title,
                assignee = assignee,
                dueDateHint = dueDateHint,
                priority = priority,
            ).onSuccess {
                _events.tryEmit("Tugas diperbarui.")
            }.onFailure { err ->
                _events.tryEmit(err.localizedMessage ?: "Gagal memperbarui tugas.")
            }
        }
    }

    fun deleteTask(itemId: String) {
        viewModelScope.launch {
            repository.deleteActionItem(currentUserId, itemId)
                .onSuccess { _events.tryEmit("Tugas dihapus.") }
                .onFailure { _events.tryEmit("Gagal menghapus tugas.") }
        }
    }

    fun deleteMeeting(onDeleted: () -> Unit) {
        viewModelScope.launch {
            repository.deleteMeeting(currentUserId, meetingId)
                .onSuccess { onDeleted() }
                .onFailure { _events.tryEmit("Gagal menghapus rapat.") }
        }
    }

    private fun releasePlayer() {
        progressJob?.cancel()
        progressJob = null
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        loadedFileName = null
    }

    override fun onCleared() {
        super.onCleared()
        releasePlayer()
    }

    private companion object {
        const val TAG = "MeetingDetailVM"
        const val STOP_TIMEOUT_MS = 5000L
    }
}

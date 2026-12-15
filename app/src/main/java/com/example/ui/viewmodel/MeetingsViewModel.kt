package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.ActionItem
import com.example.data.model.Meeting
import com.example.data.model.TaskPriority
import com.example.data.model.UiState
import com.example.data.repository.MeetingRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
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

class MeetingsViewModel(
    private val repository: MeetingRepository,
    private val currentUserId: String,
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _onlyStarred = MutableStateFlow(false)
    val onlyStarred: StateFlow<Boolean> = _onlyStarred.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    val meetingsState: StateFlow<UiState<List<Meeting>>> = repository.observeMeetings(currentUserId)
        .map<List<Meeting>, UiState<List<Meeting>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing meetings", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Gagal memuat daftar rapat."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading,
        )

    val allTasksState: StateFlow<UiState<List<ActionItem>>> = repository.observeAllActionItems(currentUserId)
        .map<List<ActionItem>, UiState<List<ActionItem>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing action items", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Gagal memuat daftar tugas."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading,
        )

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setOnlyStarred(starred: Boolean) {
        _onlyStarred.value = starred
    }

    fun toggleMeetingStar(meeting: Meeting) {
        viewModelScope.launch {
            repository.toggleMeetingStar(currentUserId, meeting.id, !meeting.starred)
                .onFailure { _events.tryEmit("Gagal memperbarui favorit rapat.") }
        }
    }

    fun deleteMeeting(meetingId: String) {
        viewModelScope.launch {
            repository.deleteMeeting(currentUserId, meetingId)
                .onSuccess { _events.tryEmit("Catatan rapat dihapus.") }
                .onFailure { _events.tryEmit("Gagal menghapus catatan rapat.") }
        }
    }

    fun toggleTaskCompleted(item: ActionItem) {
        viewModelScope.launch {
            repository.toggleActionItemCompleted(currentUserId, item.id, !item.completed)
                .onFailure { _events.tryEmit("Gagal memperbarui status tugas.") }
        }
    }

    fun addStandaloneTask(
        title: String,
        assignee: String,
        dueDateHint: String,
        priority: TaskPriority,
    ) {
        viewModelScope.launch {
            repository.addActionItem(
                userId = currentUserId,
                meetingId = "",
                meetingTitle = "Tugas Mandiri",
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

    private companion object {
        const val TAG = "MeetingsVM"
        const val STOP_TIMEOUT_MS = 5000L
    }
}

package com.example.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiExtractedTask
import com.example.ai.MeetingAiService
import com.example.audio.AudioChunk
import com.example.audio.MeetingAudioRecorder
import com.example.data.model.DraftActionItem
import com.example.data.model.TaskPriority
import com.example.data.repository.MeetingRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class RecordingUiState(
    val meetingId: String = "",
    val title: String = "",
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val isAnalyzingChunk: Boolean = false,
    val isSaving: Boolean = false,
    val elapsedSeconds: Long = 0L,
    val waveformHistory: List<Float> = List(36) { 0.08f },
    val transcript: String = "",
    val liveSummary: String = "",
    val topics: List<String> = emptyList(),
    val actionItems: List<DraftActionItem> = emptyList(),
    val aiStatusMessage: String = "Siap merekam percakapan rapat",
    val errorMessage: String? = null,
    val savedMeetingId: String? = null,
)

class RecordingViewModel(
    private val repository: MeetingRepository,
    private val aiService: MeetingAiService,
    private val recorder: MeetingAudioRecorder,
    private val currentUserId: String,
) : ViewModel() {

    private val defaultTitle = "Rapat ${SimpleDateFormat("dd MMM HH:mm", Locale("id", "ID")).format(Date())}"

    private val _uiState = MutableStateFlow(
        RecordingUiState(
            meetingId = generateValidMeetingId(),
            title = defaultTitle,
        )
    )
    val uiState: StateFlow<RecordingUiState> = _uiState.asStateFlow()

    private val analysisMutex = Mutex()
    private var collectorJobs: List<Job> = emptyList()
    private var hasUserEditedTitle = false

    fun updateTitle(newTitle: String) {
        hasUserEditedTitle = newTitle.isNotBlank()
        _uiState.update { it.copy(title = newTitle.take(150)) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun startRecording(): Boolean {
        if (_uiState.value.isRecording) return true
        val meetingId = _uiState.value.meetingId
        val started = recorder.start(meetingId, viewModelScope)
        if (!started) {
            _uiState.update {
                it.copy(errorMessage = "Tidak dapat mengakses mikrofon. Pastikan izin mikrofon aktif.")
            }
            return false
        }

        _uiState.update {
            it.copy(
                isRecording = true,
                isPaused = false,
                errorMessage = null,
                aiStatusMessage = "Merekam percakapan... ringkasan otomatis diperbarui setiap 12 detik.",
            )
        }

        val ampJob = viewModelScope.launch {
            recorder.amplitude.collect { level ->
                _uiState.update { state ->
                    val nextWave = (state.waveformHistory.drop(1) + level.coerceIn(0.06f, 1f))
                    state.copy(waveformHistory = nextWave)
                }
            }
        }
        val timerJob = viewModelScope.launch {
            recorder.elapsedSeconds.collect { sec ->
                _uiState.update { it.copy(elapsedSeconds = sec) }
            }
        }
        val pauseJob = viewModelScope.launch {
            recorder.isPaused.collect { paused ->
                _uiState.update { it.copy(isPaused = paused) }
            }
        }
        val chunkJob = viewModelScope.launch {
            recorder.chunks.collect { chunk ->
                analyzeAudioChunk(chunk)
            }
        }
        collectorJobs = listOf(ampJob, timerJob, pauseJob, chunkJob)
        return true
    }

    fun togglePauseResume() {
        val state = _uiState.value
        if (!state.isRecording) return
        if (state.isPaused) {
            recorder.resume()
            _uiState.update { it.copy(aiStatusMessage = "Rekaman dilanjutkan...") }
        } else {
            recorder.pause()
            _uiState.update { it.copy(aiStatusMessage = "Rekaman dijeda") }
        }
    }

    fun analyzePendingAudioNow() {
        val chunk = recorder.drainPendingChunk()
        if (chunk == null) {
            _uiState.update { it.copy(aiStatusMessage = "Belum ada segmen audio baru untuk dianalisis.") }
            return
        }
        viewModelScope.launch {
            analyzeAudioChunk(chunk)
        }
    }

    fun addManualDraftTask(
        title: String,
        assignee: String,
        dueDateHint: String,
        priority: TaskPriority,
    ) {
        val clean = title.trim()
        if (clean.isBlank()) return
        _uiState.update { state ->
            state.copy(
                actionItems = state.actionItems + DraftActionItem(
                    tempId = UUID.randomUUID().toString(),
                    title = clean.take(300),
                    assignee = assignee.trim().take(100),
                    dueDateHint = dueDateHint.trim().take(100),
                    priority = priority,
                )
            )
        }
    }

    fun removeDraftTask(tempId: String) {
        _uiState.update { state ->
            state.copy(actionItems = state.actionItems.filterNot { it.tempId == tempId })
        }
    }

    fun stopAndSaveMeeting() {
        if (_uiState.value.isSaving) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSaving = true,
                    isRecording = false,
                    errorMessage = null,
                    aiStatusMessage = "Menyelesaikan transkrip & ringkasan akhir...",
                )
            }

            collectorJobs.forEach { it.cancel() }
            collectorJobs = emptyList()

            val finalResult = recorder.stopAndFinalize()
            if (finalResult.trailingChunk != null) {
                analyzeAudioChunk(finalResult.trailingChunk)
            }

            // Wait for any in-flight chunk analysis to complete
            analysisMutex.withLock { }

            val snapshot = _uiState.value
            val finalTranscript = snapshot.transcript.ifBlank {
                "Tidak ada ucapan yang terdeteksi selama rekaman."
            }
            val finalSummary = snapshot.liveSummary.ifBlank {
                "• Rekaman berdurasi ${MeetingAiService.formatTimestamp(finalResult.totalDurationSeconds)} selesai disimpan."
            }

            repository.createMeetingWithTasks(
                userId = currentUserId,
                meetingId = snapshot.meetingId,
                title = snapshot.title.ifBlank { defaultTitle },
                transcript = finalTranscript,
                summary = finalSummary,
                topics = snapshot.topics,
                durationSeconds = finalResult.totalDurationSeconds,
                localAudioFileName = finalResult.fileName,
                tasks = snapshot.actionItems,
            ).onSuccess { savedId ->
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        savedMeetingId = savedId,
                        aiStatusMessage = "Catatan rapat berhasil disimpan.",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        errorMessage = err.localizedMessage ?: "Gagal menyimpan catatan rapat ke cloud.",
                    )
                }
            }
        }
    }

    private suspend fun analyzeAudioChunk(chunk: AudioChunk) {
        analysisMutex.withLock {
            _uiState.update {
                it.copy(
                    isAnalyzingChunk = true,
                    aiStatusMessage = "Mentranskripsi & merangkum segmen ${MeetingAiService.formatTimestamp(chunk.startSecond)}–${MeetingAiService.formatTimestamp(chunk.endSecond)}...",
                )
            }
            try {
                val snapshot = _uiState.value
                val result = aiService.processAudioChunk(
                    wavBytes = chunk.wavBytes,
                    startSecond = chunk.startSecond,
                    endSecond = chunk.endSecond,
                    existingTitle = snapshot.title,
                    existingTranscriptTail = snapshot.transcript.takeLast(1200),
                    existingSummary = snapshot.liveSummary,
                    existingTasks = snapshot.actionItems,
                )

                _uiState.update { state ->
                    val updatedTranscript = if (result.transcriptSegment.isNotBlank()) {
                        val stamp = "[${MeetingAiService.formatTimestamp(chunk.startSecond)}]"
                        if (state.transcript.isBlank()) "$stamp ${result.transcriptSegment}"
                        else "${state.transcript}\n\n$stamp ${result.transcriptSegment}"
                    } else {
                        state.transcript
                    }

                    val updatedTitle = if (!hasUserEditedTitle && result.suggestedTitle.isNotBlank()) {
                        result.suggestedTitle.take(150)
                    } else {
                        state.title
                    }

                    val updatedSummary = result.liveSummary.ifBlank { state.liveSummary }
                    val updatedTopics = (state.topics + result.topics).distinct().take(12)
                    val mergedTasks = mergeTasks(state.actionItems, result.actionItems)

                    state.copy(
                        title = updatedTitle,
                        transcript = updatedTranscript,
                        liveSummary = updatedSummary,
                        topics = updatedTopics,
                        actionItems = mergedTasks,
                        isAnalyzingChunk = false,
                        errorMessage = null,
                        aiStatusMessage = "Ringkasan real-time diperbarui (${MeetingAiService.formatTimestamp(chunk.endSecond)})",
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Audio chunk analysis timed out", e)
                _uiState.update {
                    it.copy(
                        isAnalyzingChunk = false,
                        errorMessage = "Analisis segmen audio melebihi batas waktu. Mencoba lagi di segmen berikutnya.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Audio chunk analysis failed", e)
                _uiState.update {
                    it.copy(
                        isAnalyzingChunk = false,
                        errorMessage = e.localizedMessage ?: "Gagal menganalisis audio dengan AI.",
                    )
                }
            }
        }
    }

    private fun mergeTasks(
        existing: List<DraftActionItem>,
        incoming: List<AiExtractedTask>,
    ): List<DraftActionItem> {
        val current = existing.toMutableList()
        val existingKeys = existing.map { it.title.lowercase().trim() }.toMutableSet()
        incoming.forEach { task ->
            val key = task.title.lowercase().trim()
            if (key.isNotBlank() && existingKeys.add(key)) {
                current.add(
                    DraftActionItem(
                        tempId = UUID.randomUUID().toString(),
                        title = task.title,
                        assignee = task.assignee,
                        dueDateHint = task.dueDateHint,
                        priority = task.priority,
                    )
                )
            }
        }
        return current
    }

    override fun onCleared() {
        super.onCleared()
        collectorJobs.forEach { it.cancel() }
        if (_uiState.value.isRecording) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                recorder.stopAndFinalize()
            }
        }
    }

    private companion object {
        const val TAG = "RecordingVM"
        fun generateValidMeetingId(): String =
            "meet_${UUID.randomUUID().toString().replace("-", "").take(16)}"
    }
}

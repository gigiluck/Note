package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class TaskPriority(val labelId: String) {
    HIGH("Tinggi"),
    MEDIUM("Sedang"),
    LOW("Rendah");

    companion object {
        fun fromRaw(raw: String?): TaskPriority =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MEDIUM
    }
}

@Keep
@IgnoreExtraProperties
data class Meeting(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val transcript: String = "",
    val summary: String = "",
    val topics: List<String> = emptyList(),
    val durationSeconds: Long = 0L,
    val starred: Boolean = false,
    val localAudioFileName: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ActionItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val meetingId: String = "",
    val meetingTitle: String = "",
    val title: String = "",
    val assignee: String = "",
    val dueDateHint: String = "",
    val priority: String = TaskPriority.MEDIUM.name,
    val completed: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedPriority: TaskPriority
        get() = TaskPriority.fromRaw(priority)
}

data class DraftActionItem(
    val tempId: String,
    val title: String,
    val assignee: String = "",
    val dueDateHint: String = "",
    val priority: TaskPriority = TaskPriority.MEDIUM,
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

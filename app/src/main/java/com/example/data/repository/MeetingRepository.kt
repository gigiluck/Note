package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.model.ActionItem
import com.example.data.model.DraftActionItem
import com.example.data.model.Meeting
import com.example.data.model.TaskPriority
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class MeetingRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("Pengguna harus masuk dengan Google terlebih dahulu.")
        if (expectedUserId != null && uid != expectedUserId) {
            throw IllegalStateException("Akun pengguna berubah; operasi dibatalkan.")
        }
        return uid
    }

    fun observeMeetings(userId: String): Flow<List<Meeting>> = flow {
        if (userId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$userId/meetings"
        db.collection("users").document(userId).collection("meetings")
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    Meeting::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ).sortedByDescending { it.createdAt?.seconds ?: Long.MAX_VALUE }
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                    handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                }
                throw error
            }
            .collect { emit(it) }
    }

    fun observeMeeting(userId: String, meetingId: String): Flow<Meeting?> = flow {
        if (userId.isBlank() || meetingId.isBlank()) {
            emit(null)
            return@flow
        }
        val path = "users/$userId/meetings/$meetingId"
        db.collection("users").document(userId).collection("meetings").document(meetingId)
            .snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) null
                else snapshot.toObject(
                    Meeting::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                    handleFirestoreError(exceptionToLog, OperationType.GET, path)
                }
                throw error
            }
            .collect { emit(it) }
    }

    fun observeAllActionItems(userId: String): Flow<List<ActionItem>> = flow {
        if (userId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$userId/actionItems"
        db.collection("users").document(userId).collection("actionItems")
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    ActionItem::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ).sortedWith(
                    compareBy<ActionItem> { it.completed }
                        .thenByDescending { it.createdAt?.seconds ?: Long.MAX_VALUE }
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                    handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                }
                throw error
            }
            .collect { emit(it) }
    }

    fun observeMeetingActionItems(userId: String, meetingId: String): Flow<List<ActionItem>> = flow {
        if (userId.isBlank() || meetingId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$userId/actionItems"
        db.collection("users").document(userId).collection("actionItems")
            .whereEqualTo("meetingId", meetingId)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    ActionItem::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ).sortedWith(
                    compareBy<ActionItem> { it.completed }
                        .thenBy { it.createdAt?.seconds ?: 0L }
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val exceptionToLog = firestoreError ?: (error as? Exception)
                if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                    handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                }
                throw error
            }
            .collect { emit(it) }
    }

    suspend fun createMeetingWithTasks(
        userId: String,
        meetingId: String,
        title: String,
        transcript: String,
        summary: String,
        topics: List<String>,
        durationSeconds: Long,
        localAudioFileName: String?,
        tasks: List<DraftActionItem>,
    ): Result<String> {
        val docPath = "users/$userId/meetings/$meetingId"
        return try {
            val uid = requireUserId(userId)
            require(meetingId.matches(Regex("^[a-zA-Z0-9_\\-]+$")) && meetingId.length <= 128) {
                "ID rapat tidak valid."
            }
            val cleanTitle = title.trim().ifBlank { "Rapat Tanpa Judul" }.take(150)
            val cleanTranscript = transcript.trim().take(100000)
            val cleanSummary = summary.trim().take(20000)
            val cleanTopics = topics.map { it.trim().take(60) }.filter { it.isNotBlank() }.distinct().take(15)
            val cleanDuration = durationSeconds.coerceIn(0L, 86400L)
            val cleanAudioName = localAudioFileName?.trim()?.take(200)?.takeIf { it.isNotBlank() }

            val batch = db.batch()
            val meetingRef = db.collection("users").document(uid)
                .collection("meetings").document(meetingId)

            val meetingPayload = mapOf(
                "userId" to uid,
                "title" to cleanTitle,
                "transcript" to cleanTranscript,
                "summary" to cleanSummary,
                "topics" to cleanTopics,
                "durationSeconds" to cleanDuration,
                "starred" to false,
                "localAudioFileName" to cleanAudioName,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ).filterValues { it != null }

            batch.set(meetingRef, meetingPayload)

            tasks.filter { it.title.isNotBlank() }.forEach { task ->
                val taskRef = db.collection("users").document(uid)
                    .collection("actionItems").document()
                val taskPayload = mapOf(
                    "userId" to uid,
                    "meetingId" to meetingId,
                    "meetingTitle" to cleanTitle,
                    "title" to task.title.trim().take(300),
                    "assignee" to task.assignee.trim().take(100),
                    "dueDateHint" to task.dueDateHint.trim().take(100),
                    "priority" to task.priority.name,
                    "completed" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                batch.set(taskRef, taskPayload)
            }

            batch.commit().await()
            Result.success(meetingId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMeetingContent(
        userId: String,
        meetingId: String,
        title: String,
        transcript: String,
        summary: String,
        topics: List<String>,
    ): Result<Unit> {
        val docPath = "users/$userId/meetings/$meetingId"
        return try {
            val uid = requireUserId(userId)
            require(meetingId.isNotBlank()) { "ID rapat kosong." }
            val cleanTitle = title.trim().ifBlank { "Rapat Tanpa Judul" }.take(150)
            val cleanTranscript = transcript.trim().take(100000)
            val cleanSummary = summary.trim().take(20000)
            val cleanTopics = topics.map { it.trim().take(60) }.filter { it.isNotBlank() }.distinct().take(15)

            db.collection("users").document(uid)
                .collection("meetings").document(meetingId)
                .update(
                    mapOf(
                        "title" to cleanTitle,
                        "transcript" to cleanTranscript,
                        "summary" to cleanSummary,
                        "topics" to cleanTopics,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleMeetingStar(
        userId: String,
        meetingId: String,
        starred: Boolean,
    ): Result<Unit> {
        val docPath = "users/$userId/meetings/$meetingId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid)
                .collection("meetings").document(meetingId)
                .update(
                    mapOf(
                        "starred" to starred,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMeeting(userId: String, meetingId: String): Result<Unit> {
        val docPath = "users/$userId/meetings/$meetingId"
        return try {
            val uid = requireUserId(userId)
            val relatedTasks = db.collection("users").document(uid)
                .collection("actionItems")
                .whereEqualTo("meetingId", meetingId)
                .get()
                .await()

            val batch = db.batch()
            relatedTasks.documents.forEach { batch.delete(it.reference) }
            batch.delete(
                db.collection("users").document(uid)
                    .collection("meetings").document(meetingId)
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addActionItem(
        userId: String,
        meetingId: String,
        meetingTitle: String,
        title: String,
        assignee: String,
        dueDateHint: String,
        priority: TaskPriority,
    ): Result<Unit> {
        val colPath = "users/$userId/actionItems"
        return try {
            val uid = requireUserId(userId)
            val cleanTitle = title.trim().take(300)
            require(cleanTitle.isNotBlank()) { "Judul tugas tidak boleh kosong." }
            val docRef = db.collection("users").document(uid).collection("actionItems").document()
            val payload = mapOf(
                "userId" to uid,
                "meetingId" to meetingId.trim().take(128),
                "meetingTitle" to meetingTitle.trim().take(150),
                "title" to cleanTitle,
                "assignee" to assignee.trim().take(100),
                "dueDateHint" to dueDateHint.trim().take(100),
                "priority" to priority.name,
                "completed" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, colPath)
            Result.failure(e)
        }
    }

    suspend fun toggleActionItemCompleted(
        userId: String,
        itemId: String,
        completed: Boolean,
    ): Result<Unit> {
        val docPath = "users/$userId/actionItems/$itemId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid)
                .collection("actionItems").document(itemId)
                .update(
                    mapOf(
                        "completed" to completed,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateActionItem(
        userId: String,
        itemId: String,
        title: String,
        assignee: String,
        dueDateHint: String,
        priority: TaskPriority,
    ): Result<Unit> {
        val docPath = "users/$userId/actionItems/$itemId"
        return try {
            val uid = requireUserId(userId)
            val cleanTitle = title.trim().take(300)
            require(cleanTitle.isNotBlank()) { "Judul tugas tidak boleh kosong." }
            db.collection("users").document(uid)
                .collection("actionItems").document(itemId)
                .update(
                    mapOf(
                        "title" to cleanTitle,
                        "assignee" to assignee.trim().take(100),
                        "dueDateHint" to dueDateHint.trim().take(100),
                        "priority" to priority.name,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteActionItem(userId: String, itemId: String): Result<Unit> {
        val docPath = "users/$userId/actionItems/$itemId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid)
                .collection("actionItems").document(itemId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }
}

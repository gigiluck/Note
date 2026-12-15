package com.example.ai

import android.util.Log
import com.example.data.model.DraftActionItem
import com.example.data.model.TaskPriority
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.UUID

data class AiExtractedTask(
    val title: String,
    val assignee: String,
    val dueDateHint: String,
    val priority: TaskPriority,
)

data class AiMeetingAnalysisResult(
    val suggestedTitle: String,
    val transcriptSegment: String,
    val liveSummary: String,
    val topics: List<String>,
    val actionItems: List<AiExtractedTask>,
)

class MeetingAiService {

    private val meetingAnalysisSchema = Schema.obj(
        properties = mapOf(
            "suggestedTitle" to Schema.string(
                description = "Judul rapat singkat dan deskriptif dalam bahasa Indonesia (maksimal 8 kata)"
            ),
            "transcriptSegment" to Schema.string(
                description = "Transkripsi verbatim dari segmen audio yang baru saja didengar, sertakan label pembicara jika terdengar beberapa suara. Kosongkan jika hanya hening/noise."
            ),
            "liveSummary" to Schema.string(
                description = "Ringkasan rapat kumulatif terbaru dalam bahasa Indonesia menggunakan poin-poin singkat yang jelas (keputusan, pokok bahasan, konteks penting)."
            ),
            "topics" to Schema.array(
                items = Schema.string(),
                description = "Daftar maksimal 6 topik utama rapat (frasa singkat 1-3 kata)."
            ),
            "actionItems" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "title" to Schema.string(description = "Deskripsi tugas/tindak lanjut yang spesifik"),
                        "assignee" to Schema.string(description = "Nama penanggung jawab jika disebut, atau kosong jika tidak disebut"),
                        "dueDateHint" to Schema.string(description = "Tenggat waktu jika disebut, atau kosong jika tidak disebut"),
                        "priority" to Schema.enumeration(
                            values = listOf("HIGH", "MEDIUM", "LOW"),
                            description = "Prioritas tugas: HIGH, MEDIUM, atau LOW"
                        ),
                    )
                ),
                description = "Daftar tugas (action items) yang ditemukan atau diperbarui dalam rapat."
            )
        )
    )

    private val sharedSystemInstruction = content {
        text(
            "Kamu adalah asisten notulen rapat profesional. Tugasmu adalah mentranskripsikan percakapan " +
                "rapat secara akurat, menyusun ringkasan eksekutif real-time yang ringkas dan mudah dipindai " +
                "dalam bahasa Indonesia, serta mengekstrak daftar tugas (action items) yang jelas dan dapat ditindaklanjuti."
        )
    }

    private fun buildAnalysisConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = meetingAnalysisSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildAnalysisConfig(ThinkingLevel.LOW),
            systemInstruction = sharedSystemInstruction,
        )
    }

    private val fallbackAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildAnalysisConfig(ThinkingLevel.MINIMAL),
            systemInstruction = sharedSystemInstruction,
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun processAudioChunk(
        wavBytes: ByteArray,
        startSecond: Long,
        endSecond: Long,
        existingTitle: String,
        existingTranscriptTail: String,
        existingSummary: String,
        existingTasks: List<DraftActionItem>,
        onStreamingChunk: (String) -> Unit = {},
    ): AiMeetingAnalysisResult {
        val timeRange = "${formatTimestamp(startSecond)} - ${formatTimestamp(endSecond)}"
        val existingTaskSummary = if (existingTasks.isEmpty()) {
            "(belum ada)"
        } else {
            existingTasks.joinToString("\n") { "- ${it.title} (${it.assignee.ifBlank { "Umum" }})" }
        }

        val promptText = buildString {
            appendLine("Dengarkan rekaman audio segmen [$timeRange] berikut dan hasilkan JSON terstruktur.")
            appendLine("Aturan:")
            appendLine("1. Transkripsikan hanya kata-kata yang benar-benar diucapkan pada segmen audio ini ke dalam 'transcriptSegment'. Jika hanya keheningan atau suara latar tanpa ucapan jelas, isi 'transcriptSegment' dengan string kosong \"\".")
            appendLine("2. Perbarui 'liveSummary' dengan menggabungkan ringkasan sebelumnya dan informasi baru dari segmen ini menjadi poin-poin rapi (gunakan tanda '• '). Jika tidak ada ucapan baru, pertahankan ringkasan sebelumnya.")
            appendLine("3. Ekstrak hanya tugas BARU yang muncul di segmen ini (jangan duplikasi tugas yang sudah tercatat) ke dalam 'actionItems'.")
            appendLine("4. Berikan 'suggestedTitle' yang relevan dan profesional.")
            appendLine()
            appendLine("Judul saat ini: ${existingTitle.ifBlank { "Rapat Baru" }}")
            if (existingTranscriptTail.isNotBlank()) {
                appendLine("Konteks akhir transkrip sebelumnya:\n$existingTranscriptTail")
            }
            if (existingSummary.isNotBlank()) {
                appendLine("Ringkasan sementara saat ini:\n$existingSummary")
            }
            appendLine("Tugas yang sudah tercatat:\n$existingTaskSummary")
        }

        val inputContent = content {
            inlineData(wavBytes, "audio/wav")
            text(promptText)
        }

        val jsonString = runWithFallback(
            primary = primaryAnalysisModel,
            fallback = fallbackAnalysisModel,
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(inputContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onStreamingChunk(buffer.toString())
                }
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("Model AI mengembalikan respons kosong.")
        }
        return parseAnalysisJson(jsonString)
    }

    suspend fun regenerateSummaryFromTranscript(
        currentTitle: String,
        transcript: String,
    ): AiMeetingAnalysisResult {
        val promptText = buildString {
            appendLine("Analisis transkrip rapat lengkap berikut dan buat ringkasan eksekutif serta daftar tugas lengkap.")
            appendLine("Catatan: Untuk 'transcriptSegment', kembalikan string kosong \"\" karena transkrip sudah lengkap.")
            appendLine("Judul saat ini: ${currentTitle.ifBlank { "Rapat" }}")
            appendLine()
            appendLine("Transkrip lengkap:")
            appendLine(transcript.take(40_000))
        }

        val jsonString = runWithFallback(
            primary = primaryAnalysisModel,
            fallback = fallbackAnalysisModel,
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(promptText).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("Model AI mengembalikan respons kosong.")
        }
        return parseAnalysisJson(jsonString)
    }

    private fun parseAnalysisJson(jsonString: String): AiMeetingAnalysisResult {
        val root = JSONObject(jsonString)
        val suggestedTitle = root.optString("suggestedTitle", "").trim()
        val transcriptSegment = root.optString("transcriptSegment", "").trim()
        val liveSummary = root.optString("liveSummary", "").trim()

        val topicsArray = root.optJSONArray("topics")
        val topics = buildList {
            if (topicsArray != null) {
                for (i in 0 until topicsArray.length()) {
                    val topic = topicsArray.optString(i, "").trim()
                    if (topic.isNotBlank()) add(topic.take(60))
                }
            }
        }.distinct().take(15)

        val itemsArray = root.optJSONArray("actionItems")
        val tasks = buildList {
            if (itemsArray != null) {
                for (i in 0 until itemsArray.length()) {
                    val obj = itemsArray.optJSONObject(i) ?: continue
                    val title = obj.optString("title", "").trim()
                    if (title.isBlank()) continue
                    add(
                        AiExtractedTask(
                            title = title.take(300),
                            assignee = obj.optString("assignee", "").trim().take(100),
                            dueDateHint = obj.optString("dueDateHint", "").trim().take(100),
                            priority = TaskPriority.fromRaw(obj.optString("priority", "MEDIUM")),
                        )
                    )
                }
            }
        }

        return AiMeetingAnalysisResult(
            suggestedTitle = suggestedTitle,
            transcriptSegment = transcriptSegment,
            liveSummary = liveSummary,
            topics = topics,
            actionItems = tasks,
        )
    }

    companion object {
        private const val TAG = "MeetingAiService"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded",
        )

        fun formatTimestamp(totalSeconds: Long): String {
            val mins = totalSeconds / 60
            val secs = totalSeconds % 60
            return "%02d:%02d".format(mins, secs)
        }

        fun toDraftTasks(tasks: List<AiExtractedTask>): List<DraftActionItem> =
            tasks.map {
                DraftActionItem(
                    tempId = UUID.randomUUID().toString(),
                    title = it.title,
                    assignee = it.assignee,
                    dueDateHint = it.dueDateHint,
                    priority = it.priority,
                )
            }
    }
}

package com.example.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

data class AudioChunk(
    val wavBytes: ByteArray,
    val startSecond: Long,
    val endSecond: Long,
)

data class FinalRecordingResult(
    val fileName: String?,
    val totalDurationSeconds: Long,
    val trailingChunk: AudioChunk?,
)

class MeetingAudioRecorder(
    private val context: Context,
) {
    private val appContext = context.applicationContext

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0L)
    val elapsedSeconds: StateFlow<Long> = _elapsedSeconds.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _chunks = MutableSharedFlow<AudioChunk>(extraBufferCapacity = 8)
    val chunks: SharedFlow<AudioChunk> = _chunks.asSharedFlow()

    private var audioRecord: AudioRecord? = null
    private var recordingJob: Job? = null
    private var fullOutputFile: File? = null
    private var fullStream: FileOutputStream? = null

    private val chunkLock = Any()
    private var chunkPcmBuffer = ByteArrayOutputStream()
    private var chunkStartSecond = 0L
    private var recordedBytesTotal = 0L
    private var activeMeetingId: String? = null

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    fun start(meetingId: String, scope: CoroutineScope): Boolean {
        if (!hasMicPermission()) return false
        if (recordingJob != null) return true

        val bufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SAMPLE_RATE * 2)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (e: SecurityException) {
            Log.e(TAG, "Missing RECORD_AUDIO permission", e)
            return false
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize AudioRecord", e)
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return false
        }

        val dir = File(appContext.filesDir, RECORDINGS_DIR).apply { mkdirs() }
        val outFile = File(dir, "meeting_$meetingId.wav")
        val fos = FileOutputStream(outFile)
        // Reserve 44-byte WAV header, finalized on stop
        fos.write(ByteArray(WAV_HEADER_SIZE))

        audioRecord = recorder
        fullOutputFile = outFile
        fullStream = fos
        activeMeetingId = meetingId
        recordedBytesTotal = 0L
        chunkStartSecond = 0L
        _elapsedSeconds.value = 0L
        _isPaused.value = false
        synchronized(chunkLock) {
            chunkPcmBuffer = ByteArrayOutputStream()
        }

        recorder.startRecording()

        recordingJob = scope.launch(Dispatchers.IO) {
            val readBuf = ByteArray(READ_FRAME_BYTES)
            try {
                while (isActive) {
                    if (_isPaused.value) {
                        _amplitude.value = 0f
                        kotlinx.coroutines.delay(80L)
                        continue
                    }

                    val read = recorder.read(readBuf, 0, readBuf.size)
                    if (read > 0) {
                        fullStream?.write(readBuf, 0, read)
                        recordedBytesTotal += read
                        val currentSec = recordedBytesTotal / BYTES_PER_SECOND
                        _elapsedSeconds.value = currentSec
                        _amplitude.value = computeNormalizedRms(readBuf, read)

                        var readyChunk: AudioChunk? = null
                        synchronized(chunkLock) {
                            chunkPcmBuffer.write(readBuf, 0, read)
                            if (chunkPcmBuffer.size() >= CHUNK_BYTES_THRESHOLD) {
                                val pcm = chunkPcmBuffer.toByteArray()
                                chunkPcmBuffer.reset()
                                readyChunk = AudioChunk(
                                    wavBytes = wrapPcmAsWav(pcm),
                                    startSecond = chunkStartSecond,
                                    endSecond = currentSec,
                                )
                                chunkStartSecond = currentSec
                            }
                        }
                        readyChunk?.let { _chunks.tryEmit(it) }
                    } else if (read < 0) {
                        Log.w(TAG, "AudioRecord.read returned $read")
                        kotlinx.coroutines.delay(50L)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Recording loop error", e)
            }
        }
        return true
    }

    fun pause() {
        _isPaused.value = true
        _amplitude.value = 0f
    }

    fun resume() {
        _isPaused.value = false
    }

    fun drainPendingChunk(): AudioChunk? {
        val currentSec = _elapsedSeconds.value
        val pcm: ByteArray
        val startSec: Long
        synchronized(chunkLock) {
            if (chunkPcmBuffer.size() < MIN_FLUSH_PCM_BYTES) return null
            pcm = chunkPcmBuffer.toByteArray()
            chunkPcmBuffer.reset()
            startSec = chunkStartSecond
            chunkStartSecond = currentSec
        }
        return AudioChunk(
            wavBytes = wrapPcmAsWav(pcm),
            startSecond = startSec,
            endSecond = currentSec.coerceAtLeast(startSec + 1),
        )
    }

    suspend fun stopAndFinalize(): FinalRecordingResult = withContext(NonCancellable + Dispatchers.IO) {
        val job = recordingJob
        recordingJob = null
        job?.cancel()
        job?.join()

        try {
            audioRecord?.let { rec ->
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
                rec.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping AudioRecord", e)
        } finally {
            audioRecord = null
        }

        val trailing = drainPendingChunk()

        val savedFileName = try {
            fullStream?.flush()
            fullStream?.close()
            fullStream = null
            val file = fullOutputFile
            if (file != null && file.exists() && recordedBytesTotal > 0L) {
                writeWavHeader(file, recordedBytesTotal)
                file.name
            } else {
                file?.delete()
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to finalize WAV file", e)
            null
        } finally {
            fullOutputFile = null
            activeMeetingId = null
            _amplitude.value = 0f
            _isPaused.value = false
        }

        FinalRecordingResult(
            fileName = savedFileName,
            totalDurationSeconds = _elapsedSeconds.value,
            trailingChunk = trailing,
        )
    }

    private fun computeNormalizedRms(bytes: ByteArray, length: Int): Float {
        if (length < 2) return 0f
        var sumSquares = 0.0
        val sampleCount = length / 2
        var i = 0
        while (i + 1 < length) {
            val low = bytes[i].toInt() and 0xFF
            val high = bytes[i + 1].toInt()
            val sample = (high shl 8) or low
            sumSquares += sample * sample.toDouble()
            i += 2
        }
        val rms = sqrt(sumSquares / sampleCount.coerceAtLeast(1))
        return (rms / 8500.0).toFloat().coerceIn(0f, 1f)
    }

    private fun wrapPcmAsWav(pcmBytes: ByteArray): ByteArray {
        val totalDataLen = pcmBytes.size + 36
        val header = buildWavHeaderBytes(pcmBytes.size.toLong(), totalDataLen.toLong())
        val out = ByteArray(WAV_HEADER_SIZE + pcmBytes.size)
        System.arraycopy(header, 0, out, 0, WAV_HEADER_SIZE)
        System.arraycopy(pcmBytes, 0, out, WAV_HEADER_SIZE, pcmBytes.size)
        return out
    }

    private fun writeWavHeader(file: File, pcmDataSize: Long) {
        val header = buildWavHeaderBytes(pcmDataSize, pcmDataSize + 36L)
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
    }

    private fun buildWavHeaderBytes(pcmDataSize: Long, totalDataLen: Long): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = SAMPLE_RATE * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8

        return ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen.toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM subchunk size
            putShort(1) // AudioFormat PCM = 1
            putShort(channels.toShort())
            putInt(SAMPLE_RATE)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmDataSize.toInt())
        }.array()
    }

    companion object {
        private const val TAG = "MeetingAudioRecorder"
        const val RECORDINGS_DIR = "recordings"
        private const val SAMPLE_RATE = 16_000
        private const val BYTES_PER_SECOND = SAMPLE_RATE * 2L
        private const val WAV_HEADER_SIZE = 44
        private const val READ_FRAME_BYTES = 2048 // ~64ms frames for responsive waveform
        private const val CHUNK_SECONDS = 12L
        private const val CHUNK_BYTES_THRESHOLD = BYTES_PER_SECOND * CHUNK_SECONDS
        private const val MIN_FLUSH_PCM_BYTES = SAMPLE_RATE // >= 0.5s of audio

        fun resolveAudioFile(context: Context, fileName: String?): File? {
            if (fileName.isNullOrBlank()) return null
            val file = File(File(context.applicationContext.filesDir, RECORDINGS_DIR), fileName)
            return file.takeIf { it.exists() && it.length() > WAV_HEADER_SIZE }
        }
    }
}

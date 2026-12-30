package helium314.keyboard.latin.whisper

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log

private const val TAG = "AudioRecorder"
private const val SAMPLE_RATE = 16000

class AudioRecorder {
    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null
    @Volatile
    private var isRecording = false

    /** Receives the microphone as float PCM chunks, nothing is accumulated here. */
    var onSamples: ((FloatArray) -> Unit)? = null

    val isActive: Boolean get() = isRecording

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (isRecording) return true

        // Force cleanup of any leftover recording resources
        forceCleanup()

        val bufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ) * 4

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord failed to initialize")
            recorder.release()
            return false
        }

        audioRecord = recorder
        isRecording = true

        recordingThread = Thread({
            val buffer = ShortArray(bufferSize / 2)
            recorder.startRecording()
            Log.d(TAG, "Recording started")

            while (isRecording) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) onSamples?.invoke(shortToFloat(buffer, read))
            }

            try {
                recorder.stop()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping AudioRecord", e)
            }
            try {
                recorder.release()
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing AudioRecord", e)
            }
            Log.d(TAG, "Recording stopped")
        }, "WhisperAudioRecorder")

        recordingThread?.start()
        return true
    }

    fun stop() {
        isRecording = false
        recordingThread?.join(3000)
        if (recordingThread?.isAlive == true) {
            Log.w(TAG, "Recording thread still alive after join timeout, forcing cleanup")
            forceCleanup()
        }
        recordingThread = null
        audioRecord = null
    }

    private fun forceCleanup() {
        // Force-stop any lingering AudioRecord that wasn't properly released
        try {
            audioRecord?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Error force-stopping AudioRecord", e)
        }
        try {
            audioRecord?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error force-releasing AudioRecord", e)
        }
        audioRecord = null

        // Interrupt lingering thread
        if (recordingThread?.isAlive == true) {
            Log.w(TAG, "Force-interrupting lingering recording thread")
            recordingThread?.interrupt()
            recordingThread?.join(500)
        }
        recordingThread = null
    }

    private fun shortToFloat(data: ShortArray, count: Int): FloatArray {
        return FloatArray(count) { i ->
            (data[i] / 32767.0f).coerceIn(-1f, 1f)
        }
    }
}
